package io.legado.app.data.source.calibre.opds

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/** OPDS 条目里的一条链接（已解析为绝对地址）。 */
data class OpdsLink(
    val href: String,
    val rel: String,
    val type: String,
    val size: Long = 0L,
)

/** OPDS 导航 feed 的子入口（如“By Title”“Authors”）。 */
data class OpdsNavLink(
    val title: String,
    val href: String,
)

/** OPDS 单本书的原始条目，仅保留元数据所需的通用字段。 */
data class OpdsEntry(
    val rawId: String,
    val title: String,
    val authors: List<String>,
    val series: String?,
    val seriesIndex: Double,
    val tags: List<String>,
    val publisher: String?,
    val languages: List<String>,
    val rating: Int,
    val intro: String,
    val timestamp: String,
    val coverHref: String?,
    val links: List<OpdsLink>,
) {
    val acquisitionLinks: List<OpdsLink> get() = links.filter { it.isAcquisition() }
}

data class OpdsFeed(
    val title: String,
    val entries: List<OpdsEntry>,
    val navLinks: List<OpdsNavLink>,
    val nextHref: String?,
)

/**
 * OPDS 1.x / Atom 解析器，兼容 Calibre Content Server、Calibre-Web、Kavita、Komga 的常见字段。
 * Calibre Content Server 把评分/标签/系列/简介塞在 `<content type="xhtml">` 的文本行里，
 * 这里按 "RATING:/TAGS:/SERIES:" 行拆出，其余行作为简介。
 */
object OpdsFeedParser {

    fun parse(xml: String, baseUrl: String): OpdsFeed {
        val document = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (t: Throwable) {
            throw io.legado.app.data.source.calibre.LibrarySourceException("OPDS 响应解析失败")
        }
        val root = document.documentElement
            ?: throw io.legado.app.data.source.calibre.LibrarySourceException("OPDS 响应为空")
        val rootName = (root.localName ?: root.nodeName.substringAfter(':')).lowercase()
        if (rootName != "feed") {
            throw io.legado.app.data.source.calibre.LibrarySourceException("OPDS 响应解析失败：不是 Atom feed")
        }
        val feedTitle = directText(root, "title").orEmpty().trim()
        val nextHref = childElements(root, "link")
            .firstOrNull { it.attr("rel").equals("next", ignoreCase = true) }
            ?.attr("href")
            ?.takeIf { it.isNotBlank() }
            ?.let { resolve(baseUrl, it) }

        val entries = mutableListOf<OpdsEntry>()
        val navLinks = mutableListOf<OpdsNavLink>()
        for (entryEl in childElements(root, "entry")) {
            val links = parseLinks(entryEl, baseUrl)
            val hasAcquisition = links.any { it.isAcquisition() && it.rel.lowercase().let { rel -> !rel.contains("sample") } }
            if (hasAcquisition) {
                parseEntry(entryEl, links, baseUrl)?.let { entries += it }
            } else {
                parseNavLink(entryEl, links)?.let { navLinks += it }
            }
        }
        return OpdsFeed(feedTitle, entries, navLinks, nextHref)
    }

