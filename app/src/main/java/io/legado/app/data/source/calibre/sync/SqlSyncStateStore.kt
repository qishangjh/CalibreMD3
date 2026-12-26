package io.legado.app.data.source.calibre.sync

import io.legado.app.domain.model.SyncBaselineEntry
import io.legado.app.domain.model.SyncConflict
import io.legado.app.domain.model.SyncDirection
import io.legado.app.domain.model.SyncHistoryRecord
import io.legado.app.domain.model.SyncSummary
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 同步状态库：基线 / 冲突队列 / 历史 / 配置。
 * 表结构与插件 `state_store.py` 对齐（meta / sync_state / conflicts / pending_ops / sync_history），
 * 所有读写都带 `scope`（= 书库来源 id）做隔离；pending_ops 表先建好，执行器落地时再补读写。
 */
class SqlSyncStateStore(
    private val db: SyncSqlDb,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {

    init {
        ensureSchema()
    }

    private fun ensureSchema() {
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS meta (
                scope TEXT NOT NULL,
                key TEXT NOT NULL,
                value TEXT,
                updated_at INTEGER,
                PRIMARY KEY (scope, key)
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS sync_state (
                scope TEXT NOT NULL,
                rel_path TEXT NOT NULL,
                book_id INTEGER,
                fmt TEXT,
                local_hash TEXT,
                local_mtime INTEGER,
                local_size INTEGER,
                remote_hash TEXT,
                remote_etag TEXT,
                remote_mtime INTEGER,
                remote_size INTEGER,
                remote_id TEXT,
                prev_sync_time INTEGER,
                PRIMARY KEY (scope, rel_path)
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS conflicts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                scope TEXT NOT NULL,
                rel_path TEXT NOT NULL,
                reason TEXT,
                book_id INTEGER,
                fmt TEXT,
                local_hash TEXT,
                local_mtime INTEGER,
                local_size INTEGER,
                remote_hash TEXT,
                remote_mtime INTEGER,
                remote_size INTEGER,
                remote_etag TEXT,
                remote_id TEXT,
                detected_at INTEGER,
                status TEXT DEFAULT 'open',
                resolved_at INTEGER,
                resolution TEXT,
                UNIQUE(scope, rel_path)
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS pending_ops (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                run_id TEXT NOT NULL,
                scope TEXT NOT NULL,
                rel_path TEXT NOT NULL,
                decision TEXT NOT NULL,
                book_id INTEGER,
                fmt TEXT,
                reason TEXT,
                status TEXT DEFAULT 'pending',
                retries INTEGER DEFAULT 0,
                last_error TEXT,
                updated_at INTEGER
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS sync_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                run_id TEXT NOT NULL,
                scope TEXT NOT NULL,
                target_type TEXT,
                direction TEXT,
                started_at INTEGER,
                finished_at INTEGER,
                uploaded INTEGER DEFAULT 0,
                downloaded INTEGER DEFAULT 0,
                archived_remote INTEGER DEFAULT 0,
                removed_local INTEGER DEFAULT 0,
                conflict_copies INTEGER DEFAULT 0,
                conflicts_queued INTEGER DEFAULT 0,
                skipped INTEGER DEFAULT 0,
                failed INTEGER DEFAULT 0,
                cancelled INTEGER DEFAULT 0,
                used_delta INTEGER DEFAULT 0,
                errors_json TEXT
            )
            """.trimIndent(),
        )
    }

    // --- meta：增量扫描游标、上次同步时间等 ---

    fun getMeta(scope: String, key: String, default: String? = null): String? =
        db.query("SELECT value FROM meta WHERE scope = ? AND key = ?", listOf(scope, key))
            .firstOrNull()
            ?.rowString("value")
            ?: default

    fun setMeta(scope: String, key: String, value: String?) {
        upsert(
            updateSql = "UPDATE meta SET value = ?, updated_at = ? WHERE scope = ? AND key = ?",
            updateArgs = listOf(value, now(), scope, key),
            insertSql = "INSERT INTO meta (scope, key, value, updated_at) VALUES (?, ?, ?, ?)",
            insertArgs = listOf(scope, key, value, now()),
        )
    }

    // --- 基线 ---

    fun loadBaselines(scope: String): Map<String, SyncBaselineEntry> {
        val rows = db.query(
            "SELECT rel_path, book_id, fmt, local_hash, local_mtime, local_size, " +
                "remote_hash, remote_etag, remote_mtime, remote_size, remote_id, prev_sync_time " +
                "FROM sync_state WHERE scope = ?",
            listOf(scope),
        )
        return rows.mapNotNull { row ->
            val rel = row.rowString("rel_path") ?: return@mapNotNull null
            rel to SyncBaselineEntry(
                relPath = rel,
                bookId = row.rowLong("book_id"),
                format = row.rowString("fmt"),
                localHash = row.rowString("local_hash"),
                localMtime = row.rowLong("local_mtime"),
                localSize = row.rowLong("local_size"),
                remoteHash = row.rowString("remote_hash"),
                remoteEtag = row.rowString("remote_etag"),
                remoteMtime = row.rowLong("remote_mtime"),
                remoteSize = row.rowLong("remote_size"),
                remoteId = row.rowString("remote_id"),
                prevSyncTime = row.rowLong("prev_sync_time") ?: 0L,
            )
        }.toMap()
    }

    fun upsertBaseline(scope: String, entry: SyncBaselineEntry) {
        val fields = listOf(
            entry.bookId, entry.format, entry.localHash, entry.localMtime, entry.localSize,
            entry.remoteHash, entry.remoteEtag, entry.remoteMtime, entry.remoteSize, entry.remoteId,
            entry.prevSyncTime,
        )
        upsert(
            updateSql = "UPDATE sync_state SET book_id = ?, fmt = ?, local_hash = ?, local_mtime = ?, " +
                "local_size = ?, remote_hash = ?, remote_etag = ?, remote_mtime = ?, remote_size = ?, " +
                "remote_id = ?, prev_sync_time = ? WHERE scope = ? AND rel_path = ?",
            updateArgs = fields + listOf(scope, entry.relPath),
            insertSql = "INSERT INTO sync_state (book_id, fmt, local_hash, local_mtime, local_size, " +
                "remote_hash, remote_etag, remote_mtime, remote_size, remote_id, prev_sync_time, scope, rel_path) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            insertArgs = fields + listOf(scope, entry.relPath),
        )
    }

    fun deleteBaseline(scope: String, relPath: String) {
        db.exec("DELETE FROM sync_state WHERE scope = ? AND rel_path = ?", listOf(scope, relPath))
    }

    // --- 冲突队列 ---

    fun upsertConflict(scope: String, conflict: SyncConflict) {
        val detectedAt = if (conflict.detectedAt > 0) conflict.detectedAt else now()
        val fields = listOf(
            conflict.reason, conflict.bookId, conflict.format,
            conflict.localHash, conflict.localMtime, conflict.localSize,
            conflict.remoteHash, conflict.remoteMtime, conflict.remoteSize,
            conflict.remoteEtag, conflict.remoteId, detectedAt,
            SyncConflict.STATUS_OPEN, null, null,
        )
        upsert(
            updateSql = "UPDATE conflicts SET reason = ?, book_id = ?, fmt = ?, local_hash = ?, " +
                "local_mtime = ?, local_size = ?, remote_hash = ?, remote_mtime = ?, remote_size = ?, " +
                "remote_etag = ?, remote_id = ?, detected_at = ?, status = ?, resolved_at = ?, resolution = ? " +
                "WHERE scope = ? AND rel_path = ?",
            updateArgs = fields + listOf(scope, conflict.relPath),
            insertSql = "INSERT INTO conflicts (reason, book_id, fmt, local_hash, local_mtime, local_size, " +
                "remote_hash, remote_mtime, remote_size, remote_etag, remote_id, detected_at, status, " +
                "resolved_at, resolution, scope, rel_path) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            insertArgs = fields + listOf(scope, conflict.relPath),
        )
    }

    fun listConflicts(scope: String, status: String? = SyncConflict.STATUS_OPEN): List<SyncConflict> {
        val sql = buildString {
            append("SELECT * FROM conflicts WHERE scope = ?")
            if (status != null) append(" AND status = ?")
            append(" ORDER BY detected_at DESC, id DESC")
        }
        val args = if (status != null) listOf(scope, status) else listOf(scope)
        return db.query(sql, args).map { row ->
            SyncConflict(
                id = row.rowLong("id") ?: 0L,
                relPath = row.rowString("rel_path") ?: "",
                reason = row.rowString("reason") ?: "",
                bookId = row.rowLong("book_id"),
                format = row.rowString("fmt"),
                localHash = row.rowString("local_hash"),
                localMtime = row.rowLong("local_mtime"),
                localSize = row.rowLong("local_size"),
                remoteHash = row.rowString("remote_hash"),
                remoteMtime = row.rowLong("remote_mtime"),
                remoteSize = row.rowLong("remote_size"),
                remoteEtag = row.rowString("remote_etag"),
                remoteId = row.rowString("remote_id"),
                detectedAt = row.rowLong("detected_at") ?: 0L,
                status = row.rowString("status") ?: SyncConflict.STATUS_OPEN,
                resolvedAt = row.rowLong("resolved_at"),
                resolution = row.rowString("resolution"),
            )
        }
    }

    fun resolveConflict(scope: String, relPath: String, resolution: String) {
        db.exec(
            "UPDATE conflicts SET status = ?, resolved_at = ?, resolution = ? WHERE scope = ? AND rel_path = ?",
            listOf(SyncConflict.STATUS_RESOLVED, now(), resolution, scope, relPath),
        )
    }

    // --- 历史 ---

    fun recordHistory(scope: String, summary: SyncSummary) {
        val finished = if (summary.finishedAt > 0) summary.finishedAt else now()
        val errorsJson = Json.encodeToString(ListSerializer(String.serializer()), summary.errors)
        db.exec(
            "INSERT INTO sync_history (run_id, scope, target_type, direction, started_at, finished_at, " +
                "uploaded, downloaded, archived_remote, removed_local, conflict_copies, conflicts_queued, " +
                "skipped, failed, cancelled, used_delta, errors_json) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            listOf(
                summary.runId, scope, summary.targetType, summary.direction.name, summary.startedAt, finished,
                summary.uploaded, summary.downloaded, summary.archivedRemote, summary.removedLocal,
                summary.conflictCopies, summary.conflictsQueued, summary.skipped, summary.failed,
                if (summary.cancelled) 1 else 0, if (summary.usedDelta) 1 else 0, errorsJson,
            ),
        )
    }

    fun listHistory(scope: String, limit: Int = 30): List<SyncHistoryRecord> {
        val safeLimit = limit.coerceIn(1, 500)
        return db.query(
            "SELECT * FROM sync_history WHERE scope = ? ORDER BY id DESC LIMIT $safeLimit",
            listOf(scope),
        ).map { row ->
            SyncHistoryRecord(
                id = row.rowLong("id") ?: 0L,
                runId = row.rowString("run_id") ?: "",
                targetType = row.rowString("target_type") ?: "",
                direction = runCatching {
                    SyncDirection.valueOf(row.rowString("direction") ?: SyncDirection.BIDIRECTIONAL.name)
                }.getOrDefault(SyncDirection.BIDIRECTIONAL),
                startedAt = row.rowLong("started_at") ?: 0L,
                finishedAt = row.rowLong("finished_at") ?: 0L,
                uploaded = row.rowInt("uploaded"),
                downloaded = row.rowInt("downloaded"),
                archivedRemote = row.rowInt("archived_remote"),
                removedLocal = row.rowInt("removed_local"),
                conflictCopies = row.rowInt("conflict_copies"),
                conflictsQueued = row.rowInt("conflicts_queued"),
                skipped = row.rowInt("skipped"),
                failed = row.rowInt("failed"),
                cancelled = row.rowBool("cancelled"),
                usedDelta = row.rowBool("used_delta"),
                errors = row.rowString("errors_json")?.let { raw ->
                    runCatching { Json.decodeFromString(ListSerializer(String.serializer()), raw) }
                        .getOrDefault(emptyList())
                } ?: emptyList(),
            )
        }
    }

    private fun upsert(updateSql: String, updateArgs: List<Any?>, insertSql: String, insertArgs: List<Any?>) {
        db.transaction {
            val changed = db.exec(updateSql, updateArgs)
            if (changed == 0) db.exec(insertSql, insertArgs)
        }
    }
}
