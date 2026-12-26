package io.legado.app.data.source.calibre

/**
 * 复用已跑通的 Calibre-Cloud-Format-Sync OneDrive 授权配置。
 * 公开客户端 ID 来自 Obsidian OneDrive Sync 插件，个人账号免注册即可设备码登录；
 * 工作/学校与指定租户账号必须自带 Entra 应用 ID。
 */
object OneDriveDefaults {

    const val IDENTITY_HOST = "https://login.microsoftonline.com"
    const val GRAPH_BASE_URL = "https://graph.microsoft.com/v1.0"
    const val PUBLIC_CLIENT_ID = "49ec1ec3-7237-4b7b-89e0-aeb6565fc70b"

    const val ACCOUNT_PERSONAL = "personal"
    const val ACCOUNT_WORK_SCHOOL = "work-school"
    const val ACCOUNT_TENANT = "tenant"
    const val ACCESS_APP_FOLDER = "app-folder"
    const val ACCESS_FULL = "full-access"

    private const val DEFAULT_ACCOUNT = ACCOUNT_PERSONAL
    private const val DEFAULT_ACCESS = ACCESS_APP_FOLDER
    private const val SCOPES_APP_FOLDER = "User.Read Files.ReadWrite.AppFolder offline_access"
    private const val SCOPES_FULL = "User.Read Files.ReadWrite.All offline_access"
    private const val ROOT_APP_FOLDER = "/me/drive/special/approot"
    private const val ROOT_FULL = "/me/drive/root"
    private val TENANT_ID = Regex("^[A-Za-z0-9][A-Za-z0-9.-]*$")

    /** personal 用 consumers、work-school 用 organizations、tenant 用租户 ID，避免 /common/ 的账号类型不匹配。 */
    fun authBaseUrl(
        accountType: String = DEFAULT_ACCOUNT,
        tenantId: String = "",
    ): String {
        val segment = when (accountType.trim()) {
            ACCOUNT_WORK_SCHOOL -> "organizations"
            ACCOUNT_TENANT -> tenantId.trim().also {
                require(TENANT_ID.matches(it)) { "租户 ID 格式无效: $it" }
            }
            else -> "consumers"
        }
        return "$IDENTITY_HOST/$segment/oauth2/v2.0"
    }

    fun scopes(
        accountType: String = DEFAULT_ACCOUNT,
        accessMode: String = DEFAULT_ACCESS,
    ): String = if (accountType.trim() != ACCOUNT_PERSONAL || accessMode.trim() == ACCESS_FULL) {
        SCOPES_FULL
    } else {
        SCOPES_APP_FOLDER
    }

    /** AppFolder 授权只能访问应用专用目录，全访问授权才用 /me/drive/root。 */
    fun driveRoot(accessMode: String = DEFAULT_ACCESS): String =
        if (accessMode.trim() == ACCESS_FULL) ROOT_FULL else ROOT_APP_FOLDER

    fun clientId(customClientId: String = "", accountType: String = DEFAULT_ACCOUNT): String {
        val custom = customClientId.trim()
        if (custom.isNotEmpty()) return custom
        require(accountType.trim() == ACCOUNT_PERSONAL) {
            "工作或学校账户必须配置自定义的 Entra 应用程序（客户端）ID"
        }
        return PUBLIC_CLIENT_ID
    }
}
