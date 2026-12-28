package io.legado.app.data.repository

import io.legado.app.data.source.calibre.LibrarySecretStore
import io.legado.app.data.source.calibre.LibrarySourceStore
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * 多书库管理器：持有来源配置列表、当前选中项与唯一的活动运行时。
 * 首次启动不预置来源（旧版本自动种的 onedrive-default 占位来源会在 init 时清理）。
 */
class CalibreSourceManager(
    private val store: LibrarySourceStore,
    private val secrets: LibrarySecretStore,
    private val factory: SourceRuntimeFactory,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** 来源被删除后的清理钩子（封面缓存、书架映射等），失败不影响删除结果。 */
    private val onSourceRemoved: suspend (String) -> Unit = {},
) {
    private val mutex = Mutex()

    private val _sources = MutableStateFlow<List<LibrarySourceConfig>>(emptyList())
    val sources: StateFlow<List<LibrarySourceConfig>> = _sources.asStateFlow()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private var initialized = false
    private var runtime: LibrarySourceRuntime? = null
    private var runtimeSourceId: String? = null

    /** 非活动来源的运行时 LRU 缓存（accessOrder=true），避免每次跨库搜索都重建并重抓 OPDS 目录。 */
    private val inactiveRuntimes = LinkedHashMap<String, LibrarySourceRuntime>(4, 0.75f, true)

    suspend fun init() {
        mutex.withLock { initLocked() }
    }

    /**
     * 在指定来源上执行一段工作：当前活动来源复用已建好的运行时；非活动来源复用 LRU 缓存中的
     * 运行时（未命中才创建并放入缓存），block 结束后只释放租约，不立即关闭。
     * 不改变当前选中项，供搜索与换源这类需要跨书库查询的场景使用。
     *
     * 在互斥锁内一次性解析出与 sourceId 对应的运行时并持有租约，整个 block 期间不会被
     * 切来源/缓存淘汰关闭；被淘汰或删除时由租约延迟到最后一个 block 结束再真正关闭。
     */
    suspend fun <T> withRuntime(sourceId: String, block: suspend (LibrarySourceRuntime) -> T): T? {
        val runtime = mutex.withLock {
            initLocked()
            val config = _sources.value.firstOrNull { it.id == sourceId } ?: return@withLock null
            if (_activeId.value == sourceId) {
                val active = ensureActiveRuntimeLocked(config)
                if (active.tryAcquire()) {
                    active
                } else {
                    // 运行时已被外部关闭：重建后再持有租约
                    invalidateRuntimeLocked()
                    val recreated = ensureActiveRuntimeLocked(config)
                    recreated.tryAcquire()
                    recreated
                }
            } else {
                val cached = inactiveRuntimes[config.id]
                if (cached != null && cached.tryAcquire()) {
                    cached
                } else {
                    if (cached != null) {
                        inactiveRuntimes.remove(config.id)
                        runCatching { cached.close() }
                    }
                    val created = factory.create(config)
                    inactiveRuntimes[config.id] = created
                    trimInactiveLocked()
                    created.tryAcquire()
                    created
                }
            }
        } ?: return null
        return try {
            block(runtime)
        } finally {
            runtime.release()
        }
    }

    /** 取得当前书库运行时；来源切换后首次调用时重建。 */
    suspend fun activeRuntime(): LibrarySourceRuntime? = mutex.withLock {
        initLocked()
        val id = _activeId.value ?: return@withLock null
        val config = _sources.value.firstOrNull { it.id == id } ?: return@withLock null
        ensureActiveRuntimeLocked(config)
    }

    /** 调用方需持有 mutex；同一来源复用现有运行时，否则关闭旧运行时并重建。 */
    private suspend fun ensureActiveRuntimeLocked(config: LibrarySourceConfig): LibrarySourceRuntime {
        val existing = runtime
        if (existing != null && runtimeSourceId == config.id) return existing
        invalidateRuntimeLocked()
        val created = factory.create(config)
        runtime = created
        runtimeSourceId = config.id
        return created
    }

    suspend fun select(id: String): Boolean = mutex.withLock {
        initLocked()
        if (_sources.value.none { it.id == id }) return@withLock false
        if (_activeId.value != id) {
            _activeId.value = id
            store.saveActiveId(id)
            invalidateRuntimeLocked()
            // 该来源即将成为活动来源，缓存里的旧运行时不再需要
            closeInactiveLocked(id)
        }
        true
    }

    suspend fun addWebDav(
        name: String,
        baseUrl: String,
        rootPath: String,
        username: String,
        password: String,
    ): LibrarySourceConfig = mutex.withLock {
        initLocked()
        val url = baseUrl.trim().trimEnd('/')
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "服务器地址需以 http:// 或 https:// 开头"
        }
        require(runCatching { java.net.URI.create(url) }.isSuccess) { "服务器地址格式无效" }
        val config = LibrarySourceConfig(
            id = "webdav-${newId()}",
            displayName = name.trim().ifEmpty { "WebDAV" },
            type = LibrarySourceType.WEBDAV,
            rootPath = normalizeRoot(rootPath),
            baseUrl = url,
            username = username.trim(),
        )
        if (password.isNotEmpty()) secrets.put(config.id, password)
        try {
            persistNewLocked(config)
        } catch (t: Throwable) {
            secrets.remove(config.id)
            throw t
        }
        config
    }

    /** 添加 Calibre Content Server（元数据走 /opds，正文走 /get 直链，支持 Digest/Basic）。 */
    suspend fun addContentServer(
        name: String,
        baseUrl: String,
        username: String,
        password: String,
    ): LibrarySourceConfig = addHttpCatalog(
        prefix = "content-server",
        defaultName = "Calibre Content Server",
        type = LibrarySourceType.CONTENT_SERVER,
        name = name,
        baseUrl = baseUrl,
        username = username,
        password = password,
    )

    /** 添加通用 OPDS 目录（Calibre-Web / Kavita / Komga 等），需填完整 feed 地址。 */
    suspend fun addOpds(
        name: String,
        baseUrl: String,
        username: String,
        password: String,
    ): LibrarySourceConfig = addHttpCatalog(
        prefix = "opds",
        defaultName = "OPDS",
        type = LibrarySourceType.OPDS,
        name = name,
        baseUrl = baseUrl,
        username = username,
        password = password,
    )

    private suspend fun addHttpCatalog(
        prefix: String,
        defaultName: String,
        type: LibrarySourceType,
        name: String,
        baseUrl: String,
        username: String,
        password: String,
    ): LibrarySourceConfig = mutex.withLock {
        initLocked()
        val url = baseUrl.trim().trimEnd('/')
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "服务器地址需以 http:// 或 https:// 开头"
        }
        require(runCatching { java.net.URI.create(url) }.isSuccess) { "服务器地址格式无效" }
        val config = LibrarySourceConfig(
            id = "$prefix-${newId()}",
            displayName = name.trim().ifEmpty { defaultName },
            type = type,
            baseUrl = url,
            username = username.trim(),
        )
        if (password.isNotEmpty()) secrets.put(config.id, password)
        try {
            persistNewLocked(config)
        } catch (t: Throwable) {
            runCatching { secrets.remove(config.id) }
            throw t
        }
        config
    }

    suspend fun addOneDrive(
        name: String,
        rootPath: String,
        sharedFolderId: String?,
    ): LibrarySourceConfig = mutex.withLock {
        initLocked()
        val config = LibrarySourceConfig(
            id = "onedrive-${newId()}",
            displayName = name.trim().ifEmpty { "OneDrive" },
            type = LibrarySourceType.ONEDRIVE,
            rootPath = normalizeRoot(rootPath),
            sharedFolderId = sharedFolderId?.trim()?.takeIf { it.isNotEmpty() },
        )
        persistNewLocked(config)
        config
    }

    /** 删除来源：移除配置与 secret，关闭并淘汰其运行时，清理本地缓存与书架关联。 */
    suspend fun remove(id: String): Boolean = mutex.withLock {
        initLocked()
        val current = _sources.value
        if (current.none { it.id == id }) return@withLock false
        val next = current.filterNot { it.id == id }
        store.saveAll(next)
        _sources.value = next
        runCatching { secrets.remove(id) }
        closeInactiveLocked(id)
        if (_activeId.value == id) {
            val nextActive = next.firstOrNull()?.id
            _activeId.value = nextActive
            store.saveActiveId(nextActive)
            invalidateRuntimeLocked()
        }
        // 清理失败不影响删除结果；先关闭运行时再删目录，避免正在写的文件被删除。
        runCatching { factory.deleteSourceData(id) }
        runCatching { onSourceRemoved(id) }
        true
    }

    suspend fun close() {
        mutex.withLock {
            invalidateRuntimeLocked()
            closeAllInactiveLocked()
        }
    }

    private suspend fun initLocked() {
        if (initialized) return
        val raw = store.loadAll()
        // 旧版本会自动种一个 onedrive-default 占位来源；现在全部由用户添加，迁移时清掉。
        val loaded = raw.filterNot { it.id == DEFAULT_ONEDRIVE_ID }
        if (loaded.size != raw.size) store.saveAll(loaded)
        val storedActive = store.loadActiveId()
        val active = storedActive?.takeIf { id -> loaded.any { it.id == id } } ?: loaded.firstOrNull()?.id
        if (storedActive != active) store.saveActiveId(active)
        // 全部读取/保存成功后才发布状态并标记已初始化；失败时保持未初始化，下一次 init() 可重试。
        _sources.value = loaded
        _activeId.value = active
        initialized = true
    }

    private suspend fun persistNewLocked(config: LibrarySourceConfig) {
        val next = _sources.value + config
        store.saveAll(next)
        _sources.value = next
    }

    private fun invalidateRuntimeLocked() {
        runtime?.close()
        runtime = null
        runtimeSourceId = null
    }

    private fun closeInactiveLocked(id: String) {
        inactiveRuntimes.remove(id)?.let { runCatching { it.close() } }
    }

    private fun closeAllInactiveLocked() {
        val cached = inactiveRuntimes.values.toList()
        inactiveRuntimes.clear()
        cached.forEach { runCatching { it.close() } }
    }

    /** 超出容量时淘汰最久未使用的非活动运行时；被淘汰的运行时若仍持有租约，会延迟到租约释放后关闭。 */
    private fun trimInactiveLocked() {
        while (inactiveRuntimes.size > INACTIVE_RUNTIME_CAPACITY) {
            val eldest = inactiveRuntimes.entries.iterator().next()
            inactiveRuntimes.remove(eldest.key)
            runCatching { eldest.value.close() }
        }
    }

    private fun normalizeRoot(path: String): String {
        val trimmed = path.trim()
        require(!trimmed.contains('\\')) { "根目录不能包含反斜杠" }
        val segments = trimmed.split('/').filter { it.isNotEmpty() }
        require(segments.none { it == "." || it == ".." }) { "根目录不能包含 . 或 .. 路径段" }
        return segments.joinToString("/")
    }

    companion object {
        /** 旧版本自动创建的占位来源 id；仅用于 init 迁移时清理。 */
        const val DEFAULT_ONEDRIVE_ID = "onedrive-default"

        /** 非活动来源运行时的缓存容量（同时最多保留 2 个）。 */
        const val INACTIVE_RUNTIME_CAPACITY = 2
    }
}
