package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException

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

/** 兼容别名：OneDrive 与通用传输层共用同一契约。 */
typealias OneDriveHttpResponse = HttpTransportResponse
typealias OneDriveHttpTransport = HttpTransport
typealias JdkOneDriveHttpTransport = JdkHttpTransport

internal fun BlobSource.use(block: (BlobSource) -> String): String =
    try { block(this) } finally { close() }
