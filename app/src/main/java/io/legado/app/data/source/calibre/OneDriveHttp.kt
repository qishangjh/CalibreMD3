package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

internal val oneDriveJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

@Serializable
data class OneDriveToken(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtEpochMs: Long = 0L,
)

@Serializable
data class OneDriveTokenDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600L,
    @SerialName("token_type") val tokenType: String? = null,
    val scope: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
data class OneDriveDeviceCodeDto(
    @SerialName("device_code") val deviceCode: String? = null,
    @SerialName("user_code") val userCode: String? = null,
    @SerialName("verification_uri") val verificationUri: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 900L,
    val interval: Long = 5L,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
data class OneDriveItemDto(
    val name: String = "",
    val size: Long = 0L,
    val folder: Map<String, kotlinx.serialization.json.JsonElement>? = null,
    val file: Map<String, kotlinx.serialization.json.JsonElement>? = null,
    val id: String? = null,
    @SerialName("lastModifiedDateTime") val lastModifiedDateTime: String? = null,
)

@Serializable
data class OneDriveChildrenDto(
    val value: List<OneDriveItemDto> = emptyList(),
    @SerialName("@odata.nextLink") val nextLink: String? = null,
)

open class OneDriveException(message: String) : IOException(message)
class OneDriveAuthRequiredException(message: String) : OneDriveException(message)
class OneDriveRateLimitException(val retryAfterSeconds: Long, message: String) : OneDriveException(message)
class OneDriveRemoteException(val status: Int, message: String) : OneDriveException(message)

/** 令牌持久化契约；生产实现必须加密落盘（Android Keystore），禁止明文。 */
interface OneDriveTokenStore {
    suspend fun load(): OneDriveToken?
    suspend fun save(token: OneDriveToken)
    suspend fun clear()
}

/** 仅用于单测与 W0 挂接前的内存实现；不得用于生产持久化。 */
class InMemoryOneDriveTokenStore : OneDriveTokenStore {
    @Volatile private var token: OneDriveToken? = null
    override suspend fun load(): OneDriveToken? = token
    override suspend fun save(token: OneDriveToken) { this.token = token }
    override suspend fun clear() { token = null }
}

data class OneDriveHttpResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val body: BlobSource,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    fun readText(): String = body.use { source ->
        val buffer = ByteArray(8 * 1024)
        val out = StringBuilder()
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read < 0) break
            out.append(String(buffer, 0, read, Charsets.UTF_8))
        }
        out.toString()
    }
}

/** 不自动跟随重定向，避免 Bearer Authorization 泄漏到预签名下载域名。 */
interface OneDriveHttpTransport {
    suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): OneDriveHttpResponse
}

class JdkOneDriveHttpTransport : OneDriveHttpTransport {
    override suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): OneDriveHttpResponse {
        val conn = URI.create(url).toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        conn.requestMethod = method
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Length", body.size.toString())
            conn.outputStream.use { it.write(body) }
        }
        val status = conn.responseCode
        val stream: InputStream = if (status in 200..299) conn.inputStream else conn.errorStream ?: ByteArray(0).inputStream()
        val src = object : BlobSource {
            private var closed = false
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (closed) return -1
                return stream.read(buffer, offset, length)
            }
            override fun close() {
                if (closed) return
                closed = true
                stream.close()
                conn.disconnect()
            }
        }
        return OneDriveHttpResponse(status, conn.headerFields.orEmpty(), src)
    }
}

internal fun BlobSource.use(block: (BlobSource) -> String): String =
    try { block(this) } finally { close() }
