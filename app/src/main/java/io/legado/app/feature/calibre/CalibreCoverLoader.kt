package io.legado.app.feature.calibre

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * 云书库封面的两级缓存：内存 LRU + 磁盘缓存（cacheDir/calibre-covers/<sourceId>/<bookId>.img）。
 * 只读；取不到封面时记入 missing，避免网格滚动时反复请求远端。
 */
class CalibreCoverLoader(private val cacheDir: File) {

    private val memory = object : LruCache<String, ImageBitmap>(COVER_MEMORY_CACHE_SIZE) {}

    private val missing = object : LruCache<String, Boolean>(MISSING_CACHE_SIZE) {}

    /** 限制并发远端拉取数量，避免快速滚动时把封面请求排成长队。 */
    private val fetchSemaphore = Semaphore(MAX_CONCURRENT_FETCH)

    fun memoryGet(sourceKey: String, bookId: Long): ImageBitmap? = memory.get(key(sourceKey, bookId))

    suspend fun load(sourceKey: String, bookId: Long, fetch: suspend () -> ByteArray?): ImageBitmap? {
        val key = key(sourceKey, bookId)
        memory.get(key)?.let { return it }
        if (missing.get(key) == true) return null
        val file = fileFor(sourceKey, bookId)
        val diskBytes = if (file.isFile && file.length() > 0L) {
            runCatching { file.readBytes() }.getOrNull()
        } else {
            null
        }
        // 磁盘命中直接解码，不占并发额度；未命中才受限流约束去远端拉取
        val bytes = diskBytes ?: fetchSemaphore.withPermit {
            val cachedOnDisk = if (file.isFile && file.length() > 0L) {
                runCatching { file.readBytes() }.getOrNull()
            } else {
                null
            }
            if (cachedOnDisk != null) {
                cachedOnDisk
            } else {
                val fetched = fetch()
                if (fetched != null && fetched.isNotEmpty()) save(file, fetched)
                fetched
            }
        }
        val bitmap = bytes?.let { decode(it) }
        if (bitmap == null) {
            missing.put(key, true)
            return null
        }
        memory.put(key, bitmap)
        return bitmap
    }

    private fun decode(bytes: ByteArray): ImageBitmap? = runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()

    private fun save(file: File, bytes: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun key(sourceKey: String, bookId: Long): String = "$sourceKey/$bookId"

    private fun fileFor(sourceKey: String, bookId: Long): File {
        val safe = sourceKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "source" }
        return File(File(cacheDir, safe), "$bookId.img")
    }

    private companion object {
        const val COVER_MEMORY_CACHE_SIZE = 200
        const val MISSING_CACHE_SIZE = 512
        const val MAX_CONCURRENT_FETCH = 5
    }
}
