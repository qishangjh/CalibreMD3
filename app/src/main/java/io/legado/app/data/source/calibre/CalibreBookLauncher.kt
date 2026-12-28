package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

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
        if (!target.isFile || target.length() == 0L) {
            download(format.relativePath, target)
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

    private suspend fun download(relativePath: String, target: File) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "${target.name}.part")
        val source: BlobSource = blobs.open(relativePath)
        val buffer = ByteArray(64 * 1024)
        try {
            part.outputStream().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read > 0) out.write(buffer, 0, read)
                }
            }
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } finally {
            source.close()
        }
        if (part.length() == 0L || !part.renameTo(target)) {
            part.delete()
            throw IllegalStateException("正文下载失败或为空: $relativePath")
        }
    }

    companion object {
        val DEFAULT_PRIORITY = listOf("EPUB", "MOBI", "AZW3", "PDF", "TXT")
    }
}
