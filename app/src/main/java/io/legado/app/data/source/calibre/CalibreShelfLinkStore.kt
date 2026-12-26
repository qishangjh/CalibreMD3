package io.legado.app.data.source.calibre

import android.content.Context

/**
 * 记录已从 Calibre 书库导入书架的书籍：`(来源 id, 书 id, 格式) → 本地书架 Book.bookUrl`。
 * 仅本地保存，用于详情页判断「已在书架」、读取阅读记录与移除本地记录；不写回 Calibre。
 */
class CalibreShelfLinkStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("calibre_shelf_links", Context.MODE_PRIVATE)

    fun get(sourceId: String, bookId: Long, format: String): String? =
        prefs.getString(key(sourceId, bookId, format), null)

    fun put(sourceId: String, bookId: Long, format: String, bookUrl: String) {
        prefs.edit().putString(key(sourceId, bookId, format), bookUrl).apply()
    }

    fun remove(sourceId: String, bookId: Long, format: String) {
        prefs.edit().remove(key(sourceId, bookId, format)).apply()
    }

    /** 该书在本地书架里已有的格式映射：格式（大写）→ bookUrl。 */
    fun formats(sourceId: String, bookId: Long): Map<String, String> {
        val prefix = "$sourceId/$bookId/"
        return prefs.all.entries.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is String && value.isNotBlank()) {
                key.removePrefix(prefix) to value
            } else {
                null
            }
        }.toMap()
    }

    fun clearSource(sourceId: String) {
        val prefix = "$sourceId/"
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
    }

    private fun key(sourceId: String, bookId: Long, format: String): String =
        "$sourceId/$bookId/${format.uppercase()}"
}
