package io.legado.app.data.source.calibre

import kotlinx.serialization.decodeFromString
import java.net.URLEncoder

data class OneDriveDeviceSession(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Long,
    var intervalSeconds: Long,
)

/** 公开客户端（无 secret）设备码授权，token 端点固定走 common 租户。 */
class OneDriveAuthClient(
    private val transport: OneDriveHttpTransport,
    private val authBaseUrl: String = "https://login.microsoftonline.com/common/oauth2/v2.0",
    private val scopes: String = "Files.Read offline_access",
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun startDeviceCode(clientId: String): OneDriveDeviceSession {
        val form = mapOf("client_id" to clientId, "scope" to scopes)
        val response = transport.request(
            "POST", "$authBaseUrl/devicecode", formHeaders(), encodeForm(form),
        )
        val text = response.readText()
        val dto = runCatching { oneDriveJson.decodeFromString<OneDriveDeviceCodeDto>(text) }
            .getOrElse { throw OneDriveAuthRequiredException("设备码响应解析失败: HTTP ${response.status}") }
        if (response.status != 200 || dto.deviceCode == null || dto.userCode == null) {
            throw OneDriveAuthRequiredException(dto.errorDescription ?: dto.error ?: "设备码请求失败: HTTP ${response.status}")
        }
        return OneDriveDeviceSession(
            deviceCode = dto.deviceCode,
            userCode = dto.userCode,
            verificationUri = dto.verificationUri ?: "https://microsoft.com/devicelist",
            expiresInSeconds = dto.expiresIn,
            intervalSeconds = dto.interval.coerceAtLeast(1),
        )
    }

    suspend fun pollForToken(
        clientId: String,
        session: OneDriveDeviceSession,
        sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it * 1000) },
        maxAttempts: Int = 120,
    ): OneDriveToken {
        val deadline = clock() + session.expiresInSeconds * 1000
        repeat(maxAttempts) {
            if (clock() >= deadline) throw OneDriveAuthRequiredException("设备码已过期，请重新授权")
            val response = transport.request(
                "POST", "$authBaseUrl/token", formHeaders(),
                encodeForm(mapOf(
                    "grant_type" to DEVICE_CODE_GRANT,
                    "device_code" to session.deviceCode,
                    "client_id" to clientId,
                )),
            )
            val text = response.readText()
            val dto = runCatching { oneDriveJson.decodeFromString<OneDriveTokenDto>(text) }
                .getOrElse { throw OneDriveAuthRequiredException("令牌响应解析失败: HTTP ${response.status}") }
            if (response.status == 200 && dto.accessToken != null) return dto.toToken(clock())
            when (dto.error) {
                "authorization_pending" -> Unit
                "slow_down" -> session.intervalSeconds += 5
                else -> throw OneDriveAuthRequiredException(
                    dto.errorDescription ?: dto.error ?: "授权失败: HTTP ${response.status}",
                )
            }
            sleep(session.intervalSeconds)
        }
        throw OneDriveAuthRequiredException("设备码轮询超时，请重新授权")
    }

    suspend fun refresh(clientId: String, refreshToken: String): OneDriveToken {
        val response = transport.request(
            "POST", "$authBaseUrl/token", formHeaders(),
            encodeForm(mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refreshToken,
                "client_id" to clientId,
            )),
        )
        val dto = runCatching { oneDriveJson.decodeFromString<OneDriveTokenDto>(response.readText()) }
            .getOrElse { throw OneDriveAuthRequiredException("令牌刷新响应解析失败: HTTP ${response.status}") }
        if (response.status != 200 || dto.accessToken == null) {
            throw OneDriveAuthRequiredException(dto.errorDescription ?: dto.error ?: "令牌刷新失败: HTTP ${response.status}")
        }
        return dto.toToken(clock()).copy(refreshToken = dto.refreshToken ?: refreshToken)
    }

    /** 刷新失败必须显式抛出，不能静默退化成空书库。 */
    suspend fun currentToken(store: OneDriveTokenStore, clientId: String): OneDriveToken {
        val cached = store.load()
        if (cached != null && cached.expiresAtEpochMs > clock() + 60_000L) return cached
        val refresh = cached?.refreshToken
            ?: throw OneDriveAuthRequiredException("尚未完成 OneDrive 授权")
        return try {
            val token = refresh(clientId, refresh)
            store.save(token)
            token
        } catch (t: OneDriveAuthRequiredException) {
            store.clear()
            throw t
        }
    }

    private fun OneDriveTokenDto.toToken(now: Long): OneDriveToken =
        OneDriveToken(
            accessToken = accessToken ?: throw OneDriveAuthRequiredException("缺少 access_token"),
            refreshToken = refreshToken,
            expiresAtEpochMs = now + expiresIn * 1000L,
        )

    private fun formHeaders(): Map<String, String> =
        mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")

    private fun encodeForm(values: Map<String, String>): ByteArray =
        values.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }.toByteArray(Charsets.UTF_8)

    private companion object {
        const val DEVICE_CODE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
    }
}
