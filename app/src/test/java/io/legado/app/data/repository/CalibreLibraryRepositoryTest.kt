package io.legado.app.data.repository

import io.legado.app.data.source.calibre.CalibreQueryRunner
import io.legado.app.data.source.calibre.CalibreResultSet
import io.legado.app.data.source.calibre.FixtureBlobStore
import io.legado.app.data.source.calibre.JdbcCalibreQueryRunner
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.WebDavRemoteException
import io.legado.app.data.source.calibre.testResource
import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.BlobEntry
import io.legado.app.domain.model.CalibreSyncResult
import io.legado.app.domain.model.LibFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CalibreLibraryRepositoryTest {

    @get:Rule val temp = TemporaryFolder()

    private val sampleRoot = testResource("calibre/sample-library")

    private fun createRepository(
        blobs: BlobStore,
        cacheDir: File = temp.newFolder(),
        openRunner: (String) -> CalibreQueryRunner = { JdbcCalibreQueryRunner(it) },
    ) = CalibreLibraryRepository(
        blobs = blobs,
        cacheDir = cacheDir.absolutePath,
        openRunner = openRunner,
    )

    /** 可暂停 query 的闸门，用于验证查询与快照切换/关闭的并发行为。 */
    private class QueryGate {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var armed = false
        @Volatile var closeCalls = 0
        @Volatile var queryInFlight = false
        @Volatile var closedDuringQuery = false
    }

    /** 只暂停第 gatedIndex 个 reader 的 SQL，避免刷新时新建 reader 也被卡住。 */
    private fun gatedOpenRunner(gate: QueryGate, gatedIndex: Int = 0): (String) -> CalibreQueryRunner {
        var index = 0
        return { path ->
            val myIndex = index++
            val delegate = JdbcCalibreQueryRunner(path)
            object : CalibreQueryRunner {
                override fun query(sql: String, args: List<Any?>): CalibreResultSet {
                    if (myIndex == gatedIndex && gate.armed && sql.contains("SELECT b.id")) {
                        gate.queryInFlight = true
                        gate.started.countDown()
                        gate.release.await(5, TimeUnit.SECONDS)
                        gate.queryInFlight = false
                    }
                    return delegate.query(sql, args)
                }

                override fun close() {
                    if (myIndex == gatedIndex) {
                        gate.closeCalls++
                        if (gate.queryInFlight) gate.closedDuringQuery = true
                    }
                    delegate.close()
                }
            }
        }
    }

    /** 给 metadata.db 条目注入可控 cTag，并统计 open 次数。 */
    private class CountingBlobStore(
        private val base: BlobStore,
        var cTag: String? = null,
    ) : BlobStore by base {
        var openCount = 0

        override suspend fun list(path: String): List<BlobEntry> =
            base.list(path).map { if (it.name == "metadata.db") it.copy(cTag = cTag) else it }

        override suspend fun open(path: String, range: LongRange?): BlobSource {
            openCount++
            return base.open(path, range)
        }
    }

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
    fun `cover maps not found to null and propagates other failures`() = runBlocking {
        // 404（远端缺 cover.jpg）→ null，loader 可记 missing 避免反复请求
        val base = FixtureBlobStore(sampleRoot)
        val notFoundBlobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                if (path.endsWith("cover.jpg")) throw WebDavRemoteException(404, "远端文件不存在: $path")
                return base.open(path, range)
            }
        }
        val repo = createRepository(notFoundBlobs)
        try {
            assertTrue(repo.refresh().updated)
            assertNull("404 应视为确认无封面", repo.cover(1))
            assertNull(repo.cover(1, "Liu Cixin/Three Body (1)/cover.jpg"))
            assertNull(repo.cover(4))
        } finally {
            repo.close()
        }

        // 显式 coverPath 可跳过元数据查询；非 404 失败向上抛，调用方不写 missing
        val blobs = FixtureBlobStore(sampleRoot)
        val repo2 = createRepository(blobs)
        try {
            assertTrue(repo2.refresh().updated)
            assertNotNull(repo2.cover(1, "Liu Cixin/Three Body (1)/cover.jpg"))
            blobs.fail = true
            assertNull(repo2.cover(4))
            try {
                repo2.cover(1)
                fail("非 404 读取失败应抛出异常")
            } catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("模拟网络中断"))
            }
        } finally {
            repo2.close()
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
    fun `unchanged cTag and size skips metadata download`() = runBlocking {
        val blobs = CountingBlobStore(FixtureBlobStore(sampleRoot), cTag = "v1")
        val repo = createRepository(blobs)
        try {
            val first = repo.refresh()
            assertTrue(first.updated)
            assertEquals(1, blobs.openCount)

            val second = repo.refresh()
            assertFalse(second.updated)
            assertTrue(second.usedCachedSnapshot)
            assertEquals("cTag 与 size 未变化时不应重新下载 metadata.db", 1, blobs.openCount)
            assertEquals(8, second.bookCount)
            assertEquals(first.dbHash, second.dbHash)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `restored fingerprint skips download after restart`() = runBlocking {
        val blobs = CountingBlobStore(FixtureBlobStore(sampleRoot), cTag = "v1")
        val cacheDir = temp.newFolder()
        val first = createRepository(blobs, cacheDir)
        try {
            assertTrue(first.refresh().updated)
            assertEquals(1, blobs.openCount)
        } finally {
            first.close()
        }

        val reopened = createRepository(blobs, cacheDir)
        try {
            assertTrue(reopened.restoreSnapshot())
            val result = reopened.refresh()
            assertFalse(result.updated)
            assertTrue(result.usedCachedSnapshot)
            assertEquals("重启后指纹仍应命中，不重新下载", 1, blobs.openCount)
            assertEquals(8, result.bookCount)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `cTag change downloads and updates fingerprint`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val blobs = CountingBlobStore(base, cTag = "v1")
        val cacheDir = temp.newFolder()
        val repo = createRepository(blobs, cacheDir)
        try {
            assertTrue(repo.refresh().updated)
            assertEquals(1, blobs.openCount)

            blobs.cTag = "v2"
            base.overrideDbBytes = File(testResource("calibre/minimal-library"), "metadata.db").readBytes()
            val second = repo.refresh()
            assertTrue(second.updated)
            assertEquals(2, blobs.openCount)
            assertEquals(1, second.bookCount)
            assertEquals("精简库之书", repo.findBook(11)?.title)
            val hashText = File(cacheDir, "calibre/metadata.hash").readText()
            assertTrue("新指纹应写入 metadata.hash: $hashText", hashText.contains("v2"))

            val third = repo.refresh()
            assertFalse(third.updated)
            assertEquals("指纹更新后再次刷新不再下载", 2, blobs.openCount)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `list failure falls back to full download`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        var openCount = 0
        val blobs = object : BlobStore by base {
            override suspend fun list(path: String): List<BlobEntry> =
                throw UnsupportedOperationException("不支持列目录")

            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                return base.open(path, range)
            }
        }
        val repo = createRepository(blobs)
        try {
            val first = repo.refresh()
            assertTrue(first.updated)
            assertNull(first.error)
            assertEquals(1, openCount)

            val second = repo.refresh()
            assertFalse(second.updated)
            assertNull(second.error)
            assertEquals("探测失败应退回完整下载", 2, openCount)
            assertEquals(8, repo.books(LibFilter()).total)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `missing cTag falls back to full download`() = runBlocking {
        val blobs = CountingBlobStore(FixtureBlobStore(sampleRoot), cTag = null)
        val repo = createRepository(blobs)
        try {
            assertTrue(repo.refresh().updated)
            val second = repo.refresh()
            assertFalse(second.updated)
            assertEquals("无 cTag 视为不可判，应完整下载", 2, blobs.openCount)
            assertEquals(8, second.bookCount)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `legacy single line hash file still restores snapshot`() = runBlocking {
        val cacheDir = temp.newFolder()
        val dir = File(cacheDir, "calibre").apply { mkdirs() }
        File(sampleRoot, "metadata.db").copyTo(File(dir, "metadata.db"))
        File(dir, "metadata.hash").writeText("deadbeef")
        val blobs = CountingBlobStore(FixtureBlobStore(sampleRoot), cTag = "v1")
        val repo = createRepository(blobs, cacheDir)
        try {
            assertTrue(repo.restoreSnapshot())
            assertEquals(8, repo.books(LibFilter()).total)

            val result = repo.refresh()
            assertTrue("旧格式指纹未知，应完整下载并替换快照", result.updated)
            assertNull(result.error)
            assertEquals(1, blobs.openCount)
            val lines = File(dir, "metadata.hash").readText().trim().lines()
            assertEquals("成功后应写成新格式三行", 3, lines.size)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `new snapshot open failure keeps previous reader`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val blobs = CountingBlobStore(base, cTag = "v1")
        val cacheDir = temp.newFolder()
        var calls = 0
        var failAt = Int.MAX_VALUE
        val repo = createRepository(
            blobs = blobs,
            cacheDir = cacheDir,
            openRunner = {
                calls++
                if (calls == failAt) throw IllegalStateException("模拟新快照打开失败")
                JdbcCalibreQueryRunner(it)
            },
        )
        try {
            val first = repo.refresh()
            assertTrue(first.updated)
            assertEquals(1, calls)

            blobs.cTag = "v2"
            base.overrideDbBytes = File(testResource("calibre/minimal-library"), "metadata.db").readBytes()
            // 下一次刷新：第 2 次 open 打开新快照临时文件 → 让它失败
            failAt = 2
            val failed = repo.refresh()
            assertFalse(failed.updated)
            assertNotNull(failed.error)
            assertTrue(failed.usedCachedSnapshot)
            assertEquals(8, failed.bookCount)
            assertEquals(first.dbHash, failed.dbHash)
            assertEquals(8, repo.books(LibFilter()).total)
            assertEquals("三体", repo.findBook(1)?.title)

            // 磁盘快照与 hash 都应保持旧内容，重启后仍是旧书库
            val snapshot = File(cacheDir, "calibre/metadata.db")
            assertTrue(
                "失败后磁盘快照应保持旧内容",
                snapshot.readBytes().contentEquals(File(sampleRoot, "metadata.db").readBytes()),
            )
            assertTrue(File(cacheDir, "calibre/metadata.hash").readText().startsWith(first.dbHash))
            val reopened = createRepository(FixtureBlobStore(sampleRoot), cacheDir)
            try {
                assertTrue(reopened.restoreSnapshot())
                assertEquals(8, reopened.books(LibFilter()).total)
                assertEquals("三体", reopened.findBook(1)?.title)
            } finally {
                reopened.close()
            }
        } finally {
            repo.close()
        }
    }

    @Test
    fun `concurrent refresh merges into single download`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var openCount = 0
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                started.complete(Unit)
                gate.await()
                return base.open(path, range)
            }
        }
        val repo = createRepository(blobs)
        try {
            val leader = async { repo.refresh() }
            started.await()
            val follower = async { repo.refresh() }
            yield()
            gate.complete(Unit)
            val results = listOf(leader.await(), follower.await())
            assertEquals("并发刷新应只下载一次 metadata.db", 1, openCount)
            assertTrue(results.all { it.updated })
            assertEquals(1, results.map { it.dbHash }.toSet().size)
            assertTrue(results.all { it.bookCount == 8 })
            assertEquals(8, repo.books(LibFilter()).total)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `cancelled leader releases follower instead of hanging`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var openCount = 0
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                openCount++
                if (openCount == 1) {
                    started.complete(Unit)
                    gate.await()
                }
                return base.open(path, range)
            }
        }
        val repo = createRepository(blobs)
        try {
            val leader = launch { repo.refresh() }
            started.await()
            val follower = async { repo.refresh() }
            yield()
            leader.cancel()
            val result = withTimeout(5_000) { follower.await() }
            assertTrue("follower 应接管并完成刷新", result.updated)
            assertEquals(2, openCount)
            assertEquals(8, repo.books(LibFilter()).total)
        } finally {
            repo.close()
        }
    }

    @Test
    fun `close during refresh prevents resurrection`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                started.complete(Unit)
                gate.await()
                return base.open(path, range)
            }
        }
        val cacheDir = temp.newFolder()
        val repo = createRepository(blobs, cacheDir)
        try {
            val job = launch { repo.refresh() }
            started.await()
            repo.close()
            gate.complete(Unit)
            job.join()
            assertFalse("关闭后不应被刷新复活", repo.isReady())
            assertTrue(repo.books(LibFilter()).books.isEmpty())
            assertFalse("关闭后不应落下新快照", File(cacheDir, "calibre/metadata.db").exists())

            val again = repo.refresh()
            assertFalse(again.updated)
            assertNotNull(again.error)
            assertFalse(File(cacheDir, "calibre/metadata.db").exists())
        } finally {
            repo.close()
        }
    }

    @Test
    fun `cancelled refresh cleans temp files`() = runBlocking {
        val cacheDir = temp.newFolder()
        val base = FixtureBlobStore(sampleRoot)
        var job: Job? = null
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource {
                val delegate = base.open(path, range)
                return object : BlobSource {
                    private var cancelRequested = false
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (!cancelRequested) {
                            cancelRequested = true
                            job?.cancel()
                        }
                        return delegate.read(buffer, offset, minOf(length, 4096))
                    }

                    override fun close() = delegate.close()
                }
            }
        }
        val repo = createRepository(blobs, cacheDir)
        try {
            val result = CompletableDeferred<CalibreSyncResult>()
            job = launch(start = CoroutineStart.LAZY) {
                result.complete(repo.refresh())
            }
            job!!.start()
            job!!.join()
            assertTrue("刷新协程应被取消", job!!.isCancelled)
            assertFalse("取消不应产出刷新结果", result.isCompleted)
            val leftovers = File(cacheDir, "calibre").listFiles().orEmpty()
                .filter { it.name.endsWith(".tmp") || it.name.endsWith(".part") }
            assertTrue("取消后不应残留临时文件: $leftovers", leftovers.isEmpty())
        } finally {
            repo.close()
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

    @Test
    fun `concurrent query survives snapshot swap without closed database`() = runBlocking {
        repeat(20) { round ->
            val base = FixtureBlobStore(sampleRoot)
            val gate = QueryGate()
            val repo = createRepository(base, temp.newFolder(), gatedOpenRunner(gate))
            try {
                assertTrue(repo.refresh().updated)
                gate.armed = true
                val query = async(Dispatchers.IO) { repo.books(LibFilter()) }
                assertTrue("第 $round 轮查询应开始", gate.started.await(5, TimeUnit.SECONDS))
                base.overrideDbBytes = File(testResource("calibre/minimal-library"), "metadata.db").readBytes()
                val swapped = withTimeout(5_000) { repo.refresh() }
                assertTrue(swapped.updated)
                assertFalse("第 $round 轮旧 reader 不应在查询结束前关闭", gate.closedDuringQuery)
                assertEquals("第 $round 轮旧 reader 应等查询结束再关闭", 0, gate.closeCalls)
                gate.release.countDown()
                val page = withTimeout(5_000) { query.await() }
                assertEquals(8, page.total)
                assertEquals("查询结束后应关闭旧 reader", 1, gate.closeCalls)
                assertEquals("精简库之书", repo.findBook(11)?.title)
            } finally {
                gate.release.countDown()
                repo.close()
            }
        }
    }

    @Test
    fun `close waits for in-flight query before closing reader`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val gate = QueryGate()
        val repo = createRepository(base, temp.newFolder(), gatedOpenRunner(gate))
        try {
            assertTrue(repo.refresh().updated)
            gate.armed = true
            val query = async(Dispatchers.IO) { repo.books(LibFilter()) }
            assertTrue(gate.started.await(5, TimeUnit.SECONDS))
            repo.close()
            assertFalse("close() 不应打断在途查询", gate.closedDuringQuery)
            assertEquals(0, gate.closeCalls)
            gate.release.countDown()
            val page = withTimeout(5_000) { query.await() }
            assertEquals(8, page.total)
            assertEquals(1, gate.closeCalls)
            assertFalse(repo.isReady())
            assertTrue(repo.books(LibFilter()).books.isEmpty())
            assertNull(repo.findBook(1))
            val afterClose = withTimeout(5_000) { repo.refresh() }
            assertFalse(afterClose.updated)
            assertNotNull(afterClose.error)
        } finally {
            gate.release.countDown()
            repo.close()
        }
    }

    @Test
    fun `old reader is closed after snapshot swap when idle`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val gate = QueryGate()
        val repo = createRepository(base, temp.newFolder(), gatedOpenRunner(gate))
        try {
            assertTrue(repo.refresh().updated)
            assertEquals("初始 reader 不应被提前关闭", 0, gate.closeCalls)
            base.overrideDbBytes = File(testResource("calibre/minimal-library"), "metadata.db").readBytes()
            val swapped = withTimeout(5_000) { repo.refresh() }
            assertTrue(swapped.updated)
            assertEquals("空闲时旧 reader 应在切换后立即关闭", 1, gate.closeCalls)
            assertFalse(gate.closedDuringQuery)
            assertEquals("精简库之书", repo.findBook(11)?.title)
        } finally {
            gate.release.countDown()
            repo.close()
        }
    }

    @Test
    fun `refresh propagates OneDrive auth exception instead of returning error result`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource =
                throw OneDriveAuthRequiredException("OneDrive 授权失效: HTTP 401")
        }
        val repo = createRepository(blobs)
        try {
            try {
                repo.refresh()
                fail("OneDriveAuthRequiredException 应向上抛出")
            } catch (e: OneDriveAuthRequiredException) {
                assertTrue(e.message!!.contains("401"))
            }
        } finally {
            repo.close()
        }
    }

    @Test
    fun `refresh propagates source auth exception instead of returning error result`() = runBlocking {
        val base = FixtureBlobStore(sampleRoot)
        val blobs = object : BlobStore by base {
            override suspend fun open(path: String, range: LongRange?): BlobSource =
                throw SourceAuthRequiredException("OPDS 认证失败，请检查账号和密码")
        }
        val repo = createRepository(blobs)
        try {
            try {
                repo.refresh()
                fail("SourceAuthRequiredException 应向上抛出")
            } catch (e: SourceAuthRequiredException) {
                assertTrue(e.message!!.contains("认证失败"))
            }
        } finally {
            repo.close()
        }
    }

    @Test
    fun `refresh still converts ordinary failures into sync error result`() = runBlocking {
        val repo = createRepository(FixtureBlobStore(sampleRoot, fail = true))
        try {
            val result = repo.refresh()
            assertFalse(result.updated)
            assertNotNull(result.error)
            assertTrue(result.error!!.contains("模拟网络中断"))
        } finally {
            repo.close()
        }
    }
}
