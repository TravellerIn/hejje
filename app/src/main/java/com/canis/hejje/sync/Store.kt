package com.canis.hejje.sync

import java.security.SecureRandom

/** One field of one record. [prev]: the clock it replaced where it was made (null: nothing). */
data class Change(val kind: String, val id: String, val field: String, val value: String, val clock: String, val prev: String? = null)

/** What is known of a field. [seen]: what the app's own data held when they last agreed; [applied]: the clock of that. */
class Field(val value: String, val clock: String, val prev: String?, val seen: String?, val applied: String?) {
    val waiting: Boolean get() = applied != clock
}

/** Edited on two devices that did not know of each other's edit: whose stayed. */
data class Clash(val kind: String, val id: String, val field: String, val mine: Boolean)

/** How far another device's log was read. */
class Peer(val device: String, val name: String, val seq: Int, val sha: String, val manifest: String)

/** Files packed and not yet confirmed to be on GitHub. */
class Staged(val seq: Int, val sha: String, val files: List<PackedFile>)

/** All that syncing has to remember. It can be made again from the app's data and the repository. */
class Store(val db: Sql, private val now: () -> Long = System::currentTimeMillis) {
    init {
        db.tx {
            db.run("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY NOT NULL, v TEXT NOT NULL)")
            db.run(
                "CREATE TABLE IF NOT EXISTS fields(kind TEXT NOT NULL, id TEXT NOT NULL, field TEXT NOT NULL, value TEXT NOT NULL, clock TEXT NOT NULL, " +
                    "prev TEXT, seen TEXT, applied TEXT, PRIMARY KEY(kind, id, field)) WITHOUT ROWID",
            )
            db.run("CREATE INDEX IF NOT EXISTS fields_waiting ON fields(kind, id) WHERE applied IS NOT clock")
            // The newest edit of a field that is not packed yet. One of each: what was replaced before anyone saw it is not sent.
            db.run(
                "CREATE TABLE IF NOT EXISTS ops(n INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, id TEXT NOT NULL, field TEXT NOT NULL, " +
                    "value TEXT NOT NULL, clock TEXT NOT NULL, prev TEXT, UNIQUE(kind, id, field))",
            )
            // Where in the repository a drive or raw piece is.
            db.run("CREATE TABLE IF NOT EXISTS blobs(id TEXT PRIMARY KEY NOT NULL, path TEXT NOT NULL) WITHOUT ROWID")
            // Drives and raw pieces that the app's own data does not hold.
            db.run("CREATE TABLE IF NOT EXISTS held(id TEXT PRIMARY KEY NOT NULL, data BLOB NOT NULL)")
            db.run("CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY NOT NULL, git TEXT NOT NULL, sha TEXT NOT NULL, size INTEGER NOT NULL)")
            db.run("CREATE TABLE IF NOT EXISTS outbox(seq INTEGER PRIMARY KEY, sha TEXT NOT NULL, files TEXT NOT NULL)")
            db.run("CREATE TABLE IF NOT EXISTS peers(device TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, seq INTEGER NOT NULL, sha TEXT NOT NULL, manifest TEXT NOT NULL)")
            db.run("CREATE TABLE IF NOT EXISTS old_files(path TEXT PRIMARY KEY NOT NULL, git TEXT NOT NULL)")
            // What the app's data looked like, a line per record, to find the few that changed.
            db.run("CREATE TABLE IF NOT EXISTS marks(kind TEXT NOT NULL, id TEXT NOT NULL, mark TEXT NOT NULL, PRIMARY KEY(kind, id)) WITHOUT ROWID")
            // The same drive, recorded by two devices: [id] is not in the app's data, [other] is.
            db.run("CREATE TABLE IF NOT EXISTS aside(id TEXT PRIMARY KEY NOT NULL, other TEXT NOT NULL, clock TEXT NOT NULL)")
            // Found, and the person not told yet.
            db.run("CREATE TABLE IF NOT EXISTS clashes(kind TEXT NOT NULL, id TEXT NOT NULL, field TEXT NOT NULL, mine INTEGER NOT NULL)")
            if (get(DEVICE) == null) set(DEVICE, newDevice())
        }
    }