    private fun parseEntry(entryEl: Element, links: List<OpdsLink>, baseUrl: String): OpdsEntry? {
        val title = directText(entryEl, "title").orEmpty().trim().ifEmpty { "未命名" }
        val rawId = directText(entryEl, "id")?.trim().orEmpty()
            .ifEmpty { directText(entryEl, "identifier")?.trim().orEmpty() }
            .ifEmpty { links.firstOrNull { it.isAcquisition() }?.href.orEmpty() }
            .ifEmpty { "$title|${entryEl.textContent.hashCode()}" }

        val authors = mutableListOf<String>()
        for (authorEl in childElements(entryEl, "author")) {
            val name = firstDescendantText(authorEl, "name")?.trim().orEmpty()
            if (name.isNotEmpty()) {
                // Calibre 把多作者合并成 "A & B" 放在单个 author/name 里
                name.split(" & ").map { it.trim() }.filter { it.isNotEmpty() }.forEach { authors += it }
            }
        }
        if (authors.isEmpty()) {
            for (creatorEl in childElements(entryEl, "creator")) {
                creatorEl.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { authors += it }
            }
        }

        val tags = mutableListOf<String>()
        for (catEl in childElements(entryEl, "category")) {
            val value = catEl.attr("label").ifBlank { catEl.attr("term") }.trim()
            if (value.isNotEmpty()) tags += value
        }
        var series: String? = null
        var seriesIndex = 0.0
        var publisher: String? = directText(entryEl, "publisher")?.trim()?.takeIf { it.isNotEmpty() }
        val languages = childElements(entryEl, "language")
            .mapNotNull { it.textContent?.trim()?.takeIf { t -> t.isNotEmpty() } }
            .toMutableList()
        var rating = 0
        for (metaEl in childElements(entryEl, "meta")) {
            val name = metaEl.attr("name").lowercase()
            val content = metaEl.attr("content").trim()
            when {
                name == "calibre:series" || name == "series" -> if (content.isNotEmpty()) series = content
                name.contains("series") && name.contains("index") -> parseDouble(content)?.let { seriesIndex = it }
                name == "calibre:rating" || name.endsWith(":rating") ->
                    rating = parseRating(content, tenPoint = true).takeIf { it > 0 } ?: rating
                name.contains("rating") -> rating = parseRating(content, tenPoint = false).takeIf { it > 0 } ?: rating
                (name == "calibre:publisher" || name == "publisher") && content.isNotEmpty() && publisher == null ->
                    publisher = content
                (name == "calibre:language" || name == "language") && content.isNotEmpty() && languages.isEmpty() ->
                    languages += content
            }
        }

        val introLines = mutableListOf<String>()
        directElement(entryEl, "summary")?.let { summaryEl ->
            val text = extractText(summaryEl).trim()
            if (text.isNotEmpty()) introLines += text
        }
        directElement(entryEl, "content")?.let { contentEl ->
            val lines = extractText(contentEl).split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            for (line in lines) {
                val match = EXTRA_LINE.find(line)
                if (match != null) {
                    val key = match.groupValues[1].lowercase()
                    val value = match.groupValues[2].trim()
                    when {
                        key == "rating" || key == "评分" -> parseRating(value, tenPoint = true).let { if (it > 0) rating = it }
                        key == "tag" || key == "tags" || key == "标签" ->
                            value.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.forEach { tags += it }
                        key == "series" || key == "系列" -> parseSeries(value)?.let { (name, idx) ->
                            if (series.isNullOrBlank()) series = name
                            if (seriesIndex == 0.0) seriesIndex = idx
                        }
                        (key == "publisher" || key == "出版社" || key == "出版商") && publisher == null ->
                            publisher = value
                        key == "language" || key == "languages" || key == "语言" ->
                            value.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.forEach { languages += it }
                        else -> introLines += line
                    }
                } else {
                    introLines += line
                }
            }
        }

        val timestamp = directText(entryEl, "published")?.trim()?.takeIf { it.isNotEmpty() }
            ?: directText(entryEl, "updated")?.trim()?.takeIf { it.isNotEmpty() }
            ?: directText(entryEl, "date")?.trim().orEmpty()

        val coverHref = links.firstOrNull { it.rel.lowercase().let { rel -> rel.endsWith("/image") && !rel.endsWith("/thumbnail") } }?.href
            ?: links.firstOrNull { it.rel.lowercase().endsWith("/cover") }?.href
            ?: links.firstOrNull { it.rel.lowercase().endsWith("/thumbnail") }?.href

        val intro = introLines.joinToString("\n")
            .replace('\u00A0', ' ')
            .replace(HtmlWhitespace, " ")
            .replace(BlankLines, "\n")
            .trim()
            .take(MAX_INTRO_CHARS)

        return OpdsEntry(
            rawId = rawId,
            title = title,
            authors = authors.distinct(),
            series = series?.trim()?.takeIf { it.isNotEmpty() },
            seriesIndex = seriesIndex,
            tags = tags.distinct(),
            publisher = publisher,
            languages = languages.distinct(),
            rating = rating.coerceIn(0, 5),
            intro = intro,
            timestamp = timestamp,
            coverHref = coverHref,
            links = links,
        )
    }

