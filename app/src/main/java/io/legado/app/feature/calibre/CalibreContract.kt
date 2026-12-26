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
)

sealed interface CalibreIntent {
    data class QueryChanged(val value: String) : CalibreIntent
    data class FilterChanged(val query: String, val author: String?, val series: String?, val tag: String?) : CalibreIntent
    data object Refresh : CalibreIntent
    data object LoadMore : CalibreIntent
    data object DismissMessage : CalibreIntent
    data class OpenBook(val bookId: Long) : CalibreIntent
}

sealed interface CalibreEffect {
    data class OpenReader(val bookUrl: String) : CalibreEffect
    data class Message(val text: String) : CalibreEffect
    data object RequestAuthorization : CalibreEffect
}
