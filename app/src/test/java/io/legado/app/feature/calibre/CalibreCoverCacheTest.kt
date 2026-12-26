package io.legado.app.feature.calibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibreCoverCacheTest {

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `disk cache evicts oldest files down to low water mark and keeps tmp`() {
        val root = temp.newFolder()
        val dir = File(root, "s1").apply { mkdirs() }
        val old = File(dir, "1.img").apply { writeBytes(ByteArray(40)) }
        val mid = File(dir, "2.img").apply { writeBytes(ByteArray(40)) }
        val fresh = File(dir, "3.img").apply { writeBytes(ByteArray(40)) }
        val tmp = File(dir, "4.img.tmp").apply { writeBytes(ByteArray(40)) }
        old.setLastModified(1_000L)
        mid.setLastModified(2_000L)
        fresh.setLastModified(3_000L)
        tmp.setLastModified(0L)

        val cache = CoverDiskCache(root, maxBytes = 100)
        assertTrue("首次调用需扫描建立基线", cache.trimIfNeeded())

        // 120 字节 > 100，按最旧删到 <= 90：删掉 old 后剩 80 即停止
        assertFalse(old.exists())
        assertTrue(mid.exists())
        assertTrue(fresh.exists())
        assertTrue("正在写的 .tmp 不应被删", tmp.exists())
        // 淘汰后已知总量回到限额内，后续调用不再扫描目录
        assertFalse("未超限不应再次扫描", cache.trimIfNeeded())
        assertEquals(1, cache.scanCount)
    }

    @Test
    fun `disk cache skips directory scan while under budget`() {
        val root = temp.newFolder()
        val cache = CoverDiskCache(root, maxBytes = 100)
        val file = cache.fileFor("s", 1)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(40))

        assertTrue("首次调用初始化基线扫描一次", cache.trimIfNeeded())
        assertEquals(1, cache.scanCount)
        assertFalse(cache.trimIfNeeded())
        assertEquals(1, cache.scanCount)

        // 写入只累加已知大小，不触发扫描
        cache.addBytes(40)
        assertFalse(cache.trimIfNeeded())
        assertEquals(1, cache.scanCount)

        // 超过上限才真正扫描并淘汰
        cache.addBytes(60)
        assertTrue(cache.trimIfNeeded())
        assertEquals(2, cache.scanCount)
    }

    @Test
    fun `disk cache keeps files under limit and fileFor sanitizes source key`() {
        val root = temp.newFolder()
        val cache = CoverDiskCache(root, maxBytes = 100)
        val file = cache.fileFor("onedrive/a b", 7)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(40))
        cache.trimIfNeeded()
        assertTrue(file.exists())
        assertEquals("7.img", file.name)
        assertEquals("onedrive_a_b", file.parentFile?.name)
    }

    @Test
    fun `memory lru evicts by byte budget`() {
        val lru = SizedLruCache<String, ByteArray>(10) { it.size.toLong() }
        lru.put("a", ByteArray(4))
        lru.put("b", ByteArray(4))
        assertEquals(8L, lru.sizeInBytes())

        // 访问 a 使其变为最新，再放入 c 应淘汰 b
        assertNotNull(lru.get("a"))
        lru.put("c", ByteArray(4))
        assertNull(lru.get("b"))
        assertNotNull(lru.get("a"))
        assertNotNull(lru.get("c"))
        assertEquals(8L, lru.sizeInBytes())

        // 同 key 覆盖按差值更新预算
        lru.put("a", ByteArray(6))
        assertEquals(10L, lru.sizeInBytes())
        assertNotNull(lru.get("a"))

        lru.clear()
        assertEquals(0L, lru.sizeInBytes())
        assertNull(lru.get("a"))
    }

    @Test
    fun `sample size is power of two capping long side`() {
        assertEquals(1, coverSampleSize(480, 480))
        assertEquals(1, coverSampleSize(400, 300))
        assertEquals(2, coverSampleSize(960, 400))
        assertEquals(2, coverSampleSize(961, 400))
        assertEquals(8, coverSampleSize(1600, 2400))
        assertEquals(1, coverSampleSize(0, 100))
        assertEquals(1, coverSampleSize(100, -1))
    }
}
