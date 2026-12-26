package io.legado.app.data.source.calibre.sync

import io.legado.app.domain.model.SyncBaselineEntry
import io.legado.app.domain.model.SyncConflictPolicy
import io.legado.app.domain.model.SyncDecision
import io.legado.app.domain.model.SyncDeletePolicy
import io.legado.app.domain.model.SyncDirection
import io.legado.app.domain.model.SyncFileEntry
import io.legado.app.domain.model.SyncPlanItem
import io.legado.app.domain.model.SyncScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlannerTest {

    private val rel = "A/B/B.epub"

    private fun local(
        hash: String? = "h-local",
        size: Long = 100,
        mtime: Long = 1_000,
        bookId: Long? = 1,
        format: String? = "EPUB",
    ) = SyncFileEntry(rel, size = size, mtime = mtime, fileHash = hash, bookId = bookId, format = format)

    private fun remote(
        hash: String? = null,
        etag: String = "e1",
        size: Long = 100,
        mtime: Long = 1_000,
        bookId: Long? = 1,
        format: String? = "EPUB",
    ) = SyncFileEntry(rel, size = size, mtime = mtime, etag = etag, fileHash = hash, bookId = bookId, format = format)

    private fun baseline(
        localHash: String? = "h-local",
        remoteHash: String? = "h-remote",
        remoteEtag: String? = "e1",
        localSize: Long? = 100,
        remoteSize: Long? = 100,
        localMtime: Long? = 1_000,
        remoteMtime: Long? = 1_000,
    ) = SyncBaselineEntry(
        relPath = rel,
        bookId = 1,
        format = "EPUB",
        localHash = localHash,
        localMtime = localMtime,
        localSize = localSize,
        remoteHash = remoteHash,
        remoteEtag = remoteEtag,
        remoteMtime = remoteMtime,
        remoteSize = remoteSize,
    )

    private fun plan(
        scheme: SyncScheme = SyncScheme(),
        localMap: Map<String, SyncFileEntry> = emptyMap(),
        remoteMap: Map<String, SyncFileEntry> = emptyMap(),
        baselines: Map<String, SyncBaselineEntry> = emptyMap(),
        allBookIds: Set<Long> = setOf(1L),
        allowDeletes: Boolean = true,
        restrictPaths: Set<String>? = null,
    ): List<SyncPlanItem> =
        SyncPlanner(scheme).buildPlan(localMap, remoteMap, baselines, allBookIds, allowDeletes, restrictPaths)

    private fun single(vararg items: SyncPlanItem): SyncPlanItem = items.single()

    private fun one(item: SyncFileEntry): Map<String, SyncFileEntry> = mapOf(item.relPath to item)

    @Test
    fun `both sides absent ack deletes the baseline`() {
        val item = single(plan(baselines = mapOf(rel to baseline())).single())
        assertEquals(SyncDecision.ACK_DELETE, item.decision)
        assertEquals(1L, item.bookId)
        assertEquals("EPUB", item.format)

        assertTrue(plan().isEmpty())
    }

    @Test
    fun `first sync with identical hashes is skipped`() {
        val item = single(
            plan(localMap = one(local(hash = "same")), remoteMap = one(remote(hash = "same"))).single(),
        )
        assertEquals(SyncDecision.SKIP, item.decision)
        assertEquals("首次同步内容一致", item.reason)
    }

    @Test
    fun `first sync with a difference follows the conflict policy`() {
        val l = local()
        val r = remote()
        assertEquals(
            SyncDecision.CONFLICT_MANUAL,
            single(plan(localMap = one(l), remoteMap = one(r)).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_KEEP_LOCAL,
            single(plan(SyncScheme(conflictPolicy = SyncConflictPolicy.KEEP_NEWER), one(local(mtime = 2_000)), one(remote(mtime = 1_000))).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_KEEP_REMOTE,
            single(plan(SyncScheme(conflictPolicy = SyncConflictPolicy.KEEP_NEWER), one(local(mtime = 1_000)), one(remote(mtime = 2_000))).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_KEEP_LOCAL,
            single(plan(SyncScheme(conflictPolicy = SyncConflictPolicy.KEEP_LARGER), one(local(size = 200)), one(remote(size = 100))).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_KEEP_BOTH,
            single(plan(SyncScheme(conflictPolicy = SyncConflictPolicy.KEEP_BOTH), one(l), one(r)).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_SKIP,
            single(plan(SyncScheme(conflictPolicy = SyncConflictPolicy.SKIP), one(l), one(r)).single()).decision,
        )
    }

    @Test
    fun `unchanged both sides skip`() {
        val item = single(plan(localMap = one(local()), remoteMap = one(remote()), baselines = oneBaseline()).single())
        assertEquals(SyncDecision.SKIP, item.decision)
        assertEquals("双端未变化", item.reason)
    }

    @Test
    fun `local change pushes and remote change pulls`() {
        val pushed = single(
            plan(localMap = one(local(hash = "h-new", mtime = 2_000)), remoteMap = one(remote()), baselines = oneBaseline()).single(),
        )
        assertEquals(SyncDecision.PUSH_MODIFIED, pushed.decision)

        val pulled = single(
            plan(localMap = one(local()), remoteMap = one(remote(etag = "e2", mtime = 2_000)), baselines = oneBaseline()).single(),
        )
        assertEquals(SyncDecision.PULL_MODIFIED, pulled.decision)

        val pullOnlySkipsLocalEdit = single(
            plan(SyncScheme(direction = SyncDirection.PULL), one(local(hash = "h-new", mtime = 2_000)), one(remote()), oneBaseline()).single(),
        )
        assertEquals(SyncDecision.SKIP, pullOnlySkipsLocalEdit.decision)

        val pushOnlySkipsRemoteEdit = single(
            plan(SyncScheme(direction = SyncDirection.PUSH), one(local()), one(remote(etag = "e2", mtime = 2_000)), oneBaseline()).single(),
        )
        assertEquals(SyncDecision.SKIP, pushOnlySkipsRemoteEdit.decision)
    }

    @Test
    fun `both sides changed is a conflict`() {
        val l = local(hash = "h-new-local", mtime = 2_000)
        val r = remote(etag = "e2", mtime = 2_000)
        val item = single(plan(localMap = one(l), remoteMap = one(r), baselines = oneBaseline()).single())
        assertEquals(SyncDecision.CONFLICT_MANUAL, item.decision)
        assertEquals("双端均有修改", item.reason)

        assertEquals(
            SyncDecision.CONFLICT_KEEP_LOCAL,
            single(plan(SyncScheme(direction = SyncDirection.PUSH), one(l), one(r), oneBaseline()).single()).decision,
        )
        assertEquals(
            SyncDecision.CONFLICT_KEEP_REMOTE,
            single(plan(SyncScheme(direction = SyncDirection.PULL), one(l), one(r), oneBaseline()).single()).decision,
        )
    }

    @Test
    fun `local only with remote baseline means cloud deletion`() {
        val b = mapOf(rel to baseline())
        val deleted = single(plan(localMap = one(local()), baselines = b).single())
        assertEquals(SyncDecision.DELETE_LOCAL, deleted.decision)
        assertTrue(deleted.isDelete)

        val kept = single(plan(SyncScheme(deletePolicy = SyncDeletePolicy.NONE), one(local()), emptyMap(), b).single())
        assertEquals(SyncDecision.SKIP, kept.decision)

        val pushBack = single(plan(SyncScheme(direction = SyncDirection.PUSH), one(local()), emptyMap(), b).single())
        assertEquals(SyncDecision.PUSH_NEW, pushBack.decision)

        val noDeletesAllowed = single(plan(localMap = one(local()), baselines = b, allowDeletes = false).single())
        assertEquals(SyncDecision.SKIP, noDeletesAllowed.decision)
    }

    @Test
    fun `local only without baseline is a new push`() {
        val item = single(plan(localMap = one(local())).single())
        assertEquals(SyncDecision.PUSH_NEW, item.decision)

        val skip = single(plan(SyncScheme(direction = SyncDirection.PULL), localMap = one(local())).single())
        assertEquals(SyncDecision.SKIP, skip.decision)
        assertEquals("单向拉取模式跳过本地新增", skip.reason)
    }

    @Test
    fun `remote only with local baseline means local deletion`() {
        val b = mapOf(rel to baseline())
        val archived = single(plan(remoteMap = one(remote()), baselines = b).single())
        assertEquals(SyncDecision.ARCHIVE_REMOTE, archived.decision)
        assertTrue(archived.isDelete)

        val kept = single(plan(SyncScheme(deletePolicy = SyncDeletePolicy.NONE), emptyMap(), one(remote()), b).single())
        assertEquals(SyncDecision.SKIP, kept.decision)

        val pulled = single(plan(SyncScheme(direction = SyncDirection.PULL), emptyMap(), one(remote()), b).single())
        assertEquals(SyncDecision.PULL_NEW, pulled.decision)
    }

    @Test
    fun `remote only book matching decides new pull import or unmatched`() {
        val relKnown = "A/书 [Calibre-1].epub"
        val relUnknown = "A/书 [Calibre-2].epub"
        val knownEntry = SyncFileEntry(relKnown, size = 100, mtime = 1_000, etag = "e1")
        val unknownEntry = SyncFileEntry(relUnknown, size = 100, mtime = 1_000, etag = "e1")

        val known = single(plan(remoteMap = mapOf(relKnown to knownEntry), allBookIds = setOf(1L)).single())
        assertEquals(SyncDecision.PULL_NEW, known.decision)
        assertEquals(1L, known.bookId)
        assertEquals("EPUB", known.format)

        val unknown = single(plan(remoteMap = mapOf(relUnknown to unknownEntry), allBookIds = setOf(1L)).single())
        assertEquals(SyncDecision.PULL_IMPORT, unknown.decision)
        assertNull(unknown.bookId)

        val noImport = single(
            plan(
                SyncScheme(autoImportRemote = false),
                remoteMap = mapOf(relUnknown to unknownEntry),
                allBookIds = setOf(1L),
            ).single(),
        )
        assertEquals(SyncDecision.UNMATCHED_REMOTE, noImport.decision)

        val pushSkips = single(
            plan(SyncScheme(direction = SyncDirection.PUSH), remoteMap = mapOf(relKnown to knownEntry), allBookIds = setOf(1L)).single(),
        )
        assertEquals(SyncDecision.SKIP, pushSkips.decision)

        // 单向拉取 + 基线里本地存在过 + 书库有这本 → 恢复本地缺失格式
        val restore = single(
            plan(
                SyncScheme(direction = SyncDirection.PULL),
                remoteMap = one(remote(bookId = 1)),
                baselines = oneBaseline(),
            ).single(),
        )
        assertEquals(SyncDecision.PULL_NEW, restore.decision)
        assertEquals("单向拉取恢复本地缺失格式", restore.reason)
    }

    @Test
    fun `book id and format fall back to calibre file naming`() {
        val relName = "作者/书名 (7)/书名 - 作者 [Calibre-7].EPUB"
        val entry = SyncFileEntry(relName, size = 10, etag = "e", bookId = null, format = null)
        val item = single(
            SyncPlanner().buildPlan(
                emptyMap(),
                mapOf(relName to entry),
                emptyMap(),
                allBookIds = setOf(7L),
                allowDeletes = true,
                restrictPaths = null,
            ).single(),
        )
        assertEquals(7L, item.bookId)
        assertEquals("EPUB", item.format)
        assertEquals(SyncDecision.PULL_NEW, item.decision)
    }

    @Test
    fun `restrict paths limits the plan to selected books`() {
        val other = "C/D.epub"
        val l1 = local()
        val l2 = SyncFileEntry(other, size = 1, mtime = 1, fileHash = "x", bookId = 9, format = "EPUB")
        val full = plan(localMap = mapOf(rel to l1, other to l2))
        assertEquals(2, full.size)
        val restricted = plan(localMap = mapOf(rel to l1, other to l2), restrictPaths = setOf(rel))
        assertEquals(1, restricted.size)
        assertEquals(rel, restricted.single().relPath)
    }

    @Test
    fun `change detection tolerates small mtime drift and relies on etag`() {
        // 大小一致且 mtime 相差 1 秒 → 视为未变
        val drift = single(
            plan(localMap = one(local(mtime = 1_001, hash = null)), remoteMap = one(remote()), baselines = oneBaseline()).single(),
        )
        assertEquals(SyncDecision.SKIP, drift.decision)

        val realChange = single(
            plan(localMap = one(local(mtime = 1_005, hash = null)), remoteMap = one(remote()), baselines = oneBaseline()).single(),
        )
        assertEquals(SyncDecision.PUSH_MODIFIED, realChange.decision)

        // 远端 etag 与大小都没变，即使 mtime 变了也不算修改
        val etagSame = single(
            plan(localMap = one(local()), remoteMap = one(remote(mtime = 9_999)), baselines = oneBaseline()).single(),
        )
        assertEquals(SyncDecision.SKIP, etagSame.decision)
    }

    @Test
    fun `delete protection triggers on mass deletes only with enough baselines`() {
        val scheme = SyncScheme(deleteProtectCount = 2, deleteProtectRatio = 0.30)
        val deletedPaths = (1..4).map { "A/$it.epub" }
        val baselines = (1..10).associate { i ->
            val p = "A/$i.epub"
            p to SyncBaselineEntry(p, bookId = i.toLong(), format = "EPUB", localHash = "h", remoteHash = "r", remoteEtag = "e")
        }
        val localMap = deletedPaths.associateWith { SyncFileEntry(it, size = 1, mtime = 1, fileHash = "h", bookId = 1, format = "EPUB") }
        val planner = SyncPlanner(scheme)
        val plan0 = planner.buildPlan(localMap, emptyMap(), baselines, setOf(1L))
        assertEquals(4, plan0.count { it.isDelete })
        val guarded = planner.applyDeleteProtection(plan0, baselineCount = 10)
        assertTrue(guarded.triggered)
        assertEquals(4, guarded.plan.count { it.decision == SyncDecision.PROTECTED_DELETE })
        assertEquals(0, guarded.plan.count { it.isDelete })

        // 基线太少不触发熔断
        val tooFewBaselines = planner.applyDeleteProtection(plan0, baselineCount = 4)
        assertFalse(tooFewBaselines.triggered)
        assertEquals(4, tooFewBaselines.plan.count { it.isDelete })
    }

    @Test
    fun `delete protection uses max of fixed count and baseline ratio`() {
        // 固定阈值 1，但 100 条基线的 30% 是 30 → 上限 30，删 29 项不该触发
        val scheme = SyncScheme(deleteProtectCount = 1, deleteProtectRatio = 0.30)
        val planner = SyncPlanner(scheme)
        val baselines = (1..100).associate { i ->
            val p = "A/$i.epub"
            p to SyncBaselineEntry(p, localHash = "h", remoteHash = "r", remoteEtag = "e")
        }
        val localMap = (1..29).associate { i ->
            val p = "A/$i.epub"
            p to SyncFileEntry(p, size = 1, mtime = 1, fileHash = "h", bookId = 1, format = "EPUB")
        }
        val plan29 = planner.buildPlan(localMap, emptyMap(), baselines, setOf(1L))
        assertFalse(planner.applyDeleteProtection(plan29, baselineCount = 100).triggered)

        val localMap31 = (1..31).associate { i ->
            val p = "A/$i.epub"
            p to SyncFileEntry(p, size = 1, mtime = 1, fileHash = "h", bookId = 1, format = "EPUB")
        }
        val plan31 = planner.buildPlan(localMap31, emptyMap(), baselines, setOf(1L))
        val guarded = planner.applyDeleteProtection(plan31, baselineCount = 100)
        assertTrue(guarded.triggered)
        assertEquals(31, guarded.plan.count { it.decision == SyncDecision.PROTECTED_DELETE })
    }

    @Test
    fun `conflict copy path and calibre rel parsing follow plugin naming`() {
        assertEquals("A/B/B.conflict-cloud-20261226_101500.epub", SyncPaths.conflictCopyPath(rel, stamp = "20261226_101500"))
        assertEquals(12L to "EPUB", SyncPaths.parseCalibreRel("x/书名 [Calibre-12].epub"))
        assertEquals(null to null, SyncPaths.parseCalibreRel("x/书名.epub"))
        assertEquals("a_b", SyncPaths.safeName("a?b"))
    }

    private fun oneBaseline(): Map<String, SyncBaselineEntry> = mapOf(rel to baseline())
}
