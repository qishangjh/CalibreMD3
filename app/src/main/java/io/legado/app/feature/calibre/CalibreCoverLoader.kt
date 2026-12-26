package io.legado.app.feature.calibre

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

/**
 * 云书库封面的两级缓存：内存 LRU + 磁盘缓存（cacheDir/calibre-covers/<sourceId>/<bookId>.img）。
 * 只读；取不到封面时记入 missing，避免网格滚动时反复请求远端。
 */
class CalibreCoverLoader(private val cacheDir: File) {

    private val memory = object : LruCache<String, ImageBitmap>(48) {}

    private val missing = object : LruCache<String, Boolean>(256) {}

    fun memoryGet(sourceKey: String, bookId: Long): ImageBitmap? = memory.get(key(sourceKey, bookId))

    suspend fun load(sourceKey: String, bookId: Long, fetch: suspend () -> ByteArray?): ImageBitmap? {
        val key = key(sourceKey, bookId)
        memory.get(key)?.let { return it }
        if (missing.get(key) == true) return null
        val file = fileFor(sourceKey, bookId)
        val bytes = if (file.isFile && file.length() > 0L) {
            runCatching { file.readBytes() }.getOrNull()
        } else {
            val fetched = fetch()
            if (fetched != null && fetched.isNotEmpty()) save(file, fetched)
            fetched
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
}
