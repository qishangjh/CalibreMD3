package io.legado.app.data.source.calibre.opds

import io.legado.app.data.repository.CalibreSourceRuntimeFactory
import io.legado.app.data.repository.contentServerEntryUrl
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.InMemoryLibrarySecretStore
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.OkHttpTransport
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibSort
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OpdsLibraryGatewayTest {

    @get:Rule val temp = TemporaryFolder()

    private fun client(server: OpdsTestServer, password: String = "pass") =
        OpdsClient(OkHttpTransport(), server.baseUrl, "user", password)

    private suspend fun OpdsLibraryGateway.bookByTitle(title: String) =
        books(LibFilter(query = title, limit = 20)).books.first { it.title == title }

    @Test
    fun `content server root discovers all books feed, paginates and keeps snapshot on failure`() = runBlocking {
        val server = OpdsTestServer().also { it.start() }
        try {
            val gateway = OpdsLibraryGateway(client(server), server.baseUrl + "/opds")
            val result = gateway.refresh()
            assertNull(result.error)
            assertTrue(result.updated)
            assertFalse(result.usedCachedSnapshot)
            assertEquals(3, result.bookCount)
            assertEquals(64, result.dbHash.length)

            val paths = server.requests.map { it.path }
            assertTrue(paths.contains("/opds"))
            assertTrue(paths.contains("/opds/navcatalog/Otitle"))
            assertTrue(paths.contains("/opds/navcatalog/Otitle"))
            assertTrue(server.requests.any { it.path == "/opds/navcatalog/Otitle" && it.query == "offset=2" })
            // 只走“全部图书”feed，不应抓作者分类、全文搜索或重复抓 By Newest
            assertFalse(paths.contains("/opds/navcatalog/Oauthors"))
            assertFalse(paths.contains("/opds/fts"))
            assertFalse(paths.contains("/opds/navcatalog/Onewest"))

            val page = gateway.books(LibFilter())
            assertEquals(3, page.total)
            assertEquals(listOf("Dune", "The Left Hand of Darkness", "三体"), page.books.map { it.title })

            val santi = gateway.bookByTitle("三体")
            assertEquals(listOf("刘慈欣"), santi.authors)
            assertEquals("地球往事", santi.series)
            assertEquals(1.0, santi.seriesIndex, 0.0001)
            assertEquals(listOf("科幻", "中国"), santi.tags)
            assertEquals(5, santi.rating)
            assertEquals("2023-05-01T00:00:00+00:00", santi.timestamp)
            assertTrue(santi.intro.contains("文革背景的科幻史诗"))
            assertTrue(santi.hasCover)
            assertEquals(server.baseUrl + "/get/cover/101", santi.coverPath)
            assertEquals(listOf("EPUB", "MOBI"), santi.formats.map { it.format })
            assertEquals(server.baseUrl + "/get/epub/101", santi.formats.first().relativePath)
            assertEquals(4096L, santi.formats.first().size)

            val dune = gateway.bookByTitle("Dune")
            assertEquals(listOf("Frank Herbert", "Brian Herbert"), dune.authors)
            assertEquals(4, dune.rating)
            assertEquals("Dune", dune.series)

            val facets = gateway.facets()
            assertEquals(
                listOf("Brian Herbert", "Frank Herbert", "Ursula K. Le Guin", "刘慈欣"),
                facets.authors,
            )
            assertEquals(listOf("Dune", "Hainish", "地球往事"), facets.series)
            assertEquals(listOf("中国", "科幻", "经典"), facets.tags)
            assertEquals(listOf("EPUB", "MOBI", "PDF"), facets.formats)
            assertTrue(facets.publishers.isEmpty())
            assertTrue(facets.languages.isEmpty())

            // 过滤与排序
            assertEquals(1, gateway.books(LibFilter(query = "刘慈欣")).total)
            assertEquals(1, gateway.books(LibFilter(query = "科幻 中国")).total)
            assertEquals(1, gateway.books(LibFilter(author = "ursula k. le guin")).total)
            assertEquals(1, gateway.books(LibFilter(series = "Hainish")).total)
            assertEquals(1, gateway.books(LibFilter(tag = "经典")).total)
            assertEquals(1, gateway.books(LibFilter(format = "MOBI")).total)
            assertEquals(3, gateway.books(LibFilter(minStars = 4)).total)
            assertEquals(1, gateway.books(LibFilter(minStars = 5)).total)
            assertEquals("三体", gateway.books(LibFilter(sort = LibSort.RATING, descending = true)).books.first().title)
            assertEquals("三体", gateway.books(LibFilter(sort = LibSort.TIMESTAMP, descending = true)).books.first().title)
            assertEquals("Dune", gateway.books(LibFilter(sort = LibSort.SERIES)).books.first().title)
            assertEquals(
                listOf("The Left Hand of Darkness"),
                gateway.books(LibFilter(offset = 1, limit = 1)).books.map { it.title },
            )
            assertEquals(3, gateway.books(LibFilter(limit = 200)).total)

            val byId = gateway.findBook(santi.id)
            assertNotNull(byId)
            assertEquals("三体", byId!!.title)

            // 下载：默认 EPUB 优先，命中缓存后不再重复请求
            val launcher = CalibreBookLauncher(
                OpdsLinkBlobStore(client(server)),
                temp.newFolder("cache").absolutePath,
                { path -> path },
            )
            val file = File(launcher.prepare(santi))
            assertTrue(file.isFile)
            assertArrayEquals(server.files.getValue("/get/epub/101"), file.readBytes())
            assertTrue(file.absolutePath.contains("calibre/books/${santi.id}"))
            assertTrue(file.name.endsWith(".epub"))
            val downloadCount = server.requests.count { it.path == "/get/epub/101" }
            launcher.prepare(santi)
            assertEquals(downloadCount, server.requests.count { it.path == "/get/epub/101" })

            // Range 下载
            val rangeSource = client(server).open(server.baseUrl + "/get/epub/101", 0L..9L)
            val buffer = ByteArray(10)
            assertEquals(10, rangeSource.read(buffer, 0, 10))
            rangeSource.close()
            assertArrayEquals(server.files.getValue("/get/epub/101").copyOfRange(0, 10), buffer)
            assertEquals(
                "bytes=0-9",
                server.requests.last { it.path == "/get/epub/101" && it.headers["Range"] != null }
                    .headers.entries.first { it.key.equals("Range", true) }.value.first(),
            )

            // 再次刷新内容未变
            val second = gateway.refresh()
            assertNull(second.error)
            assertFalse(second.updated)
            assertEquals(3, second.bookCount)

            // 刷新失败保留旧快照
            server.feedFailureStatus = 500
            val failed = gateway.refresh()
            assertNotNull(failed.error)
            assertFalse(failed.updated)
            assertTrue(failed.usedCachedSnapshot)
            assertEquals(3, failed.bookCount)
            assertEquals(3, gateway.books(LibFilter()).total)
            server.feedFailureStatus = null
        } finally {
            server.close()
        }
    }

    @Test
    fun `direct opds feed and generic navigation merge with dedup`() = runBlocking {
        val server = OpdsTestServer().also { it.start() }
        try {
            val direct = OpdsLibraryGateway(client(server), server.baseUrl + "/direct/opds")
            assertNull(direct.refresh().error)
            assertEquals(3, direct.books(LibFilter()).total)

            val generic = OpdsLibraryGateway(client(server), server.baseUrl + "/generic/opds")
            val result = generic.refresh()
            assertNull(result.error)
            assertEquals(3, result.bookCount)
            val paths = server.requests.map { it.path }
            assertTrue(paths.contains("/generic/feed/a"))
            assertTrue(paths.contains("/generic/feed/b"))
            assertEquals(listOf("Dune", "The Left Hand of Darkness", "三体"), generic.books(LibFilter()).books.map { it.title })
        } finally {
            server.close()
        }
    }

    @Test
    fun `digest auth is used for feeds and downloads and wrong password fails explicitly`() = runBlocking {
        val server = OpdsTestServer(authMode = OpdsAuthMode.DIGEST).also { it.start() }
        try {
            val good = client(server)
            val gateway = OpdsLibraryGateway(good, server.baseUrl + "/opds")
            assertNull(gateway.refresh().error)
            assertEquals(3, gateway.books(LibFilter()).total)

            val download = good.open(server.baseUrl + "/get/epub/103", null)
            val bytes = readAll(download)
            assertArrayEquals(server.files.getValue("/get/epub/103"), bytes)

            val authHeaders = server.requests.mapNotNull { req ->
                req.headers.entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.firstOrNull()
            }
            assertTrue(authHeaders.isNotEmpty())
            val digest = authHeaders.first()
            assertTrue(digest.startsWith("Digest "))
            assertTrue(digest.contains("username=\"user\""))
            assertTrue(digest.contains("qop=auth"))
            assertTrue(digest.contains("nc=00000001"))
            assertTrue(digest.contains("opaque=\"test-opaque\""))
            // 首个请求匿名探测，收到 401 后才带认证重试
            assertEquals(null, server.requests.first().headers.entries.firstOrNull { it.key.equals("Authorization", true) })

            val bad = client(server, password = "wrong")
            try {
                bad.fetchFeed(server.baseUrl + "/opds")
                fail("错误密码应触发认证异常")
            } catch (expected: SourceAuthRequiredException) {
                // expected
            }
            try {
                bad.open(server.baseUrl + "/get/epub/101", null)
                fail("错误密码下载应触发认证异常")
            } catch (expected: SourceAuthRequiredException) {
                // expected
            }
            val badGateway = OpdsLibraryGateway(bad, server.baseUrl + "/opds")
            try {
                badGateway.refresh()
                fail("认证失败应向上抛出 SourceAuthRequiredException")
            } catch (expected: SourceAuthRequiredException) {
                assertTrue(expected.message.orEmpty().contains("认证失败"))
            }
            assertEquals(0, badGateway.books(LibFilter()).total)
        } finally {
            server.close()
        }
    }

    @Test
    fun `basic auth works for opds feeds`() = runBlocking {
        val server = OpdsTestServer(authMode = OpdsAuthMode.BASIC).also { it.start() }
        try {
            val gateway = OpdsLibraryGateway(client(server), server.baseUrl + "/opds")
            assertNull(gateway.refresh().error)
            assertEquals(3, gateway.books(LibFilter()).total)
            val authHeaders = server.requests.mapNotNull { req ->
                req.headers.entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.firstOrNull()
            }
            assertTrue(authHeaders.any { it.startsWith("Basic ") })
        } finally {
            server.close()
        }
    }

    @Test
    fun `runtime factory wires content server and opds sources end to end`() = runBlocking {
        val server = OpdsTestServer().also { it.start() }
        try {
            val secrets = InMemoryLibrarySecretStore().apply { put("cs-1", "pass") }
            val factory = CalibreSourceRuntimeFactory(
                cacheDir = temp.newFolder().absolutePath,
                secrets = secrets,
                openRunner = { error("协议来源不应打开 SQLite") },
                importer = { path -> "imported:$path" },
                oneDriveBlobs = { error("不应调用 OneDrive") },
                webDavTransport = OkHttpTransport(),
            )
            val cs = factory.create(
                LibrarySourceConfig(
                    id = "cs-1",
                    displayName = "桌面 Calibre",
                    type = LibrarySourceType.CONTENT_SERVER,
                    baseUrl = server.baseUrl + "/",
                    username = "user",
                ),
            )
            try {
                val result = cs.gateway.refresh()
                assertNull(result.error)
                assertEquals(3, result.bookCount)
                val book = cs.gateway.books(LibFilter(query = "Dune")).books.single()
                val path = cs.launcher.prepare(book).removePrefix("imported:")
                assertArrayEquals(server.files.getValue("/get/epub/103"), File(path).readBytes())
                assertTrue(path.contains("sources/cs-1/calibre/books"))
            } finally {
                cs.close()
            }

            val opds = factory.create(
                LibrarySourceConfig(
                    id = "opds-1",
                    displayName = "OPDS",
                    type = LibrarySourceType.OPDS,
                    baseUrl = server.baseUrl + "/direct/opds",
                ),
            )
            assertEquals(3, opds.gateway.refresh().bookCount)
            opds.close()
        } finally {
            server.close()
        }
    }

    @Test
    fun `content server entry url helper handles base and prefixed urls`() {
        assertEquals("http://192.168.1.5:8080/opds", contentServerEntryUrl("http://192.168.1.5:8080/"))
        assertEquals("http://192.168.1.5:8080/opds", contentServerEntryUrl("http://192.168.1.5:8080"))
        assertEquals("http://h:8080/calibre/opds", contentServerEntryUrl("http://h:8080/calibre"))
        assertEquals("http://h:8080/opds", contentServerEntryUrl("http://h:8080/opds"))
    }

    @Test
    fun `invalid feed response is reported as sync error`() = runBlocking {
        val server = OpdsTestServer().also { it.start() }
        try {
            val gateway = OpdsLibraryGateway(client(server), server.baseUrl + "/missing")
            val result = gateway.refresh()
            assertNotNull(result.error)
            assertEquals(0, result.bookCount)
            try {
                OpdsFeedParser.parse("<html/>", server.baseUrl)
                fail("非 Atom 响应应解析失败")
            } catch (expected: LibrarySourceException) {
                assertTrue(expected.message.orEmpty().contains("Atom"))
            }
        } finally {
            server.close()
        }
    }

    private fun readAll(source: io.legado.app.domain.gateway.BlobSource): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        try {
            while (true) {
                val read = source.read(buffer, 0, buffer.size)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
        } finally {
            source.close()
        }
        return out.toByteArray()
    }

    @Test
    fun `cover follows entry cover href and returns null when missing`() = runBlocking {
        val server = OpdsTestServer().also { it.start() }
        try {
            val gateway = OpdsLibraryGateway(client(server), server.baseUrl + "/opds")
            gateway.refresh()
            val santi = gateway.bookByTitle("三体")
            val expected = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            assertArrayEquals(expected, gateway.cover(santi.id))
            assertNull(gateway.cover(-1))
        } finally {
            server.close()
        }
    }

    @Test
    fun `refresh propagates auth failures but keeps server errors as sync error`() = runBlocking {
        val server = OpdsTestServer(authMode = OpdsAuthMode.BASIC).also { it.start() }
        try {
            val bad = client(server, password = "wrong")
            val gateway = OpdsLibraryGateway(bad, server.baseUrl + "/opds")
            try {
                gateway.refresh()
                fail("BASIC 401 应抛出 SourceAuthRequiredException")
            } catch (expected: SourceAuthRequiredException) {
                assertTrue(expected.message.orEmpty().contains("认证失败"))
            }

            val good = OpdsLibraryGateway(client(server), server.baseUrl + "/opds")
            server.feedFailureStatus = 500
            val failed = good.refresh()
            assertNotNull("普通 500 仍应转为 CalibreSyncResult.error", failed.error)
            assertFalse(failed.updated)
            assertFalse(failed.usedCachedSnapshot)
            assertEquals(0, failed.bookCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `empty opds library refreshes successfully with zero books`() = runBlocking {
        val nav = """<feed xmlns="http://www.w3.org/2005/Atom">
  <id>urn:root</id>
  <title>Empty Library</title>
  <link rel="http://opds-spec.org/crawlable" type="application/atom+xml;profile=opds-catalog" href="/nav/otitle" title="By Title"/>
</feed>"""
        val empty = """<feed xmlns="http://www.w3.org/2005/Atom">
  <id>urn:all</id>
  <title>All Books</title>
</feed>"""
        withStaticServer(mapOf("/opds" to nav, "/nav/otitle" to empty)) { baseUrl ->
            val gateway = OpdsLibraryGateway(OpdsClient(OkHttpTransport(), baseUrl, "", ""), "$baseUrl/opds")
            val result = gateway.refresh()
            assertNull("空书库不应报错", result.error)
            assertTrue(result.updated)
            assertEquals(0, result.bookCount)
            assertFalse(result.usedCachedSnapshot)
            assertTrue("空书库也应视为已就绪", gateway.isReady())
            val page = gateway.books(LibFilter())
            assertEquals(0, page.total)
            assertTrue(page.books.isEmpty())
            assertTrue(gateway.facets().authors.isEmpty())

            val second = gateway.refresh()
            assertNull(second.error)
            assertFalse("空书库重复刷新不应标记为有更新", second.updated)
            assertEquals(0, second.bookCount)
        }
    }

    @Test
    fun `crawl marks truncated when entries exceed max entries`() = runBlocking {
        val feed = acquisitionFeedOf(3)
        withStaticServer(mapOf("/all" to feed)) { baseUrl ->
            val limited = OpdsLibraryGateway(
                OpdsClient(OkHttpTransport(), baseUrl, "", ""),
                "$baseUrl/all",
                maxEntries = 2,
            )
            val truncated = limited.refresh()
            assertNull(truncated.error)
            assertTrue("超过条目上限应标记截断", truncated.truncated)
            assertEquals(2, truncated.bookCount)
            assertEquals(2, limited.books(LibFilter()).total)

            val full = OpdsLibraryGateway(
                OpdsClient(OkHttpTransport(), baseUrl, "", ""),
                "$baseUrl/all",
            )
            val normal = full.refresh()
            assertNull(normal.error)
            assertFalse("未超过上限不应标记截断", normal.truncated)
            assertEquals(3, normal.bookCount)
        }
    }

    private fun acquisitionFeedOf(count: Int): String = buildString {
        append("""<feed xmlns="http://www.w3.org/2005/Atom"><id>urn:all</id><title>All Books</title>""")
        for (i in 1..count) {
            append(
                """<entry><title>Book $i</title><id>urn:book:$i</id>
  <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/get/epub/$i"/></entry>""",
            )
        }
        append("</feed>")
    }

    private suspend fun withStaticServer(routes: Map<String, String>, block: suspend (String) -> Unit) {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        routes.forEach { (path, body) ->
            server.createContext(path) { exchange ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/atom+xml")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `gateway keeps only whitelisted formats and retains books without formats`() = runBlocking {
        val feed = """<feed xmlns="http://www.w3.org/2005/Atom">
  <entry>
    <title>混合格式书</title>
    <id>urn:mix:1</id>
    <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/get/epub/1"/>
    <link rel="http://opds-spec.org/acquisition" type="application/octet-stream" href="/download/book.mobi"/>
    <link rel="http://opds-spec.org/acquisition" type="application/octet-stream" href="/download/raw"/>
    <link rel="http://opds-spec.org/acquisition" type="" href="/get/pdf/2"/>
    <link rel="http://opds-spec.org/acquisition" type="application/x-made-up" href="/download/blob"/>
  </entry>
  <entry>
    <title>无可用格式</title>
    <id>urn:mix:2</id>
    <link rel="http://opds-spec.org/acquisition" type="application/octet-stream" href="/download/raw"/>
  </entry>
</feed>"""
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/feed") { exchange ->
            val bytes = feed.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/atom+xml")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val gateway = OpdsLibraryGateway(OpdsClient(OkHttpTransport(), baseUrl, "", ""), "$baseUrl/feed")
            val result = gateway.refresh()
            assertNull(result.error)
            assertEquals(2, result.bookCount)
            val mixed = gateway.books(LibFilter(query = "混合格式书")).books.single()
            assertEquals(listOf("EPUB", "MOBI", "PDF"), mixed.formats.map { it.format })
            assertTrue(mixed.formats.none { it.format == "FILE" || it.format == "OCTETSTREAM" })
            val empty = gateway.books(LibFilter(query = "无可用格式")).books.single()
            assertTrue(empty.formats.isEmpty())
            assertFalse(gateway.facets().formats.any { it == "FILE" || it == "OCTETSTREAM" })
        } finally {
            server.stop(0)
        }
    }
}
