package io.legado.app.feature.library

import androidx.compose.runtime.Stable
import io.legado.app.feature.calibre.OneDriveAuthUi

@Stable
data class LibraryAddUiState(
    val submitting: Boolean = false,
    val errorMessage: String? = null,
    val auth: OneDriveAuthUi? = null,
    /** 非空表示添加成功，值为新来源 id；UI 消费后调用 [LibraryAddIntent.ConsumeAdded] 清理。 */
    val addedId: String? = null,
)

sealed interface LibraryAddIntent {
    data object DismissError : LibraryAddIntent
    data object CancelOneDriveAuth : LibraryAddIntent
    data object ConsumeAdded : LibraryAddIntent
    data class AddOneDrive(val name: String, val rootPath: String) : LibraryAddIntent
    data class AddWebDav(
        val name: String,
        val baseUrl: String,
        val rootPath: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class AddContentServer(
        val name: String,
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent

    data class AddOpds(
        val name: String,
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : LibraryAddIntent
}
