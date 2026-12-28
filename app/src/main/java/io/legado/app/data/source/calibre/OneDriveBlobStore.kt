package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.BlobEntry
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.decodeFromString
import java.net.URLEncoder

/**
 * OneDrive Graph API 文件层适配器。
 * 预签名 downloadUrl 仅临时使用、绝不缓存；Bearer 头绝不发往预签名域名。
 */
class OneDriveBlobStore(
    private val transport: OneDriveHttpTransport,
    private val auth: OneDriveAuthClient,
    private val tokenStore: OneDriveTokenStore,
    private val clientId: String,
    private val graphBaseUrl: String = OneDriveDefaults.GRAPH_BASE_URL,
    private val driveRoot: String = OneDriveDefaults.driveRoot(),
    private val shareId: String? = null,
    private val maxConcurrentRequests: Int = 3,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it * 1000) },
) : BlobStore {

    private val permits = Semaphore(maxConcurrentRequests.coerceAtLeast(1))

    private fun graphUrl(path: String): String = graphBaseUrl.trimEnd('/') + path

    private fun rootPath(): String =
        if (shareId.isNullOrBlank()) driveRoot.trimEnd('/')
        else "/shares/$shareId/driveItem"

    private fun itemPath(path: String, suffix: String): String {
        val clean = sanitizeSegment(path)
        return if (clean.isEmpty()) "${rootPath()}/$suffix"
        else "${rootPath()}:/${encodePath(clean)}:/$suffix"
    }

    override suspend fun list(path: String): List<BlobEntry> = withAuthRecovery {
        val token = auth.currentToken(tokenStore, clientId)
        var nextUrl: String? = graphUrl(itemPath(path, "children")) +
            "?\$select=name,size,folder,file,lastModifiedDateTime&\$top=200"
        val result = mutableListOf<BlobEntry>()
        var guard = 0
        while (nextUrl != null) {
            require(++guard <= 500) { "列目录分页超过上限，疑似 nextLink 循环" }
            val response = authorizedRequest("GET", nextUrl, token.accessToken)
            if (response.status != 200) {
                // 先按状态码报错并消费/关闭 body，避免 HTML 错误页被当成 JSON 解析失败。
                runCatching { response.readText() }
                throw OneDriveRemoteException(response.status, "列目录失败: HTTP ${response.status}")
            }
            val page = runCatching { oneDriveJson.decodeFromString<OneDriveChildrenDto>(response.readText()) }
                .getOrElse { throw OneDriveRemoteException(response.status, "列目录响应解析失败: HTTP ${response.status}") }
            result += page.value.map {
                BlobEntry(
                    name = it.name,
                    isDir = it.folder != null,
                    size = it.size,
                    cTag = it.lastModifiedDateTime,
                )
            }
            nextUrl = page.nextLink
        }
        return@withAuthRecovery result
    }

    override suspend fun open(path: String, range: LongRange?): BlobSource = withAuthRecovery<BlobSource> {
        require(range == null || (range.first >= 0 && range.last >= range.first)) {
            "非法 Range: $range"
        }
        var retries = 0
        while (retries <= 1) {
            val token = auth.currentToken(tokenStore, clientId)
            val contentResponse = authorizedRequest("GET", graphUrl(itemPath(path, "content")), token.accessToken)
            val location = contentResponse.header("Location")
            if (location.isNullOrBlank()) {
                val status = contentResponse.status
                runCatching { contentResponse.readText() }
                throw when (status) {
                    401, 403 -> OneDriveAuthRequiredException("OneDrive 授权失效或无权访问该文件")
                    404 -> OneDriveRemoteException(404, "远端文件不存在: $path")
                    else -> OneDriveRemoteException(status, "获取 downloadUrl 失败: HTTP $status")
                }
            }
            contentResponse.body.close()

            val downloadHeaders = if (range != null) mapOf("Range" to "bytes=${range.first}-${range.last}") else emptyMap()
            val download = downloadRequest(location, downloadHeaders)
            when (download.status) {
                200, 206 -> return@withAuthRecovery download.body
                401, 403 -> {
                    download.body.close()
                    retries++
                    // 只有还会继续重试时才等待；sleep 参数单位为秒
                    if (retries <= 1) sleep(1)
                }
                404 -> {
                    download.body.close()
                    throw OneDriveRemoteException(404, "远端文件不存在: $path")
                }
                else -> {
                    val message = download.readText()
                    throw OneDriveRemoteException(download.status, "下载失败: HTTP ${download.status} $message")
                }
            }
        }
        throw OneDriveAuthRequiredException("预签名下载地址失效，请重新授权或重试")
    }

    override suspend fun putBytes(path: String, bytes: ByteArray) = withAuthRecovery {
        val token = auth.currentToken(tokenStore, clientId)
        val response = authorizedRequest(
            "PUT", graphUrl(itemPath(path, "content")), token.accessToken,
            extraHeaders = mapOf("Content-Type" to "application/octet-stream"),
            body = bytes,
        )
        response.body.close()
        if (response.status !in 200..299) {
            if (response.status == 401 || response.status == 403) {
                throw OneDriveAuthRequiredException("OneDrive 授权失效，无法回传进度")
            }
            throw OneDriveRemoteException(response.status, "写入失败: HTTP ${response.status}")
        }
    }

    private suspend fun authorizedRequest(
        method: String,
        url: String,
        accessToken: String,
        extraHeaders: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): OneDriveHttpResponse = withRetry {
        permits.withPermit {
            transport.request(
                method, url,
                mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json") + extraHeaders,
                body,
            )
        }
    }

    private suspend fun downloadRequest(
        url: String,
        headers: Map<String, String>,
    ): OneDriveHttpResponse = withRetry(throwOnAuthError = false) {
        permits.withPermit {
            transport.request("GET", url, headers)
        }
    }

    private suspend fun <T> withAuthRecovery(block: suspend () -> T): T =
        try {
            block()
        } catch (e: OneDriveAuthRequiredException) {
            tokenStore.clear()
            throw e
        }

    private suspend fun withRetry(
        throwOnAuthError: Boolean = true,
        block: suspend () -> OneDriveHttpResponse,
    ): OneDriveHttpResponse {
        var attempt = 0
        while (true) {
            val response = block()
            if (response.status != 429) {
                if (throwOnAuthError && (response.status == 401 || response.status == 403)) {
                    response.body.close()
                    throw OneDriveAuthRequiredException("OneDrive 授权失效: HTTP ${response.status}")
                }
                return response
            }
            val retryAfter = response.header("Retry-After")?.toLongOrNull()
            response.body.close()
            if (++attempt > 3) throw OneDriveRateLimitException(retryAfter ?: 0L, "OneDrive 限流，重试仍失败")
            val backoff = retryAfter ?: (1L shl (attempt - 1))
            sleep(backoff)
        }
    }
}

private fun encodePath(path: String): String =
    path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
