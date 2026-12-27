package com.canis.hejje.data

import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import com.canis.hejje.sync.Row
import com.canis.hejje.sync.Sql
import java.io.File

/** Android's SQLite, for the database that sync keeps beside the trips. */
class AndroidSql(file: File?) : Sql {
    private val db: SQLiteDatabase = if (file == null) SQLiteDatabase.create(null) else {
        file.parentFile?.mkdirs()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
    }

    private class At(private val c: Cursor) : Row {
        override fun text(i: Int): String? = c.getString(i)
        override fun long(i: Int): Long = c.getLong(i)
        override fun bytes(i: Int): ByteArray? = c.getBlob(i)
        override fun isNull(i: Int): Boolean = c.isNull(i)
    }

    private fun SQLiteProgram.bind(args: Array<out Any?>) = args.forEachIndexed { i, v ->
        when (v) {
            null -> bindNull(i + 1)
            is Int -> bindLong(i + 1, v.toLong())
            is Long -> bindLong(i + 1, v)
            is Double -> bindDouble(i + 1, v)
            is ByteArray -> bindBlob(i + 1, v)
            else -> bindString(i + 1, v.toString())
        }
    }

    override fun run(sql: String, vararg args: Any?) {
        if (args.isEmpty()) db.execSQL(sql) else db.compileStatement(sql).use { it.bind(args); it.executeUpdateDelete() }
    }

    override fun each(sql: String, vararg args: Any?, take: (Row) -> Unit) {
        db.rawQueryWithFactory({ _, driver, table, query -> query.bind(args); SQLiteCursor(driver, table, query) }, sql, null, "").use { c ->
            val row = At(c)
            while (c.moveToNext()) take(row)
        }
    }

    override fun <T> tx(work: () -> T): T {
        db.beginTransactionNonExclusive()
        try {
            return work().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun close() = db.close()
}
