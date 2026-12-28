package io.legado.app.data.source.calibre.webdav

import io.legado.app.data.repository.CalibreLibraryRepository
import io.legado.app.data.source.calibre.HttpAuthClient
import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.HttpTransportResponse
import io.legado.app.data.source.calibre.JdbcCalibreQueryRunner
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.PrefixedBlobStore
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.WebDavBlobStore
import io.legado.app.data.source.calibre.WebDavRemoteException
import io.legado.app.data.source.calibre.testResource
import io.legado.app.domain.gateway.BlobSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class WebDavBlobStoreTest {

    @get:Rule val temp = TemporaryFolder()

    private val sampleRoot = testResource("calibre/sample-library")

    private fun startServer(root: File): WebDavTestServer =
        WebDavTestServer(root).also { it.start() }

    @Test
    fun `list parses children and marks directories`() = runBlocking {
        val root = temp.newFolder()
        File(root, "metadata.db").writeBytes(byteArrayOf(1, 2, 3))
        File(root, "books").mkdirs()
        File(root, "books/a.epub").writeBytes(ByteArray(10))
        val server = startServer(root)
        try {
            val store = WebDavBlobStore(server.baseUrl, "user", "pass")
            val entries = store.list("")
            assertEquals(setOf("metadata.db", "books"), entries.map { it.name }.toSet())
            val db = entries.first { it.name == "metadata.db" }
            assertFalse(db.isDir)
            assertEquals(3L, db.size)
            assertEquals("cTag 应优先取 getetag", "\"etag-3\"", db.cTag)
            assertTrue(entries.first { it.name == "books" }.isDir)

            val nested = store.list("books")
            assertEquals(listOf("a.epub"), nested.map { it.name })
            assertEquals(10L, nested.first().size)

            val propfind = server.requests.first { it.method == "PROPFIND" }
            assertEquals("1", propfind.header("Depth"))
            assertEquals("user", propfind.header("Authorization")?.let { auth ->
                String(java.util.Base64.getDecoder().decode(auth.removePrefix("Basic "))).substringBefore(":")
            })
        } finally {
            server.close()
        }
    }

    @Test
    fun `paths with chinese and spaces are encoded and decoded`() = runBlocking {
        val root = temp.newFolder()
        val dir = File(root, "三体 合集").apply { mkdirs() }
        File(dir, "三体 1.epub").writeBytes("hello".toByteArray())
        val server = startServer(root)
        try {
            val store = WebDavBlobStore(server.baseUrl, "user", "pass")
            val entries = store.list("三体 合集")
            assertEquals(listOf("三体 1.epub"), entries.map { it.name })
            val content = store.open("三体 合集/三体 1.epub").readAll()
            assertEquals("hello", String(content))
            assertTrue(server.requests.any { it.path.contains("三体 合集") || it.path.contains("%E4%B8%89") })
        } finally {
            server.close()
        }
    }

    @Test
    fun `open supports range and putBytes uploads`() = runBlocking {
        val root = temp.newFolder()
        File(root, "book.epub").writeBytes("0123456789".toByteArray())
        val server = startServer(root)
        try {
            val store = WebDavBlobStore(server.baseUrl, "user", "pass")
            val part = store.open("book.epub", 2L..5L).readAll()
            assertEquals("2345", String(part))
            val get = server.requests.first { it.method == "GET" }
            assertEquals("bytes=2-5", get.header("Range"))

            store.putBytes("upload/new.bin", byteArrayOf(9, 8, 7))
            assertArrayEquals(byteArrayOf(9, 8, 7), File(root, "upload/new.bin").readBytes())
            val put = server.requests.first { it.method == "PUT" }
            assertEquals("application/octet-stream", put.header("Content-Type"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `follows same-origin redirect and keeps credentials`() = runBlocking {
        val root = temp.newFolder()
        File(root, "metadata.db").writeBytes(byteArrayOf(1))
        val server = startServer(root)
        try {
            server.redirectOnce = server.baseUrl + "/"
            val store = WebDavBlobStore(server.baseUrl, "user", "pass")
            val entries = store.list("")
            assertEquals(listOf("metadata.db"), entries.map { it.name })
            val propfinds = server.requests.filter { it.method == "PROPFIND" }
            assertEquals(2, propfinds.size)
            assertNotNull(propfinds.last().header("Authorization"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `authentication and remote failures are explicit`() = runBlocking {
        val root = temp.newFolder()
        File(root, "metadata.db").writeBytes(byteArrayOf(1))
        val server = startServer(root)
        try {
            val wrong = WebDavBlobStore(server.baseUrl, "user", "wrong")
            try {
                wrong.list("")
                fail("错误密码应抛 SourceAuthRequiredException")
            } catch (expected: SourceAuthRequiredException) {
                // expected
            }

            val store = WebDavBlobStore(server.baseUrl, "user", "pass")
            try {
                store.open("missing.epub")
                fail("不存在的文件应抛 WebDavRemoteException")
            } catch (expected: WebDavRemoteException) {
                assertEquals(404, expected.status)
            }

            server.forceStatus = 500
            try {
                store.list("")
                fail("服务端 500 应抛 WebDavRemoteException")
            } catch (expected: WebDavRemoteException) {
                assertEquals(500, expected.status)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `repository refreshes sample library through webdav with root prefix`() = runBlocking {
        val root = temp.newFolder()
        val library = File(root, "calibre").apply { mkdirs() }
        sampleRoot.copyRecursively(library, overwrite = true)
        val server = startServer(root)
        try {
            val store = PrefixedBlobStore(WebDavBlobStore(server.baseUrl, "user", "pass"), "calibre")
            val repo = CalibreLibraryRepository(
                blobs = store,
                cacheDir = temp.newFolder().absolutePath,
                openRunner = { JdbcCalibreQueryRunner(it) },
            )
            try {
                val result = repo.refresh()
                assertTrue(result.updated)
                assertEquals(8, result.bookCount)
                assertEquals("三体", repo.findBook(1)?.title)
                assertEquals(8, repo.books(io.legado.app.domain.model.LibFilter()).total)

                val book = repo.findBook(1)!!
                val epub = book.formats.first { it.format == "EPUB" }
                assertTrue(store.open(epub.relativePath).readAll().isNotEmpty())
            } finally {
                repo.close()
            }
        } finally {
            server.close()
        }
    }

    private class FakeTransport(
        private val handler: (String, String, Map<String, String>, ByteArray?) ->
            Triple<Int, Map<String, List<String>>, ByteArray>,
    ) : HttpTransport {
        data class Call(
            val method: String,
            val url: String,
            val headers: Map<String, String>,
            val body: ByteArray?,
        )

        val calls = mutableListOf<Call>()

        override suspend fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): HttpTransportResponse {
            calls += Call(method, url, headers, body)
            val (status, responseHeaders, bytes) = handler(method, url, headers, body)
            val source = object : BlobSource {
                private var offset = 0
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (this.offset >= bytes.size) return -1
                    val count = minOf(length, bytes.size - this.offset)
                    System.arraycopy(bytes, this.offset, buffer, offset, count)
                    this.offset += count
                    return count
                }

                override fun close() = Unit
            }
            return HttpTransportResponse(status, responseHeaders, source)
        }
    }

    private val emptyMultiStatus = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:"></D:multistatus>"""

    private fun authHeaderOf(call: FakeTransport.Call): String? =
        call.headers.entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value

    private fun digestParam(header: String, name: String): String? {
        val regex = Regex("""(?:^|[,\s])$name=(?:"([^"]*)"|([^,\s]+))""")
        val match = regex.find(header) ?: return null
        return match.groupValues[1].ifEmpty { match.groupValues[2] }
    }

    @Test
    fun `303 redirect switches PROPFIND to GET without body`() = runBlocking {
        val transport = FakeTransport { _, url, _, _ ->
            if (url == "https://dav.example.com/dav") {
                Triple(303, mapOf("Location" to listOf("/dav/next/")), ByteArray(0))
            } else {
                Triple(207, emptyMap(), emptyMultiStatus.toByteArray(Charsets.UTF_8))
            }
        }
        val store = WebDavBlobStore("https://dav.example.com/dav", "user", "pass", transport)
        store.list("")
        assertEquals(2, transport.calls.size)
        assertEquals("PROPFIND", transport.calls[0].method)
        assertNotNull(transport.calls[0].body)
        assertEquals("GET", transport.calls[1].method)
        assertEquals("303 重定向后必须丢弃 body", null, transport.calls[1].body)
        assertEquals("https://dav.example.com/dav/next/", transport.calls[1].url)
    }

    @Test
    fun `307 redirect keeps method and body`() = runBlocking {
        val transport = FakeTransport { _, url, _, _ ->
            if (url == "https://dav.example.com/dav") {
                Triple(307, mapOf("Location" to listOf("/dav/next/")), ByteArray(0))
            } else {
                Triple(207, emptyMap(), emptyMultiStatus.toByteArray(Charsets.UTF_8))
            }
        }
        val store = WebDavBlobStore("https://dav.example.com/dav", "user", "pass", transport)
        store.list("")
        assertEquals(2, transport.calls.size)
        assertEquals("PROPFIND", transport.calls[1].method)
        assertNotNull(transport.calls[1].body)
        assertArrayEquals(transport.calls[0].body, transport.calls[1].body)
    }

    @Test
    fun `default https port is treated as same origin and keeps authorization`() = runBlocking {
        val transport = FakeTransport { _, url, _, _ ->
            if (url == "https://dav.example.com/dav") {
                Triple(301, mapOf("Location" to listOf("https://dav.example.com:443/dav/next/")), ByteArray(0))
            } else {
                Triple(207, emptyMap(), emptyMultiStatus.toByteArray(Charsets.UTF_8))
            }
        }
        val store = WebDavBlobStore("https://dav.example.com/dav", "user", "pass", transport)
        store.list("")
        assertEquals(2, transport.calls.size)
        assertNotNull("同源（默认端口 443）重定向后仍应携带 Authorization", authHeaderOf(transport.calls[1]))
        assertEquals(authHeaderOf(transport.calls[0]), authHeaderOf(transport.calls[1]))
    }

    @Test
    fun `path segments with dot or dotdot are rejected`() = runBlocking {
        val transport = FakeTransport { _, _, _, _ -> Triple(500, emptyMap(), ByteArray(0)) }
        val store = WebDavBlobStore("https://dav.example.com/dav", "user", "pass", transport)
        for (path in listOf("../secret", "a/../b", "./x", "a\\b")) {
            try {
                store.list(path)
                fail("非法路径应被拒绝: $path")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("非法路径段"))
            }
        }
        assertTrue("非法路径不应发出请求", transport.calls.isEmpty())
    }

    @Test
    fun `digest nonce count increments for the same nonce`() = runBlocking {
        val transport = FakeTransport { _, _, headers, _ ->
            if (headers.entries.none { it.key.equals("Authorization", ignoreCase = true) }) {
                Triple(
                    401,
                    mapOf(
                        "WWW-Authenticate" to
                            listOf("""Digest realm="r", nonce="n1", qop="auth", algorithm=MD5"""),
                    ),
                    ByteArray(0),
                )
            } else {
                Triple(200, emptyMap(), "ok".toByteArray())
            }
        }
        val client = HttpAuthClient(transport, "https://host/", "user", "pass")
        client.get("https://host/a")
        client.get("https://host/b")
        assertEquals(4, transport.calls.size)
        val first = transport.calls[1].headers.values.first { it.startsWith("Digest ") }
        val second = transport.calls[3].headers.values.first { it.startsWith("Digest ") }
        assertTrue(first.contains("nc=00000001"))
        assertTrue("同一 nonce 的 nc 应递增", second.contains("nc=00000002"))
    }

    @Test
    fun `digest is preferred over basic across multiple challenge headers`() = runBlocking {
        val multiHeader = FakeTransport { _, _, headers, _ ->
            if (headers.entries.none { it.key.equals("Authorization", ignoreCase = true) }) {
                Triple(
                    401,
                    mapOf(
                        "WWW-Authenticate" to listOf(
                            """Basic realm="r"""",
                            """Digest realm="r", nonce="n1", qop="auth"""",
                        ),
                    ),
                    ByteArray(0),
                )
            } else {
                Triple(200, emptyMap(), "ok".toByteArray())
            }
        }
        val client = HttpAuthClient(multiHeader, "https://host/", "user", "pass")
        client.get("https://host/a")
        val auth = multiHeader.calls[1].headers.values.first { it.contains(" ") }
        assertTrue("同时提供 Basic 与 Digest 应选 Digest", auth.startsWith("Digest "))

        val joinedHeader = FakeTransport { _, _, headers, _ ->
            if (headers.entries.none { it.key.equals("Authorization", ignoreCase = true) }) {
                Triple(
                    401,
                    mapOf(
                        "WWW-Authenticate" to
                            listOf("""Basic realm="r", Digest realm="r", nonce="n1", qop="auth""""),
                    ),
                    ByteArray(0),
                )
            } else {
                Triple(200, emptyMap(), "ok".toByteArray())
            }
        }
        val joinedClient = HttpAuthClient(joinedHeader, "https://host/", "user", "pass")
        joinedClient.get("https://host/a")
        val joinedAuth = joinedHeader.calls[1].headers.values.first { it.contains(" ") }
        assertTrue("逗号拼接的多 challenge 也应选 Digest", joinedAuth.startsWith("Digest "))
        assertEquals("n1", digestParam(joinedAuth, "nonce"))
    }

    @Test
    fun `sha256 digest algorithm uses sha256 for response`() = runBlocking {
        val transport = FakeTransport { _, _, headers, _ ->
            if (headers.entries.none { it.key.equals("Authorization", ignoreCase = true) }) {
                Triple(
                    401,
                    mapOf(
                        "WWW-Authenticate" to
                            listOf("""Digest realm="r", nonce="abc", qop="auth", algorithm=SHA-256"""),
                    ),
                    ByteArray(0),
                )
            } else {
                Triple(200, emptyMap(), "ok".toByteArray())
            }
        }
        val client = HttpAuthClient(transport, "https://host/", "user", "pass")
        client.get("https://host/a")
        val auth = transport.calls[1].headers.values.first { it.startsWith("Digest ") }
        val nc = digestParam(auth, "nc")!!
        val cnonce = digestParam(auth, "cnonce")!!
        val sha256: (String) -> String = { value ->
            java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
        val ha1 = sha256("user:r:pass")
        val ha2 = sha256("GET:/a")
        val expected = sha256("$ha1:abc:$nc:$cnonce:auth:$ha2")
        assertEquals(64, expected.length)
        assertEquals(expected, digestParam(auth, "response"))
        assertTrue(auth.contains("algorithm=SHA-256"))
    }

    @Test
    fun `unsupported digest algorithm fails explicitly`() = runBlocking {
        val transport = FakeTransport { _, _, _, _ ->
            Triple(
                401,
                mapOf(
                    "WWW-Authenticate" to
                        listOf("""Digest realm="r", nonce="abc", qop="auth", algorithm=SHA-512-256"""),
                ),
                ByteArray(0),
            )
        }
        val client = HttpAuthClient(transport, "https://host/", "user", "pass")
        try {
            client.get("https://host/a")
            fail("未知算法应抛出异常")
        } catch (expected: LibrarySourceException) {
            assertTrue(expected.message.orEmpty().contains("不支持的 Digest 算法"))
        }
    }

    private fun BlobSource.readAll(): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        try {
            while (true) {
                val read = read(buffer, 0, buffer.size)
                if (read < 0) break
                if (read > 0) out.write(buffer, 0, read)
            }
        } finally {
            close()
        }
        return out.toByteArray()
    }
}
