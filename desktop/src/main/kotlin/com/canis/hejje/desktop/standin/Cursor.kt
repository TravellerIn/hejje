package android.database

import java.sql.PreparedStatement
import java.sql.ResultSet

/** Reads one row ahead, to know whether there is more, and no further. */
class Cursor internal constructor(private val s: PreparedStatement, private val r: ResultSet, private val told: (() -> Array<Any?>?) -> Array<Any?>?) : AutoCloseable {
    val columnNames: Array<String> = r.metaData.let { m -> Array(m.columnCount) { m.getColumnLabel(it + 1) } }
    private var row: Array<Any?>? = null
    private var next = read()
    private var at = -1

    private fun read(): Array<Any?>? = told { if (r.next()) Array(columnNames.size) { r.getObject(it + 1) } else null }
    fun moveToNext(): Boolean { row = next; at++; if (row != null) next = read(); return row != null }
    fun moveToFirst() = if (at < 0) moveToNext() else at == 0 && row != null
    val isLast get() = row != null && next == null
    val isAfterLast get() = at >= 0 && row == null
    /** The rows there are so far, and the one that is known to follow. */
    val count get() = at + (if (row != null) 1 else 0) + if (next != null) 1 else 0

    fun getColumnIndexOrThrow(name: String) = columnNames.indexOf(name).also { require(it >= 0) { "No column $name" } }
    fun isNull(i: Int) = row!![i] == null
    fun getType(i: Int) = when (row!![i]) { null -> FIELD_TYPE_NULL; is Int, is Long -> FIELD_TYPE_INTEGER; is Number -> FIELD_TYPE_FLOAT; is ByteArray -> FIELD_TYPE_BLOB; else -> FIELD_TYPE_STRING }
    fun getLong(i: Int) = when (val v = row!![i]) { is Number -> v.toLong(); null -> 0L; else -> v.toString().toLongOrNull() ?: 0L }
    fun getInt(i: Int) = getLong(i).toInt()
    fun getDouble(i: Int) = when (val v = row!![i]) { is Number -> v.toDouble(); null -> 0.0; else -> v.toString().toDoubleOrNull() ?: 0.0 }
    fun getString(i: Int): String = row!![i].toString()
    fun getBlob(i: Int) = row!![i] as ByteArray
    override fun close() { r.close(); s.close() }

    companion object { const val FIELD_TYPE_NULL = 0; const val FIELD_TYPE_INTEGER = 1; const val FIELD_TYPE_FLOAT = 2; const val FIELD_TYPE_STRING = 3; const val FIELD_TYPE_BLOB = 4 }
}
