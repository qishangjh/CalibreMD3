package io.legado.app.data.source.calibre.webdav

import io.legado.app.data.repository.CalibreLibraryRepository
import io.legado.app.data.source.calibre.JdbcCalibreQueryRunner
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
