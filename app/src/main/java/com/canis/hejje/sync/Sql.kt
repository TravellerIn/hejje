package com.canis.hejje.sync

/** One row of an answer; columns count from 0. */
interface Row {
    fun text(i: Int): String?
    fun long(i: Int): Long
    fun bytes(i: Int): ByteArray?
    fun isNull(i: Int): Boolean
}

/**
 * The little of SQLite that syncing needs, so that the phone (Android's own) and the desktop (JDBC) share all
 * rules. Safe to use from several threads; [tx] is all or nothing and may be nested.
 */
interface Sql : AutoCloseable {
    fun run(sql: String, vararg args: Any?)
    /** Hands over the rows one at a time: an answer may be larger than the memory. */
    fun each(sql: String, vararg args: Any?, take: (Row) -> Unit)
    fun <T> tx(work: () -> T): T
}

fun <T> Sql.list(sql: String, vararg args: Any?, read: (Row) -> T): List<T> = ArrayList<T>().also { out -> each(sql, *args) { out += read(it) } }
fun <T : Any> Sql.one(sql: String, vararg args: Any?, read: (Row) -> T?): T? {
    var out: T? = null
    each(sql, *args) { if (out == null) out = read(it) }
    return out
}
fun Sql.count(sql: String, vararg args: Any?): Long = one(sql, *args) { it.long(0) } ?: 0
