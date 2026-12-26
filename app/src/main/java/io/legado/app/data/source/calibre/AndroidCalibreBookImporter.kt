package io.legado.app.data.source.calibre

import android.net.Uri
import io.legado.app.model.localBook.LocalBook
import java.io.File

/** 复用上游 LocalBook.importFile：生成 origin=localTag、bookUrl=落地路径 的 Book。 */
class AndroidCalibreBookImporter : CalibreBookImporter {
    override fun import(path: String): String =
        LocalBook.importFile(Uri.fromFile(File(path))).bookUrl
}
