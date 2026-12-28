package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibreBookLauncherTest {

    @get:Rule val temp = TemporaryFolder()
    private val sampleRoot = testResource("calibre/sample-library")

    private fun book(id: Long): CalibreBook =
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

    private fun customBook(id: Long, formats: List<CalibreFormat>) = CalibreBook(
        id = id,
        title = "测试书",
        authors = listOf("作者"),
        authorSort = "作者",
        series = null,
        seriesIndex = 0.0,
        tags = emptyList(),
        publisher = null,
        languages = emptyList(),
        rating = 0,
        intro = "",
        formats = formats,
        hasCover = false,
        coverPath = null,
        path = "Author/Test",
        timestamp = "",
    )

    @Test
    fun `rejects unsafe format token without creating files outside book cache`() = runBlocking {
        val cacheDir = temp.newFolder()
        var openCount = 0
        val base = FixtureBlobStore(sampleRoot)
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                return base.open(path, range)
            }
        }
        val launcher = CalibreBookLauncher(
            blobs,
            cacheDir.absolutePath,
            CalibreBookImporter { path -> path },
        )
        val malicious = customBook(
            1,
            listOf(
                CalibreFormat(
                    format = "/../../../escape",
                    name = "book",
                    size = 10,
                    relativePath = "book.epub",
                ),
            ),
        )
        try {
            launcher.prepare(malicious, preferredFormat = "/../../../escape")
            fail("非法格式应被拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("非法格式"))
        }
        assertEquals("非法格式不应触发下载", 0, openCount)
        assertFalse(File(cacheDir, "calibre/books/1").exists())
        assertFalse(File(cacheDir.parentFile, "escape.part").exists())
        assertFalse(File(cacheDir.parentFile, "escape").exists())
    }

    @Test
    fun `downloads and imports valid format token`() = runBlocking {
        var imported = ""
        val cacheDir = temp.newFolder()
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(sampleRoot),
            cacheDir.absolutePath,
            CalibreBookImporter { imported = it; it },
        )
        val book = customBook(
            1,
            listOf(
                CalibreFormat(
                    format = "EPUB",
                    name = "三体",
                    size = File(sampleRoot, "Liu Cixin/Three Body (1)/三体.epub").length(),
                    relativePath = "Liu Cixin/Three Body (1)/三体.epub",
                ),
            ),
        )
        val result = launcher.prepare(book)
        assertEquals(imported, result)
        assertTrue(File(result).isFile)
        assertTrue(result.endsWith("calibre/books/1/三体.epub"))
    }

    @Test
    fun `redownloads when cached file size differs from remote format size`() = runBlocking {
        val remoteRoot = temp.newFolder()
        val remoteFile = File(remoteRoot, "book.epub").apply { writeBytes("abcd".toByteArray()) }
        var openCount = 0
        val base = FixtureBlobStore(remoteRoot)
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                return base.open(path, range)
            }
        }
        val cacheDir = temp.newFolder()
        val launcher = CalibreBookLauncher(blobs, cacheDir.absolutePath, CalibreBookImporter { it })
        fun bookWithSize(size: Long) = customBook(
            1,
            listOf(CalibreFormat(format = "EPUB", name = "book", size = size, relativePath = "book.epub")),
        )

        val first = File(launcher.prepare(bookWithSize(4L)))
        assertEquals(4L, first.length())
        assertEquals(1, openCount)

        // 远端内容变化：大小与缓存不一致应重新下载
        remoteFile.writeBytes("abcdefgh".toByteArray())
        val second = File(launcher.prepare(bookWithSize(8L)))
        assertEquals("大小不一致应重新下载", 2, openCount)
        assertEquals(8L, second.length())
        assertEquals("abcdefgh", second.readText())

        // 大小一致时命中缓存，不再下载
        launcher.prepare(bookWithSize(8L))
        assertEquals("大小一致应命中缓存", 2, openCount)
        assertEquals("不应残留临时文件", emptyList<String>(), File(cacheDir, "calibre/books/1").list()!!.filter { it.endsWith(".part") })
    }

    @Test
    fun `rejects download whose size differs from metadata and leaves no target or part files`() = runBlocking {
        val remoteRoot = temp.newFolder()
        File(remoteRoot, "book.epub").writeBytes("abcd".toByteArray())
        val cacheDir = temp.newFolder()
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(remoteRoot),
            cacheDir.absolutePath,
            CalibreBookImporter { it },
        )
        val staleSize = customBook(
            1,
            listOf(CalibreFormat(format = "EPUB", name = "book", size = 99L, relativePath = "book.epub")),
        )
        try {
            launcher.prepare(staleSize)
            fail("下载大小与元数据不一致应失败")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("正文大小校验失败"))
        }
        val files = File(cacheDir, "calibre/books/1").list().orEmpty()
        assertTrue("不应留下目标文件", files.none { it == "book.epub" })
        assertTrue("不应留下 .part", files.none { it.endsWith(".part") })
    }

    @Test
    fun `skips size check when metadata size is unknown`() = runBlocking {
        val remoteRoot = temp.newFolder()
        File(remoteRoot, "book.epub").writeBytes("abcd".toByteArray())
        val launcher = CalibreBookLauncher(
            FixtureBlobStore(remoteRoot),
            temp.newFolder().absolutePath,
            CalibreBookImporter { it },
        )
        val unknownSize = customBook(
            1,
            listOf(CalibreFormat(format = "EPUB", name = "book", size = 0L, relativePath = "book.epub")),
        )
        val result = File(launcher.prepare(unknownSize))
        assertEquals(4L, result.length())
        assertEquals("abcd", result.readText())
    }
}
