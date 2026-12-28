package io.legado.app.data.repository

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.source.calibre.CalibreShelfLinkStore
import io.legado.app.domain.model.CalibreBook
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

    /** 来源被删除时清理该来源的全部书架映射；已导入本地书架的书籍本身保留。 */
    fun clearSource(sourceId: String) {
        links.clearSource(sourceId)
    }

    /** 加入书架后回写 Calibre 元数据（标签/作者/简介），修复本地导入时元数据缺失。 */
    suspend fun applyMetadata(bookUrl: String, book: CalibreBook) =
        withContext(Dispatchers.IO) {
            val local = appDb.bookDao.getBook(bookUrl) ?: return@withContext
            AppLog.put(
                "书库元数据回写 bookUrl=$bookUrl title=${book.title} " +
                    "tags=${book.tags} series=${book.series} authors=${book.authors}"
            )
            if (book.authors.isNotEmpty()) local.author = book.authors.joinToString("、")
            // 标签：Calibre tags + 系列（series）作为额外标签
            val tags = buildList {
                addAll(book.tags)
                book.series?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.distinct()
            if (tags.isNotEmpty()) local.kind = tags.joinToString(",")
            if (book.intro.isNotBlank()) local.intro = book.intro
            // 不改 originName：本地书籍的 originName 用于类型判断（isEpub/isLocalTxt 依赖
            // originName.endsWith(".epub") 等），改写会导致书籍类型识别失败、正文加载不出来。
            appDb.bookDao.update(local)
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
