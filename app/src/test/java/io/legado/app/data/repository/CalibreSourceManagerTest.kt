package io.legado.app.data.repository

import io.legado.app.data.source.calibre.CalibreBookImporter
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.FixtureBlobStore
import io.legado.app.data.source.calibre.InMemoryLibrarySecretStore
import io.legado.app.data.source.calibre.InMemoryLibrarySourceStore
import io.legado.app.data.source.calibre.LibrarySourceStore
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.CalibreSyncResult
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibPage
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

class CalibreSourceManagerTest {

    @get:Rule val temp = TemporaryFolder()

    private class FakeGateway : CalibreLibraryGateway {
        override suspend fun books(filter: LibFilter): LibPage = LibPage(emptyList(), 0, LibFacets())
        override suspend fun facets(): LibFacets = LibFacets()
        override suspend fun refresh(): CalibreSyncResult = CalibreSyncResult(true, 0, "hash", false)
        override suspend fun findBook(bookId: Long): CalibreBook? = null
    }

    private class FakeFactory(private val tempDir: File) : SourceRuntimeFactory {
        val created = Collections.synchronizedList(mutableListOf<String>())
        val closed = Collections.synchronizedList(mutableListOf<String>())
        val deleted = Collections.synchronizedList(mutableListOf<String>())

        override suspend fun create(config: LibrarySourceConfig): LibrarySourceRuntime {
            created += config.id
            return LibrarySourceRuntime(
                config = config,
                gateway = FakeGateway(),
                launcher = CalibreBookLauncher(
                    FixtureBlobStore(tempDir),
                    tempDir.absolutePath,
                    CalibreBookImporter { it },
                ),
                onClose = { closed += config.id },
            )
        }

        override suspend fun deleteSourceData(id: String) {
            deleted += id
        }
    }

