package io.legado.app.data.repository

import io.legado.app.data.source.calibre.InMemoryLibrarySecretStore
import io.legado.app.data.source.calibre.JdbcCalibreQueryRunner
import io.legado.app.data.source.calibre.OkHttpTransport
import io.legado.app.data.source.calibre.testResource
import io.legado.app.data.source.calibre.webdav.WebDavTestServer
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibreSourceRuntimeFactoryTest {

    @get:Rule val temp = TemporaryFolder()

    private val sampleRoot = testResource("calibre/sample-library")

    @Test
    fun `webdav source reads metadata, applies root path and downloads book`() = runBlocking {
        val root = temp.newFolder()
        val library = File(root, "calibre").apply { mkdirs() }
        sampleRoot.copyRecursively(library, overwrite = true)
        val server = WebDavTestServer(root).also { it.start() }
        try {
            val secrets = InMemoryLibrarySecretStore().apply { put("webdav-1", "pass") }
            val cacheDir = temp.newFolder()
            val factory = CalibreSourceRuntimeFactory(
                cacheDir = cacheDir.absolutePath,
                secrets = secrets,
                openRunner = { JdbcCalibreQueryRunner(it) },
                importer = { path -> "imported:$path" },
                oneDriveBlobs = { error("OneDrive 不应被调用") },
                webDavTransport = OkHttpTransport(),
            )
            val config = LibrarySourceConfig(
                id = "webdav-1",
                displayName = "测试库",
                type = LibrarySourceType.WEBDAV,
                rootPath = "calibre",
                baseUrl = server.baseUrl,
                username = "user",
            )
            val runtime = factory.create(config)
            try {
                val result = runtime.gateway.refresh()
                assertTrue(result.updated)
                assertEquals(8, result.bookCount)

                val page = runtime.gateway.books(LibFilter(limit = 10))
                assertEquals(8, page.total)

                val book = runtime.gateway.findBook(1)!!
                assertEquals("三体", book.title)
                val importedUrl = runtime.launcher.prepare(book)
                val file = File(importedUrl.removePrefix("imported:"))
                assertTrue(file.isFile)
                assertTrue(file.length() > 0)
                assertTrue(file.absolutePath.contains("sources/webdav-1/calibre/books"))
            } finally {
                runtime.close()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `unsupported source types fail explicitly`() = runBlocking {
        val factory = CalibreSourceRuntimeFactory(
            cacheDir = temp.newFolder().absolutePath,
            secrets = InMemoryLibrarySecretStore(),
            openRunner = { JdbcCalibreQueryRunner(it) },
            importer = { it },
            oneDriveBlobs = { error("不应调用") },
            webDavTransport = OkHttpTransport(),
        )
        val config = LibrarySourceConfig(
            id = "server-1",
            displayName = "Content Server",
            type = LibrarySourceType.CONTENT_SERVER,
            baseUrl = "http://192.168.1.2:8080",
        )
        try {
            factory.create(config)
            fail("未支持的来源应显式失败")
        } catch (expected: UnsupportedOperationException) {
            assertTrue(expected.message.orEmpty().contains("CONTENT_SERVER"))
        }
    }
}
