package io.legado.app.data.source.calibre

import android.database.sqlite.SQLiteDatabase

/** Android 平台只读适配器：绝不直连远端 URI，只打开已落盘的私有缓存副本。 */
class AndroidCalibreQueryRunner(path: String) : CalibreQueryRunner {

    private val db: SQLiteDatabase =
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)

    override fun query(sql: String, args: List<Any?>): CalibreResultSet {
        val stringArgs = args.map { it?.toString() ?: "" }.toTypedArray()
        db.rawQuery(sql, stringArgs).use { cursor ->
            val columns = cursor.columnNames.toList()
            val rows = ArrayList<List<Any?>>(cursor.count)
            while (cursor.moveToNext()) {
                val row = ArrayList<Any?>(columns.size)
                for (i in columns.indices) {
                    row += when (cursor.getType(i)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> null
                        android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        android.database.Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                        else -> cursor.getString(i)
                    }
                }
                rows += row
            }
            return CalibreResultSet(columns, rows)
        }
    }

    override fun close() {
        db.close()
    }
}