    fun get(key: String): String? = db.one("SELECT v FROM meta WHERE k = ?", key) { it.text(0) }
    fun set(key: String, value: String?) = if (value == null) db.run("DELETE FROM meta WHERE k = ?", key) else db.run("INSERT OR REPLACE INTO meta(k, v) VALUES(?, ?)", key, value)

    /** This install. Never copied: see `docs/architecture/sync.md`. */
    val device: String get() = get(DEVICE)!!

    // ---- Fields ----

    private fun read(r: Row, at: Int = 0) = Field(r.text(at)!!, r.text(at + 1)!!, r.text(at + 2), r.text(at + 3), r.text(at + 4))

    fun field(kind: String, id: String, field: String): Field? =
        db.one("SELECT value, clock, prev, seen, applied FROM fields WHERE kind = ? AND id = ? AND field = ?", kind, id, field) { read(it) }

    fun fields(kind: String, id: String): Map<String, Field> = LinkedHashMap<String, Field>().also { out ->
        db.each("SELECT value, clock, prev, seen, applied, field FROM fields WHERE kind = ? AND id = ?", kind, id) { out[it.text(5)!!] = read(it) }
    }

    fun ids(kind: String): List<String> = db.list("SELECT DISTINCT id FROM fields WHERE kind = ?", kind) { it.text(0)!! }

    /** Records with something newer than what the app's data holds. */
    fun waiting(kind: String): List<String> = db.list("SELECT DISTINCT id FROM fields WHERE applied IS NOT clock AND kind = ?", kind) { it.text(0)!! }

    private fun put(c: Change, seen: String?, applied: String?) =
        db.run("INSERT OR REPLACE INTO fields(kind, id, field, value, clock, prev, seen, applied) VALUES(?, ?, ?, ?, ?, ?, ?, ?)", c.kind, c.id, c.field, c.value, c.clock, c.prev, seen, applied)

    private fun queue(c: Change) {
        // What was replaced before it was sent: the others only ever knew the one before that.
        val prev = db.one("SELECT prev, 1 FROM ops WHERE kind = ? AND id = ? AND field = ?", c.kind, c.id, c.field) { it.text(0) ?: "" }
        db.run("INSERT OR REPLACE INTO ops(kind, id, field, value, clock, prev) VALUES(?, ?, ?, ?, ?, ?)", c.kind, c.id, c.field, c.value, c.clock, if (prev == null) c.prev else prev.ifEmpty { null })
    }

    /** Later than all this device has seen, and than what it replaces: that may be from before this format, with the time of a clock that was wrong. */
    private fun tick(over: Field?): String = Clock.next(listOfNotNull(get(LAST), over?.clock, over?.applied).maxOrNull(), now(), device).also { set(LAST, it) }

    /** An edit made here, now. */
    fun edit(kind: String, id: String, field: String, value: String, seen: String = value) = db.tx {
        val had = field(kind, id, field)
        if (had != null && had.value == value && !had.waiting) return@tx
        val c = Change(kind, id, field, value, tick(had), had?.let { if (it.seen != null) it.applied else it.clock })
        put(c, seen, c.clock)
        queue(c)
    }

    /**
     * What the app's data holds now. Something else than when last looked at was edited here. Never looked at before:
     * [at] says when it was last edited, as far as is known (null: it is new, so now). [seen]: a short form to
     * remember it by. [same]: whether two values mean the same.
     */
    fun note(kind: String, id: String, field: String, value: String, at: Long?, seen: String = value, same: (String, String) -> Boolean = { a, b -> a == b }) = db.tx {
        val had = field(kind, id, field)
        when {
            had != null && had.seen == seen -> {}
            had != null && same(had.value, value) -> seen(kind, id, field, seen, had.clock)
            had != null && had.seen != null -> {
                val c = Change(kind, id, field, value, tick(had), had.applied)
                put(c, seen, c.clock)
                queue(c)
            }
            at == null && had == null -> edit(kind, id, field, value, seen)
            else -> {
                // Both had it before they met, and it is not known who saw what: the times decide.
                val c = Change(kind, id, field, value, Clock.old(at ?: 0), null)
                if (had == null) { put(c, seen, c.clock); queue(c) }
                else if (Clock.wins(c.value, c.clock, had.value, had.clock)) { put(c, seen, c.clock); queue(c) }
                else { seen(kind, id, field, seen, null); queue(c) }
            }
        }
    }

