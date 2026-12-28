package io.legado.app.data.source.calibre

import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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

    /** 每个 nonce 的递增计数（Digest nc），nonce 变化时新 nonce 从 1 重新开始。 */
    private val nonceCounts = ConcurrentHashMap<String, AtomicInteger>()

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
                val challenges = response.headers.entries
                    .filter { it.key.equals("WWW-Authenticate", ignoreCase = true) }
                    .flatMap { it.value }
                val challenge = parseChallenges(challenges)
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
        val algorithm = challenge.algorithm?.uppercase(Locale.ROOT)
        val hash: (String) -> String = when (algorithm) {
            null, "MD5", "MD5-SESS" -> ::md5Hex
            "SHA-256", "SHA-256-SESS" -> ::sha256Hex
            else -> throw LibrarySourceException("不支持的 Digest 算法: ${challenge.algorithm}")
        }
        val session = algorithm?.endsWith("-SESS") == true
        var ha1 = hash("$username:${challenge.realm}:$password")
        val cnonce = UUID.randomUUID().toString().replace("-", "").take(16)
        if (session) {
            ha1 = hash("$ha1:${challenge.nonce}:$cnonce")
        }
        val ha2 = hash("$method:$uri")
        val qop = challenge.qop?.split(',')?.map { it.trim() }?.firstOrNull { it.equals("auth", ignoreCase = true) }
        val nc = nextNonceCount(challenge.nonce)
        val response = if (qop != null) {
            hash("$ha1:${challenge.nonce}:$nc:$cnonce:$qop:$ha2")
        } else {
            hash("$ha1:${challenge.nonce}:$ha2")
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

    private fun nextNonceCount(nonce: String): String {
        val counter = nonceCounts.computeIfAbsent(nonce) { AtomicInteger(0) }
        return String.format(Locale.ROOT, "%08x", counter.incrementAndGet())
    }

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

    companion object {
        private const val MAX_AUTH_ATTEMPTS = 2
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** 兼容单头形式：多个 challenge 用逗号拼接时也能拆出 Digest/Basic。 */
        private val SCHEME_PATTERN = Regex("""(?i)(?:^|,)\s*(Basic|Digest|Negotiate|NTLM|Bearer)\s+""")

        fun parseChallenge(header: String?): HttpAuthChallenge? =
            if (header.isNullOrBlank()) null else parseChallenges(listOf(header))

        /** 解析全部 WWW-Authenticate 头值：Digest 优先，Basic 兜底。 */
        fun parseChallenges(values: List<String>): HttpAuthChallenge? {
            var digest: HttpAuthChallenge.Digest? = null
            var basic = false
            for (raw in values) {
                for ((scheme, paramsText) in splitChallenges(raw)) {
                    when (scheme.lowercase(Locale.ROOT)) {
                        "digest" -> if (digest == null) {
                            val params = parseAuthParams(paramsText)
                            val realm = params["realm"]
                            val nonce = params["nonce"]
                            if (realm != null && nonce != null) {
                                digest = HttpAuthChallenge.Digest(
                                    realm = realm,
                                    nonce = nonce,
                                    qop = params["qop"],
                                    opaque = params["opaque"],
                                    algorithm = params["algorithm"],
                                )
                            }
                        }
                        "basic" -> basic = true
                    }
                }
            }
            return digest ?: if (basic) HttpAuthChallenge.Basic else null
        }

        private fun splitChallenges(value: String): List<Pair<String, String>> {
            val matches = SCHEME_PATTERN.findAll(value).toList()
            if (matches.isEmpty()) return emptyList()
            return matches.mapIndexed { index, match ->
                val start = match.range.last + 1
                val end = if (index + 1 < matches.size) matches[index + 1].range.first else value.length
                match.groupValues[1] to value.substring(start, end).trim().trimEnd(',').trim()
            }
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

        fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
