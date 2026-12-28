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
) {
    private val mutex = Mutex()

    private val _sources = MutableStateFlow<List<LibrarySourceConfig>>(emptyList())
    val sources: StateFlow<List<LibrarySourceConfig>> = _sources.asStateFlow()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private var initialized = false
    private var runtime: LibrarySourceRuntime? = null
    private var runtimeSourceId: String? = null

    suspend fun init() {
        mutex.withLock { initLocked() }
    }

    /**
     * 在指定来源上执行一段工作：当前活动来源复用已建好的运行时，其他来源临时创建、用完即关。
     * 不改变当前选中项，供搜索与换源这类需要跨书库查询的场景使用。
     *
     * 在互斥锁内一次性解析出与 sourceId 对应的运行时并持有租约，整个 block 期间不会被
     * 切来源关闭；活动运行时被 select() 退役时也会等租约释放后再真正关闭。
     */
    suspend fun <T> withRuntime(sourceId: String, block: suspend (LibrarySourceRuntime) -> T): T? {
        var temporary = false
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
                temporary = true
                factory.create(config)
            }
        } ?: return null
        return try {
            block(runtime)
        } finally {
            if (temporary) {
                runCatching { runtime.close() }
            } else {
                runtime.release()
            }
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

    /** 删除来源只影响本地配置；删空后 sources 为空。 */
    suspend fun remove(id: String): Boolean = mutex.withLock {
        initLocked()
        val current = _sources.value
        if (current.none { it.id == id }) return@withLock false
        val next = current.filterNot { it.id == id }
        store.saveAll(next)
        _sources.value = next
        runCatching { secrets.remove(id) }
        if (_activeId.value == id) {
            val nextActive = next.firstOrNull()?.id
            _activeId.value = nextActive
            store.saveActiveId(nextActive)
            invalidateRuntimeLocked()
        }
        true
    }

    suspend fun close() {
        mutex.withLock { invalidateRuntimeLocked() }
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

    private fun normalizeRoot(path: String): String = path.trim().trim('/')

    companion object {
        /** 旧版本自动创建的占位来源 id；仅用于 init 迁移时清理。 */
        const val DEFAULT_ONEDRIVE_ID = "onedrive-default"
    }
}
