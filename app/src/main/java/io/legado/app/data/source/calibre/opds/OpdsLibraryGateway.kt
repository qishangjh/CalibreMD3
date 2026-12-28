package io.legado.app.data.source.calibre.opds

import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.isNotFound
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreFormat
import io.legado.app.domain.model.CalibreSyncResult
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage
import io.legado.app.domain.model.LibSort
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * 协议型书库网关：以 OPDS 元数据为数据源，适配目录型 OPDS 与 Calibre Content Server。
 * 刷新时抓取“全部图书”feed（跟随 next 分页），在内存里完成搜索/分面/排序/分页；
 * 刷新失败保留上一次成功快照。
 */
class OpdsLibraryGateway(
    private val client: OpdsClient,
    private val entryUrl: String,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) : CalibreLibraryGateway {

    private data class Snapshot(
        val books: List<CalibreBook>,
        val facets: LibFacets,
        val hash: String,
    )

    private data class CrawlResult(
        val entries: List<OpdsEntry>,
        val truncated: Boolean,
    )

    @Volatile private var snapshot: Snapshot? = null

    override suspend fun refresh(): CalibreSyncResult {
        return try {
            val crawl = loadAllEntries()
            val entries = crawl.entries
            val books = entries.map { toBook(it) }
            val hash = hashEntries(entries)
            val previous = snapshot
            snapshot = Snapshot(books, buildFacets(books), hash)
            CalibreSyncResult(
                updated = previous?.hash != hash,
                bookCount = books.size,
                dbHash = hash,
                usedCachedSnapshot = false,
                truncated = crawl.truncated,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceAuthRequiredException) {
            throw e
        } catch (e: OneDriveAuthRequiredException) {
            throw e
        } catch (t: Throwable) {
            val current = snapshot
            CalibreSyncResult(
                updated = false,
                bookCount = current?.books?.size ?: 0,
                dbHash = current?.hash.orEmpty(),
                usedCachedSnapshot = current != null,
                error = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    override suspend fun books(filter: LibFilter): LibPage {
        val snap = snapshot ?: return LibPage(emptyList(), 0, LibFacets())
        val tokens = filter.query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val matched = ArrayList<CalibreBook>(snap.books.size)
        for (book in snap.books) {
            if (matches(book, filter, tokens)) matched += book
        }
        matched.sortWith(comparatorFor(filter.sort, filter.descending))
        val page = if (filter.offset >= matched.size) emptyList() else
            matched.subList(filter.offset, minOf(matched.size, filter.offset + filter.limit))
        return LibPage(page, matched.size, snap.facets)
    }

    override suspend fun facets(): LibFacets = snapshot?.facets ?: LibFacets()

    override suspend fun findBook(bookId: Long): CalibreBook? =
        snapshot?.books?.firstOrNull { it.id == bookId }

    override suspend fun isReady(): Boolean = snapshot != null

    override suspend fun restoreSnapshot(): Boolean = snapshot != null

    /** OPDS 封面链接（coverHref 为绝对/相对 href，由 client.resolve 处理）；404 返回 null，其它失败向上抛。 */
    override suspend fun cover(bookId: Long, coverPath: String?): ByteArray? {
        val href = coverPath ?: snapshot?.books?.firstOrNull { it.id == bookId }?.coverPath ?: return null
        return try {
            val source = client.open(href, null)
            try {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = source.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read > 0) {
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_COVER_BYTES) return null
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                source.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isNotFound(e)) null else throw e
        }
    }

    // ---- 抓取 ----

    private suspend fun loadAllEntries(): CrawlResult {
        val state = CrawlState(client, maxPages, maxEntries)
        val root = state.fetch(entryUrl) ?: throw LibrarySourceException("无法读取 OPDS 目录")
        if (root.entries.isNotEmpty()) {
            state.addAll(root)
            followNext(root, state, maxPages)
            return CrawlResult(state.books.values.toList(), state.truncated)
        }

        val navLinks = root.navLinks.distinctBy { it.href }.sortedByDescending { navPriority(it) }
        // 根 feed 可获取且解析成功、只是没有任何导航/书籍条目：视为空书库，交给上层得到 bookCount=0 的成功结果。
        if (navLinks.isEmpty()) return CrawlResult(emptyList(), false)

        // 1) 优先“全部图书”入口（Calibre 的 By Title/By Newest、Calibre-Web 的 Alphabetical 等）
        for (nav in navLinks.filter { navPriority(it) >= STRONG_NAV }) {
            val feed = fetchNav(state, nav.href) ?: continue
            if (feed.entries.isNotEmpty()) {
                state.addAll(feed)
                followNext(feed, state, maxPages)
                return CrawlResult(state.books.values.toList(), state.truncated)
            }
            val subLinks = feed.navLinks.sortedByDescending { navPriority(it) }
                .filter { navPriority(it) >= STRONG_NAV }
            for (sub in subLinks) {
                val subFeed = fetchNav(state, sub.href) ?: continue
                if (subFeed.entries.isNotEmpty()) {
                    state.addAll(subFeed)
                    followNext(subFeed, state, maxPages)
                    return CrawlResult(state.books.values.toList(), state.truncated)
                }
            }
        }

        // 2) 兜底：合并导航里的多个书籍 feed（最多 8 个），按条目 id 去重
        var mergedFeeds = 0
        val queue = ArrayDeque<Pair<OpdsNavLink, Int>>()
        navLinks.forEach { queue.add(it to 1) }
        while (queue.isNotEmpty() && state.pages < maxPages && mergedFeeds < MAX_FALLBACK_FEEDS) {
            val (nav, depth) = queue.removeFirst()
            val feed = fetchNav(state, nav.href) ?: continue
            if (feed.entries.isNotEmpty()) {
                mergedFeeds++
                state.addAll(feed)
                followNext(feed, state, FALLBACK_NEXT_PAGES)
            } else if (depth < 2) {
                feed.navLinks.forEach { queue.add(it to depth + 1) }
            }
        }
        // 导航解析正常但所有书籍 feed 都为空：空书库也是合法结果（不当作同步错误）。
        return CrawlResult(state.books.values.toList(), state.truncated)
    }

    private suspend fun fetchNav(state: CrawlState, href: String): OpdsFeed? {
        return try {
            state.fetch(href)
        } catch (e: OpdsRemoteException) {
            if (e.status == 404) null else throw e
        }
    }

    private suspend fun followNext(feed: OpdsFeed, state: CrawlState, maxNextPages: Int) {
        var next = feed.nextHref
        var followed = 0
        while (next != null && followed < maxNextPages) {
            val page = state.fetch(next) ?: break
            followed++
            state.addAll(page)
            next = page.nextHref
        }
    }

    private class CrawlState(
        private val client: OpdsClient,
        private val maxPages: Int,
        private val maxEntries: Int,
    ) {
        val visited = mutableSetOf<String>()
        val books = LinkedHashMap<String, OpdsEntry>()
        var pages = 0
            private set
        var truncated = false
            private set

        suspend fun fetch(url: String): OpdsFeed? {
            if (!visited.add(url)) return null
            if (pages >= maxPages) return null
            pages++
            return client.fetchFeed(url)
        }

        fun addAll(feed: OpdsFeed) {
            for (entry in feed.entries) {
                if (books.size >= maxEntries) {
                    truncated = true
                    break
                }
                if (!books.containsKey(entry.rawId)) books[entry.rawId] = entry
            }
        }
    }

    // ---- 映射与查询 ----

    private fun toBook(entry: OpdsEntry): CalibreBook {
        val authors = entry.authors.ifEmpty { listOf("未知作者") }
        val formats = entry.links.filter { it.isAcquisition() }
            .mapNotNull { link ->
                val format = opdsFormatOf(link) ?: return@mapNotNull null
                CalibreFormat(
                    format = format,
                    name = entry.title,
                    size = link.size,
                    relativePath = link.href,
                )
            }
            .distinctBy { it.format to it.relativePath }
        return CalibreBook(
            id = stableId(entry.rawId),
            title = entry.title,
            authors = authors,
            authorSort = authors.joinToString(" & "),
            series = entry.series,
            seriesIndex = entry.seriesIndex,
            tags = entry.tags,
            publisher = entry.publisher,
            languages = entry.languages,
            rating = entry.rating,
            intro = entry.intro,
            formats = formats,
            hasCover = entry.coverHref != null,
            coverPath = entry.coverHref,
            path = entry.rawId,
            timestamp = entry.timestamp,
        )
    }

    private fun matches(book: CalibreBook, filter: LibFilter, tokens: List<String>): Boolean {
        if (filter.author != null && book.authors.none { it.equals(filter.author, ignoreCase = true) }) return false
        if (filter.series != null && !book.series.equals(filter.series, ignoreCase = true)) return false
        if (filter.tag != null && book.tags.none { it.equals(filter.tag, ignoreCase = true) }) return false
        if (filter.publisher != null && !book.publisher.equals(filter.publisher, ignoreCase = true)) return false
        if (filter.format != null && book.formats.none { it.format.equals(filter.format, ignoreCase = true) }) return false
        if (filter.language != null && book.languages.none { it.equals(filter.language, ignoreCase = true) }) return false
        if (filter.minStars > 0 && book.rating < filter.minStars) return false
        if (tokens.isNotEmpty()) {
            val haystack = buildString {
                append(book.title).append('\n')
                append(book.authors.joinToString(" ")).append('\n')
                append(book.series.orEmpty()).append('\n')
                append(book.tags.joinToString(" ")).append('\n')
                append(book.publisher.orEmpty()).append('\n')
                append(book.intro)
            }.lowercase()
            if (tokens.any { it !in haystack }) return false
        }
        return true
    }

    private fun comparatorFor(sort: LibSort, descending: Boolean): Comparator<CalibreBook> {
        val primary: Comparator<CalibreBook> = when (sort) {
            LibSort.TITLE -> compareBy { it.title.lowercase() }
            LibSort.AUTHOR -> compareBy { it.authorSort.lowercase() }
            LibSort.TIMESTAMP -> compareBy { it.timestamp }
            LibSort.SERIES -> compareBy<CalibreBook> { it.series == null }
                .thenBy { it.series?.lowercase().orEmpty() }
                .thenBy { it.seriesIndex }
            LibSort.RATING -> compareBy { it.rating }
            LibSort.SIZE -> compareBy { book -> book.formats.sumOf { it.size } }
        }.thenBy { it.title.lowercase() }.thenBy { it.id }
        return if (descending) primary.reversed() else primary
    }

    private fun buildFacets(books: List<CalibreBook>): LibFacets = LibFacets(
        authors = books.flatMap { it.authors }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
        series = books.mapNotNull { it.series }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
        tags = books.flatMap { it.tags }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
        publishers = books.mapNotNull { it.publisher }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
        formats = books.flatMap { b -> b.formats.map { it.format } }.distinct().sorted(),
        languages = books.flatMap { it.languages }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER),
    )

    private fun hashEntries(entries: List<OpdsEntry>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        entries.sortedBy { it.rawId }.forEach { entry ->
            val line = buildString {
                append(entry.rawId).append('|')
                append(entry.title).append('|')
                append(entry.timestamp).append('|')
                append(entry.links.joinToString(",") { it.href })
            }
            digest.update(line.toByteArray(Charsets.UTF_8))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_MAX_PAGES = 200
        const val DEFAULT_MAX_ENTRIES = 20_000
        private const val MAX_COVER_BYTES = 8 * 1024 * 1024
        private const val MAX_FALLBACK_FEEDS = 8
        private const val FALLBACK_NEXT_PAGES = 3
        private const val STRONG_NAV = 70

        private val ALL_BOOKS_HREF = Regex("""/(all|allbooks|all_books)(\?|/|$)""")

        private fun navPriority(nav: OpdsNavLink): Int {
            val title = nav.title.trim().lowercase()
            val href = nav.href.lowercase()
            return when {
                href.contains("navcatalog/otitle") || href.contains("/opds/books") ||
                    ALL_BOOKS_HREF.containsMatchIn(href) -> 100
                title in ALL_BOOK_TITLES -> 95
                href.contains("navcatalog/onewest") -> 75
                title in NEWEST_TITLES -> 55
                title.contains("all books") || title.contains("alphabetical") ||
                    title.contains("全部") || title.contains("所有") || title.contains("按标题") -> 90
                else -> 30
            }
        }

        private val ALL_BOOK_TITLES = setOf(
            "by title", "all books", "all", "books", "alphabetical",
            "按标题", "全部图书", "全部书籍", "所有图书", "所有书籍", "图书",
        )
        private val NEWEST_TITLES = setOf(
            "by newest", "newest", "recent", "recently added", "最新", "最近添加",
        )

        private fun stableId(raw: String): Long {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            var value = 0L
            for (i in 0 until 8) value = (value shl 8) or (digest[i].toLong() and 0xFF)
            val positive = value and Long.MAX_VALUE
            return if (positive == 0L) 1L else positive
        }
    }
}
