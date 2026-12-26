package io.legado.app.data.source.calibre

import android.net.Uri
import io.legado.app.model.localBook.LocalBook
import java.io.File

/** 复用上游 LocalBook：先把正文保存到「书籍保存位置」，再导入书架，确保文件持久、不被缓存清理。 */
class AndroidCalibreBookImporter : CalibreBookImporter {
    override fun import(path: String): String {
        val file = File(path)
        // 优先保存到「设置 → 高级 → 书籍保存位置」（defaultBookTreeUri）；
        // 未设置或无权限时回退为直接导入缓存文件，保证至少能加入书架。
        val uri = runCatching {
            LocalBook.saveBookFile(file.inputStream(), file.name)
        }.getOrNull()
        val target = uri ?: Uri.fromFile(file)
        return LocalBook.importFile(target).bookUrl
    }
}
