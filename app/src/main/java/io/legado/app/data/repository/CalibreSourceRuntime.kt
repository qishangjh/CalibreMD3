package io.legado.app.data.repository

import io.legado.app.data.source.calibre.CalibreBookImporter
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.CalibreQueryRunner
import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.LibrarySecretStore
import io.legado.app.data.source.calibre.PrefixedBlobStore
import io.legado.app.data.source.calibre.WebDavBlobStore
import io.legado.app.data.source.calibre.opds.OpdsClient
import io.legado.app.data.source.calibre.opds.OpdsLibraryGateway
import io.legado.app.data.source.calibre.opds.OpdsLinkBlobStore
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import java.io.Closeable
import java.io.File
import java.net.URI

/**
 * 一个已就绪的书库来源：元数据网关、正文启动器及其释放钩子。
 * 支持租约：close() 幂等；存在未释放租约时延迟到最后一个租约释放后再真正关闭，
 * 避免切换来源/搜索并发时打断在途查询。
 */
class LibrarySourceRuntime(
    val config: LibrarySourceConfig,
    val gateway: CalibreLibraryGateway,
    val launcher: CalibreBookLauncher,
    private val onClose: () -> Unit = {},
) : Closeable {
    private val leaseLock = Any()
    private var leases = 0
    private var closeRequested = false
    private var closed = false

    /** 获取租约；已请求关闭时返回 false。 */
    fun tryAcquire(): Boolean = synchronized(leaseLock) {
        if (closeRequested || closed) return@synchronized false
        leases++
        true
    }

    /** 释放租约；若已请求关闭且这是最后一个租约，则立即执行关闭钩子。 */
    fun release() {
        var doClose = false
        synchronized(leaseLock) {
            if (leases > 0) leases--
            if (leases == 0 && closeRequested && !closed) {
                closed = true
                doClose = true
            }
        }
        if (doClose) runCatching { onClose() }
    }

    override fun close() {
        var doClose = false
        synchronized(leaseLock) {
            closeRequested = true
            if (leases == 0 && !closed) {
                closed = true
                doClose = true
            }
        }
        if (doClose) runCatching { onClose() }
    }
}

interface SourceRuntimeFactory {
    suspend fun create(config: LibrarySourceConfig): LibrarySourceRuntime

    /** 来源被删除后清理其本地缓存（默认无操作，由具体工厂覆盖）。 */
    suspend fun deleteSourceData(id: String) {}
}

/**
 * 按来源类型组装 BlobStore → Gateway/Launcher。
 * 每个来源使用独立缓存目录，避免不同书库的 metadata.db 快照与正文缓存互相覆盖。
 */
class CalibreSourceRuntimeFactory(
    private val cacheDir: String,
    private val secrets: LibrarySecretStore,
    private val openRunner: (String) -> CalibreQueryRunner,
    private val importer: CalibreBookImporter,
    private val oneDriveBlobs: (LibrarySourceConfig) -> BlobStore,
    private val webDavTransport: HttpTransport,
    private val opdsTransport: HttpTransport = webDavTransport,
) : SourceRuntimeFactory {

    override suspend fun create(config: LibrarySourceConfig): LibrarySourceRuntime {
        val sourceCacheDir = File(cacheDir, "sources/${safeSegment(config.id)}").absolutePath
        if (config.type == LibrarySourceType.CONTENT_SERVER || config.type == LibrarySourceType.OPDS) {
            val baseUrl = config.baseUrl.trim().trimEnd('/')
            val client = OpdsClient(
                transport = opdsTransport,
                baseUrl = baseUrl,
                username = config.username,
                password = secrets.get(config.id).orEmpty(),
            )
            val entryUrl = if (config.type == LibrarySourceType.CONTENT_SERVER) {
                contentServerEntryUrl(baseUrl)
            } else {
                baseUrl
            }
            return LibrarySourceRuntime(
                config = config,
                gateway = OpdsLibraryGateway(client, entryUrl),
                launcher = CalibreBookLauncher(OpdsLinkBlobStore(client), sourceCacheDir, importer),
            )
        }
        val blobs: BlobStore = when (config.type) {
            LibrarySourceType.ONEDRIVE ->
                PrefixedBlobStore(oneDriveBlobs(config), config.rootPath)
            LibrarySourceType.WEBDAV ->
                PrefixedBlobStore(
                    WebDavBlobStore(
                        baseUrl = config.baseUrl,
                        username = config.username,
                        password = secrets.get(config.id).orEmpty(),
                        transport = webDavTransport,
                    ),
                    config.rootPath,
                )
            LibrarySourceType.CONTENT_SERVER, LibrarySourceType.OPDS ->
                error("协议型来源应走 OPDS 分支")
        }
        val repository = CalibreLibraryRepository(blobs, sourceCacheDir, openRunner)
        return LibrarySourceRuntime(
            config = config,
            gateway = repository,
            launcher = CalibreBookLauncher(blobs, sourceCacheDir, importer),
            onClose = { repository.close() },
        )
    }

    /** 删除来源后清理 `cache/sources/<id>` 下的元数据快照与正文缓存。 */
    override suspend fun deleteSourceData(id: String) {
        runCatching { File(cacheDir, "sources/${safeSegment(id)}").deleteRecursively() }
    }
}

internal fun safeSegment(id: String): String =
    id.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "source" }

/** Content Server 的 OPDS 入口固定为 /opds；用户已填 /opds 路径时原样使用。 */
internal fun contentServerEntryUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    val path = runCatching { URI.create(trimmed).path }.getOrNull().orEmpty()
    return if (path.contains("/opds", ignoreCase = true)) trimmed else "$trimmed/opds"
}
