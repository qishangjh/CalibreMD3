package io.legado.app.data.source.calibre

import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreFormat
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage
import io.legado.app.domain.model.LibSort

private val KNOWN_TABLES = listOf(
    "books", "authors", "books_authors_link", "series", "books_series_link",
    "tags", "books_tags_link", "publishers", "books_publishers_link",
    "languages", "books_languages_link", "comments", "ratings", "books_ratings_link",
    "data",
)

private val HTML_TAG = Regex("<[^>]*>")
private val HTML_BREAK = Regex("(?i)</?(p|div|br|li|tr)\\s*/?>")
private val WHITESPACE = Regex("\\s+")
/** 合法格式 token：字母数字下划线，1~16 位（兼容 ORIGINAL_EPUB / ORIGINAL_AZW3 等）。 */
private val FORMAT_TOKEN = Regex("^[A-Za-z0-9_]{1,16}$")

internal fun isValidFormatToken(format: String): Boolean = FORMAT_TOKEN.matches(format)

/**
 * 只读 Calibre metadata.db 解析器。
 * 所有查询走参数绑定，字段白名单 + schema 探测，搜索/筛选/分页下推 SQL。
 */
class CalibreMetadataReader(
    private val runner: CalibreQueryRunner,
) : AutoCloseable {

    private val columnsByTable: Map<String, Set<String>> by lazy { discoverSchema() }
    @Volatile private var facetsCache: LibFacets? = null

    private data class CountKey(val clause: String, val args: List<Any?>)
    private val countCacheLock = Any()
    private val countCache = object : LinkedHashMap<CountKey, Int>(COUNT_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CountKey, Int>?): Boolean =
            size > COUNT_CACHE_SIZE
    }

    private fun discoverSchema(): Map<String, Set<String>> =
        KNOWN_TABLES.associateWith { table ->
            val rs = runner.query("PRAGMA table_info($table)")
            rs.rows.mapNotNull { row -> asString(rs.value(row, "name")).takeIf { it.isNotEmpty() } }
                .map { it.lowercase() }.toSet()
        }.filterValues { it.isNotEmpty() }

    private fun hasTable(table: String): Boolean = columnsByTable.containsKey(table)
    private fun hasTables(vararg tables: String): Boolean = tables.all { hasTable(it) }
    private fun hasColumn(table: String, column: String): Boolean =
        columnsByTable[table]?.contains(column.lowercase()) == true

    fun tables(): Set<String> = columnsByTable.keys
    fun columns(table: String): Set<String> = columnsByTable[table].orEmpty()

    fun queryBooks(filter: LibFilter): LibPage {
        val where = buildWhere(filter)
        val baseFrom = "FROM books b"
        val orderBy = buildOrderBy(filter.sort, filter.descending)

        val total = cachedTotal(where)

        val sql = "SELECT b.id $baseFrom ${where.clause} ORDER BY $orderBy LIMIT ? OFFSET ?"
        val args = where.args + listOf(filter.limit, filter.offset)
        val ids = runner.query(sql, args).rows.mapNotNull { row -> asLongOrNull(row.firstOrNull()) }
        val books = loadBooks(ids)
        return LibPage(books = books, total = total, facets = facets())
    }

    /** total 只与 where 条件相关；同一筛选条件翻页时复用，换筛选/搜索词才重新 COUNT。 */
    private fun cachedTotal(where: WhereClause): Int {
        val key = CountKey(where.clause, where.args)
        synchronized(countCacheLock) {
            countCache[key]?.let { return it }
        }
        val countSql = "SELECT COUNT(*) FROM books b ${where.clause}"
        val countRow = runner.query(countSql, where.args).rows.firstOrNull()
        val total = asInt(countRow?.firstOrNull())
        synchronized(countCacheLock) {
            countCache[key] = total
        }
        return total
    }

    fun findBook(bookId: Long): CalibreBook? = loadBooks(listOf(bookId)).firstOrNull()

    /** 只取封面路径（1 条 SQL），避免为封面走完整的 findBook 关联查询。 */
    fun coverPath(bookId: Long): String? {
        val pathCol = if (hasColumn("books", "path")) "path" else "''"
        val coverCol = if (hasColumn("books", "has_cover")) "has_cover" else "0"
        val rs = runner.query(
            "SELECT $pathCol AS path, $coverCol AS has_cover FROM books WHERE id = ?",
            listOf(bookId),
        )
        val row = rs.rows.firstOrNull() ?: return null
        val path = sanitizePath(asString(rs.value(row, "path")))
        val hasCover = asInt(rs.value(row, "has_cover")) == 1
        return if (hasCover && path.isNotEmpty()) "$path/cover.jpg" else null
    }

    /** 同一快照内 facets 不变，缓存结果（含表缺失导致的空列表）。 */
    fun facets(): LibFacets {
        facetsCache?.let { return it }
        val computed = LibFacets(
            authors = distinctValues(listOf("authors", "books_authors_link"), "name", "SELECT DISTINCT a.name FROM books_authors_link l JOIN authors a ON a.id = l.author ORDER BY a.name"),
            series = distinctValues(listOf("series", "books_series_link"), "name", "SELECT DISTINCT s.name FROM books_series_link l JOIN series s ON s.id = l.series ORDER BY s.name"),
            tags = distinctValues(listOf("tags", "books_tags_link"), "name", "SELECT DISTINCT t.name FROM books_tags_link l JOIN tags t ON t.id = l.tag ORDER BY t.name"),
            publishers = distinctValues(
                if (hasColumn("books", "publisher")) listOf("books") else listOf("publishers", "books_publishers_link"),
                if (hasColumn("books", "publisher")) "publisher" else "name",
                if (hasColumn("books", "publisher")) {
                    "SELECT DISTINCT publisher FROM books WHERE publisher <> '' ORDER BY publisher"
                } else {
                    "SELECT DISTINCT p.name FROM books_publishers_link l JOIN publishers p ON p.id = l.publisher ORDER BY p.name"
                },
            ),
            formats = distinctValues(listOf("data"), "format", "SELECT DISTINCT UPPER(format) FROM data WHERE format <> '' ORDER BY format")
                .map { it.trim().uppercase() }
                .filter(::isValidFormatToken)
                .distinct(),
            languages = distinctValues(listOf("languages", "books_languages_link"), "lang_code", "SELECT DISTINCT lg.lang_code FROM books_languages_link l JOIN languages lg ON lg.id = l.lang_code ORDER BY lg.lang_code"),
        )
        facetsCache = computed
        return computed
    }

    private companion object {
        const val COUNT_CACHE_SIZE = 4
        const val MAX_QUERY_TOKENS = 8
    }

    private fun distinctValues(requiredTables: List<String>, column: String, sql: String): List<String> {
        if (!requiredTables.all { hasTable(it) }) return emptyList()
        val rs = runner.query(sql)
        val col = rs.columnIndex(column).takeIf { it >= 0 } ?: 0
        return rs.rows.mapNotNull { row -> asString(row.getOrNull(col)).takeIf { it.isNotEmpty() } }
    }

    private data class WhereClause(val clause: String, val args: List<Any?>)

    private fun buildWhere(filter: LibFilter): WhereClause {
        val conditions = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        val q = filter.query.trim()
        if (q.isNotEmpty()) {
            // 多词查询：按空白拆 token（去重、最多 MAX_QUERY_TOKENS 个），token 间 AND，单 token 跨字段 OR。
            val tokens = q.split(WHITESPACE).filter { it.isNotEmpty() }.distinct().take(MAX_QUERY_TOKENS)
            tokens.forEach { token ->
                val parts = mutableListOf<String>()
                val like = "%${escapeLike(token)}%"
                parts += "b.title LIKE ? ESCAPE '\\'"
                args += like
                if (hasTables("authors", "books_authors_link")) {
                    parts += "EXISTS (SELECT 1 FROM books_authors_link l JOIN authors a ON a.id = l.author WHERE l.book = b.id AND a.name LIKE ? ESCAPE '\\')"
                    args += like
                }
                if (hasTables("series", "books_series_link")) {
                    parts += "EXISTS (SELECT 1 FROM books_series_link l JOIN series s ON s.id = l.series WHERE l.book = b.id AND s.name LIKE ? ESCAPE '\\')"
                    args += like
                }
                if (hasTables("tags", "books_tags_link")) {
                    parts += "EXISTS (SELECT 1 FROM books_tags_link l JOIN tags t ON t.id = l.tag WHERE l.book = b.id AND t.name LIKE ? ESCAPE '\\')"
                    args += like
                }
                if (hasColumn("books", "publisher")) {
                    parts += "b.publisher LIKE ? ESCAPE '\\'"
                    args += like
                } else if (hasTables("publishers", "books_publishers_link")) {
                    parts += "EXISTS (SELECT 1 FROM books_publishers_link l JOIN publishers p ON p.id = l.publisher WHERE l.book = b.id AND p.name LIKE ? ESCAPE '\\')"
                    args += like
                }
                if (hasTable("comments")) {
                    parts += "EXISTS (SELECT 1 FROM comments c WHERE c.book = b.id AND c.text LIKE ? ESCAPE '\\')"
                    args += like
                }
                conditions += "(${parts.joinToString(" OR ")})"
            }
        }

        filter.author?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if (hasTables("authors", "books_authors_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_authors_link l JOIN authors a ON a.id = l.author WHERE l.book = b.id AND a.name = ? COLLATE NOCASE)"
                args += value
            } else conditions += "0"
        }
        filter.series?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if (hasTables("series", "books_series_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_series_link l JOIN series s ON s.id = l.series WHERE l.book = b.id AND s.name = ? COLLATE NOCASE)"
                args += value
            } else conditions += "0"
        }
        filter.tag?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if (hasTables("tags", "books_tags_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_tags_link l JOIN tags t ON t.id = l.tag WHERE l.book = b.id AND t.name = ? COLLATE NOCASE)"
                args += value
            } else conditions += "0"
        }
        filter.publisher?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if (hasColumn("books", "publisher")) {
                conditions += "b.publisher = ? COLLATE NOCASE"
                args += value
            } else if (hasTables("publishers", "books_publishers_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_publishers_link l JOIN publishers p ON p.id = l.publisher WHERE l.book = b.id AND p.name = ? COLLATE NOCASE)"
                args += value
            } else conditions += "0"
        }
        filter.format?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            val token = value.uppercase()
            if (hasTable("data") && isValidFormatToken(token)) {
                conditions += "EXISTS (SELECT 1 FROM data d WHERE d.book = b.id AND UPPER(d.format) = ?)"
                args += token
            } else conditions += "0"
        }
        filter.language?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
            if (hasTables("languages", "books_languages_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_languages_link l JOIN languages lg ON lg.id = l.lang_code WHERE l.book = b.id AND LOWER(lg.lang_code) = LOWER(?))"
                args += value
            } else conditions += "0"
        }
        if (filter.minStars > 0) {
            if (hasTables("ratings", "books_ratings_link")) {
                conditions += "EXISTS (SELECT 1 FROM books_ratings_link l JOIN ratings r ON r.id = l.rating WHERE l.book = b.id AND r.rating >= ?)"
                args += filter.minStars * 2
            } else conditions += "0"
        }

        val clause = if (conditions.isEmpty()) "" else "WHERE ${conditions.joinToString(" AND ")}"
        return WhereClause(clause, args)
    }

    private fun buildOrderBy(sort: LibSort, descending: Boolean): String {
        val dir = if (descending) "DESC" else "ASC"
        if (sort == LibSort.SERIES) {
            // 同一系列必须连续：先按系列名分组（无系列排最后），再按 series_index、id。
            val nameExpr = seriesNameExpr()
            val indexExpr = if (hasColumn("books", "series_index")) "COALESCE(b.series_index, 0)" else "b.id"
            return "CASE WHEN $nameExpr IS NULL OR $nameExpr = '' THEN 1 ELSE 0 END ASC, " +
                "$nameExpr COLLATE NOCASE $dir, $indexExpr $dir, b.id ASC"
        }
        val expr = when (sort) {
            LibSort.TITLE -> if (hasColumn("books", "sort")) "COALESCE(NULLIF(b.sort, ''), b.title)" else "b.title"
            LibSort.AUTHOR -> if (hasColumn("books", "author_sort")) "COALESCE(NULLIF(b.author_sort, ''), b.title)" else "b.title"
            LibSort.TIMESTAMP -> if (hasColumn("books", "timestamp")) "b.timestamp" else "b.id"
            LibSort.RATING -> if (hasTables("ratings", "books_ratings_link")) {
                "(SELECT MAX(r.rating) FROM books_ratings_link l JOIN ratings r ON r.id = l.rating WHERE l.book = b.id)"
            } else "b.id"
            LibSort.SIZE -> if (hasTable("data")) {
                "(SELECT MAX(d.uncompressed_size) FROM data d WHERE d.book = b.id)"
            } else "b.id"
            LibSort.SERIES -> "b.id"
        }
        return "$expr $dir, b.id ASC"
    }

    /** 书籍所属系列名（相关子查询，不改变主查询 FROM）；缺少系列表时返回 NULL。 */
    private fun seriesNameExpr(): String =
        if (hasTables("series", "books_series_link")) {
            "(SELECT s.name FROM books_series_link l JOIN series s ON s.id = l.series " +
                "WHERE l.book = b.id ORDER BY s.name LIMIT 1)"
        } else "NULL"

    private fun loadBooks(ids: List<Long>): List<CalibreBook> {
        if (ids.isEmpty()) return emptyList()
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids

        val cols = linkedMapOf(
            "id" to hasColumn("books", "id"),
            "title" to hasColumn("books", "title"),
            "author_sort" to hasColumn("books", "author_sort"),
            "series_index" to hasColumn("books", "series_index"),
            "publisher" to hasColumn("books", "publisher"),
            "has_cover" to hasColumn("books", "has_cover"),
            "path" to hasColumn("books", "path"),
            "timestamp" to hasColumn("books", "timestamp"),
        )
        val selectCols = cols.filter { it.value }.keys.joinToString(", ") { "b.$it" }
            .ifEmpty { "b.id" }
        val mainRs = runner.query("SELECT $selectCols FROM books b WHERE b.id IN ($placeholders)", args)
        val mainRows = mainRs.rows.associateBy { row -> asLong(rsValue(mainRs, row, "id")) }

        val authors = loadGrouped(ids, listOf("authors", "books_authors_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, a.name FROM books_authors_link l JOIN authors a ON a.id = l.author " +
                    "WHERE l.book IN ($ph) ORDER BY l.book, a.id",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asString(rs.value(it, "name")) }
        }
        val series = loadGrouped(ids, listOf("series", "books_series_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, s.name FROM books_series_link l JOIN series s ON s.id = l.series " +
                    "WHERE l.book IN ($ph)",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asString(rs.value(it, "name")) }
        }
        val tags = loadGrouped(ids, listOf("tags", "books_tags_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, t.name FROM books_tags_link l JOIN tags t ON t.id = l.tag " +
                    "WHERE l.book IN ($ph) ORDER BY l.book, t.id",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asString(rs.value(it, "name")) }
        }
        val publishers = if (hasColumn("books", "publisher")) emptyMap() else loadGrouped(ids, listOf("publishers", "books_publishers_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, p.name FROM books_publishers_link l JOIN publishers p ON p.id = l.publisher " +
                    "WHERE l.book IN ($ph)",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asString(rs.value(it, "name")) }
        }
        val languages = loadGrouped(ids, listOf("languages", "books_languages_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, lg.lang_code FROM books_languages_link l JOIN languages lg ON lg.id = l.lang_code " +
                    "WHERE l.book IN ($ph) ORDER BY l.book, l.item_order",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asString(rs.value(it, "lang_code")) }
        }
        val ratingMap = loadGrouped(ids, listOf("ratings", "books_ratings_link")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT l.book, MAX(r.rating) AS stars FROM books_ratings_link l JOIN ratings r ON r.id = l.rating " +
                    "WHERE l.book IN ($ph) GROUP BY l.book",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to asInt(rs.value(it, "stars")) }
        }
        val comments = loadGrouped(ids, listOf("comments")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT book, text FROM comments WHERE book IN ($ph)",
                chunk,
            )
            rs.rows.map { asLong(rs.value(it, "book")) to cleanIntro(asString(rs.value(it, "text"))) }
        }
        val dataRows = loadGrouped(ids, listOf("data")) { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val rs = runner.query(
                "SELECT book, format, name, uncompressed_size FROM data WHERE book IN ($ph) ORDER BY book, format",
                chunk,
            )
            rs.rows.map { row ->
                asLong(rs.value(row, "book")) to Triple(
                    asString(rs.value(row, "format")).trim().uppercase(),
                    asString(rs.value(row, "name")),
                    asLong(rs.value(row, "uncompressed_size")),
                )
            }
        }

        return ids.mapNotNull { id ->
            val row = mainRows[id] ?: return@mapNotNull null
            val path = sanitizePath(asString(rsValue(mainRs, row, "path")))
            val hasCover = asInt(rsValue(mainRs, row, "has_cover")) == 1
            val formats = dataRows[id].orEmpty().mapNotNull { (fmt, name, size) ->
                val file = sanitizeSegment(name)
                if (!isValidFormatToken(fmt) || file.isEmpty()) return@mapNotNull null
                CalibreFormat(
                    format = fmt,
                    name = name,
                    size = size,
                    relativePath = listOf(path, "$file.${fmt.lowercase()}").filter { it.isNotEmpty() }
                        .joinToString("/"),
                )
            }
            CalibreBook(
                id = id,
                title = asString(rsValue(mainRs, row, "title")),
                authors = authors[id].orEmpty().filter { it.isNotEmpty() },
                authorSort = asString(rsValue(mainRs, row, "author_sort")),
                series = series[id]?.firstOrNull()?.takeIf { it.isNotEmpty() },
                seriesIndex = asDouble(rsValue(mainRs, row, "series_index")),
                tags = tags[id].orEmpty().filter { it.isNotEmpty() },
                publisher = asString(rsValue(mainRs, row, "publisher"))
                    .ifEmpty { publishers[id]?.firstOrNull().orEmpty() }
                    .takeIf { it.isNotEmpty() },
                languages = languages[id].orEmpty().filter { it.isNotEmpty() },
                rating = ((ratingMap[id]?.firstOrNull() ?: 0) + 1) / 2,
                intro = comments[id]?.firstOrNull().orEmpty(),
                formats = formats,
                hasCover = hasCover,
                coverPath = if (hasCover && path.isNotEmpty()) "$path/cover.jpg" else null,
                path = path,
                timestamp = asString(rsValue(mainRs, row, "timestamp")),
            )
        }
    }

    private fun <T> loadGrouped(
        ids: List<Long>,
        requiredTables: List<String>,
        loader: (List<Long>) -> List<Pair<Long, T>>,
    ): Map<Long, List<T>> {
        if (!requiredTables.all { hasTable(it) }) return emptyMap()
        return ids.chunked(400).flatMap { loader(it) }
            .groupBy({ it.first }, { it.second })
    }

    private fun rsValue(rs: CalibreResultSet, row: List<Any?>, column: String): Any? =
        rs.value(row, column)

    override fun close() = runner.close()
}

internal fun escapeLike(value: String): String =
    value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

internal fun cleanIntro(html: String): String {
    if (html.isEmpty()) return ""
    val replaced = html.replace(HTML_BREAK, " ").replace(HTML_TAG, " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
    return WHITESPACE.replace(replaced, " ").trim().take(5000)
}

internal fun sanitizeSegment(segment: String): String =
    segment.replace('\\', '/').split('/')
        .filter { it.isNotEmpty() && it != "." && it != ".." && !it.contains('\u0000') }
        .joinToString("/")

internal fun sanitizePath(path: String): String = sanitizeSegment(path)

internal fun asString(value: Any?): String = when (value) {
    null -> ""
    is ByteArray -> String(value, Charsets.UTF_8)
    else -> value.toString()
}

internal fun asLong(value: Any?): Long = asLongOrNull(value) ?: 0L
internal fun asLongOrNull(value: Any?): Long? = when (value) {
    null -> null
    is Number -> value.toLong()
    else -> value.toString().toLongOrNull()
}
internal fun asInt(value: Any?): Int = asLong(value).toInt()
internal fun asDouble(value: Any?): Double = when (value) {
    null -> 0.0
    is Number -> value.toDouble()
    else -> value.toString().toDoubleOrNull() ?: 0.0
}
