package io.legado.app.domain.model

/**
 * 同步方向，与删除策略相互独立（对应 Calibre-Cloud-Format-Sync 的 DIR_* 常量）。
 */
enum class SyncDirection { BIDIRECTIONAL, PULL, PUSH }

/** 删除传播策略，对应插件 DEL_* 常量。 */
enum class SyncDeletePolicy { NONE, TRASH, PROPAGATE_ALL }

/** 冲突策略；电子书是二进制文件，永远不做内容合并（对应 CONFLICT_* 常量）。 */
enum class SyncConflictPolicy { KEEP_NEWER, KEEP_LARGER, KEEP_BOTH, MANUAL, SKIP }

/** 三方比较后规划出的单个动作，对应插件 DEC_* 常量。 */
enum class SyncDecision {
    SKIP,
    PUSH_NEW,
    PUSH_MODIFIED,
    PULL_NEW,
    PULL_MODIFIED,
    PULL_IMPORT,
    DELETE_LOCAL,
    ARCHIVE_REMOTE,
    CONFLICT_KEEP_LOCAL,
    CONFLICT_KEEP_REMOTE,
    CONFLICT_KEEP_BOTH,
    CONFLICT_MANUAL,
    CONFLICT_SKIP,
    ACK_DELETE,
    PROTECTED_DELETE,
    UNMATCHED_REMOTE,
}

/** 一次同步的配置，对应插件里 storage_scheme + 库级策略的组合。 */
data class SyncScheme(
    val direction: SyncDirection = SyncDirection.BIDIRECTIONAL,
    val deletePolicy: SyncDeletePolicy = SyncDeletePolicy.TRASH,
    val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.MANUAL,
    val trashDays: Int = 30,
    val deleteProtectCount: Int = 20,
    val deleteProtectRatio: Double = 0.30,
    val autoImportRemote: Boolean = true,
) {
    /** 收敛到引擎允许的边界，避免异常配置把保护阈值算成 0。 */
    fun normalized(): SyncScheme = copy(
        trashDays = trashDays.coerceAtLeast(1),
        deleteProtectCount = deleteProtectCount.coerceAtLeast(1),
        deleteProtectRatio = deleteProtectRatio.coerceIn(0.05, 1.0),
    )
}

/**
 * 单个格式文件在某一侧的归一化元数据。
 * mtime 为 Unix 秒；fileHash 是本地 SHA-256 十六进制小写。
 */
data class SyncFileEntry(
    val relPath: String,
    val isDir: Boolean = false,
    val size: Long? = null,
    val mtime: Long? = null,
    val etag: String? = null,
    val fileHash: String? = null,
    val remoteId: String? = null,
    val bookId: Long? = null,
    val format: String? = null,
)

/** 上次成功同步时的双端快照，三方比较的基线。 */
data class SyncBaselineEntry(
    val relPath: String,
    val bookId: Long? = null,
    val format: String? = null,
    val localHash: String? = null,
    val localMtime: Long? = null,
    val localSize: Long? = null,
    val remoteHash: String? = null,
    val remoteEtag: String? = null,
    val remoteMtime: Long? = null,
    val remoteSize: Long? = null,
    val remoteId: String? = null,
    val prevSyncTime: Long = 0L,
)

/** 规划器输出项；local/remote/baseline 携带当时快照，供执行器与冲突队列直接使用。 */
data class SyncPlanItem(
    val relPath: String,
    val decision: SyncDecision,
    val reason: String = "",
    val local: SyncFileEntry? = null,
    val remote: SyncFileEntry? = null,
    val baseline: SyncBaselineEntry? = null,
    val bookId: Long? = null,
    val format: String? = null,
    val isDelete: Boolean = false,
)

/** 冲突队列条目（对应插件 conflicts 表）；status 为 open / resolved。 */
data class SyncConflict(
    val relPath: String,
    val reason: String = "",
    val bookId: Long? = null,
    val format: String? = null,
    val localHash: String? = null,
    val localMtime: Long? = null,
    val localSize: Long? = null,
    val remoteHash: String? = null,
    val remoteMtime: Long? = null,
    val remoteSize: Long? = null,
    val remoteEtag: String? = null,
    val remoteId: String? = null,
    val detectedAt: Long = 0L,
    val status: String = STATUS_OPEN,
    val resolvedAt: Long? = null,
    val resolution: String? = null,
    val id: Long = 0L,
) {
    companion object {
        const val STATUS_OPEN = "open"
        const val STATUS_RESOLVED = "resolved"
    }
}

/** 同步历史条目（对应插件 sync_history 表），任务面板与历史页直接消费。 */
data class SyncHistoryRecord(
    val id: Long = 0L,
    val runId: String = "",
    val targetType: String = "",
    val direction: SyncDirection = SyncDirection.BIDIRECTIONAL,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val archivedRemote: Int = 0,
    val removedLocal: Int = 0,
    val conflictCopies: Int = 0,
    val conflictsQueued: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    val usedDelta: Boolean = false,
    val errors: List<String> = emptyList(),
)

/** 一次同步运行的统计（对应插件 SyncSummary）。 */
data class SyncSummary(
    val runId: String = "",
    val targetType: String = "",
    val targetScope: String = "",
    val direction: SyncDirection = SyncDirection.BIDIRECTIONAL,
    val deletePolicy: SyncDeletePolicy = SyncDeletePolicy.TRASH,
    val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.MANUAL,
    var uploaded: Int = 0,
    var downloaded: Int = 0,
    var imported: Int = 0,
    val archivedRemote: Int = 0,
    var removedLocal: Int = 0,
    var conflictCopies: Int = 0,
    var conflictsQueued: Int = 0,
    var skipped: Int = 0,
    var failed: Int = 0,
    var protectedDeletes: Int = 0,
    var purgedTrash: Int = 0,
    var cancelled: Boolean = false,
    var deleteProtectionTriggered: Boolean = false,
    var usedDelta: Boolean = false,
    val errors: MutableList<String> = mutableListOf(),
    val warnings: MutableList<String> = mutableListOf(),
    val startedAt: Long = 0L,
    var finishedAt: Long = 0L,
) {
    fun formatText(targetLabel: String = ""): String = buildString {
        val status = if (cancelled) "已取消" else "同步完成"
        append(
            "$status：上传 $uploaded、下载/导入 $downloaded、云端回收站 $archivedRemote、" +
                "本地删除 $removedLocal、冲突副本 $conflictCopies、待处理冲突 $conflictsQueued、" +
                "未变化 $skipped、失败 $failed。",
        )
        if (protectedDeletes > 0) {
            append("\n删除保护已拦截 $protectedDeletes 项删除操作（请检查书库或调整阈值）。")
        }
        if (imported > 0) append("\n其中自动导入新书 $imported 本。")
        if (purgedTrash > 0) append("\n已清理过期云端回收站文件 $purgedTrash 个。")
        if (usedDelta) append("\n增量检测：OneDrive Delta API。")
        if (targetLabel.isNotEmpty()) append("\n目标：$targetLabel")
        if (warnings.isNotEmpty()) append("\n\n提示：\n" + warnings.take(15).joinToString("\n"))
        if (errors.isNotEmpty()) append("\n\n详情：\n" + errors.take(25).joinToString("\n"))
    }
}
