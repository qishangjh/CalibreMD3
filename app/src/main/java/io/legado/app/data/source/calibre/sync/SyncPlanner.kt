package io.legado.app.data.source.calibre.sync

import io.legado.app.domain.model.SyncBaselineEntry
import io.legado.app.domain.model.SyncConflictPolicy
import io.legado.app.domain.model.SyncDecision
import io.legado.app.domain.model.SyncDeletePolicy
import io.legado.app.domain.model.SyncDirection
import io.legado.app.domain.model.SyncFileEntry
import io.legado.app.domain.model.SyncPlanItem
import io.legado.app.domain.model.SyncScheme
import kotlin.math.abs
import kotlin.math.max

/**
 * 同步路径的纯函数工具：与插件 sync_engine.py 的 parse_calibre_rel /
 * make_conflict_copy_path / SafeName 对齐，供规划器与执行器共用。
 */
object SyncPaths {
    private val CALIBRE_FILE_RE = Regex("""\[Calibre-(\d+)\]\.([^./\\]+)$""", RegexOption.IGNORE_CASE)
    private val INVALID_SEGMENT_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001f]""")

    /** 从 `书名 [Calibre-123].EPUB` 这类文件名解析 bookId 与格式；解析不到时返回 null。 */
    fun parseCalibreRel(relPath: String): Pair<Long?, String?> {
        val m = CALIBRE_FILE_RE.find(relPath) ?: return null to null
        return m.groupValues[1].toLongOrNull() to m.groupValues[2].uppercase()
    }

    fun normalizeRel(path: String): String =
        path.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
            .joinToString("/")

    /** 把冲突副本写到同目录，命名与插件 `make_conflict_copy_path` 保持一致。 */
    fun conflictCopyPath(relPath: String, origin: String = "cloud", stamp: String): String {
        val slash = relPath.lastIndexOf('/')
        val dir = if (slash >= 0) relPath.substring(0, slash + 1) else ""
        val name = relPath.substring(slash + 1)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return "$dir$base.conflict-$origin-$stamp$ext"
    }

    fun safeName(value: String?, fallback: String = "Unknown"): String {
        val raw = (value ?: "").trim().ifEmpty { fallback }
        val sanitized = INVALID_SEGMENT_CHARS.replace(raw, "_").trimEnd('.', ' ')
        return (sanitized.ifEmpty { fallback }).take(180)
    }
}

data class DeleteProtectionResult(
    val plan: List<SyncPlanItem>,
    val triggered: Boolean,
)

/**
 * 纯三方比较规划器：本地 / 基线 / 远端。
 * 与 Calibre-Cloud-Format-Sync `SyncEngine.build_plan` 的行为逐分支对齐，
 * 不持有任何 IO，可脱离 Android 在 JVM 上直接验证。
 */
class SyncPlanner(private val rawScheme: SyncScheme = SyncScheme()) {

    private val scheme: SyncScheme = rawScheme.normalized()

    fun buildPlan(
        localMap: Map<String, SyncFileEntry>,
        remoteMap: Map<String, SyncFileEntry>,
        baselines: Map<String, SyncBaselineEntry>,
        allBookIds: Set<Long>,
        allowDeletes: Boolean = true,
        restrictPaths: Set<String>? = null,
    ): List<SyncPlanItem> {
        var paths = (localMap.keys + remoteMap.keys + baselines.keys).toSortedSet()
        if (restrictPaths != null) paths = paths.filterTo(sortedSetOf()) { it in restrictPaths }

        val allowDel = allowDeletes && scheme.deletePolicy != SyncDeletePolicy.NONE
        val plan = ArrayList<SyncPlanItem>(paths.size)

        for (rel in paths) {
            val l = localMap[rel]
            val r = remoteMap[rel]
            val b = baselines[rel]
            var bid: Long? = l?.bookId ?: b?.bookId
            var fmt: String? = l?.format ?: b?.format
            if (bid == null) {
                val parsed = SyncPaths.parseCalibreRel(rel)
                bid = parsed.first
                fmt = parsed.second
            }
            if (fmt.isNullOrEmpty()) {
                fmt = rel.substringAfterLast('/').substringAfterLast('.', "").uppercase().ifEmpty { null }
            }

            // 1) 两端都不存在
            if (l == null && r == null) {
                if (b != null) {
                    plan += SyncPlanItem(
                        relPath = rel,
                        decision = SyncDecision.ACK_DELETE,
                        reason = "两端均已删除，清理基线",
                        baseline = b,
                        bookId = bid,
                        format = fmt,
                    )
                }
                continue
            }

            // 2) 两端都存在
            if (l != null && r != null) {
                val localMaybe = localPossiblyChanged(l, b)
                val remoteMaybe = remotePossiblyChanged(r, b)
                when {
                    b == null -> {
                        if (l.fileHash != null && l.fileHash == r.fileHash) {
                            plan += SyncPlanItem(rel, SyncDecision.SKIP, "首次同步内容一致", l, r, null, bid, fmt)
                        } else {
                            plan += SyncPlanItem(
                                rel, resolveConflictDecision(l, r), "首次同步双端内容可能不同",
                                l, r, null, bid, fmt,
                            )
                        }
                    }
                    !localMaybe && !remoteMaybe ->
                        plan += SyncPlanItem(rel, SyncDecision.SKIP, "双端未变化", l, r, b, bid, fmt)
                    localMaybe && !remoteMaybe -> {
                        if (scheme.direction != SyncDirection.PULL) {
                            plan += SyncPlanItem(rel, SyncDecision.PUSH_MODIFIED, "本地已修改", l, r, b, bid, fmt)
                        } else {
                            plan += SyncPlanItem(rel, SyncDecision.SKIP, "单向拉取模式跳过本地修改", l, r, b, bid, fmt)
                        }
                    }
                    remoteMaybe && !localMaybe -> {
                        if (scheme.direction != SyncDirection.PUSH) {
                            plan += SyncPlanItem(rel, SyncDecision.PULL_MODIFIED, "云端已修改", l, r, b, bid, fmt)
                        } else {
                            plan += SyncPlanItem(rel, SyncDecision.SKIP, "单向推送模式跳过云端修改", l, r, b, bid, fmt)
                        }
                    }
                    else -> plan += SyncPlanItem(
                        rel, resolveConflictDecision(l, r), "双端均有修改", l, r, b, bid, fmt,
                    )
                }
                continue
            }

            // 3) 仅本地存在
            if (l != null) {
                if (b?.remoteHash != null) {
                    // 上次同步时远端存在 → 云端已删除
                    when {
                        scheme.direction == SyncDirection.PUSH ->
                            plan += SyncPlanItem(rel, SyncDecision.PUSH_NEW, "单向推送补传云端缺失文件", l, null, b, bid, fmt)
                        allowDel ->
                            plan += SyncPlanItem(
                                rel, SyncDecision.DELETE_LOCAL, "云端已删除，同步删除本地格式",
                                l, null, b, bid, fmt, isDelete = true,
                            )
                        else ->
                            plan += SyncPlanItem(rel, SyncDecision.SKIP, "删除策略为不传播删除，保留本地文件", l, null, b, bid, fmt)
                    }
                } else {
                    if (scheme.direction != SyncDirection.PULL) {
                        plan += SyncPlanItem(rel, SyncDecision.PUSH_NEW, "本地新增", l, null, b, bid, fmt)
                    } else {
                        plan += SyncPlanItem(rel, SyncDecision.SKIP, "单向拉取模式跳过本地新增", l, null, b, bid, fmt)
                    }
                }
                continue
            }

            // 4) 仅远端存在
            val rEntry = r!!
            if (b?.localHash != null) {
                // 上次同步时本地存在 → 本地已删除
                when {
                    scheme.direction == SyncDirection.PULL -> {
                        if (bid != null && bid in allBookIds) {
                            plan += SyncPlanItem(rel, SyncDecision.PULL_NEW, "单向拉取恢复本地缺失格式", null, rEntry, b, bid, fmt)
                        } else if (scheme.autoImportRemote && !fmt.isNullOrEmpty()) {
                            plan += SyncPlanItem(rel, SyncDecision.PULL_IMPORT, "单向拉取自动导入云端书籍", null, rEntry, b, null, fmt)
                        } else {
                            plan += SyncPlanItem(rel, SyncDecision.UNMATCHED_REMOTE, "本地书库缺少对应书籍 ID", null, rEntry, b, bid, fmt)
                        }
                    }
                    allowDel ->
                        plan += SyncPlanItem(
                            rel, SyncDecision.ARCHIVE_REMOTE, "本地已删除，移入云端回收站",
                            null, rEntry, b, bid, fmt, isDelete = true,
                        )
                    else ->
                        plan += SyncPlanItem(rel, SyncDecision.SKIP, "删除策略为不传播删除，保留云端文件", null, rEntry, b, bid, fmt)
                }
            } else {
                if (scheme.direction != SyncDirection.PUSH) {
                    when {
                        bid != null && bid in allBookIds ->
                            plan += SyncPlanItem(rel, SyncDecision.PULL_NEW, "云端新增", null, rEntry, b, bid, fmt)
                        scheme.autoImportRemote && !fmt.isNullOrEmpty() ->
                            plan += SyncPlanItem(rel, SyncDecision.PULL_IMPORT, "云端新书，自动导入本地书库", null, rEntry, b, null, fmt)
                        else ->
                            plan += SyncPlanItem(rel, SyncDecision.UNMATCHED_REMOTE, "无法匹配本地书库书籍 ID", null, rEntry, b, bid, fmt)
                    }
                } else {
                    plan += SyncPlanItem(rel, SyncDecision.SKIP, "单向推送模式跳过云端新增", null, rEntry, b, bid, fmt)
                }
            }
        }
        return plan
    }

    /** 单侧是否可能发生修改：先看哈希，再用 size + mtime(±2s) 作为廉价的快速判定。 */
    fun localPossiblyChanged(local: SyncFileEntry, base: SyncBaselineEntry?): Boolean {
        if (base == null) return true
        if (base.localHash == null) return true
        if (local.fileHash != null && local.fileHash == base.localHash) return false
        if (base.localSize != null && local.size != null &&
            base.localSize == local.size && base.localMtime != null && local.mtime != null &&
            abs(base.localMtime - local.mtime) < 2
        ) return false
        return true
    }

    fun remotePossiblyChanged(remote: SyncFileEntry, base: SyncBaselineEntry?): Boolean {
        if (base == null) return true
        if (base.remoteHash == null && base.remoteEtag == null) return true
        if (!remote.etag.isNullOrEmpty() && !base.remoteEtag.isNullOrEmpty() &&
            remote.etag == base.remoteEtag &&
            (remote.size == null || base.remoteSize == null || remote.size == base.remoteSize)
        ) return false
        if (!remote.fileHash.isNullOrEmpty() && remote.fileHash == base.remoteHash) return false
        if (base.remoteSize != null && remote.size != null &&
            base.remoteSize == remote.size && base.remoteMtime != null && remote.mtime != null &&
            abs(base.remoteMtime - remote.mtime) < 2
        ) return false
        return true
    }

    fun resolveConflictDecision(local: SyncFileEntry, remote: SyncFileEntry): SyncDecision {
        if (scheme.direction == SyncDirection.PUSH) return SyncDecision.CONFLICT_KEEP_LOCAL
        if (scheme.direction == SyncDirection.PULL) return SyncDecision.CONFLICT_KEEP_REMOTE
        return when (scheme.conflictPolicy) {
            SyncConflictPolicy.KEEP_NEWER ->
                if ((local.mtime ?: 0L) >= (remote.mtime ?: 0L)) {
                    SyncDecision.CONFLICT_KEEP_LOCAL
                } else {
                    SyncDecision.CONFLICT_KEEP_REMOTE
                }
            SyncConflictPolicy.KEEP_LARGER ->
                if ((local.size ?: 0L) >= (remote.size ?: 0L)) {
                    SyncDecision.CONFLICT_KEEP_LOCAL
                } else {
                    SyncDecision.CONFLICT_KEEP_REMOTE
                }
            SyncConflictPolicy.KEEP_BOTH -> SyncDecision.CONFLICT_KEEP_BOTH
            SyncConflictPolicy.SKIP -> SyncDecision.CONFLICT_SKIP
            SyncConflictPolicy.MANUAL -> SyncDecision.CONFLICT_MANUAL
        }
    }

    /**
     * 删除保护熔断：基线数 ≥ 5 且计划删除数超过 max(固定阈值, 基线数 × 比例) 时，
     * 把所有删除动作改判为 PROTECTED_DELETE（不执行，交给冲突队列/手动处理）。
     */
    fun applyDeleteProtection(plan: List<SyncPlanItem>, baselineCount: Int): DeleteProtectionResult {
        val deletes = plan.count { it.isDelete }
        if (deletes == 0) return DeleteProtectionResult(plan, false)
        val ratioLimit = if (baselineCount > 0) max(1, (baselineCount * scheme.deleteProtectRatio).toInt()) else scheme.deleteProtectCount
        val limit = max(scheme.deleteProtectCount, ratioLimit)
        if (baselineCount < 5 || deletes <= limit) return DeleteProtectionResult(plan, false)
        val reason = "触发删除保护：计划删除 $deletes 项，超过阈值 $limit"
        val guarded = plan.map { item ->
            if (!item.isDelete) {
                item
            } else {
                item.copy(decision = SyncDecision.PROTECTED_DELETE, reason = reason, isDelete = false)
            }
        }
        return DeleteProtectionResult(guarded, true)
    }
}
