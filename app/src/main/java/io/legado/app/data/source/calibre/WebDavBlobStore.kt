package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.domain.model.BlobEntry
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

open class LibrarySourceException(message: String) : IOException(message)

/** 凭据缺失或失效（WebDAV 401/403）；与 OneDrive 的设备码授权区分处理。 */
class SourceAuthRequiredException(message: String) : LibrarySourceException(message)

class WebDavRemoteException(val status: Int, message: String) : LibrarySourceException(message)

/**
 * WebDAV 文件层适配器：PROPFIND 列目录、GET（支持 Range）、PUT 写入。
 * 只支持 Basic 认证（Nextcloud/坚果云应用密码均可用）；重定向不跨主机携带凭据。
 */
class WebDavBlobStore(
    baseUrl: String,
    private val username: String = "",
    private val password: String = "",
    private val transport: HttpTransport = OkHttpTransport(),
    private val maxRedirects: Int = 3,
) : BlobStore {

    private val baseUrl: String = baseUrl.trim().trimEnd('/')
    private val authHeader: String? =
        if (username.isEmpty() && password.isEmpty()) null
        else "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    init {
        require(this.baseUrl.startsWith("http://") || this.baseUrl.startsWith("https://")) {
            "WebDAV 地址需以 http:// 或 https:// 开头"
        }
        require(runCatching { URI.create(this.baseUrl) }.isSuccess) { "WebDAV 地址格式无效" }
    }

    override suspend fun list(path: String): List<BlobEntry> {
        val url = urlFor(path, directory = true)
        val response = send(
            method = "PROPFIND",
            url = url,
            extraHeaders = mapOf("Depth" to "1", "Content-Type" to "application/xml; charset=utf-8"),
            body = PROPFIND_BODY.toByteArray(Charsets.UTF_8),
        )
        return try {
            when (response.status) {
                200, 207 -> parseMultiStatus(response.readText(), url)
                401, 403 -> throw SourceAuthRequiredException("WebDAV 认证失败，请检查用户名和密码")
                404 -> throw WebDavRemoteException(404, "远端目录不存在: $path")
                else -> throw WebDavRemoteException(response.status, "列目录失败: HTTP ${response.status}")
            }
        } finally {
            response.body.close()
        }
    }

    override suspend fun open(path: String, range: LongRange?): BlobSource {
        require(range == null || (range.first >= 0 && range.last >= range.first)) { "非法 Range: $range" }
        val headers = if (range != null) mapOf("Range" to "bytes=${range.first}-${range.last}") else emptyMap()
        val response = send("GET", urlFor(path, directory = false), headers, null)
        return when (response.status) {
            200, 206 -> response.body
            401, 403 -> {
                response.body.close()
                throw SourceAuthRequiredException("WebDAV 认证失败，请检查用户名和密码")
            }
            404 -> {
                response.body.close()
                throw WebDavRemoteException(404, "远端文件不存在: $path")
            }
            else -> {
                val detail = runCatching { response.readText().take(200) }.getOrDefault("")
                    .replace(Regex("\\s+"), " ").trim()
                throw WebDavRemoteException(
                    response.status,
                    "下载失败: HTTP ${response.status}${if (detail.isNotEmpty()) " $detail" else ""}",
                )
            }
        }
    }

    override suspend fun putBytes(path: String, bytes: ByteArray) {
        val response = send(
            "PUT",
            urlFor(path, directory = false),
            mapOf("Content-Type" to "application/octet-stream"),
            bytes,
        )
        response.body.close()
        when (response.status) {
            in 200..299 -> Unit
            401, 403 -> throw SourceAuthRequiredException("WebDAV 认证失败，无法写入")
            else -> throw WebDavRemoteException(response.status, "写入失败: HTTP ${response.status}")
        }
    }

    private fun urlFor(path: String, directory: Boolean): String {
        val encoded = path.trim().trim('/').split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { encodeSegment(it) }
        return when {
            encoded.isEmpty() -> baseUrl
            directory -> "$baseUrl/$encoded/"
            else -> "$baseUrl/$encoded"
        }
    }

    private fun encodeSegment(segment: String): String {
        require(segment != "." && segment != ".." && !segment.contains('\\')) { "非法路径段: $segment" }
        return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }

    private fun withAuth(headers: Map<String, String>): Map<String, String> =
        if (authHeader == null) headers else headers + ("Authorization" to authHeader)

    private suspend fun send(
        method: String,
        url: String,
        extraHeaders: Map<String, String>,
        body: ByteArray?,
    ): HttpTransportResponse {
        var currentUrl = url
        var currentMethod = method
        var currentBody = body
        var hops = 0
        while (true) {
            val headers = if (sameOrigin(baseUrl, currentUrl)) withAuth(extraHeaders) else extraHeaders
            val response = transport.request(currentMethod, currentUrl, headers, currentBody)
            if (response.status !in REDIRECT_CODES) return response
            val location = response.header("Location")
            response.body.close()
            if (location.isNullOrBlank()) {
                throw WebDavRemoteException(response.status, "重定向响应缺少 Location")
            }
            if (++hops > maxRedirects) {
                throw WebDavRemoteException(response.status, "重定向次数超过上限")
            }
            val nextUrl = runCatching { URI.create(currentUrl).resolve(location).toString() }
                .getOrElse { throw WebDavRemoteException(response.status, "重定向地址无效") }
            // 303 必须改为 GET 且丢弃 body；307/308 保持原方法与 body；301/302 保留原方法（WebDAV 兼容）。
            val (nextMethod, nextBody) = redirectRequest(response.status, currentMethod, currentBody)
            currentUrl = nextUrl
            currentMethod = nextMethod
            currentBody = nextBody
        }
    }

    private fun redirectRequest(status: Int, method: String, body: ByteArray?): Pair<String, ByteArray?> =
        when (status) {
            303 -> "GET" to null
            else -> method to body
        }

    private fun parseMultiStatus(xml: String, requestUrl: String): List<BlobEntry> {
        val document = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (t: Throwable) {
            throw LibrarySourceException("WebDAV 响应解析失败")
        }
        val requestPath = runCatching { URI.create(requestUrl).path }.getOrNull()
            ?.trimEnd('/').orEmpty()
        val responses = document.getElementsByTagNameNS("DAV:", "response").let {
            if (it.length > 0) it else document.getElementsByTagName("response")
        }
        val result = mutableListOf<BlobEntry>()
        for (index in 0 until responses.length) {
            val element = responses.item(index) as? Element ?: continue
            val href = childText(element, "href")?.trim().orEmpty()
            val prop = successfulProp(element) ?: continue
            val resolvedPath = runCatching {
                URI.create(requestUrl).resolve(href).path?.trimEnd('/')
            }.getOrNull() ?: href.trimEnd('/')
            if (resolvedPath == requestPath) continue
            val name = childText(prop, "displayname")?.takeIf { it.isNotBlank() } ?: nameFromHref(href)
            if (name.isBlank()) continue
            val isDir = prop.getElementsByTagNameNS("DAV:", "collection").length > 0 ||
                prop.getElementsByTagName("collection").length > 0
            val size = childText(prop, "getcontentlength")?.trim()?.toLongOrNull() ?: 0L
            result += BlobEntry(
                name = name,
                isDir = isDir,
                size = size,
                // getetag 变更更可靠，缺失时退回 getlastmodified
                cTag = childText(prop, "getetag")?.takeIf { it.isNotBlank() }
                    ?: childText(prop, "getlastmodified")?.takeIf { it.isNotBlank() },
            )
        }
        return result
    }

    private fun successfulProp(response: Element): Element? {
        val propstats = response.getElementsByTagNameNS("DAV:", "propstat").let {
            if (it.length > 0) it else response.getElementsByTagName("propstat")
        }
        for (index in 0 until propstats.length) {
            val element = propstats.item(index) as? Element ?: continue
            val status = childText(element, "status").orEmpty()
            if (status.isNotBlank() && !status.contains(" 200")) continue
            return firstChildElement(element, "prop")
        }
        return null
    }

    private fun nameFromHref(href: String): String {
        val path = runCatching { URI.create(href).path }.getOrNull() ?: href
        val segment = path.trimEnd('/').substringAfterLast('/')
        return runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrDefault(segment)
    }

    private fun childText(parent: Element, name: String): String? {
        val children = parent.childNodes
        for (index in 0 until children.length) {
            val node = children.item(index)
            if (node is Element && localName(node) == name) return node.textContent?.trim()
        }
        return null
    }

    private fun firstChildElement(parent: Element, name: String): Element? {
        val children = parent.childNodes
        for (index in 0 until children.length) {
            val node = children.item(index)
            if (node is Element && localName(node) == name) return node
        }
        return null
    }

    private fun localName(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    private fun sameOrigin(first: String, second: String): Boolean = runCatching {
        val a = URI.create(first)
        val b = URI.create(second)
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            normalizedPort(a) == normalizedPort(b)
    }.getOrDefault(false)

    private fun normalizedPort(uri: URI): Int = when {
        uri.port != -1 -> uri.port
        uri.scheme.equals("http", ignoreCase = true) -> 80
        uri.scheme.equals("https", ignoreCase = true) -> 443
        else -> -1
    }

    private companion object {
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname/>
    <d:resourcetype/>
    <d:getcontentlength/>
    <d:getetag/>
    <d:getlastmodified/>
  </d:prop>
</d:propfind>"""
    }
}
