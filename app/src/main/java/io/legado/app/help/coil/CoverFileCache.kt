package io.legado.app.help.coil

import io.legado.app.utils.MD5Utils
import splitties.init.appCtx
import java.io.File

/** The per-book default marker and an empty address both mean no real cover was selected. */
internal const val DefaultCoverPath = "use_default_cover"

internal fun isDefaultCoverPath(path: String?): Boolean =
    path.isNullOrBlank() || path == DefaultCoverPath

/**
 * filesDir 下的持久化封面文件缓存（不受“清除缓存”策略与系统低存储回收影响）。
 *
 * 存在的理由：封面链路的缓存键传统上落在 AnalyzeUrl 解析出的最终 URL 上，而不少
 * 书源的封面最终 URL 带时效 token/签名，每次解析都不同 → Coil 与 OkHttp 缓存全部
 * miss，重启后书架要重新走网络；解析过程还会执行书源 headerRule/coverUrl 里的
 * JS/Java 检查脚本，触发“未登录”“非官方版本”等书源自定义弹窗。
 *
 * 因此这里以【书架/详情页存下的原始封面地址】（稳定）的 MD5 为键保存解密后的图片字节：
 * - CoverInterceptor 命中时直接改写请求为本地文件，完全跳过规则解析与网络，
 *   重启加载、编辑页重载封面都不再执行书源脚本。
 * - 封面链接真的变化（换源/刷新详情）时 key 变化，自动回退到解析+网络路径。
 * - 总量上限 100MB，LRU 修剪到 80MB；单文件上限 20MB。
 * - 设置 → 下载与缓存 → “清除封面缓存”会连同本目录一起清空（见 HttpHelper.clearHttpCache）。
 */
object CoverFileCache {

    /** 持久缓存目录：filesDir 下，不受"清除缓存"策略与系统低存储清理影响 */
    private val cacheDir: File by lazy {
        File(appCtx.filesDir, "cover_cache").apply { if (!exists()) mkdirs() }
    }

    private const val MAX_CACHE_FILE_BYTES = 20L * 1024 * 1024        // 单封面 20MB 上限
    private const val CACHE_MAX_BYTES = 100L * 1024L * 1024L          // 总量 100MB 上限
    private const val CACHE_TRIM_TO_BYTES = 80L * 1024L * 1024L       // 修剪目标 80MB
    private const val TRIM_INTERVAL_MS = 30 * 60 * 1000L              // 修剪节流 30 分钟

    @Volatile
    private var lastTrimTime = 0L

    /** 保护缓存文件的原子替换与坏文件删除/别名清理，避免并发读写互相踩踏 */
    private val cacheLock = Any()

    fun fileFor(keyUrl: String): File =
        File(cacheDir, MD5Utils.md5Encode(keyUrl) + ".img")

    /** 命中返回可读的缓存文件，未命中（且已清除污染文件与失效别名）返回 null */
    fun read(keyUrl: String): File? = validatedFile(fileFor(keyUrl))

    // bookUrl 别名键。链接带 token 轮转的书源每次刷新 coverUrl 都会变，
    // 纯 URL 键必 miss；别名＝“这本书最近一次成功缓存的封面文件”，与链接无关。
    // 实现：bk_<md5(bookUrl)>.lnk 小文本文件，内容为主缓存文件名，不重复存图片字节。
    private fun aliasFileFor(bookUrl: String): File =
        File(cacheDir, "bk_" + MD5Utils.md5Encode(bookUrl) + ".lnk")

    /** 按书籍维度取最近一次成功缓存的封面文件；无别名/目标失效返回 null */
    fun readByBookUrl(bookUrl: String): File? {
        return try {
            val lnk = aliasFileFor(bookUrl)
            if (!lnk.exists()) return null
            val targetName = lnk.readText().trim()
            if (targetName.isEmpty()) {
                lnk.delete()
                return null
            }
            val f = File(cacheDir, targetName)
            // 别名内容来自小文本文件，禁止目录穿越到缓存目录之外
            if (f.parentFile?.canonicalFile != cacheDir.canonicalFile) {
                lnk.delete()
                return null
            }
            val valid = validatedFile(f)
            // 目标文件可能已被删除（validatedFile 只清理仍存在的坏文件），此处兜底删别名
            if (valid == null) lnk.delete()
            valid
        } catch (e: Exception) {
            null
        }
    }

