package io.legado.app.data.source.calibre.opds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpdsFeedParserTest {

    @Test
    fun `parses calibre content server acquisition feed with extra metadata lines`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:dc="http://purl.org/dc/terms/">
  <id>calibre-all:title</id>
  <title>Calibre Library :: By Title</title>
  <link href="/opds/navcatalog/Otitle?offset=50" rel="next" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  <entry>
    <title>三体</title>
    <id>urn:uuid:1111</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <published>2023-05-01T00:00:00+00:00</published>
    <author><name>刘慈欣 &amp; 某作者</name></author>
    <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">RATING: ★★★★☆<br/>TAGS: 科幻, 中国<br/>SERIES: 地球往事 [2.5]<br/>第一段简介<br/>第二段简介</div></content>
    <link href="/get/epub/101" rel="http://opds-spec.org/acquisition" type="application/epub+zip" length="4096"/>
    <link href="/get/mobi/101" rel="http://opds-spec.org/acquisition" type="application/x-mobipocket-ebook" length="2048"/>
    <link href="/get/cover/101" rel="http://opds-spec.org/image" type="image/jpeg"/>
    <link href="/get/thumb/101" rel="http://opds-spec.org/image/thumbnail" type="image/jpeg"/>
    <link href="/get/epub/101?sample=1" rel="http://opds-spec.org/acquisition/sample" type="application/epub+zip"/>
  </entry>
</feed>"""
        val feed = OpdsFeedParser.parse(xml, "http://192.168.1.5:8080/opds/navcatalog/Otitle")
        assertEquals("http://192.168.1.5:8080/opds/navcatalog/Otitle?offset=50", feed.nextHref)
        assertEquals(1, feed.entries.size)
        val entry = feed.entries.single()
        assertEquals("urn:uuid:1111", entry.rawId)
        assertEquals("三体", entry.title)
        assertEquals(listOf("刘慈欣", "某作者"), entry.authors)
        assertEquals("地球往事", entry.series)
        assertEquals(2.5, entry.seriesIndex, 0.0001)
        assertEquals(listOf("科幻", "中国"), entry.tags)
        assertEquals(4, entry.rating)
        assertEquals("2023-05-01T00:00:00+00:00", entry.timestamp)
        assertTrue(entry.intro.contains("第一段简介"))
        assertTrue(entry.intro.contains("第二段简介"))
        assertFalse(entry.intro.contains("RATING"))
        assertEquals("http://192.168.1.5:8080/get/cover/101", entry.coverHref)
        val acquisition = entry.acquisitionLinks
        assertEquals(2, acquisition.size)
        assertEquals(listOf("EPUB", "MOBI"), acquisition.map(::opdsFormatOf))
        assertEquals(4096L, acquisition.first().size)
        assertEquals("http://192.168.1.5:8080/get/epub/101", acquisition.first().href)
    }

    @Test
    fun `parses generic opds entry fields and mime formats`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:dc="http://purl.org/dc/elements/1.1/">
  <title>Books</title>
  <entry>
    <title>Dune</title>
    <id>urn:uuid:3333</id>
    <author><name>Frank Herbert</name></author>
    <author><name>Brian Herbert</name></author>
    <dc:creator>Ignored</dc:creator>
    <dc:language>eng</dc:language>
    <dc:publisher>Ace</dc:publisher>
    <dc:date>1965</dc:date>
    <summary type="text">Desert planet &amp; spice.</summary>
    <category term="Sci-Fi" label="Sci-Fi"/>
    <meta name="calibre:series" content="Dune Chronicles"/>
    <meta name="calibre:series_index" content="1"/>
    <meta name="calibre:rating" content="8"/>
    <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="get/epub/103"/>
    <link rel="http://opds-spec.org/acquisition/open-access" type="application/pdf" href="https://cdn.example.com/dune.pdf"/>
    <link rel="http://opds-spec.org/image/thumbnail" href="/covers/103.jpg" type="image/jpeg"/>
  </entry>
</feed>"""
        val feed = OpdsFeedParser.parse(xml, "http://example.org/opds/catalog")
        val entry = feed.entries.single()
        assertEquals(listOf("Frank Herbert", "Brian Herbert"), entry.authors)
        assertEquals(listOf("eng"), entry.languages)
        assertEquals("Ace", entry.publisher)
        assertEquals("Dune Chronicles", entry.series)
        assertEquals(1.0, entry.seriesIndex, 0.0001)
        assertEquals(4, entry.rating)
        assertEquals("Desert planet & spice.", entry.intro)
        assertEquals(listOf("Sci-Fi"), entry.tags)
        assertEquals("1965", entry.timestamp)
        assertEquals("http://example.org/opds/get/epub/103", entry.acquisitionLinks[0].href)
        assertEquals("https://cdn.example.com/dune.pdf", entry.acquisitionLinks[1].href)
        assertEquals(listOf("EPUB", "PDF"), entry.acquisitionLinks.map(::opdsFormatOf))
        assertEquals("http://example.org/covers/103.jpg", entry.coverHref)
    }

    @Test
    fun `parses navigation feed and skips search entries`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <title>Calibre Library</title>
  <entry>
    <title>By Title</title>
    <id>urn:calibre:nav:title</id>
    <link href="/opds/navcatalog/Otitle" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
  <entry>
    <title>By Authors</title>
    <id>urn:calibre:nav:authors</id>
    <link href="/opds/navcatalog/Oauthors" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=navigation"/>
  </entry>
  <entry>
    <title>Search book contents</title>
    <id>urn:calibre:fts</id>
    <link href="/opds/fts" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