    private fun parseNavLink(entryEl: Element, links: List<OpdsLink>): OpdsNavLink? {
        val title = directText(entryEl, "title").orEmpty().trim()
        val candidates = links.filter { link ->
            val rel = link.rel.lowercase()
            val type = link.type.lowercase()
            rel != "self" && rel != "start" && rel != "up" && rel != "search" &&
                !type.contains("opensearch") &&
                !link.href.contains("/search", ignoreCase = true) &&
                !link.href.contains("/fts", ignoreCase = true)
        }
        val picked = candidates.firstOrNull { it.rel.equals("subsection", ignoreCase = true) }
            ?: candidates.firstOrNull { it.type.contains("kind=acquisition", ignoreCase = true) }
            ?: candidates.firstOrNull { it.rel.contains("acquisition", ignoreCase = true) }
            ?: return null
        if (title.contains("search", ignoreCase = true) || title.contains("搜索") || title.contains("全文")) return null
        return OpdsNavLink(title = title, href = picked.href)
    }

    private fun parseLinks(entryEl: Element, baseUrl: String): List<OpdsLink> =
        childElements(entryEl, "link").mapNotNull { linkEl ->
            val href = linkEl.attr("href").trim()
            if (href.isEmpty()) return@mapNotNull null
            OpdsLink(
                href = resolve(baseUrl, href),
                rel = linkEl.attr("rel").trim().ifEmpty { "alternate" },
                type = linkEl.attr("type").trim(),
                size = linkEl.attr("length").trim().toLongOrNull() ?: 0L,
            )
        }

