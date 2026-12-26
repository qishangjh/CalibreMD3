package io.legado.app.data.repository

import io.legado.app.data.source.calibre.FixtureBlobStore
import io.legado.app.data.source.calibre.JdbcCalibreQueryRunner
import io.legado.app.data.source.calibre.testResource
import io.legado.app.domain.model.LibFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibreLibraryRepositoryTest {

    @get:Rule val temp = TemporaryFolder()

    private val sampleRoot = testResource("calibre/sample-library")

    private fun createRepository(blobs: FixtureBlobStore, cacheDir: File = temp.newFolder()) =
        CalibreLibraryRepository(
            blobs = blobs,
            cacheDir = cacheDir.absolutePath,
            openRunner = { JdbcCalibreQueryRunner(it) },
        )

    @Test
    fun `refresh then hash reuse without redundant parse`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val cacheDir = temp.newFolder()
        val repo = createRepository(blobs, cacheDir)
        try {
            val first = repo.refresh()
            assertTrue(first.updated)
            assertFalse(first.usedCachedSnapshot)
            assertEquals(8, first.bookCount)
            assertNotNull(first.dbHash)
            assertEquals("三体", repo.findBook(1)?.title)
            assertEquals(8, repo.books(LibFilter()).total)

            val second = repo.refresh()
            assertFalse(second.updated)
            assertTrue(second.usedCachedSnapshot)
            assertEquals(first.dbHash, second.dbHash)
            assertEquals(8, second.bookCount)

            val snapshots = File(cacheDir, "calibre").listFiles { f -> f.name.endsWith(".db") }
            assertEquals(1, snapshots?.size)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `network failure preserves previous bookshelf`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val repo = createRepository(blobs)
        try {
            assertTrue(repo.refresh().updated)
            blobs.fail = true
            val failed = repo.refresh()
            assertFalse(failed.updated)
            assertTrue(failed.usedCachedSnapshot)
            assertEquals(8, failed.bookCount)
            assertNotNull(failed.error)
            assertEquals(8, repo.books(LibFilter()).total)
            assertEquals("三体", repo.findBook(1)?.title)

            blobs.fail = false
            val recovered = repo.refresh()
            assertFalse(recovered.updated)
            assertTrue(recovered.usedCachedSnapshot)
            assertEquals(8, recovered.bookCount)
            assertEquals(null, recovered.error)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `corrupt metadata falls back to previous snapshot`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val repo = createRepository(blobs)
        try {
            assertTrue(repo.refresh().updated)
            blobs.overrideDbBytes = "not a sqlite database".toByteArray()
            val failed = repo.refresh()
            assertFalse(failed.updated)
            assertTrue(failed.usedCachedSnapshot)
            assertEquals(8, failed.bookCount)
            assertEquals(8, repo.books(LibFilter()).total)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `changed metadata swaps active snapshot`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val repo = createRepository(blobs)
        try {
            val first = repo.refresh()
            assertTrue(first.updated)
            blobs.overrideDbBytes = File(testResource("calibre/minimal-library"), "metadata.db").readBytes()
            val second = repo.refresh()
            assertTrue(second.updated)
            assertFalse(second.usedCachedSnapshot)
            assertEquals(1, second.bookCount)
            assertEquals(null, repo.findBook(1))
            assertEquals("精简库之书", repo.findBook(11)?.title)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `first refresh failure returns empty state without crash`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot, fail = true)
        val repo = createRepository(blobs)
        try {
            val failed = repo.refresh()
            assertFalse(failed.updated)
            assertFalse(failed.usedCachedSnapshot)
            assertEquals(0, failed.bookCount)
            assertTrue(repo.books(LibFilter()).books.isEmpty())
            assertEquals(null, repo.findBook(1))
        } finally {
            repo.close()
        }
    }

    @Test
    fun `cover returns bytes only for books with has_cover`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val repo = createRepository(blobs)
        try {
            assertTrue(repo.refresh().updated)
            val bytes = repo.cover(1)
            assertNotNull(bytes)
            assertTrue(bytes!!.isNotEmpty())
            assertNull(repo.cover(4))
            assertNull(repo.cover(9999))
        } finally {
            repo.close()
        }
    }


    @Test
    fun `restoreSnapshot reopens persisted metadata without network`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val cacheDir = temp.newFolder()
        val first = createRepository(blobs, cacheDir)
        try {
            assertFalse(first.restoreSnapshot())
            assertTrue(first.refresh().updated)
        } finally {
            first.close()
        }

        // 新实例（模拟进程重启）：不触网即可恢复书库
        val offline = FixtureBlobStore(sampleRoot, fail = true)
        val restored = createRepository(offline, cacheDir)
        try {
            assertTrue(restored.restoreSnapshot())
            assertTrue(restored.isReady())
            assertEquals(8, restored.books(LibFilter()).total)
            assertEquals("三体", restored.findBook(1)?.title)
        } finally {
            restored.close()
        }
    }

    @Test
    fun `restored snapshot keeps hash so unchanged refresh skips swap`() = runBlocking {
        val blobs = FixtureBlobStore(sampleRoot)
        val cacheDir = temp.newFolder()
        val first = createRepository(blobs, cacheDir)
        val firstHash: String
        try {
            firstHash = first.refresh().dbHash.orEmpty()
        } finally {
            first.close()
        }

        val restored = createRepository(blobs, cacheDir)
        try {
            assertTrue(restored.restoreSnapshot())
            val result = restored.refresh()
            assertFalse(result.updated)
            assertTrue(result.usedCachedSnapshot)
            assertEquals(firstHash, result.dbHash)
            assertEquals(8, result.bookCount)
            val snapshots = File(cacheDir, "calibre").listFiles { f -> f.name.endsWith(".db") }
            assertEquals(1, snapshots?.size)
        } finally {
            restored.close()
        }
    }
}