</feed>"""
        val feed = OpdsFeedParser.parse(xml, "http://192.168.1.5:8080/opds")
        assertTrue(feed.entries.isEmpty())
        assertEquals(listOf("By Title", "By Authors"), feed.navLinks.map { it.title })
        assertEquals("http://192.168.1.5:8080/opds/navcatalog/Otitle", feed.navLinks[0].href)
        assertNull(feed.nextHref)
    }

    @Test
    fun `falls back to dc identifier and parses star ratings and chinese extra keys`() {
        val xml = """<feed xmlns="http://www.w3.org/2005/Atom" xmlns:dc="http://purl.org/dc/elements/1.1/">
  <entry>
    <title>无 id 的书</title>
    <dc:identifier>calibre:book:9</dc:identifier>
    <author><name>作者甲</name></author>
    <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">评分：★★★★<br/>标签：历史、悬疑<br/>系列：某系列（3）</div></content>
    <link rel="http://opds-spec.org/acquisition" type="" href="/get/epub/9"/>
  </entry>
</feed>"""
        val feed = OpdsFeedParser.parse(xml, "http://h:8080/opds")
        val entry = feed.entries.single()
        assertEquals("calibre:book:9", entry.rawId)
        assertEquals(4, entry.rating)
        assertEquals(listOf("历史", "悬疑"), entry.tags)
        assertEquals("某系列", entry.series)
        assertEquals(3.0, entry.seriesIndex, 0.0001)
        assertEquals("EPUB", opdsFormatOf(entry.acquisitionLinks.single()))
        assertNotNull(entry.title)
    }

    @Test
    fun `unknown xml fails with library source error`() {
        try {
            OpdsFeedParser.parse("<html><body>not opds</body></html>", "http://h/opds")
        } catch (expected: io.legado.app.data.source.calibre.LibrarySourceException) {
            assertTrue(expected.message.orEmpty().contains("解析"))
            return
        }
        throw AssertionError("非 Atom 文档应抛出解析错误")
    }

    @Test
    fun `rating scale distinguishes calibre ten-point values and generic five-point meta`() {
        fun entry(id: String, meta: String = "", content: String = "") = """
  <entry>
    <title>Book $id</title>
    <id>urn:rating:$id</id>
    $meta
    ${if (content.isNotEmpty()) "<content type=\"xhtml\"><div xmlns=\"http://www.w3.org/1999/xhtml\">$content</div></content>" else ""}
    <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/get/epub/$id"/>
  </entry>"""
        val xml = "<feed xmlns=\"http://www.w3.org/2005/Atom\">" +
            entry("2", meta = "<meta name=\"calibre:rating\" content=\"2\"/>") +
            entry("4", meta = "<meta name=\"calibre:rating\" content=\"4\"/>") +
            entry("6", meta = "<meta name=\"calibre:rating\" content=\"6\"/>") +
            entry("8", meta = "<meta name=\"calibre:rating\" content=\"8\"/>") +
            entry("10", meta = "<meta name=\"calibre:rating\" content=\"10\"/>") +
            entry("line4", content = "RATING: 4<br/>TAGS: 测试") +
            entry("line8", content = "评分：8<br/>标签：测试") +
            entry("generic4", meta = "<meta name=\"rating\" content=\"4\"/>") +
            "</feed>"
        val feed = OpdsFeedParser.parse(xml, "http://h/opds")
        val ratings = feed.entries.associate { it.rawId to it.rating }
        assertEquals(1, ratings["urn:rating:2"])
        assertEquals(2, ratings["urn:rating:4"])
        assertEquals(3, ratings["urn:rating:6"])
        assertEquals(4, ratings["urn:rating:8"])
        assertEquals(5, ratings["urn:rating:10"])
        assertEquals(2, ratings["urn:rating:line4"])
        assertEquals(4, ratings["urn:rating:line8"])
        assertEquals(4, ratings["urn:rating:generic4"])
    }

    @Test
    fun `format whitelist rejects unknown mime and falls back to url inference only`() {
        fun link(type: String, href: String) = OpdsLink(href = href, rel = "http://opds-spec.org/acquisition", type = type)

        assertEquals("EPUB", opdsFormatOf(link("application/epub+zip", "http://h/download/1")))
        assertEquals("EPUB", opdsFormatOf(link("application/octet-stream", "http://h/download/book.epub")))
        assertEquals("PDF", opdsFormatOf(link("application/octet-stream", "http://h/get/pdf/123")))
        assertEquals("DOCX", opdsFormatOf(link("application/octet-stream", "http://h/books/file.docx")))
        assertNull(opdsFormatOf(link("application/octet-stream", "http://h/download/raw")))
        assertNull(opdsFormatOf(link("", "http://h/download/raw")))
        assertNull(opdsFormatOf(link("application/x-made-up", "http://h/download/blob")))
        assertNull(opdsFormatOf(link("application/octet-stream", "http://h/download/archive.zip")))

        val xml = """<feed xmlns="http://www.w3.org/2005/Atom">
  <entry>
    <title>混合格式</title>
    <id>urn:fmt:1</id>
    <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/get/epub/1"/>
    <link rel="http://opds-spec.org/acquisition" type="application/octet-stream" href="/download/book.mobi"/>
    <link rel="http://opds-spec.org/acquisition" type="application/octet-stream" href="/download/raw"/>
    <link rel="http://opds-spec.org/acquisition" type="application/x-made-up" href="/download/blob"/>
  </entry>
</feed>"""
        val entry = OpdsFeedParser.parse(xml, "http://h/opds").entries.single()
        val formats = entry.acquisitionLinks.mapNotNull(::opdsFormatOf)
        assertEquals(listOf("EPUB", "MOBI"), formats)
        assertFalse(formats.contains("FILE"))
        assertFalse(formats.contains("OCTETSTREAM"))
    }
}