    /** 校验单个缓存文件，判定非图片时删除坏文件并清理所有指向它的别名（拒绝即自愈） */
    private fun validatedFile(f: File): File? {
        if (isValidCachedFile(f)) return f
        removeInvalidFile(f)
        return null
    }

    private fun isValidCachedFile(f: File): Boolean {
        val len = f.length()
        return len > 0L && len <= MAX_CACHE_FILE_BYTES && f.isLikelyCoverImage()
    }

    private fun removeInvalidFile(f: File) {
        if (f.parentFile?.canonicalFile != cacheDir.canonicalFile) return
        synchronized(cacheLock) {
            // 持锁复查：写入路径在持锁期间完成 tmp→rename，避免误删刚替换好的新文件
            if (isValidCachedFile(f)) return
            try {
                if (f.exists()) f.delete()
            } catch (e: Exception) {
                // 删除失败不影响别名清理
            }
            removeAliasesPointingTo(f.name)
        }
    }

    private fun removeAliasesPointingTo(targetName: String) {
        if (targetName.isEmpty()) return
        val aliases = cacheDir.listFiles { file ->
            file.name.startsWith("bk_") && file.name.endsWith(".lnk")
        } ?: return
        aliases.forEach { lnk ->
            try {
                if (lnk.readText().trim() == targetName) lnk.delete()
            } catch (e: Exception) {
                // 别名读取失败不影响主流程
            }
        }
    }

    /**
     * 别名回填：拦截器精确键命中时调用，把“本书→该文件”的指针补上
     * （已有且指向相同则直接返回），之后书源再轮换 URL 也能命中。
     */
    fun ensureAlias(bookUrl: String, targetFile: File) {
        try {
            val lnk = aliasFileFor(bookUrl)
            if (lnk.exists() && lnk.readText().trim() == targetFile.name) return
            lnk.writeText(targetFile.name)
        } catch (e: Exception) {
            // 别名写失败不影响本次加载
        }
    }

