package io.legado.app.data.source.calibre

import io.legado.app.domain.model.LibrarySourceConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** 书库来源配置与当前选中项的持久化契约。 */
interface LibrarySourceStore {
    suspend fun loadAll(): List<LibrarySourceConfig>
    suspend fun saveAll(sources: List<LibrarySourceConfig>)
    suspend fun loadActiveId(): String?
    suspend fun saveActiveId(id: String?)
}

/**
 * 书库配置列表的 JSON 编解码（纯 Kotlin，便于单测）。
 * 损坏的配置必须显式失败，不能静默退化为空列表，否则后续保存会覆盖用户原有配置。
 */
internal object LibrarySourceCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(LibrarySourceConfig.serializer())

    fun encode(sources: List<LibrarySourceConfig>): String =
        json.encodeToString(serializer, sources)

    fun decode(raw: String?): List<LibrarySourceConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(serializer, raw)
        } catch (e: Exception) {
            throw IllegalStateException("书库配置损坏，请重新添加书库或清除应用数据", e)
        }
    }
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
