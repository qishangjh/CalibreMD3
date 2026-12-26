package io.legado.app.data.source.calibre

import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** 401 挑战解析结果；目前仅处理 Basic 与 Digest(MD5)。 */
sealed interface HttpAuthChallenge {
    data object Basic : HttpAuthChallenge
    data class Digest(
        val realm: String,
        val nonce: String,
        val qop: String?,
        val opaque: String?,
        val algorithm: String?,
    ) : HttpAuthChallenge
}

/**
 * 带 HTTP 认证与手动重定向的 GET 客户端。
 * 先匿名请求，遇到 401 再按 WWW-Authenticate 选择 Digest 或 Basic 重试一次；
 * 只有与 baseUrl 同源时才携带 Authorization，跨源重定向自动剥离凭据。
 */
class HttpAuthClient(
    private val transport: HttpTransport,
    private val baseUrl: String,
    private val username: String = "",
    private val password: String = "",
    private val maxRedirects: Int = 3,
) {
    private val hasCredentials = username.isNotEmpty() || password.isNotEmpty()

    suspend fun get(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpTransportResponse {
        var currentUrl = url
        var hops = 0
        var authHeader: String? = null
        var authAttempts = 0

        while (true) {
            val headers = buildMap {
                putAll(extraHeaders)
                if (authHeader != null && sameOrigin(baseUrl, currentUrl)) {
                    put("Authorization", authHeader)
                }
            }
            val response = transport.request("GET", currentUrl, headers, null)

            if (response.status == 401 && hasCredentials && sameOrigin(baseUrl, currentUrl) &&
                authAttempts < MAX_AUTH_ATTEMPTS
            ) {
                val challenge = parseChallenge(response.header("WWW-Authenticate"))
                if (challenge != null) {
                    response.body.close()
                    authHeader = buildAuthHeader("GET", currentUrl, challenge)
                    authAttempts++
                    continue
                }
            }

            if (response.status in REDIRECT_CODES && hops < maxRedirects) {
                val location = response.header("Location")
                response.body.close()
                if (location.isNullOrBlank()) {
                    throw LibrarySourceException("重定向响应缺少 Location")
                }
                val next = runCatching { URI.create(currentUrl).resolve(location).toString() }
                    .getOrElse { throw LibrarySourceException("重定向地址无效") }
                if (!sameOrigin(baseUrl, next)) authHeader = null
                currentUrl = next
                hops++
                continue
            }
            return response
        }
    }

    fun resolve(pathOrHref: String): String {
        val trimmed = pathOrHref.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return runCatching { URI.create(baseUrl).resolve(trimmed).toString() }
            .getOrElse { throw LibrarySourceException("无效的链接地址: $pathOrHref") }
    }

    private fun buildAuthHeader(method: String, url: String, challenge: HttpAuthChallenge): String =
        when (challenge) {
            HttpAuthChallenge.Basic -> "Basic " + Base64.getEncoder()
                .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

            is HttpAuthChallenge.Digest -> buildDigestHeader(method, url, challenge)
        }

    private fun buildDigestHeader(
        method: String,
        url: String,
        challenge: HttpAuthChallenge.Digest,
    ): String {
        val uri = digestUri(url)
        val algorithm = challenge.algorithm?.uppercase()
        var ha1 = md5Hex("$username:${challenge.realm}:$password")
        val cnonce = UUID.randomUUID().toString().replace("-", "").take(16)
        if (algorithm == "MD5-SESS") {
            ha1 = md5Hex("$ha1:${challenge.nonce}:$cnonce")
        }
        val ha2 = md5Hex("$method:$uri")
        val qop = challenge.qop?.split(',')?.map { it.trim() }?.firstOrNull { it.equals("auth", ignoreCase = true) }
        val nc = "00000001"
        val response = if (qop != null) {
            md5Hex("$ha1:${challenge.nonce}:$nc:$cnonce:$qop:$ha2")
        } else {
            md5Hex("$ha1:${challenge.nonce}:$ha2")
        }
        return buildString {
            append("Digest username=\"").append(escape(username)).append("\", ")
            append("realm=\"").append(escape(challenge.realm)).append("\", ")
            append("nonce=\"").append(escape(challenge.nonce)).append("\", ")
            append("uri=\"").append(escape(uri)).append("\", ")
            append("response=\"").append(response).append("\"")
            if (challenge.opaque != null) {
                append(", opaque=\"").append(escape(challenge.opaque)).append("\"")
            }
            if (qop != null) {
                append(", qop=").append(qop)
                append(", nc=").append(nc)
                append(", cnonce=\"").append(cnonce).append("\"")
            }
            if (challenge.algorithm != null) {
                append(", algorithm=").append(challenge.algorithm)
            }
        }
    }

    private fun digestUri(url: String): String {
        val parsed = URI.create(url)
        val path = parsed.rawPath?.ifEmpty { "/" } ?: "/"
        return if (parsed.rawQuery != null) "$path?${parsed.rawQuery}" else path
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun sameOrigin(first: String, second: String): Boolean = runCatching {
        val a = URI.create(first)
        val b = URI.create(second)
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
    }.getOrDefault(false)

    companion object {
        private const val MAX_AUTH_ATTEMPTS = 2
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        fun parseChallenge(header: String?): HttpAuthChallenge? {
            val value = header?.trim().orEmpty()
            if (value.isEmpty()) return null
            if (value.startsWith("Digest", ignoreCase = true)) {
                val params = parseAuthParams(value.substring("Digest".length))
                val realm = params["realm"] ?: return null
                val nonce = params["nonce"] ?: return null
                return HttpAuthChallenge.Digest(
                    realm = realm,
                    nonce = nonce,
                    qop = params["qop"],
                    opaque = params["opaque"],
                    algorithm = params["algorithm"],
                )
            }
            if (value.startsWith("Basic", ignoreCase = true)) return HttpAuthChallenge.Basic
            return null
        }

        private fun parseAuthParams(text: String): Map<String, String> {
            val result = linkedMapOf<String, String>()
            val regex = Regex("""([A-Za-z0-9_-]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^,\s]+))""")
            for (match in regex.findAll(text)) {
                val key = match.groupValues[1].lowercase()
                val quoted = match.groups[2]?.value
                val raw = (quoted ?: match.groupValues[3])
                result[key] = if (quoted != null) raw.replace("\\\"", "\"").replace("\\\\", "\\") else raw
            }
            return result
        }

        fun md5Hex(value: String): String =
            MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
