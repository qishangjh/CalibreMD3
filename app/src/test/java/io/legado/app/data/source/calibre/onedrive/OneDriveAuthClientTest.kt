package io.legado.app.data.source.calibre.onedrive

import io.legado.app.data.source.calibre.InMemoryOneDriveTokenStore
import io.legado.app.data.source.calibre.JdkOneDriveHttpTransport
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.OneDriveRateLimitException
import io.legado.app.data.source.calibre.OneDriveRemoteException
import io.legado.app.data.source.calibre.OneDriveToken
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneDriveAuthClientTest {

    private fun expiredStore() = InMemoryOneDriveTokenStore().apply {
        runBlocking {
            save(OneDriveToken("old-access", "refresh-1", 1L))
        }
    }

    private fun auth(server: OneDriveTestServer, clock: () -> Long = { System.currentTimeMillis() }) =
        OneDriveAuthClient(
            transport = JdkOneDriveHttpTransport(),
            authBaseUrl = server.baseUrl + "/oauth2/v2.0",
            clock = clock,
        )

    @Test
    fun `temporary 503 html keeps refresh token instead of clearing it`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(503, "<html><body>Service Unavailable</body></html>")
            }
            server.start()
            val store = expiredStore()
            try {
                auth(server).currentToken(store, "test-client")
                throw AssertionError("503 应抛出 OneDriveRemoteException")
            } catch (e: OneDriveRemoteException) {
                assertEquals(503, e.status)
                assertTrue(e.message.orEmpty().contains("503"))
            }
            assertNotNull("临时错误不应清空令牌", store.load())
            assertEquals("refresh-1", store.load()?.refreshToken)
        }
    }

    @Test
    fun `429 keeps refresh token and surfaces retryable error`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(429, """{"error":"too_many_requests"}""", mapOf("Retry-After" to "5"))
            }
            server.start()
            val store = expiredStore()
            try {
                auth(server).currentToken(store, "test-client")
                throw AssertionError("429 应抛出可重试异常")
            } catch (e: OneDriveRemoteException) {
                assertEquals(429, e.status)
                assertTrue(e.message.orEmpty().contains("429"))
            } catch (e: OneDriveRateLimitException) {
                assertTrue(e.message.orEmpty().contains("429"))
            }
            assertNotNull("限流不应清空令牌", store.load())
            assertEquals("refresh-1", store.load()?.refreshToken)
        }
    }

    @Test
    fun `400 invalid_grant clears stored token and throws auth required`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(400, """{"error":"invalid_grant","error_description":"refresh token revoked"}""")
            }
            server.start()
            val store = expiredStore()
            try {
                auth(server).currentToken(store, "test-client")
                throw AssertionError("invalid_grant 应抛出 OneDriveAuthRequiredException")
            } catch (e: OneDriveAuthRequiredException) {
                assertTrue(e.message.orEmpty().contains("revoked"))
            }
            assertNull("明确授权失败应清空令牌", store.load())
        }
    }

    @Test
    fun `successful refresh saves new token with correct expiry`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(200, """{"access_token":"new-access","refresh_token":"new-refresh","expires_in":3600}""")
            }
            server.start()
            val store = expiredStore()
            val now = 1_000_000L
            val token = auth(server, clock = { now }).currentToken(store, "test-client")
            assertEquals("new-access", token.accessToken)
            assertEquals("new-refresh", token.refreshToken)
            assertEquals(now + 3_600_000L, token.expiresAtEpochMs)
            assertEquals(token, store.load())
        }
    }

    @Test
    fun `successful refresh without new refresh token keeps old one`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(200, """{"access_token":"new-access","expires_in":1800}""")
            }
            server.start()
            val store = expiredStore()
            val now = 2_000_000L
            val token = auth(server, clock = { now }).currentToken(store, "test-client")
            assertEquals("new-access", token.accessToken)
            assertEquals("refresh-1", token.refreshToken)
            assertEquals(now + 1_800_000L, token.expiresAtEpochMs)
        }
    }
}
