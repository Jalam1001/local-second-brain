package io.github.jalam1001.lsb.app

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.jalam1001.lsb.database.Row
import io.github.jalam1001.lsb.database.SqlDb

/** [SqlDb] over the platform SQLite. The database lives in the app's private storage. */
class AndroidSqlDb(private val context: Context, private val name: String = "index.db") : SqlDb {
    private val helper = object : SQLiteOpenHelper(context, name, null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
        override fun onCreate(db: SQLiteDatabase) {}
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    }
    private val db: SQLiteDatabase get() = helper.writableDatabase

    private fun bindArgs(args: List<Any?>): Array<Any?> = args.map { if (it is Int) it.toLong() else it }.toTypedArray()

    override fun exec(sql: String, args: List<Any?>) {
        if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, bindArgs(args))
    }

    override fun insert(sql: String, args: List<Any?>): Long {
        val st = db.compileStatement(sql)
        try {
            args.forEachIndexed { i, a ->
                when (a) {
                    null -> st.bindNull(i + 1)
                    is Int -> st.bindLong(i + 1, a.toLong())
                    is Long -> st.bindLong(i + 1, a)
                    is ByteArray -> st.bindBlob(i + 1, a)
                    else -> st.bindString(i + 1, a.toString())
                }
            }
            return st.executeInsert()
        } finally { st.close() }
    }

    override fun <T> query(sql: String, args: List<Any?>, map: (Row) -> T): List<T> {
        // rawQuery binds only strings; numbers compare correctly through SQLite type affinity
        // for the integer columns used in WHERE clauses here.
        val c = db.rawQuery(sql, args.map { it?.toString() }.toTypedArray())
        c.use {
            val row = CursorRow(it); val out = ArrayList<T>(it.count)
            while (it.moveToNext()) out += map(row)
            return out
        }
    }

    override fun <T> transaction(block: () -> T): T {
        val d = db
        d.beginTransaction()
        try {
            val r = block()
            d.setTransactionSuccessful()
            return r
        } finally { d.endTransaction() }
    }

    override fun sizeBytes(): Long {
        val f = context.getDatabasePath(name)
        return listOf(f, java.io.File(f.path + "-wal"), java.io.File(f.path + "-shm")).sumOf { if (it.exists()) it.length() else 0L }
    }

    private class CursorRow(val c: Cursor) : Row {
        override fun long(i: Int) = c.getLong(i)
        override fun longOrNull(i: Int): Long? = if (c.isNull(i)) null else c.getLong(i)
        override fun string(i: Int): String? = if (c.isNull(i)) null else c.getString(i)
        override fun blob(i: Int): ByteArray? = if (c.isNull(i)) null else c.getBlob(i)
    }
}
