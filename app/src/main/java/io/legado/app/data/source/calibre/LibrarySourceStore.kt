package io.legado.app.data.source.calibre

import io.legado.app.domain.model.LibrarySourceConfig

/** 书库来源配置与当前选中项的持久化契约。 */
interface LibrarySourceStore {
    suspend fun loadAll(): List<LibrarySourceConfig>
    suspend fun saveAll(sources: List<LibrarySourceConfig>)
    suspend fun loadActiveId(): String?
    suspend fun saveActiveId(id: String?)
}

/** 按来源 id 存取密码等敏感值；生产实现必须加密落盘。 */
interface LibrarySecretStore {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String)
    suspend fun remove(key: String)
}

/** 仅供单测使用的内存实现。 */
class InMemoryLibrarySourceStore(
    initial: List<LibrarySourceConfig> = emptyList(),
    private var activeId: String? = null,
) : LibrarySourceStore {
    private var sources: List<LibrarySourceConfig> = initial

    override suspend fun loadAll(): List<LibrarySourceConfig> = sources

    override suspend fun saveAll(sources: List<LibrarySourceConfig>) {
        this.sources = sources
    }

    override suspend fun loadActiveId(): String? = activeId

    override suspend fun saveActiveId(id: String?) {
        activeId = id
    }
}

/** 仅供单测使用的内存实现。 */
class InMemoryLibrarySecretStore : LibrarySecretStore {
    private val values = mutableMapOf<String, String>()

    override suspend fun get(key: String): String? = values[key]

    override suspend fun put(key: String, value: String) {
        values[key] = value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}
