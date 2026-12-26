package io.legado.app.feature.calibre

import androidx.compose.runtime.Stable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Stable
data class CalibreBookUiItem(
    val id: Long,
    val title: String,
    val author: String,
    val series: String?,
    val seriesIndex: Double,
    val tags: String,
    val rating: Int,
    val hasCover: Boolean,
    val coverPath: String?,
    val formats: ImmutableList<String>,
)

@Stable
data class CalibreFacetsUi(
    val authors: ImmutableList<String> = persistentListOf(),
    val series: ImmutableList<String> = persistentListOf(),
    val tags: ImmutableList<String> = persistentListOf(),
    val publishers: ImmutableList<String> = persistentListOf(),
    val formats: ImmutableList<String> = persistentListOf(),
    val languages: ImmutableList<String> = persistentListOf(),
)

@Stable
data class LibrarySourceUi(
    val id: String,
    val displayName: String,
    val typeLabel: String,
    val isActive: Boolean,
)

@Stable
data class OneDriveAuthUi(
    val requesting: Boolean = true,
    val userCode: String? = null,
    val verificationUri: String? = null,
)

@Stable
data class CalibreUiState(
    val books: ImmutableList<CalibreBookUiItem> = persistentListOf(),
    val total: Int = 0,
    val facets: CalibreFacetsUi = CalibreFacetsUi(),
    val query: String = "",
    val loading: Boolean = false,
    val loadingBookId: Long? = null,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val errorMessage: String? = null,
    val syncMessage: String? = null,
    val sources: ImmutableList<LibrarySourceUi> = persistentListOf(),
    val activeSourceName: String? = null,
    val oneDriveAuthorized: Boolean = false,
    val auth: OneDriveAuthUi? = null,
)

sealed interface CalibreIntent {
    data class QueryChanged(val value: String) : CalibreIntent
    data class FilterChanged(val query: String, val author: String?, val series: String?, val tag: String?) : CalibreIntent
    data object Refresh : CalibreIntent
    data object LoadMore : CalibreIntent
    data object DismissMessage : CalibreIntent
    data class OpenBook(val bookId: Long) : CalibreIntent
    data class SelectSource(val id: String) : CalibreIntent
    data class AddWebDavSource(
        val name: String,
        val baseUrl: String,
        val rootPath: String,
        val username: String,
        val password: String,
    ) : CalibreIntent
    data class AddOneDriveSource(
        val name: String,
        val rootPath: String,
        val sharedFolderId: String?,
    ) : CalibreIntent
    data class AddContentServerSource(
        val name: String,
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : CalibreIntent
    data class AddOpdsSource(
        val name: String,
        val baseUrl: String,
        val username: String,
        val password: String,
    ) : CalibreIntent
    data class RemoveSource(val id: String) : CalibreIntent
    data object StartOneDriveAuth : CalibreIntent
    data object CancelOneDriveAuth : CalibreIntent
}

sealed interface CalibreEffect {
    data class OpenReader(val bookUrl: String) : CalibreEffect
    data class Message(val text: String) : CalibreEffect
    data class SourceAdded(val displayName: String) : CalibreEffect
}
