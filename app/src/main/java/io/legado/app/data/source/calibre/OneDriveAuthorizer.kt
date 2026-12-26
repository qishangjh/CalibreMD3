package io.legado.app.data.source.calibre

/** 设备码授权门面：把 UI 流程（获取设备码 → 轮询 → 保存令牌）收敛到一处。 */
class OneDriveAuthorizer(
    private val auth: OneDriveAuthClient,
    private val tokenStore: OneDriveTokenStore,
    private val clientId: String,
) {
    suspend fun isAuthorized(): Boolean = tokenStore.load() != null

    suspend fun requestDeviceCode(): OneDriveDeviceSession = auth.startDeviceCode(clientId)

    suspend fun awaitToken(session: OneDriveDeviceSession): OneDriveToken {
        val token = auth.pollForToken(clientId, session)
        tokenStore.save(token)
        return token
    }

    suspend fun signOut() {
        tokenStore.clear()
    }
}
