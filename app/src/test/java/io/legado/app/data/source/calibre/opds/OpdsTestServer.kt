package io.legado.app.data.source.calibre.opds

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.source.calibre.HttpAuthClient
import io.legado.app.data.source.calibre.onedrive.RecordedRequest
import io.legado.app.data.source.calibre.onedrive.respond
import io.legado.app.data.source.calibre.onedrive.respondBytes
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors

enum class OpdsAuthMode { NONE, BASIC, DIGEST }

/**
 * 仿真 Calibre Content Server 的 OPDS 目录：
 * 根 /opds 是导航 feed（By Title / By Newest / By Authors / 搜索），
 * /opds/navcatalog/Otitle 是分页书籍 feed，/get/... 提供正文与封面（带 Range）。
 * 还提供 /direct/opds 作为直接返回书籍 feed 的通用 OPDS。
 */
class OpdsTestServer(
    private val authMode: OpdsAuthMode = OpdsAuthMode.NONE,
    private val username: String = "user",
    private val password: String = "pass",
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newFixedThreadPool(4)
    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
    val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    @Volatile var feedFailureStatus: Int? = null

    val files: Map<String, ByteArray> = mapOf(
        "/get/epub/101" to ByteArray(4096) { (it % 251).toByte() },
        "/get/mobi/101" to ByteArray(2048) { ((it * 3) % 256).toByte() },
        "/get/pdf/102" to ByteArray(3072) { ((it * 7) % 256).toByte() },
        "/get/epub/103" to ByteArray(5120) { ((it * 11) % 256).toByte() },
    )

    private val covers = mapOf(
        "/get/cover/101" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
        "/get/cover/102" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0xD9.toByte()),
        "/get/cover/103" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x02, 0xD9.toByte()),
    )

    private val nonce = "testnonce123"

    init {
        server.executor = pool
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (t: Throwable) {
                runCatching { exchange.sendResponseHeaders(500, -1) }
            } finally {
                exchange.close()
            }
        }
    }

    fun start() = server.start()

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val rawQuery = exchange.requestURI.rawQuery
        requests += RecordedRequest(
            method = exchange.requestMethod,
            path = path,
            query = rawQuery,
            headers = exchange.requestHeaders,
            body = byteArrayOf(),
        )
        if (!authorized(exchange, path, rawQuery)) return

        if (path.startsWith("/opds")) {
            feedFailureStatus?.let { status ->
                exchange.respond(status, "forced failure")
                return
            }
        }

        when {
            path == "/opds" -> exchange.respond(200, navFeedXml(), XML_HEADERS)
            path == "/opds/navcatalog/Otitle" -> {
                val offset = parseOffset(rawQuery)
                val ids = listOf(101, 102, 103)
                val page = ids.drop(offset).take(2)
                val next = if (offset + 2 < ids.size) "/opds/navcatalog/Otitle?offset=${offset + 2}" else null
                exchange.respond(200, acquisitionFeedXml(page.map(::bookEntryXml), next), XML_HEADERS)
            }
            path == "/opds/navcatalog/Onewest" -> {
                val ids = listOf(103, 102, 101)
                exchange.respond(200, acquisitionFeedXml(ids.map(::bookEntryXml), null), XML_HEADERS)
            }
            path == "/direct/opds" -> {
                val ids = listOf(101, 102, 103)
                exchange.respond(200, acquisitionFeedXml(ids.map(::bookEntryXml), null), XML_HEADERS)
            }
            path == "/generic/opds" -> exchange.respond(200, genericNavXml(), XML_HEADERS)
            path == "/generic/feed/a" -> {
                // 弱 feed（无 next），用来验证兜底合并与按 id 去重
                val ids = listOf(101, 102)
                exchange.respond(200, acquisitionFeedXml(ids.map(::bookEntryXml), null), XML_HEADERS)
            }
            path == "/generic/feed/b" -> {
                val ids = listOf(102, 103)
                exchange.respond(200, acquisitionFeedXml(ids.map(::bookEntryXml), null), XML_HEADERS)
            }
            path in files -> serveBytes(exchange, files.getValue(path), "application/epub+zip")
            path in covers -> serveBytes(exchange, covers.getValue(path), "image/jpeg")
            else -> exchange.respond(404, "not found")
        }
    }

    private fun serveBytes(exchange: HttpExchange, bytes: ByteArray, contentType: String) {
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=")
            val start = spec.substringBefore('-').toLongOrNull()
            val endRaw = spec.substringAfter('-', "")
            val end = if (endRaw.isEmpty()) bytes.size - 1L else endRaw.toLongOrNull()
            if (start != null && end != null && start in bytes.indices && end >= start && end < bytes.size) {
                val slice = bytes.copyOfRange(start.toInt(), end.toInt() + 1)
                exchange.respondBytes(
                    206,
                    slice,
                    mapOf(
                        "Content-Type" to contentType,
                        "Content-Range" to "bytes $start-$end/${bytes.size}",
                        "Accept-Ranges" to "bytes",
                        "Content-Length" to slice.size.toString(),
                    ),
                )
                return
            }
            exchange.respondBytes(416, ByteArray(0), mapOf("Content-Range" to "bytes */${bytes.size}"))
            return
        }
        exchange.respondBytes(
            200,
            bytes,
            mapOf(
                "Content-Type" to contentType,
                "Accept-Ranges" to "bytes",
                "Content-Length" to bytes.size.toString(),
            ),
        )
    }

    private fun parseOffset(rawQuery: String?): Int {
        if (rawQuery == null) return 0
        return URLDecoder.decode(rawQuery, "UTF-8").split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0 && part.substring(0, idx) == "offset") part.substring(idx + 1).toIntOrNull() else null
            }
            .firstOrNull() ?: 0
    }

    private fun authorized(exchange: HttpExchange, path: String, rawQuery: String?): Boolean {
        return when (authMode) {
            OpdsAuthMode.NONE -> true
            OpdsAuthMode.BASIC -> {
                val expected = "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())
                val actual = exchange.requestHeaders.getFirst("Authorization")
                if (actual == expected) true else {
                    exchange.respond(
                        401,
                        "auth required",
                        mapOf("WWW-Authenticate" to "Basic realm=\"Calibre\""),
                    )
                    false
                }
            }
            OpdsAuthMode.DIGEST -> {
                val header = exchange.requestHeaders.getFirst("Authorization")
                if (header != null && verifyDigest(header, path, rawQuery)) true else {
                    exchange.respond(
                        401,
                        "auth required",
                        mapOf(
                            "WWW-Authenticate" to
                                "Digest realm=\"Calibre\", nonce=\"$nonce\", qop=\"auth\", algorithm=MD5, opaque=\"test-opaque\"",
                        ),
                    )
                    false
                }
            }
        }
    }

    private fun verifyDigest(header: String, path: String, rawQuery: String?): Boolean {
        if (!header.startsWith("Digest ")) return false
        val params = HashMap<String, String>()
        val regex = Regex("""([A-Za-z0-9_-]+)=(?:"([^"]*)"|([^,\s]+))""")
        for (m in regex.findAll(header.removePrefix("Digest "))) {
            params[m.groupValues[1].lowercase()] = m.groupValues[2].ifEmpty { m.groupValues[3] }
        }
        if (params["username"] != username) return false
        if (params["nonce"] != nonce) return false
        val uri = if (rawQuery != null) "$path?$rawQuery" else path
        if (params["uri"] != uri) return false
        val ha1 = HttpAuthClient.md5Hex("$username:Calibre:$password")
        val ha2 = HttpAuthClient.md5Hex("GET:$uri")
        val qop = params["qop"]
        val expected = if (qop != null) {
            val nc = params["nc"] ?: return false
            val cnonce = params["cnonce"] ?: return false
            HttpAuthClient.md5Hex("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        } else {
            HttpAuthClient.md5Hex("$ha1:$nonce:$ha2")
        }
        return params["response"] == expected
    }

    private fun navFeedXml(): String = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog">
  <id>urn:calibre:main</id>
  <title>Calibre Library</title>
  <updated>2024-01-02T03:04:05+00:00</updated>
  <entry>
    <title>By Title</title>
    <id>urn:calibre:nav:title</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <link href="/opds/navcatalog/Otitle" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
  <entry>
    <title>By Newest</title>
    <id>urn:calibre:nav:newest</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <link href="/opds/navcatalog/Onewest" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
  <entry>
    <title>By Authors</title>
    <id>urn:calibre:nav:authors</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <link href="/opds/navcatalog/Oauthors" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=navigation"/>
  </entry>
  <entry>
    <title>Search book contents</title>
    <id>urn:calibre:fts</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <link href="/opds/fts" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
</feed>"""

    private fun genericNavXml(): String = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <id>urn:generic:main</id>
  <title>Generic Catalog</title>
  <entry>
    <title>按作者</title>
    <id>urn:generic:a</id>
    <link href="/generic/feed/a" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
  <entry>
    <title>按标签</title>
    <id>urn:generic:b</id>
    <link href="/generic/feed/b" rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
  </entry>
</feed>"""

    private fun acquisitionFeedXml(entries: List<String>, nextHref: String?): String {
        val next = if (nextHref != null) {
            """  <link href="$nextHref" rel="next" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>"""
        } else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog">
  <id>calibre:navcatalog:Otitle</id>
  <title>Calibre Library :: By Title</title>
  <updated>2024-01-02T03:04:05+00:00</updated>
$next
${entries.joinToString("\n")}
</feed>"""
    }

    private fun bookEntryXml(bookId: Int): String = when (bookId) {
        101 -> """  <entry>
    <title>三体</title>
    <id>urn:uuid:11111111-1111-1111-1111-111111111111</id>
    <updated>2024-01-02T03:04:05+00:00</updated>
    <published>2023-05-01T00:00:00+00:00</published>
    <author><name>刘慈欣</name></author>
    <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">RATING: ★★★★★<br/>TAGS: 科幻, 中国<br/>SERIES: 地球往事 [1]<br/>文革背景的科幻史诗。</div></content>
    <link href="/get/epub/101" rel="http://opds-spec.org/acquisition" type="application/epub+zip" length="4096"/>
    <link href="/get/mobi/101" rel="http://opds-spec.org/acquisition" type="application/x-mobipocket-ebook" length="2048"/>
    <link href="/get/cover/101" rel="http://opds-spec.org/image" type="image/jpeg"/>
    <link href="/get/cover/101" rel="http://opds-spec.org/image/thumbnail" type="image/jpeg"/>
  </entry>"""
        102 -> """  <entry>
    <title>The Left Hand of Darkness</title>
    <id>urn:uuid:22222222-2222-2222-2222-222222222222</id>
    <updated>2024-02-03T00:00:00+00:00</updated>
    <published>2022-01-01T00:00:00+00:00</published>
    <author><name>Ursula K. Le Guin</name></author>
    <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">RATING: ★★★★☆<br/>TAGS: 科幻, 经典<br/>SERIES: Hainish [4]<br/>Winter planet mission.</div></content>
    <link href="/get/pdf/102" rel="http://opds-spec.org/acquisition" type="application/pdf" length="3072"/>
    <link href="/get/cover/102" rel="http://opds-spec.org/cover" type="image/jpeg"/>
  </entry>"""
        103 -> """  <entry>
    <title>Dune</title>
    <id>urn:uuid:33333333-3333-3333-3333-333333333333</id>
    <updated>2024-03-04T00:00:00+00:00</updated>
    <published>2021-06-01T00:00:00+00:00</published>
    <author><name>Frank Herbert &amp; Brian Herbert</name></author>
    <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">RATING: ★★★★☆<br/>TAGS: 科幻<br/>SERIES: Dune [1]<br/>Desert planet &amp; spice.</div></content>
    <link href="/get/epub/103" rel="http://opds-spec.org/acquisition" type="application/epub+zip" length="5120"/>
    <link href="/get/cover/103" rel="http://opds-spec.org/image" type="image/jpeg"/>
  </entry>"""
        else -> error("unknown book $bookId")
    }

    companion object {
        private val XML_HEADERS = mapOf("Content-Type" to "application/atom+xml; charset=utf-8")
    }
}
