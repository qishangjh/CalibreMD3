package io.legado.app.data.source.calibre.sync

/**
 * 同步状态库的 SQL 窄接口：Android 端用 SQLiteDatabase，JVM 单测用 JDBC，
 * 与只读书库用的 [io.legado.app.data.source.calibre.CalibreQueryRunner] 互不干扰。
 */
interface SyncSqlDb {
    /** 执行写语句，返回受影响行数（DDL 返回 0）。 */
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    /** 执行查询；每行是「列名小写 → 值」的映射。 */
    fun query(sql: String, args: List<Any?> = emptyList()): List<Map<String, Any?>>

    /** 简单事务；[block] 抛异常时回滚并继续向上抛。 */
    fun transaction(block: () -> Unit)
}

internal fun Map<String, Any?>.rowString(key: String): String? =
    this[key]?.let { if (it is ByteArray) String(it, Charsets.UTF_8) else it.toString() }

internal fun Map<String, Any?>.rowLong(key: String): Long? = when (val v = this[key]) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull()
    else -> null
}

internal fun Map<String, Any?>.rowInt(key: String): Int = rowLong(key)?.toInt() ?: 0

internal fun Map<String, Any?>.rowBool(key: String): Boolean = rowInt(key) != 0
