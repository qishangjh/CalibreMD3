package io.legado.app.data.source.calibre.sync

import io.legado.app.domain.model.SyncBaselineEntry
import io.legado.app.domain.model.SyncConflict
import io.legado.app.domain.model.SyncDirection
import io.legado.app.domain.model.SyncSummary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SqlSyncStateStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var db: JdbcSyncSqlDb
    private lateinit var store: SqlSyncStateStore
    private var clock = 1_700_000_000L

    @Before
    fun setUp() {
        db = JdbcSyncSqlDb(File(temp.root, "sync_state.db").absolutePath)
        store = SqlSyncStateStore(db) { clock }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun baseline(rel: String) = SyncBaselineEntry(
        relPath = rel,
        bookId = 1,
        format = "EPUB",
        localHash = "lh",
        localMtime = 111,
        localSize = 100,
        remoteHash = "rh",
        remoteEtag = "etag",
        remoteMtime = 222,
        remoteSize = 100,
        remoteId = "rid",
        prevSyncTime = clock,
    )

    private fun conflict(rel: String, reason: String = "双端均有修改") = SyncConflict(
        relPath = rel,
        reason = reason,
        bookId = 3,
        format = "EPUB",
        localHash = "lh",
        localMtime = 1,
        localSize = 10,
        remoteHash = "rh",
        remoteMtime = 2,
        remoteSize = 12,
        remoteEtag = "e",
        remoteId = "rid",
    )

    @Test
    fun `meta is scoped and overwritten in place`() {
        assertNull(store.getMeta("lib-a", "delta"))
        assertEquals("fallback", store.getMeta("lib-a", "delta", "fallback"))

        store.setMeta("lib-a", "delta", "tok-1")
        assertEquals("tok-1", store.getMeta("lib-a", "delta"))

        clock += 10
        store.setMeta("lib-a", "delta", "tok-2")
        assertEquals("tok-2", store.getMeta("lib-a", "delta"))
        assertEquals(1, db.query("SELECT COUNT(*) AS n FROM meta").single().rowInt("n"))

        store.setMeta("lib-b", "delta", "other")
        assertEquals("other", store.getMeta("lib-b", "delta"))
        assertEquals("tok-2", store.getMeta("lib-a", "delta"))
    }

    @Test
    fun `baselines round trip, upsert and delete`() {
        val first = baseline("A/1.epub")
        store.upsertBaseline("lib-a", first)
        store.upsertBaseline("lib-b", baseline("A/2.epub"))

        val loaded = store.loadBaselines("lib-a")
        assertEquals(setOf("A/1.epub"), loaded.keys)
        assertEquals(first, loaded["A/1.epub"])

        val changed = first.copy(localHash = "lh2", localMtime = 333, remoteEtag = null, bookId = 2, format = "PDF")
        store.upsertBaseline("lib-a", changed)
        val again = store.loadBaselines("lib-a")
        assertEquals(1, again.size)
        assertEquals(changed, again["A/1.epub"])

        store.deleteBaseline("lib-a", "A/1.epub")
        assertTrue(store.loadBaselines("lib-a").isEmpty())
        assertEquals(1, store.loadBaselines("lib-b").size)
    }

    @Test
    fun `conflicts dedupe by path and resolve`() {
        store.upsertConflict("lib-a", conflict("A/1.epub"))
        store.upsertConflict("lib-a", conflict("A/2.epub"))
        assertEquals(2, store.listConflicts("lib-a").size)

        clock += 5
        store.upsertConflict("lib-a", conflict("A/1.epub", reason = "新的原因").copy(localSize = 99))
        val open = store.listConflicts("lib-a")
        assertEquals(2, open.size)
        val updated = open.first { it.relPath == "A/1.epub" }
        assertEquals("新的原因", updated.reason)
        assertEquals(99L, updated.localSize)
        assertEquals(clock, updated.detectedAt)
        assertEquals(SyncConflict.STATUS_OPEN, updated.status)

        clock += 1
        store.resolveConflict("lib-a", "A/1.epub", "keep_local")
        assertEquals(listOf("A/2.epub"), store.listConflicts("lib-a").map { it.relPath })

        val resolved = store.listConflicts("lib-a", SyncConflict.STATUS_RESOLVED).single()
        assertEquals("A/1.epub", resolved.relPath)
        assertEquals("keep_local", resolved.resolution)
        assertEquals(clock, resolved.resolvedAt)
        assertEquals(2, store.listConflicts("lib-a", null).size)

        store.resolveConflict("lib-b", "A/9.epub", "skip")
        assertEquals(2, store.listConflicts("lib-a", null).size)
    }

    @Test
    fun `history keeps newest first and serializes errors`() {
        val first = SyncSummary(
            runId = "run-1",
            targetType = "ONEDRIVE",
            targetScope = "lib-a",
            direction = SyncDirection.PUSH,
            uploaded = 2,
            downloaded = 1,
            failed = 1,
            skipped = 5,
            errors = mutableListOf("上传失败: A/1.epub", "409 冲突\n重试后放弃"),
            startedAt = 100,
            finishedAt = 110,
        )
        store.recordHistory("lib-a", first)

        clock = 1_700_000_500L
        val second = SyncSummary(
            runId = "run-2",
            targetType = "ONEDRIVE",
            targetScope = "lib-a",
            cancelled = true,
            usedDelta = true,
            startedAt = 200,
        )
        store.recordHistory("lib-a", second)
        store.recordHistory("lib-b", first.copy(runId = "run-b"))

        val history = store.listHistory("lib-a")
        assertEquals(listOf("run-2", "run-1"), history.map { it.runId })

        val recorded = history[1]
        assertEquals("ONEDRIVE", recorded.targetType)
        assertEquals(SyncDirection.PUSH, recorded.direction)
        assertEquals(2, recorded.uploaded)
        assertEquals(1, recorded.downloaded)
        assertEquals(1, recorded.failed)
        assertEquals(5, recorded.skipped)
        assertEquals(listOf("上传失败: A/1.epub", "409 冲突\n重试后放弃"), recorded.errors)
        assertEquals(100L, recorded.startedAt)
        assertEquals(110L, recorded.finishedAt)

        assertTrue(history[0].cancelled)
        assertTrue(history[0].usedDelta)
        assertEquals(clock, history[0].finishedAt)
        assertEquals(1, store.listHistory("lib-a", limit = 1).size)
        assertEquals(listOf("run-b"), store.listHistory("lib-b").map { it.runId })
    }

    @Test
    fun `state survives reopening the database file`() {
        val path = File(temp.root, "persist.db").absolutePath
        JdbcSyncSqlDb(path).use { first ->
            val s = SqlSyncStateStore(first) { clock }
            s.upsertBaseline("lib-a", baseline("A/1.epub"))
            s.setMeta("lib-a", "delta", "tok")
            s.upsertConflict("lib-a", conflict("A/1.epub"))
        }
        JdbcSyncSqlDb(path).use { second ->
            val s = SqlSyncStateStore(second) { clock }
            assertEquals("tok", s.getMeta("lib-a", "delta"))
            assertEquals(1, s.loadBaselines("lib-a").size)
            assertEquals(1, s.listConflicts("lib-a").size)
        }
    }
}
