package io.legado.app.data.source.calibre

import io.legado.app.model.localBook.LocalBook
import java.io.File
import java.security.MessageDigest

/** 复用上游 LocalBook：先把正文保存到「书籍保存位置」，再导入书架，确保文件持久、不被缓存清理。 */
class AndroidCalibreBookImporter : CalibreBookImporter {
    override fun import(path: String): String {
        val file = File(path)
        // 不同来源/不同书同名同格式不能互相覆盖：用来源短哈希 + 书籍 id + 原文件名生成唯一保存名。
        val targetName = uniqueFileName(file)
        // 必须保存到「设置 → 高级 → 书籍保存位置」（defaultBookTreeUri）；
        // 失败时给出可读提示，不再静默回退到缓存目录（缓存会被清理）。
        val uri = try {
            LocalBook.saveBookFile(file.inputStream(), targetName)
        } catch (e: Exception) {
            throw IllegalStateException(
                "保存书籍文件失败，请先在「设置 → 高级 → 书籍保存位置」设置保存目录，或检查存储权限",
                e,
            )
        }
        return LocalBook.importFile(uri).bookUrl
    }

    /** 从缓存路径派生保存文件名：c<来源段短哈希>_<bookId>_<原文件名>。 */
    private fun uniqueFileName(file: File): String {
        val normalized = file.absolutePath.replace('\\', '/')
        val booksMarker = "/calibre/books/"
        val booksIndex = normalized.lastIndexOf(booksMarker)
        val bookId: String
        val sourceSegment: String
        if (booksIndex >= 0) {
            val rest = normalized.substring(booksIndex + booksMarker.length)
            bookId = rest.substringBefore('/').ifBlank { "unknown" }
            val before = normalized.substring(0, booksIndex)
            val sourceMarker = "/sources/"
            val sourceIndex = before.lastIndexOf(sourceMarker)
            sourceSegment = if (sourceIndex >= 0) {
                before.substring(sourceIndex + sourceMarker.length)
            } else {
                before
            }
        } else {
            bookId = "unknown"
            sourceSegment = file.parentFile?.absolutePath?.replace('\\', '/') ?: normalized
        }
        val safeBookId = bookId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifEmpty { "unknown" }
        val originalName = file.name.ifBlank { "book" }
        return "c${shortHash(sourceSegment)}_${safeBookId}_$originalName"
    }

    private fun shortHash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(4).joinToString("") { "%02x".format(it) }
    }
}
