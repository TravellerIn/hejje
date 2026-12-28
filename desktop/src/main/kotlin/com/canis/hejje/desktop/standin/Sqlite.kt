/* Android's SQLite over the desktop's: the same database engine, reached another way. */
package android.database.sqlite

import android.content.ContentValues
import android.database.Cursor
import android.os.CancellationSignal
import android.os.OperationCanceledException
import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLException

class SQLiteException(message: String) : RuntimeException(message)

/** With the words Android has for it: only what SQLite itself says. */
private inline fun <T> told(work: () -> T): T = try { work() } catch (e: SQLException) {
    val m = e.message.orEmpty()
    if ("SQLITE_INTERRUPT" in m) throw OperationCanceledException()
    throw SQLiteException(Regex("^\\[SQLITE_\\w+][^(]*\\((.*)\\)$", RegexOption.DOT_MATCHES_ALL).find(m)?.groupValues?.get(1) ?: m)
}

private fun PreparedStatement.put(i: Int, v: Any?) = when (v) {
    null -> setNull(i, java.sql.Types.NULL)
    is Int -> setLong(i, v.toLong())
    is Long -> setLong(i, v)
    is Float -> setDouble(i, v.toDouble())
    is Double -> setDouble(i, v)
    is ByteArray -> setBytes(i, v)
    else -> setString(i, v.toString())
}

class SQLiteStatement internal constructor(private val s: PreparedStatement) : AutoCloseable {
    fun clearBindings() = s.clearParameters()
    fun bindNull(i: Int) = s.put(i, null)
    fun bindDouble(i: Int, v: Double) = s.put(i, v)
    fun bindLong(i: Int, v: Long) = s.put(i, v)
    fun executeInsert() { told { s.executeUpdate() } }
    override fun close() = s.close()
}

class SQLiteDatabase private constructor(private val c: Connection) : AutoCloseable {
    private var good = false

    fun rawQuery(sql: String, args: Array<String>?, stop: CancellationSignal? = null): Cursor {
        val s = told { c.prepareStatement(sql) }
        stop?.onCancel { runCatching { s.cancel() } }
        return try { told { Cursor(s, s.executeQuery()) { told(it) } } } catch (e: RuntimeException) { s.close(); throw e }
    }
    fun execSQL(sql: String, args: Array<Any> = emptyArray()) { told { c.prepareStatement(sql).use { s -> args.forEachIndexed { i, v -> s.put(i + 1, v) }; s.execute() } } }
    fun compileStatement(sql: String) = SQLiteStatement(told { c.prepareStatement(sql) })
    fun insertOrThrow(table: String, none: String?, v: ContentValues) = v.keySet().toList().let { k -> execSQL("INSERT INTO $table (${k.joinToString()}) VALUES (${k.joinToString { "?" }})", v, k) }
    fun update(table: String, v: ContentValues, where: String, args: Array<String>?) = v.keySet().toList().let { k -> execSQL("UPDATE $table SET ${k.joinToString { "$it = ?" }} WHERE $where", v, k) }
    private fun execSQL(sql: String, v: ContentValues, k: List<String>) { told { c.prepareStatement(sql).use { s -> k.forEachIndexed { i, n -> s.put(i + 1, v.get(n)) }; s.executeUpdate() } } }
    fun beginTransaction() { good = false; execSQL("BEGIN IMMEDIATE") }
    fun setTransactionSuccessful() { good = true }
    fun endTransaction() = execSQL(if (good) "COMMIT" else "ROLLBACK")
    override fun close() = c.close()

    companion object {
        const val OPEN_READONLY = 1; const val NO_LOCALIZED_COLLATORS = 16; const val CREATE_IF_NECESSARY = 0x10000000
        fun openDatabase(path: String, factory: Nothing?, flags: Int): SQLiteDatabase =
            SQLiteDatabase(told { SQLiteConfig().apply { setReadOnly(flags and OPEN_READONLY != 0); setBusyTimeout(5_000) }.createConnection("jdbc:sqlite:$path") })
        fun deleteDatabase(f: File): Boolean { for (end in listOf("-journal", "-wal", "-shm")) File(f.path + end).delete(); return f.delete() }
    }
}