    /** All that is known of a record goes again: some of it could not be sent while it was gone here. What GitHub has is not sent twice. */
    fun again(kind: String, id: String) =
        db.run("INSERT OR IGNORE INTO ops(kind, id, field, value, clock, prev) SELECT kind, id, field, value, clock, prev FROM fields WHERE kind = ? AND id = ?", kind, id)

    /** The app's data now holds this. */
    fun seen(kind: String, id: String, field: String, seen: String?, applied: String?) =
        db.run("UPDATE fields SET seen = ?, applied = ? WHERE kind = ? AND id = ? AND field = ?", seen, applied, kind, id, field)

    /** Another device's edit. Taking the same one twice, or in another order, ends the same. */
    fun merge(c: Change, clash: ((Clash) -> Unit)? = null): Boolean {
        val had = field(c.kind, c.id, c.field)
        if (had == null) { put(c, null, null); return true }
        if (had.clock == c.clock && had.value == c.value) return false
        val wins = Clock.wins(c.value, c.clock, had.value, had.clock)
        // Two devices looked the same things up: nothing of anyone's was edited.
        if (clash != null && c.kind != Engine.EXTRA && had.value != c.value && Clock.device(had.clock) == device && Clock.device(c.clock).isNotEmpty()) {
            val unknown = if (wins) had.clock > c.prev.orEmpty() else c.clock > had.prev.orEmpty()
            if (unknown) clash(Clash(c.kind, c.id, c.field, !wins))
        }
        // The same clock with another value (both from before this format) is still to be taken over.
        if (wins) put(c, had.seen, had.applied.takeIf { it != c.clock })
        return wins
    }

    /** Kept until a run is over that can tell of it: the one that found it may be cut off, or only have looked. */
    fun clashed(c: Clash) = db.run("INSERT INTO clashes(kind, id, field, mine) VALUES(?, ?, ?, ?)", c.kind, c.id, c.field, if (c.mine) 1 else 0)
    fun tellClashes(): List<Clash> = db.tx {
        db.list("SELECT kind, id, field, mine FROM clashes ORDER BY rowid") { Clash(it.text(0)!!, it.text(1)!!, it.text(2)!!, it.long(3) != 0L) }.also { db.run("DELETE FROM clashes") }
    }

    /** A clock from elsewhere: this device's never falls behind it. */
    fun heard(clock: String) {
        val last = get(LAST)
        if (last == null || clock > last) set(LAST, clock)
    }

    /** From the format before: taken over like another device's, and sent on when it changed something and [send]. */
    fun takeOld(c: Change, send: Boolean) = db.tx { if (merge(c) && send) queue(c) }

    val unsent: Int get() = db.count("SELECT count(*) FROM (SELECT DISTINCT kind, id FROM ops)").toInt() + stagedRecords
    private val stagedRecords: Int get() = get(STAGED)?.toInt() ?: 0
    fun unpacked(kind: String, id: String): Boolean = db.count("SELECT count(*) FROM ops WHERE kind = ? AND id = ?", kind, id) > 0

    // ---- Drives and raw pieces ----

