package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibreBookLauncherTest {

    @get:Rule val temp = TemporaryFolder()
    private val sampleRoot = testResource("calibre/sample-library")

    private fun book(id: Long) =
        CalibreMetadataReader(JdbcCalibreQueryRunner(File(sampleRoot, "metadata.db").absolutePath))
            .use { it.findBook(id)!! }

    @Test
    fun `prefers epub and reuses cached file`() = runBlocking {
        val imported = mutableListOf<String>()
        var openCount = 0
        val base = FixtureBlobStore(sampleRoot)
        val counting = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                return base.open(path, range)
            }
        }
        val launcher = CalibreBookLauncher(
            blobs = counting,
            cacheDir = temp.newFolder().absolutePath,
            importer = CalibreBookImporter { path -> imported += path; "local://$path" },
        )
        val result = launcher.prepare(book(1))
        assertEquals(1, openCount)
        assertEquals(1, imported.size)
        assertTrue(imported.first().endsWith("三体.epub"))
        assertTrue(File(imported.first()).length() > 0)
        assertEquals("local://${imported.first()}", result)

        val again = launcher.prepare(book(1))
        assertEquals("缓存命中后不应重复下载", 1, openCount)
        assertEquals("导入仍应执行以保证书架记录存在", result, again)
    }

    @Test
    fun `falls back to mobi when epub is absent`() = runBlocking {
        var imported = ""
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(sampleRoot),
            temp.newFolder().absolutePath,
            CalibreBookImporter { imported = it; it },
        )
        launcher.prepare(book(2))
        assertTrue(imported.endsWith("黑暗森林.mobi"))
    }

    @Test
    fun `throws explicit error when no supported format`() = runBlocking {
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(sampleRoot),
            temp.newFolder().absolutePath,
            CalibreBookImporter { it },
            formatPriority = listOf("EPUB", "PDF"),
        )
        try {
            launcher.prepare(book(4))
            fail("应抛出格式不支持异常")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("没有支持的阅读格式"))
        }
    }

    @Test
    fun `cleans partial file on download failure`() = runBlocking {
        val cacheDir = temp.newFolder()
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(sampleRoot, fail = true),
            cacheDir.absolutePath,
            CalibreBookImporter { it },
        )
        try {
            launcher.prepare(book(1))
            fail("应抛出下载失败")
        } catch (_: IllegalStateException) {
            val files = File(cacheDir, "calibre/books/1").listFiles().orEmpty()
            assertTrue("不应残留 .part 文件", files.none { it.name.endsWith(".part") })
        }
    }

    @Test
    fun `honours explicit preferred format and keeps both formats cached`() = runBlocking {
        val imported = mutableListOf<String>()
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(sampleRoot),
            temp.newFolder().absolutePath,
            CalibreBookImporter { path -> imported += path; path },
        )
        launcher.prepare(book(1), preferredFormat = "MOBI")
        launcher.prepare(book(1), preferredFormat = "PDF")
        launcher.prepare(book(1))
        assertTrue(imported[0].endsWith("三体.mobi"))
        assertTrue(imported[1].endsWith("三体.pdf"))
        assertTrue(imported[2].endsWith("三体.epub"))
    }
}
