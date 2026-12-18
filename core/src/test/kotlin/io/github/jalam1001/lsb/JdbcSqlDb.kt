package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.Row
import io.github.jalam1001.lsb.database.SqlDb
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** [SqlDb] over sqlite-jdbc, used to test the persistent store on the desktop. */
class JdbcSqlDb(private val file: File) : SqlDb, AutoCloseable {
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
    private var depth = 0

    private fun prep(sql: String, args: List<Any?>): PreparedStatement = conn.prepareStatement(sql).also { st ->
        args.forEachIndexed { i, a ->
            when (a) {
                null -> st.setNull(i + 1, java.sql.Types.NULL)
                is Int -> st.setInt(i + 1, a)
                is Long -> st.setLong(i + 1, a)
                is ByteArray -> st.setBytes(i + 1, a)
                else -> st.setString(i + 1, a.toString())
            }
        }
    }

    override fun exec(sql: String, args: List<Any?>) { prep(sql, args).use { it.execute() } }
    override fun insert(sql: String, args: List<Any?>): Long {
        prep(sql, args).use { it.executeUpdate() }
        conn.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); return it.getLong(1) } }
    }
    override fun <T> query(sql: String, args: List<Any?>, map: (Row) -> T): List<T> = prep(sql, args).use { st ->
        st.executeQuery().use { rs ->
            val out = ArrayList<T>(); val row = RsRow(rs)
            while (rs.next()) out += map(row)
            out
        }
    }
    override fun <T> transaction(block: () -> T): T {
        if (depth++ == 0) conn.autoCommit = false
        try {
            val r = block()
            if (depth == 1) conn.commit()
            return r
        } catch (e: Throwable) {
            if (depth == 1) conn.rollback()
            throw e
        } finally {
            if (--depth == 0) conn.autoCommit = true
        }
    }
    override fun sizeBytes() = file.length()
    override fun close() = conn.close()

    private class RsRow(val rs: ResultSet) : Row {
        override fun long(i: Int) = rs.getLong(i + 1)
        override fun longOrNull(i: Int): Long? { val v = rs.getLong(i + 1); return if (rs.wasNull()) null else v }
        override fun string(i: Int): String? = rs.getString(i + 1)
        override fun blob(i: Int): ByteArray? = rs.getBytes(i + 1)
    }
}
