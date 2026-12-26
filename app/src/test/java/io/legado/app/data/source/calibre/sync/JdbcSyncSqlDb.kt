package io.legado.app.data.source.calibre.sync

import java.io.Closeable
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.Types
import java.math.BigDecimal

/** 纯 JVM 单测用实现（sqlite-jdbc），与 Android 端 [AndroidSyncSqlDb] 行为对齐。 */
class JdbcSyncSqlDb(path: String) : SyncSqlDb, Closeable {

    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:$path")

    override fun exec(sql: String, args: List<Any?>): Int =
        conn.prepareStatement(sql).use { ps ->
            bind(ps, args)
            ps.executeUpdate()
        }

    override fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> =
        conn.prepareStatement(sql).use { ps ->
            bind(ps, args)
            val rows = ArrayList<Map<String, Any?>>()
            ps.executeQuery().use { rs ->
                val meta = rs.metaData
                while (rs.next()) {
                    val row = HashMap<String, Any?>(meta.columnCount)
                    for (i in 1..meta.columnCount) {
                        row[meta.getColumnName(i).lowercase()] = when (val value = rs.getObject(i)) {
                            null -> null
                            is Int -> value.toLong()
                            is BigDecimal -> value.toDouble()
                            else -> value
                        }
                    }
                    rows += row
                }
            }
            rows
        }

    override fun transaction(block: () -> Unit) {
        conn.autoCommit = false
        try {
            block()
            conn.commit()
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    override fun close() {
        conn.close()
    }

    private fun bind(ps: PreparedStatement, args: List<Any?>) {
        args.forEachIndexed { index, value ->
            val i = index + 1
            when (value) {
                null -> ps.setNull(i, Types.NULL)
                is String -> ps.setString(i, value)
                is Long -> ps.setLong(i, value)
                is Int -> ps.setInt(i, value)
                is Boolean -> ps.setInt(i, if (value) 1 else 0)
                is Double -> ps.setDouble(i, value)
                is ByteArray -> ps.setBytes(i, value)
                else -> ps.setString(i, value.toString())
            }
        }
    }
}
