package io.legado.app.data.repository

import io.legado.app.data.source.calibre.CalibreMetadataReader
import io.legado.app.data.source.calibre.CalibreQueryRunner
import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreSyncResult
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    @Volatile private var reader: CalibreMetadataReader? = null
    @Volatile private var currentHash: String? = null
    @Volatile private var currentSnapshot: String? = null

    override suspend fun books(filter: LibFilter): LibPage =
        reader?.queryBooks(filter) ?: LibPage(emptyList(), 0, facets())

    override suspend fun facets(): LibFacets = reader?.facets() ?: LibFacets()

    override suspend fun findBook(bookId: Long): CalibreBook? = reader?.findBook(bookId)

    override suspend fun isReady(): Boolean = reader != null

    /** 书目录下的 cover.jpg（只读）；超过 8 MB 或失败按无封面处理。 */
    override suspend fun cover(bookId: Long): ByteArray? {
        val book = reader?.findBook(bookId) ?: return null
        val path = book.coverPath ?: return null
        return try {
            val source = blobs.open(path)
            try {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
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
            null
        }
    }

    /** 从磁盘恢复上次持久化的书库快照（进程重启后首屏立即有数据）；没有可用快照返回 false。 */
    override suspend fun restoreSnapshot(): Boolean = mutex.withLock {
        if (reader != null) return@withLock true
        tryRestoreLocked()
    }

    override suspend fun refresh(): CalibreSyncResult = mutex.withLock {
        if (reader == null) tryRestoreLocked()
        val targetDir = File(cacheDir, "calibre").apply { mkdirs() }
        val snapshotFile = File(targetDir, SNAPSHOT_NAME)
        val tempFile = File(targetDir, "metadata.${UUID.randomUUID()}.tmp")
        try {
            val digest = downloadMetadata(tempFile)
            val hash = digest.joinToString("") { "%02x".format(it) }
            if (hash == currentHash && reader != null) {
                tempFile.delete()
                return@withLock CalibreSyncResult(
                    updated = false,
                    bookCount = currentBookCount(),
                    dbHash = hash,
                    usedCachedSnapshot = true,
                )
            }

            // 先验证临时文件里是一个可读的元数据库
            val probeRunner = openRunner(tempFile.absolutePath)
            val probeReader = CalibreMetadataReader(probeRunner)
            val count: Int = try {
                probeReader.queryBooks(LibFilter(limit = 1)).total
            } finally {
                probeReader.close()
            }

            val oldReader = reader
            reader = null
            oldReader?.close()

            // 原子替换稳定快照路径，新 reader 始终打开 metadata.db 本身，避免持有临时文件名
            writeHashFile(targetDir, hash)
            if (snapshotFile.exists()) snapshotFile.delete()
            if (!tempFile.renameTo(snapshotFile)) {
                tempFile.copyTo(snapshotFile, overwrite = true)
                tempFile.delete()
            }

            val newReader = CalibreMetadataReader(openRunner(snapshotFile.absolutePath))
            reader = newReader
            currentHash = hash
            currentSnapshot = snapshotFile.absolutePath
            CalibreSyncResult(updated = true, bookCount = count, dbHash = hash, usedCachedSnapshot = false)
        } catch (t: Throwable) {
            tempFile.delete()
            File(targetDir, "${tempFile.name}.part").delete()
            CalibreSyncResult(
                updated = false,
                bookCount = currentBookCount(),
                dbHash = currentHash.orEmpty(),
                usedCachedSnapshot = reader != null,
                error = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    /** 尝试打开上次落盘的稳定快照；失败则清理残留文件。调用方需持有 mutex。 */
    private fun tryRestoreLocked(): Boolean {
        val dir = File(cacheDir, "calibre")
        val snapshotFile = File(dir, SNAPSHOT_NAME)
        val hashFile = File(dir, HASH_NAME)
        // 清理旧版本遗留的临时快照文件
        runCatching {
            dir.listFiles { f ->
                f.name.startsWith("metadata.") && f.name != SNAPSHOT_NAME && f.name != HASH_NAME &&
                    (f.name.endsWith(".db") || f.name.endsWith(".tmp"))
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
            reader = restored
            currentSnapshot = snapshotFile.absolutePath
            currentHash = if (hashFile.isFile) hashFile.readText().trim().ifBlank { null } else null
            true
        } catch (t: Throwable) {
            runCatching { snapshotFile.delete() }
            runCatching { hashFile.delete() }
            false
        }
    }

    private fun writeHashFile(dir: File, hash: String) {
        runCatching {
            val tmp = File(dir, "$HASH_NAME.tmp")
            tmp.writeText(hash)
            val target = File(dir, HASH_NAME)
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    fun close() {
        reader?.close()
        reader = null
    }

    private companion object {
        const val MAX_COVER_BYTES = 8 * 1024 * 1024
        const val SNAPSHOT_NAME = "metadata.db"
        const val HASH_NAME = "metadata.hash"
    }

    private fun currentBookCount(): Int =
        reader?.queryBooks(LibFilter(limit = 1))?.total ?: 0

    private suspend fun downloadMetadata(target: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val source: BlobSource = blobs.open(metadataPath)
        val buffer = ByteArray(64 * 1024)
        try {
            File(target.parentFile, "${target.name}.part").outputStream().use { out ->
                while (true) {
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