    fun pathOf(blob: String): String? = db.one("SELECT path FROM blobs WHERE id = ?", blob) { it.text(0) }
    /** Files with drives that something known here points to. */
    fun paths(): List<String> = db.list("SELECT DISTINCT path FROM blobs") { it.text(0)!! }
    /** These files are gone from the repository. What was in them and is still here goes there again. */
    fun lost(paths: Collection<String>) = db.tx {
        val ids = HashSet<String>()
        for (p in paths) ids += db.list("SELECT id FROM blobs WHERE path = ?", p) { it.text(0)!! }
        db.list("SELECT kind, id, field, value, clock, prev FROM fields WHERE kind = 'trip' AND field IN ('drive', 'fit', 'raw') OR kind = 'extra'") { Change(it.text(0)!!, it.text(1)!!, it.text(2)!!, it.text(3)!!, it.text(4)!!, it.text(5)) }
            .filter { c -> Engine.blobs(c).any { it in ids } }
            .forEach { db.run("INSERT OR IGNORE INTO ops(kind, id, field, value, clock, prev) VALUES(?, ?, ?, ?, ?, ?)", it.kind, it.id, it.field, it.value, it.clock, it.prev) }
    }
    fun hold(id: String, json: String) = db.run("INSERT OR IGNORE INTO held(id, data) VALUES(?, ?)", id, Pack.zip(json))
    fun held(id: String): String? = db.one("SELECT data FROM held WHERE id = ?", id) { Pack.unzip(it.bytes(0)!!) }
    fun holds(id: String): Boolean = db.count("SELECT count(*) FROM held WHERE id = ?", id) > 0
    fun drop(id: String) = db.run("DELETE FROM held WHERE id = ?", id)

    // ---- Other devices, and what is on its way ----

    /** Trips whose drive is known and yet not in this repository: it could not be read when it was to be sent. */
    var missing: List<String>
        get() = get(MISSING)?.split('\n').orEmpty()
        set(ids) = set(MISSING, ids.joinToString("\n").ifEmpty { null })

    fun peers(): List<Peer> = db.list("SELECT device, name, seq, sha, manifest FROM peers") { Peer(it.text(0)!!, it.text(1)!!, it.long(2).toInt(), it.text(3)!!, it.text(4)!!) }
    fun peer(device: String): Peer? = peers().firstOrNull { it.device == device }
    fun put(p: Peer) = db.run("INSERT OR REPLACE INTO peers(device, name, seq, sha, manifest) VALUES(?, ?, ?, ?, ?)", p.device, p.name, p.seq, p.sha, p.manifest)

    fun staged(): List<Staged> = db.list("SELECT seq, sha, files FROM outbox ORDER BY seq") { Staged(it.long(0).toInt(), it.text(1)!!, Pack.files(it.text(2)!!)) }

    /** The number and hash of the last log file that is certainly on GitHub. */
    var sent: Pair<Int, String>
        get() = (get(SENT) ?: "0:").let { it.substringBefore(':').toInt() to it.substringAfter(':') }
        set(v) = set(SENT, "${v.first}:${v.second}")

    /**
     * Everything is sent again, from a new device: the repository is another one or lost its files, or this data was
     * copied and two devices had one id. [keepBlobs]: the drives that are there need not go again.
     */
    fun startOver(keepBlobs: Boolean) = db.tx {
        val unsentFiles = staged().flatMap { it.files }.map { it.path }
        if (keepBlobs) unsentFiles.forEach { db.run("DELETE FROM blobs WHERE path = ?", it) } else {
            db.run("DELETE FROM blobs"); db.run("DELETE FROM peers"); db.run("DELETE FROM old_files")
        }
        db.run("DELETE FROM outbox"); db.run("DELETE FROM files"); db.run("DELETE FROM ops")
        db.run("INSERT INTO ops(kind, id, field, value, clock, prev) SELECT kind, id, field, value, clock, prev FROM fields")
        set(STAGED, null); set(SENT, null); set(CHECKED, null); set(VERIFIED, null); missing = emptyList()
        set(DEVICE, newDevice())
    }

    /** Everything it knows, and who it is. Only for a person who deletes all data and syncs with nobody. */
    fun forget() = db.tx {
        for (t in db.list("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name <> 'android_metadata'") { it.text(0)!! }) db.run("DELETE FROM $t")
        set(DEVICE, newDevice())
    }

    companion object {
        const val DEVICE = "device"
        const val LAST = "clock"
        const val SENT = "sent"
        /** Records in the files on their way, for the page. */
        const val STAGED = "staged"
        /** The repository all of this is about. */
        const val REPO = "repo"
        /** When every file of this device was last looked for on GitHub. */
        const val CHECKED = "checked"
        /** When a backup was last confirmed. */
        const val VERIFIED = "verified"
        private const val MISSING = "missing"

        fun newDevice(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
