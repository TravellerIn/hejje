package com.canis.hejje.desktop

import com.canis.hejje.sync.Row
import com.canis.hejje.sync.Sql
import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** SQLite on the desktop: one connection that writes, and one that reads, so that a page never waits for a sync. */
class Jdbc(file: File) : Sql {
    private val write: Connection
    private val read: Connection
    private val lock = ReentrantLock()
    private val readLock = ReentrantLock()
    private var depth = 0
    private val ready = HashMap<String, PreparedStatement>()

    init {
        file.absoluteFile.parentFile.mkdirs()
        fun open(only: Boolean) = SQLiteConfig().apply {
            setJournalMode(SQLiteConfig.JournalMode.WAL)
            setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
            setBusyTimeout(10_000)
        }.createConnection("jdbc:sqlite:${file.path}").also { c -> if (only) c.createStatement().use { it.execute("PRAGMA query_only = 1") } }
        write = open(false)
        read = open(true)
    }

    private class At(private val r: ResultSet) : Row {
        override fun text(i: Int): String? = r.getString(i + 1)
        override fun long(i: Int): Long = r.getLong(i + 1)
        override fun bytes(i: Int): ByteArray? = r.getBytes(i + 1)
        override fun isNull(i: Int): Boolean { r.getObject(i + 1); return r.wasNull() }
    }

    private fun bind(s: PreparedStatement, args: Array<out Any?>) = args.forEachIndexed { i, v ->
        when (v) {
            null -> s.setNull(i + 1, java.sql.Types.NULL)
            is Int -> s.setLong(i + 1, v.toLong())
            is Long -> s.setLong(i + 1, v)
            is Double -> s.setDouble(i + 1, v)
            is ByteArray -> s.setBytes(i + 1, v)
            else -> s.setString(i + 1, v.toString())
        }
    }

    override fun run(sql: String, vararg args: Any?) = lock.withLock {
        if (args.isEmpty()) write.createStatement().use { it.execute(sql); Unit }
        else { val s = ready.getOrPut(sql) { write.prepareStatement(sql) }; bind(s, args); s.executeUpdate(); s.clearParameters() }
    }

    override fun each(sql: String, vararg args: Any?, take: (Row) -> Unit) {
        // Inside its own transaction a thread must see what it just wrote.
        val mine = lock.isHeldByCurrentThread
        (if (mine) lock else readLock).withLock {
            // A page still reading while the library is exchanged (Restore) just stops: it reads the new one next.
            if (!mine && read.isClosed) throw kotlinx.coroutines.CancellationException("The library was closed")
            (if (mine) write else read).prepareStatement(sql).use { s -> bind(s, args); s.executeQuery().use { r -> val row = At(r); while (r.next()) take(row) } }
        }
    }

    override fun <T> tx(work: () -> T): T = lock.withLock {
        if (depth == 0) write.createStatement().use { it.execute("BEGIN IMMEDIATE") }
        depth++
        try {
            work().also { if (depth == 1) write.createStatement().use { it.execute("COMMIT") } }
        } catch (e: Throwable) {
            if (depth == 1) runCatching { write.createStatement().use { it.execute("ROLLBACK") } }
            throw e
        } finally {
            depth--
        }
    }

    override fun close() { lock.withLock { ready.values.forEach { it.close() }; write.close() }; readLock.withLock { read.close() } }
}
