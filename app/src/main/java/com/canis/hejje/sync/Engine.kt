package com.canis.hejje.sync

import com.canis.hejje.data.GithubError
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException

/** The app's own data, on either side: `hejje.db` on the phone, the desktop's own database. */
interface Replica {
    /** Tells [store] what is here now; whatever differs from what was seen before is an edit. */
    suspend fun notice(store: Store)
    /** The drive or raw piece [blob] of trip [trip] as JSON, when it is here. */
    suspend fun content(store: Store, trip: String, blob: String): String?
    /** What [trip] points to was not to be had from [content]: when the same drive is here in another form, that one is noted instead. */
    suspend fun renew(store: Store, trip: String)
    /** What was known of a record was dropped, for it is nowhere just now: should it come back here, it is told anew. */
    fun dropped(store: Store, kind: String, id: String) {}
    /** The drives and raw pieces needed to take over what waits for [trip] (empty: none, or not now). */
    suspend fun needs(store: Store, trip: String): Set<String>
    /** Takes over what waits for a record. [content] has what [needs] asked for. */
    suspend fun take(store: Store, kind: String, id: String, content: (String) -> String?): Taken
    /** [Store.hold] is where its drives live: they stay there. */
    val keepsHeld: Boolean get() = false
    /** The kinds of records it can hold, in the order they are taken over. */
    val kinds: List<String>
}

/** [LATER]: it was edited this very moment, or waits for an answer. [ASIDE]: the same drive is here from another device. */
enum class Taken { DONE, LATER, ASIDE }

/** How one run went. [left], [leftToTake]: records that wait for the next run. [damaged]: files that cannot be read. */
class Report {
    var sent = 0
    var sentTrips = 0
    var files = 0
    var taken = 0
    var takenTrips = 0
    var left = 0
    var leftToTake = 0
    var damaged = 0
    var verified = false
    val clashes = ArrayList<Clash>()
}

class Limits(
    /** Data files of about [Pack.CAP] in one commit, and commits in one run. */
    val files: Int = 8, val commits: Int = 6, val cap: Long = Pack.CAP,
    /** Changes in one log file. */
    val changes: Int = 20_000,
    /** From so many files on, all are fetched in one stream (one by one, GitHub allows 5,000 an hour). */
    val stream: Int = 300,
    /** A pause between files: GitHub slows down who sends many at once. */
    val paceMs: Long = 0,
    /** Every file of this device is looked for this often. */
    val checkEveryMs: Long = 7L * 24 * 3600 * 1000,
    /** Free space that must be left. */
    val spare: Long = 100L * 1024 * 1024,
)

/**
 * One run of sync, both ways or one. It can be cut off anywhere: the next one goes on with the same files, and
 * nothing is crossed off before GitHub was asked whether it has it. The rules: `docs/architecture/sync.md`.
 */
