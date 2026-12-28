package com.canis.hejje.data

import com.canis.hejje.data.db.HejjeDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reads everything there is once and tells what it found. It changes nothing and mends nothing: what it cannot
 * know it does not say.
 */
class DbHealth(private val db: HejjeDb, private val trips: TripRepository, private val upgradedAt: () -> Long?, private val onGithub: (uuid: String) -> Boolean) {
    /** A trip that cannot be read. */
    class Bad(val id: Long, val start: Long, val onGithub: Boolean)

    class Report(
        val at: Long, val tookMs: Long,
        /** What SQLite says of the file; null when every page is as it should be. */
        val damage: String?,
        /** Null when not even their list can be read. */
        val trips: Int?, val badTrips: List<Bad>,
        val withRecording: Int, val withoutRecording: Int, val badRecordings: List<Bad>,
        /** Rows that belong to a trip or a tag that is not there; null when that cannot be read. */
        val loose: Int?, val upgradedAt: Long?,
    ) {
        /** How many things on this device a person should look at. */
        val attention: Int get() = listOf(damage != null, trips == null || badTrips.isNotEmpty(), badRecordings.isNotEmpty(), loose != 0).count { it }
    }

    /** [progress]: trips read so far, of how many. */
    suspend fun check(progress: (Int, Int) -> Unit = { _, _ -> }): Report = withContext(Dispatchers.IO) {
        val began = System.currentTimeMillis()
        fun ask(sql: String): List<String> = db.openHelper.readableDatabase.query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0).orEmpty()) } }
        val damage = try { ask("PRAGMA quick_check(3)").filter { it != "ok" }.joinToString("; ").ifEmpty { null } } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
        val loose = runCatching { ask("PRAGMA foreign_key_check").size }.getOrNull()
        val all = try { trips.all() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        val count = all?.let { runCatching { ask("SELECT count(*) FROM trips").single().toInt() }.getOrDefault(it.size) }
        val bad = ArrayList<Bad>()
        val badRaw = ArrayList<Bad>()
        var raw = 0
        var none = 0
        all?.forEachIndexed { i, t ->
            ensureActive()
            progress(i, all.size)
            fun <T> read(what: () -> T): T? = try { what() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val segments = try { trips.segments(t.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val whole = segments != null && segments.isNotEmpty() && segments.size == t.segmentCount && read { segments.all { s -> s.end >= s.start && s.data.route.lat.size == s.data.route.lon.size } } == true
            if (!whole) bad += Bad(t.id, t.startTime, runCatching { onGithub(t.uuid) }.getOrDefault(false))
            val recording = try { trips.raw(t.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (recording == null) badRaw += Bad(t.id, t.startTime, runCatching { onGithub(t.uuid) }.getOrDefault(false)) else if (recording.isEmpty()) none++ else raw++
        }
        Report(began, System.currentTimeMillis() - began, damage, count, bad, raw, none, badRaw, loose, upgradedAt())
    }
}
