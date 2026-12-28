package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID

/** 将已落盘书籍交给上游导入器，返回导入后的 Book.bookUrl。 */
fun interface CalibreBookImporter {
    fun import(path: String): String
}

/** 按格式优先级按需下载正文并导入本地书架；纯 JVM 可测，不依赖 Android 类型。 */
class CalibreBookLauncher(
    private val blobs: BlobStore,
    private val cacheDir: String,
    private val importer: CalibreBookImporter,
    private val formatPriority: List<String> = DEFAULT_PRIORITY,
) {
    /** @param preferredFormat 用户在格式弹层里选中的格式；为空时按优先级选择。 */
    suspend fun prepare(book: CalibreBook, preferredFormat: String? = null): String {
        val format = selectFormat(book.formats, preferredFormat)
            ?: throw IllegalStateException("《${book.title}》没有支持的阅读格式")
        val token = format.format.trim()
        if (!isValidFormatToken(token)) {
            throw IllegalArgumentException("非法格式: ${format.format}")
        }
        val extension = token.lowercase()
        val safeName = sanitizeSegment(format.name).ifEmpty { "book" }
        val booksDir = File(cacheDir, "calibre/books/${book.id}").canonicalFile
        val target = File(booksDir, "$safeName.$extension").canonicalFile
        if (!target.path.startsWith(booksDir.path + File.separator)) {
            throw IllegalArgumentException("非法格式: ${format.format}")
        }
        // 缓存命中要求非空，且远端声明了大小（format.size > 0）时必须与缓存长度一致，避免远端更新后复用旧文件。
        val cacheValid = target.isFile && target.length() > 0 &&
            (format.size <= 0L || target.length() == format.size)
        if (!cacheValid) {
            download(format.relativePath, target, format.size)
        }
        return importer.import(target.absolutePath)
    }

    private fun selectFormat(formats: List<CalibreFormat>, preferredFormat: String?): CalibreFormat? {
        if (!preferredFormat.isNullOrBlank()) {
            formats.firstOrNull { it.format.equals(preferredFormat, ignoreCase = true) }?.let { return it }
        }
        val byPriority = formats.associateBy { it.format.uppercase() }
        return formatPriority.firstNotNullOfOrNull { byPriority[it] }
    }

    private suspend fun download(relativePath: String, target: File, expectedSize: Long) {
        target.parentFile?.mkdirs()
        // 唯一临时文件名，避免并发/重试互相覆盖半成品。
        val part = File(target.parentFile, "${target.name}.${UUID.randomUUID()}.part")
        val source: BlobSource = blobs.open(relativePath)
        val buffer = ByteArray(64 * 1024)
        try {
            try {
                part.outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        if (read > 0) out.write(buffer, 0, read)
                    }
                }
            } finally {
                source.close()
            }
            if (part.length() == 0L) {
                throw IllegalStateException("正文下载失败或为空: $relativePath")
            }
            // 远端声明了大小（expectedSize > 0）时，下载字节数必须与元数据一致，避免把截断/过期的内容当成正文。
            if (expectedSize > 0L && part.length() != expectedSize) {
                throw IllegalStateException("正文大小校验失败: $relativePath")
            }
            if (!part.renameTo(target)) {
                try {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                } catch (t: Throwable) {
                    part.delete()
                    throw t
                }
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    companion object {
        val DEFAULT_PRIORITY = listOf("EPUB", "MOBI", "AZW3", "PDF", "TXT")
    }
}
