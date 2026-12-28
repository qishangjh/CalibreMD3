package io.legado.app.domain.usecase

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.source.calibre.CalibreSearchSource
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.gateway.CalibreBookSearchProvider
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext

data class BookSearchRequest(
    val keyword: String,
    val page: Int,
    val scope: BookSearchScope,
    val matchMode: MatchMode,
    val concurrency: Int,
    val types: Set<Int>? = null,
    /** 换源等场景不需要重复触发全量书库搜索时置 true（过滤内置 calibre://library 书源）。 */
    val excludeCalibre: Boolean = false,
)

sealed interface SearchRunEvent {
    data object Started : SearchRunEvent

    data class Progress(
        val upsertBooks: List<SearchBook>,
        val removedBookUrls: List<String>,
        val resultCount: Int,
        val processedSources: Int,
        val totalSources: Int,
    ) : SearchRunEvent

    data class Finished(
        val isEmpty: Boolean,
        val hasMore: Boolean,
        /** 部分来源失败等非阻塞提示，UI 可在搜索结束时提示一次。 */
        val warnings: List<String> = emptyList(),
    ) : SearchRunEvent
}

class BookSearchControl {
    private val isResumed = MutableStateFlow(true)

    fun pause() {
        isResumed.value = false
    }

    fun resume() {
        isResumed.value = true
    }

    suspend fun awaitResumed() {
        isResumed.first { it }
    }
}

