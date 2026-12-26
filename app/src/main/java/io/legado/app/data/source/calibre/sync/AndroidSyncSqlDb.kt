package io.legado.app.data.source.calibre.sync

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram

/**
 * Android 平台实现：状态库单独一个文件（建议 filesDir/calibre_sync_state.db），
 * 不并入 Room，避免和书库业务表一起迁移。
 */
class AndroidSyncSqlDb(path: String) : SyncSqlDb {

    private val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(path, null)

    override fun exec(sql: String, args: List<Any?>): Int {
        if (args.isEmpty()) {
            db.execSQL(sql)
            return 0
        }
        val statement = db.compileStatement(sql)
        try {
            bind(statement, args)
            return statement.executeUpdateDelete()
        } finally {
            statement.close()
        }
    }

    override fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> {
        val selectionArgs = args.map { it?.toString() ?: "" }.toTypedArray()
        val result = ArrayList<Map<String, Any?>>()
        db.rawQuery(sql, selectionArgs).use { cursor ->
            val names = Array(cursor.columnCount) { cursor.getColumnName(it).lowercase() }
            while (cursor.moveToNext()) {
                val row = HashMap<String, Any?>(names.size)
                for (i in names.indices) {
                    row[names[i]] = when (cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                        else -> cursor.getString(i)
                    }
                }
                result += row
            }
        }
        return result
    }

    override fun transaction(block: () -> Unit) {
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun close() {
        db.close()
    }

    private fun bind(statement: SQLiteProgram, args: List<Any?>) {
        args.forEachIndexed { index, value ->
            val i = index + 1
            when (value) {
                null -> statement.bindNull(i)
                is String -> statement.bindString(i, value)
                is Long -> statement.bindLong(i, value)
                is Int -> statement.bindLong(i, value.toLong())
                is Boolean -> statement.bindLong(i, if (value) 1L else 0L)
                is Double -> statement.bindDouble(i, value)
                is Float -> statement.bindDouble(i, value.toDouble())
                is ByteArray -> statement.bindBlob(i, value)
                else -> statement.bindString(i, value.toString())
            }
        }
    }
}
