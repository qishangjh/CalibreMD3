package io.legado.app.data.source.calibre.opds

import io.legado.app.data.source.calibre.HttpAuthClient
import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore

/** OPDS / Content Server 远端返回非 2xx；404 在导航探测时可被跳过。 */
class OpdsRemoteException(val status: Int, message: String) : LibrarySourceException(message)

/** OPDS 读取器：抓取 feed 与下载 acquisition 直链，支持 Basic / Digest 认证。 */
class OpdsClient(
    transport: HttpTransport,
    baseUrl: String,
    username: String = "",
    password: String = "",
) {
    private val auth = HttpAuthClient(transport, baseUrl.trim(), username, password)

    fun resolve(href: String): String = auth.resolve(href)

    suspend fun fetchFeed(url: String): OpdsFeed {
        val response = auth.get(
            url,
            mapOf("Accept" to "application/atom+xml,application/xml;q=0.9,*/*;q=0.5"),
        )
        val status = response.status
        if (status !in 200..299) {
            val detail = runCatching { response.readText().take(200) }.getOrDefault("")
                .replace(Regex("\\s+"), " ").trim()
            throw errorFor(status, "读取 OPDS 目录失败", detail)
        }
        val text = response.readText()
        return OpdsFeedParser.parse(text, url)
    }

    suspend fun open(href: String, range: LongRange?): BlobSource {
        require(range == null || (range.first >= 0 && range.last >= range.first)) { "非法 Range: $range" }
        val headers = if (range != null) mapOf("Range" to "bytes=${range.first}-${range.last}") else emptyMap()
        val response = auth.get(resolve(href), headers)
        return when (response.status) {
            200, 206 -> response.body
            401, 403 -> {
                response.body.close()
                throw SourceAuthRequiredException("OPDS 认证失败，请检查账号和密码")
            }
            404 -> {
                response.body.close()
                throw OpdsRemoteException(404, "远端文件不存在: $href")
            }
            else -> {
                val detail = runCatching { response.readText().take(200) }.getOrDefault("")
                    .replace(Regex("\\s+"), " ").trim()
                throw errorFor(response.status, "下载失败", detail)
            }
        }
    }

    private fun errorFor(status: Int, prefix: String, detail: String): LibrarySourceException = when (status) {
        401, 403 -> SourceAuthRequiredException("OPDS 认证失败，请检查账号和密码")
        404 -> OpdsRemoteException(404, "$prefix: 资源不存在")
        else -> OpdsRemoteException(status, "$prefix: HTTP $status${if (detail.isNotEmpty()) " $detail" else ""}")
    }
}

/** 把 OPDS acquisition 链接当作 BlobStore 路径，供 CalibreBookLauncher 复用按需下载逻辑。 */
class OpdsLinkBlobStore(private val client: OpdsClient) : BlobStore {
    override suspend fun list(path: String): List<io.legado.app.domain.model.BlobEntry> =
        throw UnsupportedOperationException("OPDS 来源不支持列目录")

    override suspend fun open(path: String, range: LongRange?): BlobSource = client.open(path, range)

    override suspend fun putBytes(path: String, bytes: ByteArray) =
        throw UnsupportedOperationException("OPDS 来源不支持写入")
}