class Engine(
    private val store: Store,
    private val replica: Replica,
    private val remote: Remote,
    /** Files on their way out and in. Not a cache: Android must not clear it. */
    private val dir: File,
    private val name: String,
    private val app: String = "",
    private val limits: Limits = Limits(),
    private val now: () -> Long = System::currentTimeMillis,
    /** False: stop at the next safe point (a drive is being recorded, the system wants the time back). */
    private val goOn: () -> Boolean = { true },
    /** What the format before has to say, see [OldFormat]. */
    private val old: (suspend (Tree, Report) -> Unit)? = null,
    private val space: (File) -> Long = { it.usableSpace },
) {
    private val out = File(dir, "out").apply { mkdirs() }
    private val incoming = File(dir, "in").apply { mkdirs() }
    private val db get() = store.db

    private fun pause() { if (!goOn()) throw SyncStop(SyncStop.Why.PAUSED) }
    private fun room(bytes: Long) { if (space(dir) < bytes + limits.spare) throw SyncStop(SyncStop.Why.NO_SPACE) }

    suspend fun run(send: Boolean, take: Boolean): Report {
        val r = Report()
        incoming.listFiles()?.forEach { it.delete() }
        pause()
        replica.notice(store)
        var tree = Tree(remote, remote.open())
        checkOwn(tree)
        val others = others(tree, r)
        // Read also when only sending: what is there need not go again. Taking it over is another matter.
        old?.invoke(tree, r)
        for (m in others) readLogs(tree, m, r)
        // Known to be in no file there: tried again each time, it may be to be had by now.
        if (send) store.missing.forEach { store.again(TRIP, it) }
        var commits = 0
        while (true) {
            pause()
            pack(tree)
            if (!send) break
            if (store.staged().isEmpty()) { if (commits == 0) r.verified = true; break }
            if (commits++ == limits.commits) break
            tree = publish(tree.head, r)
        }
        if (send) deepCheck(tree)
        // In parts: the rest is not there yet.
        r.verified = r.verified && store.unsent == 0
        if (r.verified) store.missing = missing()
        r.verified = r.verified && store.missing.isEmpty()
        if (r.verified) store.set(Store.VERIFIED, now().toString())
        if (take) takeOver(tree, r)
        r.leftToTake = waitingTrips()
        r.left = store.unsent
        r.clashes += store.tellClashes()
        incoming.listFiles()?.forEach { it.delete() }
        return r
    }

    /** Reads what others sent, without changing the app's data: how many trips wait to be taken over. */
    suspend fun look(): Int {
        val tree = Tree(remote, remote.open())
        val r = Report()
        for (m in others(tree, r)) readLogs(tree, m, r)
        return waitingTrips()
    }

    private fun waitingTrips() = db.count(
        "SELECT count(DISTINCT id) FROM fields f WHERE applied IS NOT clock AND kind = 'trip' AND NOT EXISTS(SELECT 1 FROM aside a WHERE a.id = f.id) " +
            "AND NOT EXISTS(SELECT 1 FROM fields d WHERE d.kind = 'trip' AND d.id = f.id AND d.field = 'deleted' AND d.value = '1') " +
            // A note without its drive (the phone that has it could not read it): kept, but nothing to wait for.
            "AND EXISTS(SELECT 1 FROM fields d WHERE d.kind = 'trip' AND d.id = f.id AND d.field = 'drive')",
    ).toInt()

    // ---- This device's own folder ----

    private fun checkOwn(tree: Tree) {
        val (seq, sha) = store.sent
        val bytes = tree.file(Pack.manifestPath(store.device))?.let(remote::read)
        val m = bytes?.let(Manifest::decode)
        when {
            bytes != null && (Manifest.format(bytes) ?: 0) > Manifest.FORMAT -> throw SyncStop(SyncStop.Why.NEWER)
            m == null -> if (seq > 0 || bytes != null) store.startOver(keepBlobs = false) // the repository was emptied, or is another one
            m.log == seq && m.last == sha -> {}
            // Cut off after the branch moved, before it was noted here.
            store.staged().any { it.seq == m.log && it.sha == m.last } -> confirm(m.log)
            // Put back to an earlier state: whatever is missing there goes again.
            m.log < seq -> store.startOver(keepBlobs = false)
            else -> {
                // Someone else writes as this device: this data was copied. From here on it is another one.
                val was = store.device
                db.tx {
                    store.startOver(keepBlobs = true)
                    store.put(Peer(was, m.name, seq, sha, ""))
                }
            }
        }
    }

    /** Trips with a drive or a recording that is in no file of this repository. */
    private fun missing(): List<String> = db.list(
        "SELECT id, field, value FROM fields f WHERE kind = 'trip' AND field IN ('drive', 'raw') " +
            "AND NOT EXISTS(SELECT 1 FROM fields d WHERE d.kind = 'trip' AND d.id = f.id AND d.field = 'deleted' AND d.value = '1')",
    ) { Change(TRIP, it.text(0)!!, it.text(1)!!, it.text(2)!!, "", null) }.filter { c -> blobs(c).any { store.pathOf(it) == null } }.map { it.id }.distinct()

    /** Hands over what GitHub has of each of [wanted], by id: for what cannot be read here any more. Nothing is noted or changed. */
    suspend fun bodies(wanted: List<Set<String>>, take: suspend (Int, Map<String, String>) -> Unit) {
        val tree = Tree(remote, remote.open())
        for ((n, ids) in wanted.withIndex()) {
            pause()
            val paths = ids.mapNotNull(store::pathOf).toSet()
            val found = HashMap<String, String>()
            for (file in fetch(tree, paths.mapNotNull { p -> tree.file(p)?.let { p to it } }.toMap()).values) {
                try { Pack.blobs(file) { id, json -> if (id in ids) found[id] = json } } catch (_: IOException) { /* damaged there too */ }
                file.delete()
            }
            take(n, found)
        }
    }

    /** Now and then: is every file of this device still there? */
    private fun deepCheck(tree: Tree) {
        val last = store.get(Store.CHECKED)?.toLongOrNull() ?: 0
        if (now() - last in 0 until limits.checkEveryMs) return
        if (check(tree).isNotEmpty()) { store.startOver(keepBlobs = false); throw SyncStop(SyncStop.Why.NOT_THERE) }
        // Drives another device sent, which this one therefore did not: its folder may have been removed since.
        val onTheWay = store.staged().flatMap { it.files }.map { it.path }.toSet()
        val gone = store.paths().filter { it !in onTheWay && tree.file(it) == null }
        if (gone.isNotEmpty()) store.lost(gone)
        store.set(Store.CHECKED, now().toString())
    }

    /** The files of this device that GitHub does not have as they were sent. */
    fun check(tree: Tree = Tree(remote, remote.open())): List<String> =
        db.list("SELECT path, git FROM files") { it.text(0)!! to it.text(1)!! }.filter { (path, git) -> tree.file(path) != git }.map { it.first }

    // ---- Reading ----

    private fun others(tree: Tree, r: Report): List<Pair<Manifest, String>> {
        val known = store.peers().associateBy { it.device }
        val found = ArrayList<Pair<Manifest, String>>()
        for (device in tree.folder("${Pack.ROOT}/${Pack.DEVICES}").filterValues { it.folder }.keys - store.device) {
            // Without it nobody knows what that device sent: not passed over in silence.
            val git = tree.file(Pack.manifestPath(device)) ?: run { r.damaged++; null } ?: continue
            if (known[device]?.manifest == git) continue
            val bytes = remote.read(git)
            // Before anything is read or written.
            if ((Manifest.format(bytes) ?: 0) > Manifest.FORMAT) throw SyncStop(SyncStop.Why.NEWER)
            found += (Manifest.decode(bytes)?.takeIf { it.device == device } ?: run { r.damaged++; null } ?: continue) to git
        }
        return found
    }

    private fun readLogs(tree: Tree, from: Pair<Manifest, String>, r: Report) {
        val (m, git) = from
        val peer = store.peer(m.device)
        val had = peer?.seq ?: 0
        // Put back to an earlier state there: all of it is read again, which does no harm.
        val start = if (m.log < had) 0 else had
        if (m.log > start) {
            val paths = LinkedHashMap<Int, Pair<String, String>>()
            for (shelf in (start + 1) / 100..m.log / 100) {
                val folder = "${Pack.folder(m.device)}/log/${"%04d".format(java.util.Locale.ROOT, shelf)}"
                for ((name, e) in tree.folder(folder)) Pack.seqOf(name)?.let { if (it > start && it <= m.log) paths[it] = "$folder/$name" to e.sha }
            }
            val files = fetch(tree, paths.values.associate { it })
            // The chain is checked as far as it goes; a break stops there, and the rest waits for its repair.
            var sha = if (start == 0) "" else peer!!.sha
            for (seq in start + 1..m.log) {
                val file = paths[seq]?.let { files[it.first] }
                val mine = file?.let(Pack::sha256)
                val ok = file != null && (seq < m.log || mine == m.last) && runCatching { mergeLog(tree, file, m, seq, sha) }.getOrElse { e -> if (e is SyncStop) throw e; if (e is Unreached) throw e.why; false }
                if (!ok) { r.damaged++; return }
                sha = mine!!
                store.put(Peer(m.device, m.name, seq, sha, ""))
            }
        }
        store.put(Peer(m.device, m.name, m.log, m.last, git))
    }

    /** The network failed, not the file. */
    private class Unreached(val why: IOException) : Exception(why)

    /** One log file, all of it or nothing. */
    private fun mergeLog(tree: Tree, file: File, m: Manifest, seq: Int, prev: String): Boolean = db.tx {
        var last = ""
        val gone = HashMap<String, Boolean>()
        Pack.readLog(
            file,
            head = { if (it.format > Manifest.FORMAT) throw SyncStop(SyncStop.Why.NEWER); if (it.device != m.device || it.seq != seq || it.prev != prev) throw IOException("Not the log file that belongs here") },
            data = { d ->
                for (id in d.ids) {
                    // Sent again because the file it was in is gone: from now on it is here.
                    val was = store.pathOf(id)
                    if (was == null || was != d.path && gone.getOrPut(was) { try { tree.file(was) == null } catch (e: IOException) { throw Unreached(e) } }) db.run("INSERT OR REPLACE INTO blobs(id, path) VALUES(?, ?)", id, d.path)
                }
            },
            change = { c -> if (c.clock > last) last = c.clock; store.merge(c, store::clashed) },
        )
        if (last.isNotEmpty()) store.heard(last)
        true
    }

    /** Files of the repository on this disk, by path. Many are fetched in one stream. */
    private fun fetch(tree: Tree, files: Map<String, String>): Map<String, File> {
        val out = HashMap<String, File>()
        fun local(path: String) = File(incoming, path.substringAfterLast('/').let { files.getValue(path) + "-" + it })
        val missing = files.filterKeys { p -> local(p).let { f -> if (f.exists()) { out[p] = f; false } else true } }.toMutableMap()
        if (missing.size >= limits.stream) {
            room(0)
            remote.archive(tree.head, missing::containsKey) { path, body ->
                pause(); room(0)
                local(path).let { f -> f.fillFrom(body); if (Pack.git(f) == files[path]) out[path] = f else f.delete() }
            }
            missing.keys.removeAll(out.keys)
        }
        for ((path, git) in missing) {
            pause(); room(Pack.CAP)
            local(path).let { f -> f.fillFrom(remote.read(git).inputStream()); out[path] = f }
        }
        return out
    }

    // ---- Taking over ----

    private suspend fun takeOver(tree: Tree, r: Report) {
        for (kind in replica.kinds) if (kind != TRIP && kind != EXTRA) for (id in store.waiting(kind)) if (!store.unpacked(kind, id) && replica.take(store, kind, id) { null } == Taken.DONE) r.taken++
        // The trips first: what belongs to them needs them here.
        takeFiled(tree, r, TRIP)
        takeFiled(tree, r, EXTRA)
    }

    /** Those of [kind] by data file, so each file is fetched once and never many at a time. */
    private suspend fun takeFiled(tree: Tree, r: Report, kind: String) {
        val waiting = if (kind in replica.kinds) store.waiting(kind).filter { !store.unpacked(kind, it) } else emptyList()
        val needs = LinkedHashMap<String, Set<String>>()
        val full = HashMap<String, Set<String>>()
        fun drop(id: String) { if (!replica.keepsHeld) full.getValue(id).forEach(store::drop) }
        val byFile = LinkedHashMap<String, MutableList<String>>()
        val aside = ArrayList<String>()
        for (id in waiting) {
            val need = replica.needs(store, id).also { full[id] = it }.filterTo(HashSet()) { !store.holds(it) }
            needs[id] = need
            byFile.getOrPut(need.mapNotNull(store::pathOf).minOrNull() ?: "") { ArrayList() } += id
        }
        val all = needs.values.flatten().mapNotNullTo(HashSet(), store::pathOf)
        if (all.size >= limits.stream) fetch(tree, all.mapNotNull { p -> tree.file(p)?.let { p to it } }.toMap())
        for (batch in byFile.entries.sortedBy { it.key }.chunked(BATCH)) {
            pause()
            val wanted = HashSet<String>()
            batch.forEach { (_, ids) -> ids.forEach { wanted += needs.getValue(it) } }
            val paths = wanted.mapNotNull(store::pathOf).toSet()
            val files = fetch(tree, paths.mapNotNull { p -> tree.file(p)?.let { p to it } }.toMap())
            r.damaged += paths.size - files.size
            for (file in files.values) try {
                // Kept on the disk, not in memory.
                db.tx { Pack.blobs(file) { id, json -> if (id in wanted) store.hold(id, json) } }
            } catch (e: IOException) { r.damaged++ }
            for ((_, ids) in batch) for (id in ids) {
                pause()
                if (needs.getValue(id).any { !store.holds(it) }) continue // its file is missing or damaged: later
                val taken = try {
                    replica.take(store, kind, id, store::held)
                } catch (e: IllegalArgumentException) {
                    // This version cannot read it. It stays where it is and is fetched anew next time; the others go on.
                    r.damaged++
                    needs.getValue(id).forEach(store::drop)
                    continue
                }
                when (taken) {
                    Taken.DONE -> { r.taken++; if (kind == TRIP) r.takenTrips++; drop(id) }
                    Taken.LATER -> drop(id)
                    Taken.ASIDE -> aside += id // held here: it comes in when the other one goes
                }
            }
            files.values.forEach { it.delete() }
        }
        // The other one was cut only afterwards: half of a trip that was split is not the same drive any more.
        for (id in aside) {
            val need = replica.needs(store, id)
            if (need.isEmpty() || need.any { !store.holds(it) }) continue
            pause()
            if (replica.take(store, TRIP, id, store::held) == Taken.DONE) { r.taken++; r.takenTrips++; drop(id) }
        }
    }

    // ---- Sending ----

    /** Packs what waits into files. They and the note of them stay until GitHub has them. */
    private suspend fun pack(tree: Tree) {
        val had = store.staged()
        val seq = maxOf(store.sent.first, had.maxOfOrNull { it.seq } ?: 0) + 1
        if (had.size >= limits.commits) return
        val changes = db.list("SELECT kind, id, field, value, clock, prev, n FROM ops ORDER BY n LIMIT ?", limits.changes) {
            Change(it.text(0)!!, it.text(1)!!, it.text(2)!!, it.text(3)!!, it.text(4)!!, it.text(5)) to it.long(6)
        }
        if (changes.isEmpty()) return
        room(limits.files * limits.cap)
        val known = had.flatMap { it.files }.map { it.file }.toHashSet()
        out.listFiles()?.filter { it.name !in known }?.forEach { it.delete() }

        val data = ArrayList<DataFile>()
        val files = ArrayList<PackedFile>()
        var w: Pack.Writer? = null
        var ids = ArrayList<String>()
        fun close() {
            val writer = w ?: return
            writer.close()
            val sha = Pack.sha256(writer.file)
            val path = Pack.dataPath(store.device, seq, data.size + 1, sha)
            data += DataFile(path, sha, writer.file.length(), ids)
            files += PackedFile(path, writer.file.name, sha, Pack.git(writer.file), writer.file.length())
            w = null
            ids = ArrayList()
        }
        val packed = ArrayList<Pair<Change, Long>>()
        val gone = ArrayList<Long>()
        // Worked out here, replaced before it was sent, and so nowhere any more: waiting for it would never end.
        val void = ArrayList<Change>()
        fun forget() = void.forEach { db.run("DELETE FROM fields WHERE kind = ? AND id = ? AND field = ? AND clock = ?", it.kind, it.id, it.field, it.clock); replica.dropped(store, it.kind, it.id) }
        val renew = LinkedHashSet<String>()
        val here = HashSet<String>()
        val onTheWay = had.flatMap { it.files }.map { it.path }.toSet()
        // What a log says was sent may have been removed since: looked for, not concluded.
        fun there(path: String) = path in onTheWay || tree.file(path) != null
        for ((c, n) in changes) {
            if (data.size >= limits.files) break
            pause()
            var whole = true
            for (blob in blobs(c)) if (blob !in here) {
                val path = store.pathOf(blob)
                if (path != null && there(path)) continue
                val json = store.held(blob) ?: replica.content(store, c.id, blob)
                // Gone there and not here either: what is known of it is still told.
                if (json == null && path != null) continue
                // Edited or deleted again since: a newer change follows, or none is needed.
                if (json == null) { whole = false; if (c.field == "drive") renew += c.id else if (c.field == TripFields.FIT || c.kind == EXTRA) void += c; break }
                val at = w ?: Pack.Writer(File(out, "$seq-data-${data.size + 1}")).also { w = it }
                at.line("$blob\t$json")
                ids += blob
                here += blob
                if (at.size >= limits.cap) close()
            }
            if (whole) packed += c to n else gone += n
        }
        close()
        if (packed.isEmpty()) {
            db.tx { gone.forEach { db.run("DELETE FROM ops WHERE n = ?", it) }; forget() }
            renew.forEach { replica.renew(store, it) }
            return
        }
        val log = File(out, "$seq-log")
        val prev = had.lastOrNull()?.sha ?: store.sent.second
        Pack.writeLog(log, LogHead(Manifest.FORMAT, store.device, seq, prev, now(), data.size, packed.size), data, packed.map { it.first })
        val sha = Pack.sha256(log)
        files += PackedFile(Pack.logPath(store.device, seq, sha), log.name, sha, Pack.git(log), log.length())
        db.tx {
            db.run("INSERT INTO outbox(seq, sha, files) VALUES(?, ?, ?)", seq, sha, Pack.text(files))
            data.forEach { d -> d.ids.forEach { db.run("INSERT OR REPLACE INTO blobs(id, path) VALUES(?, ?)", it, d.path) } }
            // By number: an edit made meanwhile has another one, and stays.
            (packed.map { it.second } + gone).forEach { db.run("DELETE FROM ops WHERE n = ?", it) }
            forget()
            store.set(Store.STAGED, ((store.get(Store.STAGED)?.toInt() ?: 0) + packed.map { it.first.kind to it.first.id }.distinct().size).toString())
        }
        renew.forEach { replica.renew(store, it) }
    }

    private fun manifest(seq: Int, sha: String): Manifest {
        val records = db.list("SELECT kind, count(DISTINCT id) FROM fields GROUP BY kind") { it.text(0)!! to it.long(1).toInt() }.toMap()
        val staged = store.staged().filter { it.seq <= seq }.flatMap { it.files }
        return Manifest(
            Manifest.FORMAT, store.device, name, seq, sha, now(), app, records,
            (db.count("SELECT count(*) FROM files WHERE path LIKE '%/data/%'") + staged.count { "/data/" in it.path }).toInt(),
            db.count("SELECT coalesce(sum(size), 0) FROM files") + staged.sumOf { it.size },
        )
    }

    /** Everything packed, in one commit; then GitHub is asked what it has. */
    private suspend fun publish(from: Head, r: Report): Tree {
        val staged = store.staged()
        val files = LinkedHashMap<String, String>()
        for (f in staged.flatMap { it.files }) {
            pause()
            val file = File(out, f.file)
            if (!file.exists() || Pack.sha256(file) != f.sha256) {
                // The packed file was lost here. Everything it told is still known, and goes again.
                store.startOver(keepBlobs = true)
                throw SyncStop(SyncStop.Why.NOT_THERE)
            }
            files[f.path] = remote.send(file.readBytes())
            if (limits.paceMs > 0) delay(limits.paceMs)
        }
        val last = staged.last()
        val manifest = manifest(last.seq, last.sha).encode()
        files[Pack.manifestPath(store.device)] = remote.send(manifest)
        val changes = staged.sumOf { s -> s.files.size }
        var head = from
        var tries = 0
        while (true) try {
            // Only this device writes here, so the same files go on top of whatever others sent meanwhile.
            head = remote.commit(head, files, message(r))
            break
        } catch (e: Moved) {
            if (++tries == TRIES) throw e
            head = remote.open()
        }
        // Asked anew, not concluded.
        val tree = Tree(remote, remote.open())
        if (files.any { (path, git) -> tree.file(path) != git }) throw SyncStop(SyncStop.Why.NOT_THERE)
        val log = staged.last().files.last()
        if (!remote.read(files.getValue(Pack.manifestPath(store.device))).contentEquals(manifest) || Pack.git(remote.read(files.getValue(log.path))) != log.git) throw SyncStop(SyncStop.Why.NOT_THERE)
        r.files += changes
        r.verified = true
        val sent = store.get(Store.STAGED)?.toInt() ?: 0
        r.sent += sent
        confirm(last.seq)
        return tree
    }

    private fun message(r: Report): String {
        val n = store.get(Store.STAGED)?.toInt() ?: 0
        return (if (n == 1) "1 change" else "$n changes") + "\n\nDevice: $name"
    }

    private fun confirm(seq: Int) = db.tx {
        val done = store.staged().filter { it.seq <= seq }
        for (f in done.flatMap { it.files }) db.run("INSERT OR REPLACE INTO files(path, git, sha, size) VALUES(?, ?, ?, ?)", f.path, f.git, f.sha256, f.size)
        db.run("DELETE FROM outbox WHERE seq <= ?", seq)
        if (store.staged().isEmpty()) store.set(Store.STAGED, null)
        done.lastOrNull()?.let { store.sent = it.seq to it.sha }
        done.flatMap { it.files }.forEach { File(out, it.file).delete() }
    }

    companion object {
        const val TRIP = "trip"
        /** What is kept with a trip beyond its recording: the id is the trip's, a stroke and the kind, see [ExtraRef]. */
        const val EXTRA = "extra"
        private const val BATCH = 8
        private const val TRIES = 6

        /** The drives and raw pieces a change speaks of. */
        fun blobs(c: Change): List<String> = if (c.kind == EXTRA) listOfNotNull(ExtraRef.of(c.value)?.body) else if (c.kind != TRIP) emptyList() else when (c.field) {
            "drive", "fit" -> listOfNotNull(DriveRef.of(c.value)?.body)
            "raw" -> c.value.split(' ').filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }
}
