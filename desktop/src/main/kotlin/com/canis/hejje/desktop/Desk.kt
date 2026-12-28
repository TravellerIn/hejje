package com.canis.hejje.desktop

import com.canis.hejje.data.GithubApi
import com.canis.hejje.data.GithubError
import com.canis.hejje.domain.Csv
import com.canis.hejje.domain.HejjeJson
import com.canis.hejje.sync.Engine
import com.canis.hejje.sync.GithubRemote
import com.canis.hejje.sync.OldFormat
import com.canis.hejje.sync.Report
import com.canis.hejje.sync.Store
import com.canis.hejje.sync.SyncStop
import com.canis.hejje.sync.count
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** What is remembered between starts. The token is not here: see [Vault]. */
@Serializable
data class Prefs(val repo: String = "", /** 0 as the system, 1 light, 2 dark. */ val theme: Int = 0, val miles: Boolean = false, val tiles: Boolean = true, val width: Int = 1280, val height: Int = 860, val bySpeed: Boolean = true, val byFuel: Boolean = false, val engine: Boolean = true, val weather: Boolean = true, val land: Boolean = true, val wildlife: Boolean = true, val zones: Boolean = false)

/** The app without its window: the library, the repository and what is going on between them. */
class Desk(
    private val dir: File,
    private val vault: Vault = SecretService,
    private val base: String = "https://api.github.com",
    http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build(),
    private val now: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    data class State(val busy: String? = null, val error: String? = null, val offline: Boolean = false, val verified: Long = 0, val waiting: Int = 0, val left: Int = 0, val connected: Boolean = false, /** Goes up whenever the library changed. */ val version: Int = 0)

    val http = http
    private val prefsFile = File(dir, "settings.json")
    private val file = File(dir, "library.db")
    private val lock = Mutex()
    @Volatile var library: Library; private set
    private val _prefs = MutableStateFlow(Prefs())
    val prefs: StateFlow<Prefs> = _prefs
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    init {
        dir.mkdirs()
        runCatching { Files.setPosixFilePermissions(dir.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
        runCatching { _prefs.value = HejjeJson.decodeFromString(Prefs.serializer(), prefsFile.readText()) }
        val old = File(dir, OLD)
        // Cut off between the two moves of a restore.
        if (!file.exists() && old.exists()) move(old, file)
        library = Library(file, now)
        changed()
    }

    fun set(change: (Prefs) -> Prefs) {
        _prefs.value = change(_prefs.value)
        val tmp = File(dir, "settings.json.new")
        tmp.writeText(HejjeJson.encodeToString(Prefs.serializer(), _prefs.value))
        Files.move(tmp.toPath(), prefsFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun move(a: File, b: File) = Files.move(a.toPath(), b.toPath(), ATOMIC_MOVE)

    /** Something was edited or came in: the pages read again. */
    fun changed() {
        val s = library.store
        _state.value = _state.value.copy(waiting = s.unsent, verified = s.get(Store.VERIFIED)?.toLongOrNull() ?: 0, connected = _prefs.value.repo.isNotEmpty(), version = _state.value.version + 1)
    }

    /** Checks the token and the repository, then keeps both. */
    suspend fun connect(repo: String, token: String) = withContext(Dispatchers.IO) {
        val name = repo.trim().removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
        try {
            if (!Regex("[\\w.-]+/[\\w.-]+").matches(name)) throw Told("Write the repository as owner/name.")
            val key = token.trim().ifEmpty { vault.get() ?: throw Told("Paste the token.") }
            GithubRemote(GithubApi(http, key, base), name).open()
            if (token.isNotBlank()) vault.set(key)
            // Not while a sync goes on: it would note here what the other one has. The one last synced with counts, also
            // when it was disconnected in between.
            lock.withLock {
                val was = _prefs.value.repo.ifEmpty { library.store.get(Store.REPO).orEmpty() }
                if (was.isNotEmpty() && !name.equals(was, ignoreCase = true)) { library.store.startOver(keepBlobs = false); library.store.set(Store.REPO, name) }
                set { it.copy(repo = name) }
            }
            _state.value = _state.value.copy(error = null, offline = false)
            changed()
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed(e); false
        }
    }

    /** Forgets the token. What is here stays. */
    suspend fun disconnect() = withContext(Dispatchers.IO) { runCatching { vault.set(null) }; set { it.copy(repo = "") }; changed() }

    private fun failed(e: Exception) {
        _state.value = _state.value.copy(error = explain(e), offline = noNetwork(e))
    }

    private suspend fun run(into: Library, send: Boolean): Report {
        val token = vault.get() ?: throw Told("There is no token in the keyring. Connect again.")
        val repo = _prefs.value.repo
        into.store.set(Store.REPO, repo)
        val remote = GithubRemote(GithubApi(http, token, base), repo) { name -> set { it.copy(repo = name) }; into.store.set(Store.REPO, name) }
        // The phones send on what the format before still holds; here it is only read.
        return Engine(into.store, into, remote, File(dir, if (into === library) "sync" else "sync-new"), Library.NAME, "desktop", now = now, old = { tree, r -> OldFormat(into.store, remote, send = false).read(tree, r) }).run(send, take = true)
    }

    /** One sync at a time; a second one asked for meanwhile is not needed. */
    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        if (_prefs.value.repo.isEmpty() || !lock.tryLock()) return@withContext false
        try {
            _state.value = _state.value.copy(busy = "Syncing", error = null, offline = false)
            // A large library comes in parts; each is shown as soon as it is there.
            var left = Int.MAX_VALUE
            while (true) {
                val r = run(library, send = true)
                _state.value = _state.value.copy(left = r.leftToTake)
                changed()
                if (r.damaged > 0) { _state.value = _state.value.copy(error = "${r.damaged} files in the repository cannot be read. Nothing here was changed by them."); break }
                if (r.leftToTake == 0 && r.left == 0 || r.leftToTake + r.left >= left) break
                left = r.leftToTake + r.left
            }
            _state.value.error == null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed(e); false
        } finally {
            _state.value = _state.value.copy(busy = null)
            changed()
            lock.unlock()
        }
    }

    /**
     * Makes the library anew from the repository: into a new file, checked, and only then in place of the one here, which
     * is kept beside it. Edits not sent yet are sent first.
     */
    suspend fun restore(): Boolean = withContext(Dispatchers.IO) {
        if (_prefs.value.repo.isEmpty() || !lock.tryLock()) return@withContext false
        val fresh = File(dir, "library-new.db")
        fun clear(f: File) = listOf("", "-wal", "-shm", "-journal").forEach { File(f.path + it).delete() }
        try {
            _state.value = _state.value.copy(busy = "Restoring", error = null, offline = false)
            if (library.store.unsent > 0) run(library, send = true)
            if (library.store.unsent > 0) throw Told("Some edits here are not in the repository yet. Sync first.")
            clear(fresh); File(dir, "sync-new").deleteRecursively()
            val new = Library(fresh, now)
            try {
                var left = Int.MAX_VALUE
                while (true) {
                    val r = run(new, send = false)
                    _state.value = _state.value.copy(left = r.leftToTake)
                    if (r.damaged > 0) throw Told("The repository has files that cannot be read. The library here was not changed.")
                    if (r.leftToTake == 0) break
                    if (r.leftToTake >= left) throw Told("${r.leftToTake} trips could not be read. The library here was not changed.")
                    left = r.leftToTake
                }
                new.check()?.let { throw Told("$it The library here was not changed.") }
                // Everything the library has is in the new one.
                val had = library.count(Filter())
                val has = new.count(Filter())
                if (has < had) throw Told("The repository has $has trips, the library here $had. It was not changed.")
            } finally {
                new.close()
            }
            // Edited here while the new one was being made: the new one does not have it.
            if (library.store.unsent > 0) throw Told("Something was edited here meanwhile. The library was not changed. Sync, then restore again.")
            library.close()
            val old = File(dir, OLD)
            clear(old)
            try {
                listOf("-wal", "-shm").forEach { File(file.path + it).delete() } // written into the file when it was closed
                move(file, old); move(fresh, file)
                // What it has packed to send belongs to it.
                File(dir, "sync").deleteRecursively(); File(dir, "sync-new").renameTo(File(dir, "sync"))
                library = Library(file, now)
                library.check()?.let { throw Told(it) }
            } catch (e: Exception) {
                runCatching { library.close() }
                if (old.exists()) { clear(file); move(old, file) }
                library = Library(file, now)
                throw e
            }
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed(e); false
        } finally {
            clear(fresh)
            _state.value = _state.value.copy(busy = null, left = 0)
            changed()
            lock.unlock()
        }
    }

    /** The trips of [f] as a table. Streamed: years of trips need no memory. */
    fun export(f: Filter, to: File): Int {
        val zone = ZoneId.systemDefault()
        val names = library.devices().associate { it.id to it.name }
        val cars = library.vehicles().associate { it.id to it.name }
        val units = com.canis.hejje.data.SettingsData(vehiclesJson = com.canis.hejje.domain.Garage.encode(library.vehicles()).takeIf { cars.isNotEmpty() })
        var n = 0
        val tmp = File(to.path + ".part")
        tmp.bufferedWriter().use { w ->
            var first = true
            var at = 0
            while (true) {
                val page = library.trips(f, 500, at)
                if (page.isEmpty() && at >= library.count(f)) { if (first) w.write(Csv.text(COLUMNS, emptySequence())); break }
                val text = Csv.text(COLUMNS, page.asSequence().map { t ->
                    listOf(
                        t.id, Instant.ofEpochMilli(t.start).atZone(zone).toOffsetDateTime(), Instant.ofEpochMilli(t.end).atZone(zone).toOffsetDateTime(), t.from, t.to, "%.3f".format(java.util.Locale.ROOT, t.distanceM / 1000), t.movingMs / 60_000,
                        "%.0f".format(java.util.Locale.ROOT, t.maxSpeed * 3.6), t.fuel?.let { "%.2f".format(java.util.Locale.ROOT, it) }, t.hard, t.vehicle?.let { cars[it] ?: it }, if (t.passenger) "yes" else "no", t.tags.joinToString(", "), t.note, names[t.source] ?: t.source, t.twin, t.fuel?.let { _ -> units.car(t.vehicle, t.start).fuel.unit },
                    )
                })
                w.write(if (first) text else text.substringAfter('\n'))
                first = false; n += page.size; at += 500
            }
        }
        Files.move(tmp.toPath(), to.toPath(), REPLACE_EXISTING)
        return n
    }

    override fun close() = library.close()

    companion object {
        const val OLD = "library-before-restore.db"
        private val COLUMNS = listOf("id", "start", "end", "from", "to", "distance_km", "moving_min", "top_speed_kmh", "fuel", "hard_events", "vehicle", "passenger", "tags", "note", "device", "same_drive_as", "fuel_unit")

        fun folder(): File = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: ((System.getenv("HOME") ?: System.getProperty("user.home")) + "/.local/share"), "hejje-desktop")

        /** What can be fetched or made again. */
        fun cache(): File = File(System.getenv("XDG_CACHE_HOME")?.takeIf { it.startsWith("/") } ?: ((System.getenv("HOME") ?: System.getProperty("user.home")) + "/.cache"), "hejje-desktop").apply {
            mkdirs()
            // The trips unpacked for Ask Engine are in it.
            runCatching { Files.setPosixFilePermissions(toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
        }

        private fun noNetwork(e: Exception) = e is IOException && e !is GithubError && e !is SyncStop && e !is Told && e !is java.nio.file.FileSystemException

        /** What went wrong, and what to do about it. */
        fun explain(e: Exception): String = when (e) {
            is SyncStop -> when (e.why) {
                SyncStop.Why.PUBLIC -> "The repository is public, so nothing was sent. Make it private on GitHub, then sync again."
                SyncStop.Why.NEWER -> "Another device uses a newer version of Hejje. Update this one; until then it does not sync, so that nothing gets lost."
                SyncStop.Why.LIST -> "GitHub did not list all files. Nothing was changed; try again later."
                SyncStop.Why.NO_SPACE -> "The disk is almost full. Make some room, then sync again."
                SyncStop.Why.PAUSED -> "Paused."
                SyncStop.Why.NOT_THERE -> "What was sent cannot be found on GitHub yet. It will be checked and sent again."
            }
            is GithubError -> when {
                e.rateLimited -> "GitHub wants a pause. Try again in an hour; nothing is lost."
                e.code == 401 -> "GitHub does not accept the token. It may have expired: make a new one and connect again."
                e.code == 403 -> "The token may not write to this repository. Give it read and write access to Contents."
                e.code == 404 -> "The repository was not found. Check its name, and that the token may see it."
                else -> "GitHub answered with an error (${e.code}). Try again later."
            }
            is java.nio.file.FileSystemException -> "A file could not be written: ${e.message}"
            is java.sql.SQLException -> if ("FULL" in e.message.orEmpty()) "The disk is full. Make some room, then sync again." else "The library could not be written: ${e.message}"
            is Told -> e.message!!
            is IOException -> "Offline. Everything here works; it syncs once there is a connection."
            else -> e.message ?: "It did not work. Try again."
        }
    }
}
