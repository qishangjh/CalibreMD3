package io.legado.app.feature.library

import androidx.compose.runtime.Stable
import io.legado.app.feature.calibre.OneDriveAuthUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** 添加书库流程的页面。 */
enum class AddLibraryPage { PICKER, ONEDRIVE, WEBDAV, CONTENT_SERVER, OPDS }

@Stable
data class LibraryAddUiState(
    val page: AddLibraryPage = AddLibraryPage.PICKER,
    val busy: Boolean = false,
    /** 连接阶段提示：连接中… / 正在列出文件夹… / 正在寻找书库… */
    val status: String? = null,
    val errorMessage: String? = null,
    /** 表单「测试连接」结果：null 未测 / true 成功 / false 失败（原因见 errorMessage）。 */
    val testOk: Boolean? = null,
    /** OneDrive 设备码授权。 */
    val auth: OneDriveAuthUi? = null,
    /** 云端目录选择器是否已打开。 */
    val browsing: Boolean = false,
    val browserTitle: String = "",
    val path: String = "/",
    val folders: ImmutableList<String> = persistentListOf(),
    /** 当前目录里有 metadata.db。 */
    val libraryFound: Boolean = false,
    /** 非空表示添加成功，值为新来源 id；UI 消费后调用 ConsumeAdded。 */
    val addedId: String? = null,
)

sealed interface LibraryAddIntent {
    data object Reset : LibraryAddIntent
    data object ConsumeAdded : LibraryAddIntent
    data object CancelOneDriveAuth : LibraryAddIntent
    data object Back : LibraryAddIntent
    data class OpenSource(val page: AddLibraryPage) : LibraryAddIntent

    data object RetryOneDrive : LibraryAddIntent
    data object RefreshFolder : LibraryAddIntent
    data class EnterFolder(val name: String) : LibraryAddIntent
    data object UpFolder : LibraryAddIntent
    data object ConfirmFolder : LibraryAddIntent

    data class TestWebDav(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class ConnectWebDav(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class TestContentServer(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class ConnectContentServer(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class TestOpds(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class ConnectOpds(
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent
}
