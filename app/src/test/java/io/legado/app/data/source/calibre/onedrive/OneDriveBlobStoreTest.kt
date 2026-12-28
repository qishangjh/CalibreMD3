package io.legado.app.data.source.calibre.onedrive

import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.HttpTransportResponse
import io.legado.app.data.source.calibre.InMemoryOneDriveTokenStore
import io.legado.app.data.source.calibre.JdkOneDriveHttpTransport
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.OneDriveBlobStore
import io.legado.app.data.source.calibre.OneDriveRateLimitException
import io.legado.app.data.source.calibre.OneDriveRemoteException
import io.legado.app.data.source.calibre.OneDriveToken
import io.legado.app.domain.gateway.BlobSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class OneDriveBlobStoreTest {

    private fun store(
        server: OneDriveTestServer,
        tokens: InMemoryOneDriveTokenStore = InMemoryOneDriveTokenStore().apply {
            runBlocking {
                save(OneDriveToken("access-1", "refresh-1", System.currentTimeMillis() + 3_600_000))
            }
        },
        shareId: String? = null,
        sleeps: MutableList<Long> = mutableListOf(),
    ): OneDriveBlobStore {
        val transport = JdkOneDriveHttpTransport()
        val auth = OneDriveAuthClient(transport, authBaseUrl = server.baseUrl + "/oauth2/v2.0")
        return OneDriveBlobStore(
            transport = transport,
            auth = auth,
            tokenStore = tokens,
            clientId = "test-client",
            graphBaseUrl = server.baseUrl + "/v1.0",
            driveRoot = "/me/drive/root",
            shareId = shareId,
            sleep = { sleeps.add(it) },
        )
    }

    private fun BlobSource.readText(): String {
        val buffer = ByteArray(4096)
        val out = StringBuilder()
        try {
            while (true) {
                val read = read(buffer, 0, buffer.size)
                if (read < 0) break
                out.append(String(buffer, 0, read, Charsets.UTF_8))
            }
        } finally {
            close()
        }
        return out.toString()
    }

    @Test
    fun `device code login handles pending and slow down then refreshes token`() = runBlocking {
        OneDriveTestServer().use { server ->
            var tokenCalls = 0
            server.handle("/oauth2/v2.0/devicecode") { ex, _ ->
                ex.respond(200, """{"device_code":"D1","user_code":"ABCD-EFGH","verification_uri":"https://microsoft.com/devicelist","expires_in":900,"interval":1}""")
            }
            server.handle("/oauth2/v2.0/token") { ex, body ->
                val form = String(body, Charsets.UTF_8)
                tokenCalls++
                when {
                    "grant_type=refresh_token" in form -> ex.respond(200, """{"access_token":"A2","expires_in":3600}""")
                    tokenCalls == 1 -> ex.respond(400, """{"error":"authorization_pending"}""")
                    tokenCalls == 2 -> ex.respond(400, """{"error":"slow_down"}""")
                    else -> ex.respond(200, """{"access_token":"A1","refresh_token":"R1","expires_in":3600}""")
                }
            }
            server.start()
            val transport = JdkOneDriveHttpTransport()
            val auth = OneDriveAuthClient(transport, authBaseUrl = server.baseUrl + "/oauth2/v2.0")
            val tokens = InMemoryOneDriveTokenStore()

            val session = auth.startDeviceCode("test-client")
            assertEquals("ABCD-EFGH", session.userCode)
            assertEquals("https://microsoft.com/devicelist", session.verificationUri)
            val token = auth.pollForToken("test-client", session, sleep = {})
            assertEquals("A1", token.accessToken)
            assertEquals("R1", token.refreshToken)
            assertEquals(6L, session.intervalSeconds)

            tokens.save(token)
            assertEquals("A1", auth.currentToken(tokens, "test-client").accessToken)
            tokens.save(token.copy(expiresAtEpochMs = 1L))
            assertEquals("A2", auth.currentToken(tokens, "test-client").accessToken)
            assertEquals("R1", auth.currentToken(tokens, "test-client").refreshToken)
        }
    }

    @Test
    fun `refresh failure clears token instead of silently returning empty library`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/token") { ex, _ ->
                ex.respond(400, """{"error":"invalid_grant","error_description":"refresh token revoked"}""")
            }
            server.start()
            val auth = OneDriveAuthClient(JdkOneDriveHttpTransport(), authBaseUrl = server.baseUrl + "/oauth2/v2.0")
            val tokens = InMemoryOneDriveTokenStore()
            tokens.save(OneDriveToken("expired", "bad-refresh", 1L))
            try {
                auth.currentToken(tokens, "test-client")
                throw AssertionError("应抛出 OneDriveAuthRequiredException")
            } catch (e: OneDriveAuthRequiredException) {
                assertTrue(e.message!!.contains("revoked"))
            }
            assertNull(tokens.load())
        }
    }

    @Test
    fun `list children follows nextLink and encodes path`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root:/Liu Cixin/Three Body (1):/children") { ex, _ ->
                ex.respond(200, """{"value":[{"name":"cover.jpg","size":631,"file":{},"lastModifiedDateTime":"2026-01-01"}],"@odata.nextLink":"${server.baseUrl}/v1.0/next-page"}""")
            }
            server.handle("/v1.0/next-page") { ex, _ ->
                ex.respond(200, """{"value":[{"name":"三体.epub","size":12345678,"folder":{}}]}""")
            }
            server.start()
            val entries = store(server).list("Liu Cixin/Three Body (1)")
            assertEquals(2, entries.size)
            assertEquals("cover.jpg", entries[0].name)
            assertEquals(631L, entries[0].size)
            assertFalse(entries[0].isDir)
            assertEquals("2026-01-01", entries[0].cTag)
            assertEquals("三体.epub", entries[1].name)
            assertTrue(entries[1].isDir)
            assertEquals("Bearer access-1", server.requests.first().header("Authorization"))
            assertTrue(URLDecoder.decode(server.requests.first().path, "UTF-8").contains("Three Body (1)"))
        }
    }

    @Test
    fun `download uses presigned url with range and never leaks bearer header`() = runBlocking {
        OneDriveTestServer().use { server ->
            var downloadCalls = 0
            server.handle("/v1.0/me/drive/root:/book.epub:/content") { ex, _ ->
                ex.respond(302, "", mapOf("Location" to "${server.baseUrl}/download/presigned?sig=abc"))
            }
            server.handle("/download/presigned") { ex, _ ->
                downloadCalls++
                assertNull("Bearer 不得发往预签名域名", ex.requestHeaders.getFirst("Authorization"))
                assertEquals("bytes=10-19", ex.requestHeaders.getFirst("Range"))
                ex.respondBytes(206, "0123456789".toByteArray())
            }
            server.start()
            val bytes = store(server).open("book.epub", 10L..19L).readText()
            assertEquals("0123456789", bytes)
            assertEquals(1, downloadCalls)
        }
    }

    @Test
    fun `429 backs off with Retry-After then succeeds or throws`() = runBlocking {
        OneDriveTestServer().use { server ->
            var listCalls = 0
            server.handle("/v1.0/me/drive/root/children") { ex, _ ->
                if (++listCalls == 1) ex.respond(429, "{}", mapOf("Retry-After" to "2"))
                else ex.respond(200, """{"value":[]}""")
            }
            server.start()
            val sleeps = mutableListOf<Long>()
            assertTrue(store(server, sleeps = sleeps).list("").isEmpty())
            assertEquals(listOf(2L), sleeps)
        }
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root/children") { ex, _ ->
                ex.respond(429, "{}", mapOf("Retry-After" to "1"))
            }
            server.start()
            try {
                store(server).list("")
                throw AssertionError("应抛出 OneDriveRateLimitException")
            } catch (e: OneDriveRateLimitException) {
                assertEquals(1L, e.retryAfterSeconds)
            }
        }
    }

    @Test
    fun `shared library uses shares branch`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/shares/shared-xyz/driveItem/children") { ex, _ ->
                ex.respond(200, """{"value":[{"name":"metadata.db","size":106496,"file":{}}]}""")
            }
            server.start()
            val entries = store(server, shareId = "shared-xyz").list("")
            assertEquals(listOf("metadata.db"), entries.map { it.name })
            assertTrue(server.requests.all { !it.path.contains("/me/drive/root") })
        }
    }

    @Test
    fun `auth failure clears token and putBytes uploads progress`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root:/book.epub:/content") { ex, _ ->
                ex.respond(401, """{"error":"Unauthorized"}""")
            }
            server.start()
            val tokens = InMemoryOneDriveTokenStore().apply {
                save(OneDriveToken("access-1", "refresh-1", System.currentTimeMillis() + 3_600_000))
            }
            try {
                store(server, tokens).open("book.epub")
                throw AssertionError("应抛出 OneDriveAuthRequiredException")
            } catch (_: OneDriveAuthRequiredException) {
                assertNull(tokens.load())
            }
        }
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root:/bookProgress/test.json:/content") { ex, body ->
                assertEquals("Bearer access-1", ex.requestHeaders.getFirst("Authorization"))
                assertEquals("""{"syncTime":123}""", String(body, Charsets.UTF_8))
                ex.respond(200)
            }
            server.start()
            store(server).putBytes("bookProgress/test.json", """{"syncTime":123}""".toByteArray())
        }
    }

    @Test
    fun `presigned 401 retries once with second-based delay and throws auth error`() = runBlocking {
        OneDriveTestServer().use { server ->
            var downloadCalls = 0
            server.handle("/v1.0/me/drive/root:/book.epub:/content") { ex, _ ->
                ex.respond(302, "", mapOf("Location" to "${server.baseUrl}/download/presigned"))
            }
            server.handle("/download/presigned") { ex, _ ->
                downloadCalls++
                ex.respond(401, "expired")
            }
            server.start()
            val sleeps = mutableListOf<Long>()
            try {
                store(server, sleeps = sleeps).open("book.epub")
                throw AssertionError("连续 401 应抛出 OneDriveAuthRequiredException")
            } catch (e: OneDriveAuthRequiredException) {
                assertTrue(e.message!!.contains("预签名下载地址失效"))
            }
            assertEquals("401/403 最多重试一次", 2, downloadCalls)
            assertEquals("重试等待应为秒级且最后一次失败不再等待", listOf(1L), sleeps)
        }
    }

    @Test
    fun `presigned 401 then success sleeps once and returns content`() = runBlocking {
        OneDriveTestServer().use { server ->
            var downloadCalls = 0
            server.handle("/v1.0/me/drive/root:/book.epub:/content") { ex, _ ->
                ex.respond(302, "", mapOf("Location" to "${server.baseUrl}/download/presigned"))
            }
            server.handle("/download/presigned") { ex, _ ->
                downloadCalls++
                if (downloadCalls == 1) ex.respond(401, "expired")
                else ex.respondBytes(200, "epub-bytes".toByteArray())
            }
            server.start()
            val sleeps = mutableListOf<Long>()
            val text = store(server, sleeps = sleeps).open("book.epub").readText()
            assertEquals("epub-bytes", text)
            assertEquals(2, downloadCalls)
            assertEquals(listOf(1L), sleeps)
        }
    }

    @Test
    fun `missing location closes response body before throwing`() = runBlocking {
        var bodyClosed = false
        val bodySource = object : BlobSource {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
            override fun close() { bodyClosed = true }
        }
        val transport = object : HttpTransport {
            override suspend fun request(
                method: String,
                url: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): HttpTransportResponse = HttpTransportResponse(404, emptyMap(), bodySource)
        }
        val auth = OneDriveAuthClient(transport, authBaseUrl = "http://oauth.test")
        val tokens = InMemoryOneDriveTokenStore().apply {
            save(OneDriveToken("access-1", "refresh-1", System.currentTimeMillis() + 3_600_000))
        }
        val store = OneDriveBlobStore(
            transport = transport,
            auth = auth,
            tokenStore = tokens,
            clientId = "test-client",
            graphBaseUrl = "http://graph.test",
            driveRoot = "/me/drive/root",
        )
        try {
            store.open("book.epub")
            throw AssertionError("404 且无 Location 应抛出 OneDriveRemoteException")
        } catch (e: OneDriveRemoteException) {
            assertEquals(404, e.status)
            assertTrue(e.message.orEmpty().contains("不存在"))
        }
        assertTrue("抛异常前必须关闭响应体", bodyClosed)
    }

    @Test
    fun `list reports http status for non-200 html and malformed json`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root/children") { ex, _ ->
                ex.respond(500, "<html><body>Server Error</body></html>")
            }
            server.start()
            try {
                store(server).list("")
                throw AssertionError("500 应抛出 OneDriveRemoteException")
            } catch (e: OneDriveRemoteException) {
                assertEquals(500, e.status)
                assertTrue("错误信息应保留 HTTP 状态码", e.message.orEmpty().contains("500"))
                assertFalse("不应误报为 JSON 解析失败", e.message.orEmpty().contains("解析"))
            }
        }
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/root/children") { ex, _ ->
                ex.respond(200, "<html>not json</html>")
            }
            server.start()
            try {
                store(server).list("")
                throw AssertionError("非 JSON 200 响应应抛出 OneDriveRemoteException")
            } catch (e: OneDriveRemoteException) {
                assertEquals(200, e.status)
                assertTrue("解析失败信息应包含 HTTP 状态码", e.message.orEmpty().contains("200"))
            }
        }
    }
}
