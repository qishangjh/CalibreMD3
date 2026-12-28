package io.legado.app.data.source.calibre

import io.legado.app.constant.BookSourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource

/** 把 Calibre 书库作为一项内置“书源”接入全局搜索（搜索所有已添加的 Calibre 书库）。 */
object CalibreSearchSource {
    const val URL = "calibre://library"
    const val NAME = "书库"
    const val GROUP = "书库"
    const val SEARCH_URL = "calibre://search"
    private const val PREFIX = "calibre://"

    fun bookUrl(sourceId: String, bookId: Long): String = "$PREFIX$sourceId/$bookId"

    /** 解析搜索结果的 bookUrl；非书库链接返回 null。 */
    fun parseBookUrl(bookUrl: String): Pair<String, Long>? {
        if (!bookUrl.startsWith(PREFIX)) return null
        val rest = bookUrl.removePrefix(PREFIX)
        val slash = rest.lastIndexOf('/')
        if (slash <= 0) return null
        val sourceId = rest.substring(0, slash)
        val bookId = rest.substring(slash + 1).toLongOrNull() ?: return null
        return sourceId to bookId
    }

    /** 写入内置书源行（搜索结果外键、来源列表都依赖它）；已存在则跳过。 */
    fun ensureSeeded() {
        runCatching {
            val dao = appDb.bookSourceDao
            if (dao.getBookSource(URL) == null) {
                dao.insert(
                    BookSource(
                        bookSourceUrl = URL,
                        bookSourceName = NAME,
                        bookSourceGroup = GROUP,
                        bookSourceType = BookSourceType.default,
                        enabled = true,
                        enabledExplore = false,
                        searchUrl = SEARCH_URL,
                        customOrder = -1000,
                        respondTime = 5000L,
                        bookSourceComment = "内置：搜索所有已添加的 Calibre 书库",
                    ),
                )
            }
        }
    }
}
