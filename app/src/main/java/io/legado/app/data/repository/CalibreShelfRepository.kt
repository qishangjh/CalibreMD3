package io.legado.app.data.repository

import io.legado.app.data.appDb
import io.legado.app.data.source.calibre.CalibreShelfLinkStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一条「已从书库导入本地书架」的记录（格式 + 书架记录 + 阅读进度）。 */
data class CalibreShelfEntry(
    val format: String,
    val bookUrl: String,
    val chapterTitle: String?,
    val chapterIndex: Int,
    val totalChapters: Int,
    val lastReadTime: Long,
)

/**
 * Calibre 书库与本地书架之间的映射：记录 (来源, 书, 格式) → 本地 Book，
 * 并读取该 Book 的阅读进度；移除时只删本地书架记录，不触碰云端书库。
 */
class CalibreShelfRepository(
    private val links: CalibreShelfLinkStore,
) {
    suspend fun entries(sourceId: String, bookId: Long): List<CalibreShelfEntry> = withContext(Dispatchers.IO) {
        links.formats(sourceId, bookId).mapNotNull { (format, bookUrl) ->
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                links.remove(sourceId, bookId, format)
                null
            } else {
                CalibreShelfEntry(
                    format = format,
                    bookUrl = bookUrl,
                    chapterTitle = book.durChapterTitle,
                    chapterIndex = book.durChapterIndex,
                    totalChapters = book.totalChapterNum,
                    lastReadTime = book.durChapterTime,
                )
            }
        }
    }

    fun saveLink(sourceId: String, bookId: Long, format: String, bookUrl: String) {
        links.put(sourceId, bookId, format, bookUrl)
    }

    suspend fun remove(sourceId: String, bookId: Long, format: String) = withContext(Dispatchers.IO) {
        val url = links.get(sourceId, bookId, format)
        if (url != null) {
            val book = appDb.bookDao.getBook(url)
            if (book != null) runCatching { appDb.bookDao.delete(book) }
        }
        links.remove(sourceId, bookId, format)
    }
}
