package io.legado.app.data.source.calibre.onedrive

import io.legado.app.data.source.calibre.InMemoryOneDriveTokenStore
import io.legado.app.data.source.calibre.JdkOneDriveHttpTransport
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveBlobStore
import io.legado.app.data.source.calibre.OneDriveDefaults
import io.legado.app.data.source.calibre.OneDriveToken
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/** 复用 Calibre-Cloud-Format-Sync 已跑通配置的解析与装配验证。 */
class OneDriveDefaultsTest {

    @Test
    fun `auth base url follows account type`() {
        val host = OneDriveDefaults.IDENTITY_HOST
        assertEquals("$host/consumers/oauth2/v2.0", OneDriveDefaults.authBaseUrl())
        assertEquals(
            "$host/consumers/oauth2/v2.0",
            OneDriveDefaults.authBaseUrl(OneDriveDefaults.ACCOUNT_PERSONAL),
        )
        assertEquals(
            "$host/organizations/oauth2/v2.0",
            OneDriveDefaults.authBaseUrl(OneDriveDefaults.ACCOUNT_WORK_SCHOOL),
        )
        assertEquals(
            "$host/contoso.onmicrosoft.com/oauth2/v2.0",
            OneDriveDefaults.authBaseUrl(OneDriveDefaults.ACCOUNT_TENANT, "contoso.onmicrosoft.com"),
        )
        runCatching { OneDriveDefaults.authBaseUrl(OneDriveDefaults.ACCOUNT_TENANT, "") }
            .also { assertTrue(it.exceptionOrNull() is IllegalArgumentException) }
        runCatching { OneDriveDefaults.authBaseUrl(OneDriveDefaults.ACCOUNT_TENANT, "bad/tenant") }
            .also { assertTrue(it.exceptionOrNull() is IllegalArgumentException) }
    }

    @Test
    fun `scopes and drive root match access mode`() {
        assertEquals(
            "User.Read Files.ReadWrite.AppFolder offline_access",
            OneDriveDefaults.scopes(),
        )
        assertEquals(
            "User.Read Files.ReadWrite.All offline_access",
            OneDriveDefaults.scopes(accessMode = OneDriveDefaults.ACCESS_FULL),
        )
        assertEquals(
            "User.Read Files.ReadWrite.All offline_access",
            OneDriveDefaults.scopes(OneDriveDefaults.ACCOUNT_WORK_SCHOOL),
        )
        assertEquals("/me/drive/special/approot", OneDriveDefaults.driveRoot())
        assertEquals("/me/drive/root", OneDriveDefaults.driveRoot(OneDriveDefaults.ACCESS_FULL))
    }

    @Test
    fun `client id falls back to public id only for personal accounts`() {
        assertEquals("49ec1ec3-7237-4b7b-89e0-aeb6565fc70b", OneDriveDefaults.clientId())
        assertEquals("my-app-id", OneDriveDefaults.clientId("my-app-id"))
        runCatching {
            OneDriveDefaults.clientId(accountType = OneDriveDefaults.ACCOUNT_WORK_SCHOOL)
        }.also { assertTrue(it.exceptionOrNull() is IllegalArgumentException) }
    }

    @Test
    fun `device code request carries reused scopes`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/oauth2/v2.0/devicecode") { ex, _ ->
                ex.respond(
                    200,
                    """{"device_code":"D1","user_code":"ABCD","verification_uri":"https://microsoft.com/devicelist","expires_in":900,"interval":1}""",
                )
            }
            server.start()
            val auth = OneDriveAuthClient(
                JdkOneDriveHttpTransport(),
                authBaseUrl = server.baseUrl + "/oauth2/v2.0",
                scopes = OneDriveDefaults.scopes(),
            )
            auth.startDeviceCode(OneDriveDefaults.clientId())
            val form = URLDecoder.decode(String(server.requests.single().body, Charsets.UTF_8), "UTF-8")
            assertTrue(form.contains("client_id=49ec1ec3-7237-4b7b-89e0-aeb6565fc70b"))
            assertTrue(form.contains("scope=User.Read Files.ReadWrite.AppFolder offline_access"))
        }
    }

    @Test
    fun `app folder root is used for listing`() = runBlocking {
        OneDriveTestServer().use { server ->
            server.handle("/v1.0/me/drive/special/approot/children") { ex, _ ->
                ex.respond(200, """{"value":[{"name":"metadata.db","size":106496,"file":{}}]}""")
            }
            server.start()
            val tokens = InMemoryOneDriveTokenStore().apply {
                runBlocking {
                    save(OneDriveToken("access-1", "refresh-1", System.currentTimeMillis() + 3_600_000))
                }
            }
            val store = OneDriveBlobStore(
                transport = JdkOneDriveHttpTransport(),
                auth = OneDriveAuthClient(JdkOneDriveHttpTransport()),
                tokenStore = tokens,
                clientId = OneDriveDefaults.clientId(),
                graphBaseUrl = server.baseUrl + "/v1.0",
                driveRoot = OneDriveDefaults.driveRoot(),
            )
            assertEquals(listOf("metadata.db"), store.list("").map { it.name })
            assertTrue(server.requests.single().path.contains("/me/drive/special/approot/children"))
        }
    }
}
