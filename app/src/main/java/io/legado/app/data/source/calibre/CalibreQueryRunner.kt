package io.legado.app.data.source.calibre

/** 平台无关的只读查询结果，避免向共享层泄漏 Cursor/ResultSet。 */
class CalibreResultSet(
    val columns: List<String>,
    val rows: List<List<Any?>>,
) {
    private val indexByName: Map<String, Int> =
        columns.mapIndexed { index, name -> name.lowercase() to index }.toMap()

    fun columnIndex(name: String): Int = indexByName[name.lowercase()] ?: -1

    fun hasColumn(name: String): Boolean = columnIndex(name) >= 0

    fun value(row: List<Any?>, name: String): Any? {
        val index = columnIndex(name)
        return if (index in row.indices) row[index] else null
    }
}

/** 只读 SQLite 查询窄接口：Android 端用 SQLiteDatabase，JVM 单测用 JDBC。 */
interface CalibreQueryRunner {
    fun query(sql: String, args: List<Any?> = emptyList()): CalibreResultSet
    fun close()
}