class SearchBooksUseCase(
    private val gateway: BookSearchGateway,
    private val calibreSearch: CalibreBookSearchProvider,
) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun execute(
        request: BookSearchRequest,
        control: BookSearchControl,
    ): Flow<SearchRunEvent> = flow {
        val keyword = request.keyword.trim()
        if (keyword.isBlank()) return@flow

        val sourceParts = gateway.getBookSourceParts(request.scope)
        if (sourceParts.isEmpty()) {
            throw NoStackTraceException("启用书源为空")
        }

        val searchableSources = coroutineScope {
            sourceParts.map { part ->
                async(Dispatchers.IO) {
                    val source = gateway.getBookSource(part.bookSourceUrl) ?: return@async null
                    if (source.searchUrl.isNullOrBlank()) {
                        return@async null
                    }
                    if (request.types != null && !request.types.contains(source.bookSourceType)) {
                        return@async null
                    }
                    if (request.excludeCalibre && source.bookSourceUrl == CalibreSearchSource.URL) {
                        return@async null
                    }
                    SearchableSource(part, source)
                }
            }.awaitAll().filterNotNull()
        }
        if (searchableSources.isEmpty()) {
            throw NoStackTraceException("可搜索书源为空")
        }

        val merger = SearchResultMerger(keyword, request.matchMode)
        val concurrency = request.concurrency.coerceAtLeast(1)
        var hasMore = false
        var processedSources = 0
        var failedSources = 0
        var firstFailureMessage: String? = null
        val warnings = mutableListOf<String>()

        emit(SearchRunEvent.Started)

        searchableSources.asFlow()
            .flatMapMerge(concurrency) { searchableSource ->
                flow {
                    control.awaitResumed()
                    emit(searchSource(searchableSource, keyword, request.page, request.matchMode))
                }.flowOn(Dispatchers.IO)
            }
            .collect { result ->
                currentCoroutineContext().ensureActive()
                processedSources++
                when (result) {
                    is SourceSearchResult.Found -> {
                        result.books.forEach { it.releaseHtmlData() }
                        hasMore = hasMore || (result.supportsNextPage && result.books.isNotEmpty())
                        warnings += result.warnings
                        if (result.books.isNotEmpty()) {
                            gateway.saveSearchBooks(result.books)
                        }
                        val change = merger.merge(result.books)
                        emit(
                            SearchRunEvent.Progress(
                                upsertBooks = change.upsertBooks,
                                removedBookUrls = change.removedBookUrls,
                                resultCount = merger.count,
                                processedSources = processedSources,
                                totalSources = searchableSources.size,
                            )
                        )
                    }

                    is SourceSearchResult.Failed -> {
                        failedSources++
                        if (firstFailureMessage.isNullOrBlank()) {
                            firstFailureMessage = result.throwable.localizedMessage
                        }
                        AppLog.put("书源搜索出错\n${result.throwable.localizedMessage}", result.throwable)
                        emit(
                            SearchRunEvent.Progress(
                                upsertBooks = emptyList(),
                                removedBookUrls = emptyList(),
                                resultCount = merger.count,
                                processedSources = processedSources,
                                totalSources = searchableSources.size,
                            )
                        )
                    }
                }
            }

        if (merger.count == 0 && failedSources == searchableSources.size) {
            val error = firstFailureMessage?.takeIf { it.isNotBlank() } ?: "全部书源搜索失败"
            throw NoStackTraceException(error)
        }

        emit(
            SearchRunEvent.Finished(
                isEmpty = merger.count == 0,
                hasMore = hasMore && !merger.resultLimitReached,
                warnings = warnings.toList(),
            )
        )
    }.flowOn(Dispatchers.IO)

    private suspend fun searchSource(
        searchableSource: SearchableSource,
        keyword: String,
        page: Int,
        matchMode: MatchMode,
    ): SourceSearchResult {
        return try {
            val source = searchableSource.source
            if (source.bookSourceUrl == CalibreSearchSource.URL) {
                if (page > 1) return SourceSearchResult.Found(emptyList())
                val outcome = withTimeout(30000L) { calibreSearch.search(keyword) }
                if (outcome.books.isEmpty() && outcome.failures.isNotEmpty()) {
                    // 全部书库失败：抛给既有 Failed 路径，用户看到错误原因而不是“无结果”
                    throw LibrarySourceException(
                        "书库搜索失败：" + outcome.failures.joinToString("；") { "${it.sourceName}：${it.message}" },
                    )
                }
                val warning = if (outcome.failures.isEmpty()) {
                    emptyList()
                } else {
                    listOf(
                        "部分书库搜索失败：" + outcome.failures.joinToString("；") { "${it.sourceName}：${it.message}" },
                    )
                }
                return SourceSearchResult.Found(outcome.books, supportsNextPage = false, warnings = warning)
            }
            val supportsSearchPage = source.supportsSearchPage()
            if (page > 1 && !supportsSearchPage) {
                return SourceSearchResult.Found(emptyList())
            }
            val books = withTimeout(60000L) {
                WebBook.searchBookAwait(
                    source,
                    keyword,
                    page,
                    filter = { name, author, kind ->
                        matchMode == MatchMode.DEFAULT ||
                            name.contains(keyword, ignoreCase = true) ||
                            author.contains(keyword, ignoreCase = true) ||
                            kind?.contains(keyword, ignoreCase = true) == true
                    }
                )
            }
            SourceSearchResult.Found(books, supportsSearchPage)
        } catch (exception: Throwable) {
            coroutineContext.ensureActive()
            SourceSearchResult.Failed(exception)
        }
    }



    private data class SearchableSource(
        val part: BookSourcePart,
        val source: BookSource,
    )
    private sealed interface SourceSearchResult {
        data class Found(
            val books: List<SearchBook>,
            val supportsNextPage: Boolean = false,
            val warnings: List<String> = emptyList(),
        ) : SourceSearchResult

        data class Failed(val throwable: Throwable) : SourceSearchResult
    }

    private class SearchResultMerger(
        private val keyword: String,
        private val matchMode: MatchMode,
    ) {
        private companion object {
            const val MAX_RETAINED_SEARCH_RESULTS = 1000
        }

        private val exactBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val prefixBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val containsBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val otherBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val bookUrlIndex = HashMap<String, SearchBookKey>()
        var resultLimitReached = false
            private set

        val count: Int
            get() = exactBooks.size + prefixBooks.size + containsBooks.size + otherBooks.size

        private fun allBuckets(): Sequence<Map.Entry<SearchBookKey, SearchBook>> =
            sequenceOf(exactBooks, prefixBooks, containsBooks, otherBooks).flatMap { it.entries }

        /** 同级排序：书库（本地书籍）置顶，再按加入时间倒序（最新在前）。 */
        private val bookComparator = compareByDescending<SearchBook> {
            it.origin == CalibreSearchSource.URL
        }.thenByDescending { it.time }

        suspend fun merge(newBooks: List<SearchBook>): SearchBookChange {
            if (newBooks.isEmpty()) return SearchBookChange()

            val upsertBooks = arrayListOf<SearchBook>()
            val removedBookUrls = linkedSetOf<String>()
            val touchedBuckets = linkedSetOf<LinkedHashMap<SearchBookKey, SearchBook>>()
            newBooks.forEach { newBook ->
                coroutineContext.ensureActive()
                val existingKey = bookUrlIndex[newBook.bookUrl]
                if (existingKey != null) {
                    val existingEntry = allBuckets().firstOrNull { it.key == existingKey }
                    val existingBook = existingEntry?.value
                    if (existingBook != null) {
                        existingBook.addOrigin(newBook.origin)
                        upsertBooks.add(existingBook)
                        val existingBucket = findBucket(existingKey)
                        if (existingBucket != null) {
                            touchedBuckets.add(existingBucket)
                        }
                        return@forEach
                    }
                }
                val bucket = classifyBucket(newBook) ?: return@forEach
                val key = SearchBookKey(newBook.name, newBook.author)
                val currentBook = bucket[key]
                if (currentBook == null) {
                    bucket[key] = newBook
                    bookUrlIndex[newBook.bookUrl] = key
                    upsertBooks.add(newBook)
                } else {
                    currentBook.addOrigin(newBook.origin)
                    upsertBooks.add(currentBook)
                }
                touchedBuckets.add(bucket)
                trimSearchBooks()?.let { removed ->
                    removedBookUrls.add(removed.bookUrl)
                    bookUrlIndex.remove(removed.bookUrl)
                    upsertBooks.removeAll { it.bookUrl == removed.bookUrl }
                }
            }
            // 重排受影响的桶：书库置顶 + 加入时间倒序
            touchedBuckets.forEach { bucket ->
                sortBucket(bucket)
            }
            return SearchBookChange(upsertBooks, removedBookUrls.toList())
        }

        /**
         * 将书籍分类到对应的优先级桶中（标题匹配优先）：
         * - exactBooks:   书名或作者完全等于搜索词
         * - prefixBooks:  书名以搜索词开头（前缀）
         * - containsBooks: 书名/作者/标签包含搜索词（非精确、非前缀）
         * - otherBooks:  其他结果（仅 DEFAULT 模式保留）
         */
        private fun classifyBucket(book: SearchBook): LinkedHashMap<SearchBookKey, SearchBook>? {
            return when {
                book.name.equals(keyword, ignoreCase = true) ||
                    book.author.equals(keyword, ignoreCase = true) -> exactBooks
                book.name.startsWith(keyword, ignoreCase = true) -> {
                    if (matchMode == MatchMode.EXACT) null else prefixBooks
                }
                book.name.contains(keyword, ignoreCase = true) ||
                    book.author.contains(keyword, ignoreCase = true) ||
                    book.kind?.contains(keyword, ignoreCase = true) == true -> {
                    if (matchMode == MatchMode.EXACT) null else containsBooks
                }
                matchMode != MatchMode.DEFAULT -> null
                else -> otherBooks
            }
        }

        private fun findBucket(key: SearchBookKey): LinkedHashMap<SearchBookKey, SearchBook>? {
            return when {
                key in exactBooks -> exactBooks
                key in prefixBooks -> prefixBooks
                key in containsBooks -> containsBooks
                key in otherBooks -> otherBooks
                else -> null
            }
        }

        /**
         * 桶内重排：书库（本地书籍）优先，同级按加入时间倒序。
         * 重建 LinkedHashMap 以保持排序后的迭代顺序。
         */
        private fun sortBucket(bucket: LinkedHashMap<SearchBookKey, SearchBook>) {
            if (bucket.size <= 1) return
            val sorted = bucket.entries.sortedWith(
                compareByDescending<Map.Entry<SearchBookKey, SearchBook>> {
                    it.value.origin == CalibreSearchSource.URL
                }.thenByDescending { it.value.time }
            )
            bucket.clear()
            sorted.forEach { (k, v) -> bucket[k] = v }
        }

        /**
         * 获取排序后的最终结果列表。
         * 桶间优先级：完全匹配 > 前缀 > 包含 > 其他；
         * 桶内：书库置顶，再按加入时间倒序。
         */
        fun getSortedList(): List<SearchBook> {
            val sorted = ArrayList<SearchBook>(count)
            sorted.addAll(exactBooks.values.sortedWith(bookComparator))
            sorted.addAll(prefixBooks.values.sortedWith(bookComparator))
            sorted.addAll(containsBooks.values.sortedWith(bookComparator))
            sorted.addAll(otherBooks.values.sortedWith(bookComparator))
            return sorted
        }

        private fun trimSearchBooks(): SearchBook? {
            if (count <= MAX_RETAINED_SEARCH_RESULTS) return null
            resultLimitReached = true
            return removeLast(otherBooks)
                ?: removeLast(containsBooks)
                ?: removeLast(prefixBooks)
                ?: removeLast(exactBooks)
        }

        private fun removeLast(bucket: LinkedHashMap<SearchBookKey, SearchBook>): SearchBook? {
            val key = bucket.keys.lastOrNull() ?: return null
            return bucket.remove(key)
        }
    }

    private data class SearchBookKey(
        val name: String,
        val author: String,
    )

    private data class SearchBookChange(
        val upsertBooks: List<SearchBook> = emptyList(),
        val removedBookUrls: List<String> = emptyList(),
    )
}

internal fun BookSource.supportsSearchPage(): Boolean {
    val url = searchUrl.orEmpty()
    if (url.isBlank()) return false

    if (searchPageScriptPattern.findAll(url).any { searchPageTokenPattern.containsMatchIn(it.value) }) {
        return true
    }

    val staticUrl = searchPageScriptPattern.replace(url, "")
    return searchPageGroupPattern.containsMatchIn(staticUrl)
}

private val searchPageScriptPattern = Regex(
    pattern = """\{\{[\s\S]*?\}\}|<js>[\s\S]*?</js>|@js:[\s\S]*""",
    option = RegexOption.IGNORE_CASE,
)
private val searchPageTokenPattern = Regex("""(?<![A-Za-z0-9_])page(?![A-Za-z0-9_])""")
private val searchPageGroupPattern = Regex("""<[^<>]+>""")