    /** 原子写入：先写 tmp 再 rename，避免滚动并发读到半截文件；bookUrl 非空时同步更新别名 */
    fun write(keyUrl: String, bytes: ByteArray, bookUrl: String? = null) {
        if (bytes.isEmpty() || bytes.size.toLong() > MAX_CACHE_FILE_BYTES || !isLikelyCoverImage(bytes)) return
        val file = fileFor(keyUrl)
        synchronized(cacheLock) {
            try {
                val tmp = File(file.parentFile, file.name + "." + System.nanoTime() + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            } catch (e: Exception) {
                // 写缓存失败不影响本次加载
            }
            if (bookUrl != null) {
                try {
                    aliasFileFor(bookUrl).writeText(file.name)
                } catch (e: Exception) {
                    // 别名写失败不影响主缓存
                }
            }
        }
        maybeTrim()
    }

    /** 设置页"清除封面缓存"调用；与 write/removeInvalidFile/maybeTrim 共用同一把锁 */
    fun clear() {
        synchronized(cacheLock) {
            try {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
            } catch (e: Exception) {
                // 清理失败下次重试
            }
        }
    }

    /** 按 lastModified 做 LRU 清理，防止常年累积占满存储 */
    private fun maybeTrim() {
        val now = System.currentTimeMillis()
        if (now - lastTrimTime < TRIM_INTERVAL_MS) return
        lastTrimTime = now
        synchronized(cacheLock) {
            try {
                val files = cacheDir.listFiles()?.toList() ?: return
                var total = files.sumOf { it.length() }
                if (total <= CACHE_MAX_BYTES) return
                files.sortedBy { it.lastModified() }.forEach { f ->
                    if (total <= CACHE_TRIM_TO_BYTES) return
                    total -= f.length()
                    f.delete()
                }
            } catch (e: Exception) {
                // 清理失败不影响图片加载
            }
        }
    }
}

/**
 * 魔数探测窗口：二进制魔数只需前 12 字节，但 SVG 文本分支要跨过 XML 声明、
 * 长注释和 DOCTYPE，因此文件版与字节版统一读取/检查前 1024 字节，
 * 保证两者对同一份封面判定完全一致。
 */
internal const val COVER_MAGIC_PROBE_BYTES = 1024

private val HTML_MARKERS = listOf(
    "<!doctype html", "<html", "</html", "<head", "</head", "<body", "</body"
)

/**
 * 粗粒度图片魔数校验：拒绝把防盗链 HTML、JSON 错误页等 200 响应当作封面永久缓存。
 * 只检查文件头，避免整张封面读进内存；Coil 后续仍会做真正的解码。
 */
internal fun File.isLikelyCoverImage(): Boolean {
    return try {
        val header = ByteArray(COVER_MAGIC_PROBE_BYTES)
        inputStream().use { stream ->
            var offset = 0
            while (offset < header.size) {
                val read = stream.read(header, offset, header.size - offset)
                if (read <= 0) break
                offset += read
            }
            isLikelyCoverImage(header.copyOf(offset))
        }
    } catch (e: Exception) {
        false
    }
}

internal fun isLikelyCoverImage(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    // JPEG: FF D8 FF
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
    // PNG: 89 50 4E 47 0D 0A 1A 0A
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
    ) return true
    // GIF87a / GIF89a
    if (bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() &&
        (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
        bytes[5] == 'a'.code.toByte()
    ) return true
    // BMP: 'BM' + 14 字节 BITMAPFILEHEADER（保留字段 bfReserved1/2 必须为 0）+ 至少 40 字节 DIB 头
    if (bytes.size >= 54 &&
        bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte() &&
        bytes[6] == 0.toByte() && bytes[7] == 0.toByte() &&
        bytes[8] == 0.toByte() && bytes[9] == 0.toByte()
    ) return true
    // ICO / CUR: 00 00 01 00 / 00 00 02 00
    if (bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
        (bytes[2] == 0x01.toByte() || bytes[2] == 0x02.toByte()) &&
        bytes[3] == 0.toByte()
    ) return true
    // WebP: RIFF....WEBP
    if (bytes.size >= 12 &&
        bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
        bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())
    ) return true
    // HEIF / AVIF / ISO BMFF: ....ftyp
    if (bytes.size >= 12 && bytes.copyOfRange(4, 8).contentEquals("ftyp".toByteArray())) return true
    // SVG (Coil 的 SvgDecoder 支持)
    return isSvgDocument(bytes)
}

/** 要求首个有效 XML 元素为 <svg，且探测窗口内不含 HTML 结构标记（避免误放行内联 SVG 的 HTML 页面） */
private fun isSvgDocument(bytes: ByteArray): Boolean {
    val head = if (bytes.size > COVER_MAGIC_PROBE_BYTES) {
        bytes.copyOfRange(0, COVER_MAGIC_PROBE_BYTES)
    } else bytes
    val text = head.toString(Charsets.UTF_8)
        .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    if (text.length < 16) return false
    val lower = text.lowercase()
    if (HTML_MARKERS.any { lower.contains(it) }) return false

    // 跳过 XML 声明、注释、DOCTYPE 与处理指令
    var pos = 0
    while (pos < text.length) {
        while (pos < text.length && text[pos].isWhitespace()) pos++
        if (pos >= text.length) return false
        when {
            lower.startsWith("<?", pos) -> {
                val end = text.indexOf("?>", pos + 2)
                if (end < 0) return false
                pos = end + 2
            }
            lower.startsWith("<!--", pos) -> {
                val end = text.indexOf("-->", pos + 4)
                if (end < 0) return false
                pos = end + 3
            }
            lower.startsWith("<!doctype", pos) -> {
                val end = text.indexOf('>', pos)
                if (end < 0) return false
                if (text.substring(pos, end + 1).contains("html", ignoreCase = true)) return false
                pos = end + 1
            }
            lower.startsWith("<!", pos) -> {
                val end = text.indexOf('>', pos)
                if (end < 0) return false
                pos = end + 1
            }
            else -> break
        }
    }
    if (!lower.startsWith("<svg", pos)) return false
    val after = pos + 4
    return after >= text.length || text[after].isWhitespace() || text[after] == '>' || text[after] == '/'
}
