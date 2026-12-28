package io.legado.app.feature.calibre

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID

/**
 * 云书库封面的两级缓存：内存字节预算 LRU + 磁盘缓存（cacheDir/calibre-covers/<sourceId>/<bookId>.img）。
 * 只读；确认无封面/图片解码失败时记入 missing，网络等临时失败不记，避免一次抖动整会话没封面。
 */
class CalibreCoverLoader(private val cacheDir: File) {

    // BitmapFactory 默认 ARGB_8888，按 4 字节/像素估算字节数（width/height 为 ImageBitmap 成员）
    private val memory = SizedLruCache<String, ImageBitmap>(COVER_MEMORY_BUDGET_BYTES) {
        it.width.toLong() * it.height * 4L
    }

    private val missing = SizedLruCache<String, Boolean>(MISSING_CACHE_SIZE) { 1L }

    private val disk = CoverDiskCache(cacheDir)

    /** 限制并发远端拉取数量，避免快速滚动时把封面请求排成长队。 */
    private val fetchSemaphore = Semaphore(MAX_CONCURRENT_FETCH)

    /** 按文件路径分片的互斥锁，避免同一封面并发写入互相覆盖。 */
    private val saveLocks = Array(SAVE_LOCK_STRIPES) { Any() }

    private fun saveLock(file: File): Any =
        saveLocks[(file.absolutePath.hashCode() and Int.MAX_VALUE) % saveLocks.size]

    fun memoryGet(sourceKey: String, bookId: Long): ImageBitmap? = memory.get(key(sourceKey, bookId))

    /** 刷新成功（快照更新）后清掉 missing，让新增封面重新拉取。 */
    fun clearMissing() = missing.clear()

    /** 来源被删除后清掉该来源的磁盘、内存与 missing 缓存。 */
    fun clearSource(sourceKey: String) {
        val prefix = "$sourceKey/"
        memory.removeIf { it.startsWith(prefix) }
        missing.removeIf { it.startsWith(prefix) }
        disk.clearSource(sourceKey)
    }

    suspend fun load(
        sourceKey: String,
        bookId: Long,
        coverPath: String?,
        fetch: suspend () -> ByteArray?,
    ): ImageBitmap? {
        val key = key(sourceKey, bookId)
        memory.get(key)?.let { return it }
        if (missing.get(key) == true) return null
        // 元数据已确认没有封面，直接记 missing，不查库不触网
        if (coverPath == null) {
            missing.put(key, true)
            return null
        }
        val file = disk.fileFor(sourceKey, bookId)
        val diskBytes = readDisk(file)
        var fetchFailed = false
        // 磁盘命中直接解码，不占并发额度；未命中才受限流约束去远端拉取
        val bytes = diskBytes ?: fetchSemaphore.withPermit {
            val cachedOnDisk = readDisk(file)
            if (cachedOnDisk != null) {
                cachedOnDisk
            } else {
                val fetched = try {
                    fetch()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fetchFailed = true
                    null
                }
                if (fetched != null && fetched.isNotEmpty()) save(file, fetched)
                fetched
            }
        }
        if (bytes == null) {
            // 只有确认无封面才记 missing；网络/IO 异常留给下次重试
            if (!fetchFailed) missing.put(key, true)
            return null
        }
        val bitmap = decode(bytes)
        if (bitmap == null) {
            // 拿到字节但解码失败：图片本身坏了，重试无意义
            missing.put(key, true)
            return null
        }
        memory.put(key, bitmap)
        return bitmap
    }

    private fun readDisk(file: File): ByteArray? {
        if (!file.isFile || file.length() <= 0L) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        disk.touch(file)
        return bytes
    }

    private fun decode(bytes: ByteArray): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = coverSampleSize(bounds.outWidth, bounds.outHeight)
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }.getOrNull()

    private fun save(file: File, bytes: ByteArray) {
        var written = false
        synchronized(saveLock(file)) {
            val before = if (file.isFile) file.length() else 0L
            runCatching {
                file.parentFile?.mkdirs()
                // 唯一临时文件名且保持 .tmp 结尾，既能被 trimIfNeeded 跳过，也避免同封面并发覆盖。
                val tmp = File(file.parentFile, file.name + "." + UUID.randomUUID() + CoverDiskCache.TMP_SUFFIX)
                try {
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(file)) {
                        tmp.copyTo(file, overwrite = true)
                        tmp.delete()
                    }
                    disk.touch(file)
                    written = true
                } catch (t: Throwable) {
                    tmp.delete()
                    throw t
                }
            }
            if (written) disk.addBytes(file.length() - before)
        }
        disk.trimIfNeeded()
    }

    private fun key(sourceKey: String, bookId: Long): String = "$sourceKey/$bookId"

    private companion object {
        const val COVER_MEMORY_BUDGET_BYTES = 32L * 1024 * 1024
        const val MISSING_CACHE_SIZE = 512L
        const val MAX_CONCURRENT_FETCH = 5
        const val SAVE_LOCK_STRIPES = 32
    }
}