    private fun parseSeries(value: String): Pair<String, Double>? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val match = SERIES_INDEX.find(trimmed)
        if (match != null) {
            val name = trimmed.substring(0, match.range.first).trim().trimEnd('(', '（').trim()
            val idx = match.groupValues[1].toDoubleOrNull() ?: 1.0
            if (name.isNotEmpty()) return name to idx
        }
        return trimmed to 1.0
    }

    /**
     * 解析评分：★ 文本直接按星数；数字按来源区分尺度。
     * Calibre 的 calibre:rating 与 content 的 RATING:/评分: 行是 10 分制，映射到 1~5 星（与 CalibreMetadataReader 一致）；
     * 通用 OPDS 的 meta name="rating" 是 5 分制，直接取值。
     */
    private fun parseRating(raw: String, tenPoint: Boolean): Int {
        val value = raw.trim()
        if (value.isEmpty()) return 0
        val stars = value.count { it == '★' }
        if (stars > 0) return stars.coerceIn(0, 5)
        val number = parseDouble(value) ?: return 0
        if (number <= 0) return 0
        return if (tenPoint) {
            ((number + 1) / 2).toInt().coerceIn(0, 5)
        } else {
            number.toInt().coerceIn(0, 5)
        }
    }

    private fun parseDouble(value: String): Double? = value.trim().toDoubleOrNull()

    private fun extractText(element: Element): String {
        val out = StringBuilder()
        fun walk(node: Node) {
            when (node.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> out.append(node.nodeValue)
                Node.ELEMENT_NODE -> {
                    val name = localName(node)
                    if (name == "br") {
                        out.append('\n')
                        return
                    }
                    val block = name in BLOCK_TAGS
                    if (block) out.append('\n')
                    val children = node.childNodes
                    for (i in 0 until children.length) walk(children.item(i))
                    if (block) out.append('\n')
                }
            }
        }
        walk(element)
        return out.toString()
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    }

    private fun resolve(baseUrl: String, href: String): String =
        if (href.startsWith("http://") || href.startsWith("https://")) href
        else runCatching { URI.create(baseUrl).resolve(href).toString() }.getOrDefault(href)

    private fun childElements(parent: Element, name: String): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && localName(node) == name) result += node
        }
        return result
    }

    private fun directElement(parent: Element, name: String): Element? = childElements(parent, name).firstOrNull()

    private fun directText(parent: Element, name: String): String? = directElement(parent, name)?.textContent

    private fun firstDescendantText(parent: Element, name: String): String? {
        val nodes = parent.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            if (localName(node) == name) return node.textContent
        }
        return null
    }

    private fun localName(node: Node): String =
        (node.localName ?: node.nodeName.substringAfter(':')).lowercase()

    private fun Element.attr(name: String): String = getAttribute(name).orEmpty()

    private val EXTRA_LINE = Regex("""^(rating|tags?|series|publisher|languages?|评分|标签|系列|出版社|出版商|语言)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val SERIES_INDEX = Regex("""[\[【(（]\s*([0-9]+(?:\.[0-9]+)?)\s*[\]】)）]""")
    private val HtmlWhitespace = Regex("""[ \t\f]+""")
    private val BlankLines = Regex("""\n{2,}""")
    private val BLOCK_TAGS = setOf("div", "p", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre")
    private const val MAX_INTRO_CHARS = 500
}

fun OpdsLink.isAcquisition(): Boolean {
    val rel = rel.lowercase()
    return rel.contains("acquisition") && !rel.contains("sample")
}

/** 支持的 OPDS 书籍格式白名单（与 CalibreFormat.format 对齐）。 */
private val OPDS_FORMAT_WHITELIST = setOf(
    "EPUB", "PDF", "MOBI", "AZW3", "TXT", "HTML", "CBZ", "CBR", "FB2", "RTF", "DOCX",
)

/**
 * OPDS acquisition 链接的 MIME/URL → 本地格式标识；无法识别返回 null。
 * 未知 MIME 与 application/octet-stream 先按 URL 推断，绝不生成 FILE/OCTETSTREAM 等伪格式。
 */
fun opdsFormatOf(link: OpdsLink): String? {
    val mime = link.type.substringBefore(';').trim().lowercase()
    val byMime = when (mime) {
        "application/epub+zip" -> "EPUB"
        "application/pdf" -> "PDF"
        "application/x-mobipocket-ebook" -> "MOBI"
        "application/vnd.amazon.mobi8-ebook", "application/x-mobi8-ebook" -> "AZW3"
        "text/plain" -> "TXT"
        "text/html" -> "HTML"
        "application/vnd.comicbook+zip", "application/x-cbz" -> "CBZ"
        "application/vnd.comicbook-rar", "application/x-cbr" -> "CBR"
        "application/x-fictionbook+xml", "application/fb2" -> "FB2"
        "application/rtf", "text/rtf" -> "RTF"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "DOCX"
        else -> null
    }
    return byMime ?: formatFromUrl(link.href)
}

private fun formatFromUrl(href: String): String? {
    val path = runCatching { URI.create(href).path }.getOrNull() ?: return null
    val segments = path.split('/').filter { it.isNotBlank() }
    // calibre 的下载直链形如 /get/epub/123
    val getIndex = segments.indexOfLast { it.equals("get", ignoreCase = true) }
    if (getIndex >= 0 && getIndex + 1 < segments.size) {
        val candidate = segments[getIndex + 1].uppercase().filter { it.isLetterOrDigit() }
        if (candidate in OPDS_FORMAT_WHITELIST) return candidate
    }
    val last = segments.lastOrNull() ?: return null
    if (!last.contains('.')) return null
    val ext = last.substringAfterLast('.', "").uppercase().filter { it.isLetterOrDigit() }
    return ext.takeIf { it in OPDS_FORMAT_WHITELIST }
}
