package io.legado.app.feature.calibre

import java.io.File

/** 封面磁盘缓存：按总大小限额、按 lastModified 淘汰旧文件（跳过正在写的 .tmp）。 */
internal class CoverDiskCache(
    private val rootDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    /** 已知总字节数；-1 表示尚未初始化（首次 trimIfNeeded 时扫描一次）。 */
    private var knownBytes = UNKNOWN

    /** 实际执行全目录扫描的次数，便于单测断言未超限时不再扫描。 */
    var scanCount: Int = 0
        private set

    fun fileFor(sourceKey: String, bookId: Long): File {
        return File(File(rootDir, safeSourceName(sourceKey)), "$bookId.img")
    }

    private fun safeSourceName(sourceKey: String): String =
        sourceKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "source" }

    /** 删除某个来源的全部封面缓存；已知总字节数失效，下次 trim 时重扫。 */
    @Synchronized
    fun clearSource(sourceKey: String): Boolean {
        val dir = File(rootDir, safeSourceName(sourceKey))
        val existed = dir.exists()
        if (existed) runCatching { dir.deleteRecursively() }
        knownBytes = UNKNOWN
        return existed
    }

    fun touch(file: File) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }

    /** 写入/覆盖后更新已知总大小（delta 为新增字节，可为负）；不做目录扫描。 */
    @Synchronized
    fun addBytes(delta: Long) {
        if (knownBytes >= 0L) knownBytes = (knownBytes + delta).coerceAtLeast(0L)
    }

    /**
     * 已知总量未超限时直接返回 false，不扫描目录；超限（或尚未初始化）才扫描一次并按
     * lastModified 从旧到新删到上限的 90% 以下。
     */
    @Synchronized
    fun trimIfNeeded(): Boolean {
        val known = knownBytes
        if (known in 0..maxBytes) return false
        val files = rootDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(TMP_SUFFIX) }
            .toList()
        scanCount++
        var total = files.sumOf { it.length() }
        val target = (maxBytes * LOW_WATER_RATIO).toLong()
        if (total > maxBytes) {
            files.sortedBy { it.lastModified() }.forEach { file ->
                if (total > target) {
                    val length = file.length()
                    if (file.delete()) total -= length
                }
            }
        }
        knownBytes = total
        return true
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 128L * 1024 * 1024
        const val LOW_WATER_RATIO = 0.9
        const val TMP_SUFFIX = ".tmp"
        private const val UNKNOWN = -1L
    }
}

/** 按字节预算淘汰的 LRU（纯 JVM，便于单测；Android 侧同样可用）。 */
internal class SizedLruCache<K, V>(private val maxSize: Long, private val sizeOf: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var total = 0L

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map.put(key, value)?.let { total -= sizeOf(it) }
        total += sizeOf(value)
        val iterator = map.entries.iterator()
        while (total > maxSize && iterator.hasNext()) {
            val entry = iterator.next()
            total -= sizeOf(entry.value)
            iterator.remove()
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
        total = 0L
    }

    /** 删除满足条件的条目（按前缀清理某来源的缓存用），同步修正字节统计。 */
    @Synchronized
    fun removeIf(predicate: (K) -> Boolean) {
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (predicate(entry.key)) {
                total -= sizeOf(entry.value)
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun sizeInBytes(): Long = total
}

/** 按长边目标像素计算 2 的幂 inSampleSize；宽高非法时返回 1。 */
internal fun coverSampleSize(width: Int, height: Int, maxPx: Int = COVER_TARGET_MAX_PX): Int {
    if (width <= 0 || height <= 0 || maxPx <= 0) return 1
    val maxDim = maxOf(width, height)
    var sample = 1
    while (maxDim / sample > maxPx) sample *= 2
    return sample
}

internal const val COVER_TARGET_MAX_PX = 480