    @Test
    fun `first init starts empty and added source reuses runtime`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "id-1" })

        manager.init()
        assertTrue(manager.sources.value.isEmpty())
        assertNull(manager.activeId.value)
        assertNull(manager.activeRuntime())

        val config = manager.addWebDav("lib", "https://dav.example.com", "", "", "")
        assertTrue(manager.select(config.id))
        val first = manager.activeRuntime()
        assertNotNull(first)
        val second = manager.activeRuntime()
        assertSame(first, second)
        assertEquals(listOf(config.id), factory.created)
    }

    @Test
    fun `legacy default onedrive source is dropped on init`() = runBlocking {
        val legacy = LibrarySourceConfig(
            CalibreSourceManager.DEFAULT_ONEDRIVE_ID,
            "OneDrive",
            LibrarySourceType.ONEDRIVE,
        )
        val store = InMemoryLibrarySourceStore(
            initial = listOf(legacy),
            activeId = CalibreSourceManager.DEFAULT_ONEDRIVE_ID,
        )
        val manager = CalibreSourceManager(store, InMemoryLibrarySecretStore(), FakeFactory(temp.newFolder()))

        manager.init()
        assertTrue(manager.sources.value.isEmpty())
        assertNull(manager.activeId.value)
        assertNull(store.loadActiveId())
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun `existing configs and active selection are restored`() = runBlocking {
        val saved = listOf(
            LibrarySourceConfig("webdav-a", "备用", LibrarySourceType.WEBDAV, baseUrl = "https://a.example.com"),
            LibrarySourceConfig("webdav-x", "家里", LibrarySourceType.WEBDAV, baseUrl = "https://dav.example.com"),
        )
        val store = InMemoryLibrarySourceStore(saved, activeId = "webdav-x")
        val manager = CalibreSourceManager(store, InMemoryLibrarySecretStore(), FakeFactory(temp.newFolder()))

        manager.init()
        assertEquals(listOf("webdav-a", "webdav-x"), manager.sources.value.map { it.id })
        assertEquals("webdav-x", manager.activeId.value)
        assertEquals("webdav-x", manager.activeRuntime()?.config?.id)
    }

    @Test
    fun `add webdav validates input, stores secret and switches runtime`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "fixed" })

        try {
            manager.addWebDav("x", "ftp://bad", "", "", "")
            fail("非 http(s) 地址应被拒绝")
        } catch (expected: IllegalArgumentException) {
            // expected
        }

        val config = manager.addWebDav(
            name = " 我的库 ",
            baseUrl = " https://dav.example.com/dav/ ",
            rootPath = "/Calibre/",
            username = " alice ",
            password = "secret",
        )
        assertEquals("webdav-fixed", config.id)
        assertEquals("我的库", config.displayName)
        assertEquals("https://dav.example.com/dav", config.baseUrl)
        assertEquals("Calibre", config.rootPath)
        assertEquals("alice", config.username)
        assertEquals("secret", secrets.get(config.id))
        assertTrue(store.loadAll().any { it.id == config.id })

        assertNull(manager.activeRuntime())
        assertTrue(manager.select(config.id))
        val webDavRuntime = manager.activeRuntime()
        assertNotNull(webDavRuntime)
        assertEquals(config.id, webDavRuntime!!.config.id)
        assertEquals(listOf(config.id), factory.created)
        assertEquals(config.id, store.loadActiveId())
    }

    @Test
    fun `default display names and root paths are normalized`() = runBlocking {
        val secrets = InMemoryLibrarySecretStore()
        val manager = CalibreSourceManager(
            InMemoryLibrarySourceStore(),
            secrets,
            FakeFactory(temp.newFolder()),
            newId = { "fixed" },
        )
        val webDav = manager.addWebDav("  ", "http://192.168.1.10:8080/dav", "", "", "")
        assertEquals("WebDAV", webDav.displayName)
        assertNull(secrets.get(webDav.id))

        val oneDrive = manager.addOneDrive("  ", "/Books/", "  ")
        assertEquals("OneDrive", oneDrive.displayName)
        assertEquals("Books", oneDrive.rootPath)
        assertNull(oneDrive.sharedFolderId)

        val shared = manager.addOneDrive("共享库", "", " u!abc ")
        assertEquals("u!abc", shared.sharedFolderId)
        assertEquals("", shared.rootPath)
    }

    @Test
    fun `add content server and opds validate urls and store secrets`() = runBlocking {
        val secrets = InMemoryLibrarySecretStore()
        val manager = CalibreSourceManager(
            InMemoryLibrarySourceStore(),
            secrets,
            FakeFactory(temp.newFolder()),
            newId = { "fixed" },
        )
        try {
            manager.addContentServer("x", "192.168.1.5:8080", "", "")
            fail("缺少协议头的地址应被拒绝")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        try {
            manager.addOpds("x", "ftp://example.com/opds", "", "")
            fail("非 http(s) 地址应被拒绝")
        } catch (expected: IllegalArgumentException) {
            // expected
        }

        val cs = manager.addContentServer(" 我的 Calibre ", " http://192.168.1.5:8080/ ", " alice ", "pw")
        assertEquals("content-server-fixed", cs.id)
        assertEquals(LibrarySourceType.CONTENT_SERVER, cs.type)
        assertEquals("我的 Calibre", cs.displayName)
        assertEquals("http://192.168.1.5:8080", cs.baseUrl)
        assertEquals("alice", cs.username)
        assertEquals("pw", secrets.get(cs.id))

        val opds = manager.addOpds("", "https://books.example.com/opds/", "", "")
        assertEquals("opds-fixed", opds.id)
        assertEquals(LibrarySourceType.OPDS, opds.type)
        assertEquals("OPDS", opds.displayName)
        assertEquals("https://books.example.com/opds", opds.baseUrl)
        assertNull(secrets.get(opds.id))
    }

    @Test
    fun `remove active source clears secret and leaves empty list`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "fixed" })

        val config = manager.addWebDav("lib", "https://dav.example.com", "", "", "pw")
        manager.select(config.id)
        assertNotNull(manager.activeRuntime())

        assertTrue(manager.remove(config.id))
        assertTrue(manager.sources.value.isEmpty())
        assertNull(manager.activeId.value)
        assertNull(manager.activeRuntime())
        assertNull(secrets.get(config.id))
        assertTrue(factory.closed.contains(config.id))
        assertFalse(store.loadAll().any { it.id == config.id })
        assertFalse(manager.remove("not-exists"))
    }

    @Test
    fun `withRuntime keeps active runtime leased across select and closes after block`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        var seq = 0
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "s${++seq}" })
        val a = manager.addWebDav("A", "https://a.example.com", "", "", "")
        val b = manager.addWebDav("B", "https://b.example.com", "", "", "")
        assertTrue(manager.select(a.id))

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blockResult = async(Dispatchers.IO) {
            manager.withRuntime(a.id) { runtime ->
                started.complete(Unit)
                release.await()
                runtime.config.id
            }
        }
        withTimeout(5_000) { started.await() }
        assertTrue("活动运行时应在 block 内已创建", factory.created.contains(a.id))
        assertTrue("切到 B 不应被在途租约阻塞", withTimeout(5_000) { manager.select(b.id) })
        assertFalse("block 未结束前不应关闭 A 的运行时", factory.closed.contains(a.id))
        release.complete(Unit)
        assertEquals(a.id, withTimeout(5_000) { blockResult.await() })
        assertTrue("block 结束后应关闭 A 的运行时", factory.closed.contains(a.id))
        val bRuntime = withTimeout(5_000) { manager.activeRuntime() }
        assertEquals(b.id, bRuntime?.config?.id)
        assertTrue(factory.created.contains(b.id))
        manager.close()
    }

    @Test
    fun `withRuntime on non-active source caches runtime until removed`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        var seq = 0
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "s${++seq}" })
        val a = manager.addWebDav("A", "https://a.example.com", "", "", "")
        val b = manager.addWebDav("B", "https://b.example.com", "", "", "")
        assertTrue(manager.select(a.id))

        assertEquals(b.id, manager.withRuntime(b.id) { it.config.id })
        assertEquals(b.id, manager.withRuntime(b.id) { it.config.id })
        assertEquals("连续访问同一非活动来源只应创建一次运行时", 1, factory.created.count { it == b.id })
        assertFalse("block 结束后不应立即关闭缓存运行时", factory.closed.contains(b.id))
        assertEquals(a.id, manager.activeRuntime()?.config?.id)
        manager.close()
        assertTrue("close() 应关闭缓存运行时", factory.closed.contains(b.id))
    }

    @Test
    fun `inactive runtime cache survives select and is cleaned up on remove`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        var seq = 0
        val removed = mutableListOf<String>()
        val manager = CalibreSourceManager(
            store = store,
            secrets = secrets,
            factory = factory,
            newId = { "s${++seq}" },
            onSourceRemoved = { removed += it },
        )
        val a = manager.addWebDav("A", "https://a.example.com", "", "", "")
        val b = manager.addWebDav("B", "https://b.example.com", "", "", "")
        val c = manager.addWebDav("C", "https://c.example.com", "", "", "")
        assertTrue(manager.select(a.id))

        manager.withRuntime(b.id) { it.config.id }
        assertEquals(1, factory.created.count { it == b.id })
        // 切到第三个来源不应清掉 B 的缓存运行时
        assertTrue(manager.select(c.id))
        assertEquals(b.id, manager.withRuntime(b.id) { it.config.id })
        assertEquals("切换活动来源后仍应复用 B 的缓存运行时", 1, factory.created.count { it == b.id })
        assertFalse(factory.closed.contains(b.id))

        assertTrue(manager.remove(b.id))
        assertTrue("删除来源应关闭其缓存运行时", factory.closed.contains(b.id))
        assertEquals(listOf(b.id), factory.deleted)
        assertEquals(listOf(b.id), removed)
        assertNull(manager.withRuntime(b.id) { it.config.id })
        manager.close()
    }

    @Test
    fun `inactive runtime cache evicts least recently used beyond capacity`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val secrets = InMemoryLibrarySecretStore()
        val factory = FakeFactory(temp.newFolder())
        var seq = 0
        val manager = CalibreSourceManager(store, secrets, factory, newId = { "s${++seq}" })
        val a = manager.addWebDav("A", "https://a.example.com", "", "", "")
        val b = manager.addWebDav("B", "https://b.example.com", "", "", "")
        val c = manager.addWebDav("C", "https://c.example.com", "", "", "")
        val d = manager.addWebDav("D", "https://d.example.com", "", "", "")
        assertTrue(manager.select(a.id))

        manager.withRuntime(b.id) { it.config.id }
        manager.withRuntime(c.id) { it.config.id }
        // 再次访问 B 使其变为最近使用，之后访问 D 应淘汰 C
        manager.withRuntime(b.id) { it.config.id }
        manager.withRuntime(d.id) { it.config.id }
        assertTrue("最久未使用的 C 应被淘汰并关闭", factory.closed.contains(c.id))
        assertFalse("B 仍应在缓存中", factory.closed.contains(b.id))
        manager.withRuntime(b.id) { it.config.id }
        assertEquals(1, factory.created.count { it == b.id })
        manager.close()
    }

    @Test
    fun `root paths containing dot segments or backslash are rejected`() = runBlocking {
        val store = InMemoryLibrarySourceStore()
        val manager = CalibreSourceManager(
            store,
            InMemoryLibrarySecretStore(),
            FakeFactory(temp.newFolder()),
            newId = { "fixed" },
        )
        manager.init()
        for (bad in listOf("../secret", "a/./b", "a/../b", "books\\secret")) {
            try {
                manager.addWebDav("lib", "https://dav.example.com", bad, "", "")
                fail("WebDAV 根目录应拒绝 $bad")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("根目录"))
            }
            try {
                manager.addOneDrive("lib", bad, null)
                fail("OneDrive 根目录应拒绝 $bad")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("根目录"))
            }
        }
        assertTrue("非法根目录不应写入来源列表", manager.sources.value.isEmpty())
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun `init retries after loadAll failure instead of staying uninitialized forever`() = runBlocking {
        val saved = listOf(
            LibrarySourceConfig("webdav-a", "备用", LibrarySourceType.WEBDAV, baseUrl = "https://a.example.com"),
        )
        val delegate = InMemoryLibrarySourceStore(saved, activeId = "webdav-a")
        var loadCalls = 0
        val store = object : LibrarySourceStore {
            override suspend fun loadAll(): List<LibrarySourceConfig> {
                loadCalls++
                if (loadCalls == 1) throw IllegalStateException("模拟存储读取失败")
                return delegate.loadAll()
            }

            override suspend fun saveAll(sources: List<LibrarySourceConfig>) = delegate.saveAll(sources)
            override suspend fun loadActiveId(): String? = delegate.loadActiveId()
            override suspend fun saveActiveId(id: String?) = delegate.saveActiveId(id)
        }
        val manager = CalibreSourceManager(store, InMemoryLibrarySecretStore(), FakeFactory(temp.newFolder()))
        try {
            manager.init()
            fail("首次 loadAll 失败应向上抛出")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("模拟存储读取失败"))
        }
        assertTrue("失败后不应发布半成品来源", manager.sources.value.isEmpty())
        assertNull(manager.activeId.value)

        manager.init()
        assertEquals("第二次 init 应重新读取", 2, loadCalls)
        assertEquals(listOf("webdav-a"), manager.sources.value.map { it.id })
        assertEquals("webdav-a", manager.activeId.value)
    }
}
