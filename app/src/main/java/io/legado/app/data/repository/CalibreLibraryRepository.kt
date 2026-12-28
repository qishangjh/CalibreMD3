package io.legado.app.data.repository

import io.legado.app.data.source.calibre.CalibreMetadataReader
import io.legado.app.data.source.calibre.CalibreQueryRunner
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.isNotFound
import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreSyncResult
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * 编排只读同步 → 解析 → 缓存 → 查询。
 * 刷新失败时保留旧快照与旧句柄，书架不清空。
 */
class CalibreLibraryRepository(
    private val blobs: BlobStore,
    private val cacheDir: String,
    private val openRunner: (String) -> CalibreQueryRunner,
    private val metadataPath: String = "metadata.db",
) : CalibreLibraryGateway {

    private val mutex = Mutex()
    private val flightMutex = Mutex()
    /** 保护 reader/hash/指纹/closed 的内存状态切换，使非 suspend 的 close() 也能与刷新原子互斥。 */
    private val stateLock = Any()
    private var inFlight: CompletableDeferred<CalibreSyncResult>? = null
    @Volatile private var closed = false
    /** 当前 reader 的租约槽：查询期间持有引用，退役后等引用归零再关闭，避免并发查询命中已关闭的 SQLite。 */
    private var currentSlot: ReaderSlot? = null
    @Volatile private var currentHash: String? = null
    @Volatile private var currentFingerprint: Fingerprint? = null
    @Volatile private var currentSnapshot: String? = null

    override suspend fun books(filter: LibFilter): LibPage =
        withReader { it.queryBooks(filter) } ?: LibPage(emptyList(), 0, facets())

    override suspend fun facets(): LibFacets = withReader { it.facets() } ?: LibFacets()

    override suspend fun findBook(bookId: Long): CalibreBook? = withReader { it.findBook(bookId) }

    override suspend fun isReady(): Boolean = synchronized(stateLock) { !closed && currentSlot != null }

    /**
     * 书目录下的 cover.jpg（只读）。无封面或远端 404 返回 null（调用方记 missing）；
     * 其它读取失败（超时/5xx/鉴权/IO）向上抛，避免误记 missing。
     */
    override suspend fun cover(bookId: Long, coverPath: String?): ByteArray? {
        val path = coverPath ?: withReader { it.coverPath(bookId) } ?: return null
        return try {
            val source = blobs.open(path)
            try {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read > 0) {
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_COVER_BYTES) return null
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                source.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isNotFound(e)) null else throw e
        }
    }

    /** 从磁盘恢复上次持久化的书库快照（进程重启后首屏立即有数据）；没有可用快照返回 false。 */
    override suspend fun restoreSnapshot(): Boolean = mutex.withLock {
        if (closed) return@withLock false
        if (currentReaderPresent()) return@withLock true
        tryRestoreLocked()
    }

    /**
     * 并发/连续调用合并为一次在途刷新，后到者等待同一结果。
     * 实际刷新在 mutex 内串行执行；收尾清理放进 NonCancellable，避免取消时 inFlight 永不释放。
     */
    override suspend fun refresh(): CalibreSyncResult {
        while (true) {
            val (flight, owner) = flightMutex.withLock {
                val existing = inFlight
                if (existing != null) {
                    existing to false
                } else {
                    CompletableDeferred<CalibreSyncResult>().also { inFlight = it } to true
                }
            }
            if (!owner) {
                val joined = try {
                    flight.await()
                } catch (e: CancellationException) {
                    // 自己在途被取消则继续抛出；在途任务被取消则重新抢一次，避免永久等待
                    currentCoroutineContext().ensureActive()
                    null
                }
                if (joined != null) return joined
                continue
            }
            try {
                val result = mutex.withLock { refreshLocked() }
                flight.complete(result)
                return result
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    flightMutex.withLock { if (inFlight === flight) inFlight = null }
                    flight.cancel(e)
                }
                throw e
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    flightMutex.withLock { if (inFlight === flight) inFlight = null }
                    flight.completeExceptionally(t)
                }
                throw t
            } finally {
                withContext(NonCancellable) {
                    flightMutex.withLock { if (inFlight === flight) inFlight = null }
                }
            }
        }
    }

    private suspend fun refreshLocked(): CalibreSyncResult {
        if (closed) return closedResult()
        if (!currentReaderPresent()) tryRestoreLocked()
        val targetDir = File(cacheDir, "calibre").apply { mkdirs() }
        val snapshotFile = File(targetDir, SNAPSHOT_NAME)
        val tempFile = File(targetDir, "metadata.${UUID.randomUUID()}.tmp")
        val partFile = File(targetDir, "${tempFile.name}.part")
        try {
            // 先探测远端指纹（size + cTag）；一致且本地已有可用快照时不下载
            val fingerprint = probeFingerprint()
            if (fingerprint != null && currentReaderPresent() && fingerprint == currentFingerprint) {
                return CalibreSyncResult(
                    updated = false,
                    bookCount = currentBookCount(),
                    dbHash = currentHash.orEmpty(),
                    usedCachedSnapshot = true,
                )
            }

            val digest = downloadMetadata(tempFile)
            val hash = digest.joinToString("") { "%02x".format(it) }
            if (hash == currentHash && currentReaderPresent()) {
                tempFile.delete()
                // 探测失败（fingerprint=null）时不要抹掉原本有效的指纹
                if (fingerprint != null && writeHashFile(targetDir, hash, fingerprint)) {
                    currentFingerprint = fingerprint
                }
                return CalibreSyncResult(
                    updated = false,
                    bookCount = currentBookCount(),
                    dbHash = hash,
                    usedCachedSnapshot = true,
                )
            }

            // 双缓冲：新快照先写到独立临时文件并完成打开与校验，磁盘/内存状态均未改动
            val newReader = CalibreMetadataReader(openRunner(tempFile.absolutePath))
            val count: Int = try {
                newReader.queryBooks(LibFilter(limit = 1)).total
            } catch (t: Throwable) {
                runCatching { newReader.close() }
                throw t
            }
            return commitSnapshot(targetDir, snapshotFile, tempFile, hash, fingerprint, newReader, count)
        } catch (e: CancellationException) {
            tempFile.delete()
            partFile.delete()
            throw e
        } catch (e: OneDriveAuthRequiredException) {
            tempFile.delete()
            partFile.delete()
            throw e
        } catch (e: SourceAuthRequiredException) {
            tempFile.delete()
            partFile.delete()
            throw e
        } catch (t: Throwable) {
            tempFile.delete()
            partFile.delete()
            return CalibreSyncResult(
                updated = false,
                bookCount = currentBookCount(),
                dbHash = currentHash.orEmpty(),
                usedCachedSnapshot = currentReaderPresent(),
                error = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    /**
     * 临界区内原子提交新快照：替换 metadata.db → 写指纹 → 切换内存 reader/状态。
     * 任一步失败都回滚磁盘并保留旧 reader、旧 hash 与旧指纹。
     */
    private fun commitSnapshot(
        targetDir: File,
        snapshotFile: File,
        newFile: File,
        hash: String,
        fingerprint: Fingerprint?,
        newReader: CalibreMetadataReader,
        count: Int,
    ): CalibreSyncResult {
        var oldReaderToClose: CalibreMetadataReader? = null
        val result = synchronized(stateLock) {
            if (closed) {
                runCatching { newReader.close() }
                newFile.delete()
                throw IllegalStateException("书库已关闭")
            }
            val hashFile = File(targetDir, HASH_NAME)
            val oldHashText = runCatching { hashFile.readText() }.getOrNull()
            val backup = File(targetDir, "$SNAPSHOT_NAME.bak")
            backup.delete()
            val hadOld = snapshotFile.isFile
            if (hadOld && !snapshotFile.renameTo(backup)) {
                runCatching { newReader.close() }
                newFile.delete()
                throw IllegalStateException("旧快照备份失败")
            }
            var placed = newFile.renameTo(snapshotFile)
            if (!placed) {
                placed = runCatching { newFile.copyTo(snapshotFile, overwrite = true) }.isSuccess
                newFile.delete()
            }
            if (!placed) {
                if (hadOld) backup.renameTo(snapshotFile)
                runCatching { newReader.close() }
                throw IllegalStateException("新快照落盘失败")
            }
            if (!writeHashFile(targetDir, hash, fingerprint)) {
                // 回滚磁盘：恢复旧快照与旧 hash，内存状态保持不动
                snapshotFile.delete()
                if (hadOld) backup.renameTo(snapshotFile)
                if (oldHashText != null) {
                    runCatching { hashFile.writeText(oldHashText) }
                } else {
                    runCatching { hashFile.delete() }
                }
                runCatching { newReader.close() }
                throw IllegalStateException("写入指纹失败")
            }
            val oldSlot = currentSlot
            currentSlot = ReaderSlot(newReader)
            currentHash = hash
            currentFingerprint = fingerprint
            currentSnapshot = snapshotFile.absolutePath
            backup.delete()
            if (oldSlot != null && retireSlotLocked(oldSlot)) {
                oldReaderToClose = oldSlot.reader
            }
            CalibreSyncResult(updated = true, bookCount = count, dbHash = hash, usedCachedSnapshot = false)
        }
        oldReaderToClose?.let { runCatching { it.close() } }
        return result
    }

    /** 尝试打开上次落盘的稳定快照；失败则清理残留文件。调用方需持有 mutex。 */
    private fun tryRestoreLocked(): Boolean {
        if (closed) return false
        val dir = File(cacheDir, "calibre")
        val snapshotFile = File(dir, SNAPSHOT_NAME)
        val backupFile = File(dir, "$SNAPSHOT_NAME.bak")
        val hashFile = File(dir, HASH_NAME)
        // 提交中断遗留的备份优先还原
        if (!snapshotFile.isFile && backupFile.isFile) backupFile.renameTo(snapshotFile)
        // 清理旧版本遗留的临时快照文件
        runCatching {
            dir.listFiles { f ->
                f.name.startsWith("metadata.") && f.name != SNAPSHOT_NAME && f.name != HASH_NAME &&
                    (f.name.endsWith(".db") || f.name.endsWith(".tmp") || f.name.endsWith(".bak"))
            }?.forEach { it.delete() }
            dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        }
        if (!snapshotFile.isFile || snapshotFile.length() == 0L) return false
        return try {
            val restored = CalibreMetadataReader(openRunner(snapshotFile.absolutePath))
            try {
                restored.queryBooks(LibFilter(limit = 1))
            } catch (t: Throwable) {
                restored.close()
                throw t
            }
            val meta = readHashFile(hashFile)
            synchronized(stateLock) {
                if (closed) {
                    runCatching { restored.close() }
                    return false
                }
                currentSlot = ReaderSlot(restored)
                currentSnapshot = snapshotFile.absolutePath
                currentHash = meta.first
                currentFingerprint = meta.second
            }
            true
        } catch (t: Throwable) {
            runCatching { snapshotFile.delete() }
            runCatching { hashFile.delete() }
            false
        }
    }

    /** 探测失败（不支持 list、字段缺失、网络异常）一律返回 null，退回完整下载。 */
    private suspend fun probeFingerprint(): Fingerprint? {
        val path = metadataPath.trim('/')
        val dir = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return try {
            val entry = blobs.list(dir).firstOrNull { !it.isDir && it.name == name } ?: return null
            val cTag = entry.cTag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // size 缺失（0）时仍可用 cTag 判定
            Fingerprint(entry.size.coerceAtLeast(0L), cTag)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
    }

    /** 返回是否成功写入；失败时由调用方回滚，避免出现"新 db + 旧指纹"。 */
    private fun writeHashFile(dir: File, hash: String, fingerprint: Fingerprint?): Boolean = try {
        val tmp = File(dir, "$HASH_NAME.tmp")
        // 第一行 hash；第二、三行为探测指纹（size / cTag），缺省为空表示不可判
        val text = listOf(
            hash,
            fingerprint?.size?.toString().orEmpty(),
            fingerprint?.cTag?.replace('\n', ' ').orEmpty(),
        ).joinToString("\n")
        tmp.writeText(text)
        val target = File(dir, HASH_NAME)
        if (target.exists()) target.delete()
        if (tmp.renameTo(target)) {
            true
        } else {
            tmp.delete()
            false
        }
    } catch (t: Throwable) {
        false
    }

    /** 兼容旧格式（纯 hash 单行）：解析不到指纹时指纹视为未知，下次走完整下载。 */
    private fun readHashFile(file: File): Pair<String?, Fingerprint?> {
        if (!file.isFile) return null to null
        val text = runCatching { file.readText() }.getOrNull()?.trim().orEmpty()
        if (text.isEmpty()) return null to null
        val lines = text.split('\n').map { it.trim() }
        val hash = lines.firstOrNull()?.takeIf { it.isNotEmpty() }
        if (lines.size < 3) return hash to null
        val size = lines[1].toLongOrNull() ?: return hash to null
        val cTag = lines[2].takeIf { it.isNotEmpty() } ?: return hash to null
        return hash to Fingerprint(size.coerceAtLeast(0L), cTag)
    }

    /**
     * 关闭仓库：与刷新切换互斥，清空全部状态，避免已关闭仓库被复活。
     * 正在执行的查询继续持有旧 reader 租约，等其结束后再关闭，不打断在途查询。
     */
    fun close() {
        var toClose: CalibreMetadataReader? = null
        synchronized(stateLock) {
            closed = true
            currentSlot?.let { slot ->
                if (retireSlotLocked(slot)) toClose = slot.reader
            }
            currentSlot = null
            currentHash = null
            currentFingerprint = null
            currentSnapshot = null
        }
        toClose?.let { runCatching { it.close() } }
    }

    private fun closedResult(): CalibreSyncResult = CalibreSyncResult(
        updated = false,
        bookCount = 0,
        dbHash = "",
        usedCachedSnapshot = false,
        error = "书库已关闭",
    )

    private data class Fingerprint(val size: Long, val cTag: String)

    private companion object {
        const val MAX_COVER_BYTES = 8 * 1024 * 1024
        const val SNAPSHOT_NAME = "metadata.db"
        const val HASH_NAME = "metadata.hash"
    }

    private fun currentBookCount(): Int =
        withReader { it.queryBooks(LibFilter(limit = 1)).total } ?: 0

    private fun currentReaderPresent(): Boolean = synchronized(stateLock) { currentSlot != null }

    private inline fun <T> withReader(block: (CalibreMetadataReader) -> T): T? {
        val slot = acquireSlot() ?: return null
        try {
            return block(slot.reader)
        } finally {
            releaseSlot(slot)
        }
    }

    private fun acquireSlot(): ReaderSlot? {
        var slot: ReaderSlot? = null
        synchronized(stateLock) {
            if (!closed) {
                currentSlot?.let {
                    it.refs++
                    slot = it
                }
            }
        }
        return slot
    }

    private fun releaseSlot(slot: ReaderSlot) {
        var closeReader = false
        synchronized(stateLock) {
            if (slot.refs > 0) slot.refs--
            if (slot.refs == 0 && slot.retired && !slot.closed) {
                slot.closed = true
                closeReader = true
            }
        }
        if (closeReader) runCatching { slot.reader.close() }
    }

    /** 调用方需持有 stateLock；返回 true 表示引用已归零，需在锁外关闭。 */
    private fun retireSlotLocked(slot: ReaderSlot): Boolean {
        slot.retired = true
        if (slot.refs == 0 && !slot.closed) {
            slot.closed = true
            return true
        }
        return false
    }

    private class ReaderSlot(val reader: CalibreMetadataReader) {
        var refs = 0
        var retired = false
        var closed = false
    }

    private suspend fun downloadMetadata(target: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val source: BlobSource = blobs.open(metadataPath)
        val buffer = ByteArray(64 * 1024)
        try {
            File(target.parentFile, "${target.name}.part").outputStream().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read > 0) {
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                }
            }
        } finally {
            source.close()
        }
        val part = File(target.parentFile, "${target.name}.part")
        if (!part.renameTo(target) || target.length() == 0L) {
            part.delete()
            throw IllegalStateException("metadata.db 下载为空或落盘失败")
        }
        return digest.digest()
    }
}
