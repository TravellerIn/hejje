package com.canis.hejje.desktop

import com.canis.hejje.data.FakeGithub
import com.canis.hejje.data.GithubApi
import com.canis.hejje.domain.BackupZone
import com.canis.hejje.domain.Synthetic
import com.canis.hejje.domain.Vehicle
import com.canis.hejje.domain.VehicleKind
import com.canis.hejje.sync.Content
import com.canis.hejje.sync.DriveRef
import com.canis.hejje.sync.Engine
import com.canis.hejje.sync.GithubRemote
import com.canis.hejje.sync.Limits
import com.canis.hejje.sync.Things
import com.canis.hejje.sync.TripFields
import okhttp3.OkHttpClient
import java.io.File

/** A pretend phone: it writes what a phone writes, by the same rules, without Android. */
internal class Phone(val name: String, private val dir: File, private val hub: FakeGithub, private val n: Int, private val now: () -> Long = System::currentTimeMillis) : AutoCloseable {
    val lib = Library(File(dir, "phone.db"), now)
    val store get() = lib.store

    fun record(d: Synthetic.Drive) = store.db.tx {
        val ref = DriveRef.of(d.segments)
        store.hold(ref.body, Content.encode(d.segments))
        val raw = d.raw.map { r -> Content.raw(r).also { store.hold(it, Content.encode(r)) } }
        fun put(f: String, v: String) = store.edit(Engine.TRIP, d.uuid, f, v)
        put(TripFields.DRIVE, ref.toString()); if (raw.isNotEmpty()) put(TripFields.RAW, raw.joinToString(" "))
        if (d.note.isNotEmpty()) put(TripFields.NOTE, d.note)
        put(TripFields.START, d.from); put(TripFields.END, d.to); put(TripFields.VEHICLE, TripFields.vehicle(d.vehicle, d.passenger)); put(TripFields.SOURCE, store.device)
        d.tags.forEach { put(TripFields.TAG + Things.tagId(it), it) }
    }

    fun garage() {
        for (v in listOf(Vehicle(1, "Blue car", VehicleKind.CAR), Vehicle(2, "Motorbike", VehicleKind.entries[1]))) Things.fields(Vehicle.serializer(), v).forEach { (k, x) -> store.edit(Things.VEHICLE, v.id.toString(), k, x) }
        lib.savePlace(null, BackupZone("Lighthouse", 0.0 + n * 0.4, 0.0, 400.0)); Synthetic.TAGS.forEach { store.edit(Things.TAG, Things.tagId(it), "name", it) }
    }

    suspend fun sync(take: Boolean = false) {
        store.edit(Things.DEVICE, store.device, "name", name)
        val http = OkHttpClient.Builder().addInterceptor(hub).build()
        val as_ = object : com.canis.hejje.sync.Replica by lib { override suspend fun notice(store: com.canis.hejje.sync.Store) {}; override val keepsHeld get() = true }
        do {
            val r = Engine(store, as_, GithubRemote(GithubApi(http, "t", "https://api.github.test"), "me/backup"), File(dir, "sync"), name, "test", Limits(spare = 0), now).run(send = true, take = take)
        } while (r.left > 0 || take && r.leftToTake > 0)
    }

    override fun close() = lib.close()
}

internal class MemoryVault(var token: String? = null) : Vault {
    override fun get() = token
    override fun set(token: String?) { this.token = token }
}

internal fun desk(dir: File, hub: FakeGithub, vault: Vault = MemoryVault("t")) = Desk(dir, vault, "https://api.github.test", OkHttpClient.Builder().addInterceptor(hub).build())
