package io.legado.app.feature.calibre

import androidx.compose.runtime.Stable
import io.legado.app.domain.model.LibSort
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Stable
data class CalibreFormatUi(
    val format: String,
    val name: String,
    val size: Long,
)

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
    val intro: String = "",
    val publisher: String? = null,
    val languages: ImmutableList<String> = persistentListOf(),
    val year: String? = null,
    val tagList: ImmutableList<String> = persistentListOf(),
    val formats: ImmutableList<String>,
    val formatDetails: ImmutableList<CalibreFormatUi> = persistentListOf(),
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
    /** 当前活动来源 id，用于封面缓存键与刷新。 */
    val activeSourceId: String? = null,
    val oneDriveAuthorized: Boolean = false,
    val auth: OneDriveAuthUi? = null,
    /** 打开格式弹层的书籍 id；null 表示弹层关闭。 */
    val sheetBookId: Long? = null,
    /** 格式弹层里当前选中的格式（仅本地偏好）。 */
    val sheetFormat: String? = null,
    /** 书库列表展示方式：false 网格 / true 列表。 */
    val listMode: Boolean = false,
    /** 当前筛选条件（下拉 chip 与详情页点标签共用）。 */
    val selAuthor: String? = null,
    val selSeries: String? = null,
    val selTag: String? = null,
    val selFormat: String? = null,
    /** 当前排序；默认按加入时间倒序（CaliMob 口径）。 */
    val sort: LibSort = LibSort.TIMESTAMP,
    val descending: Boolean = true,
)

sealed interface CalibreIntent {
    data class QueryChanged(val value: String) : CalibreIntent
    data class FilterChanged(
        val query: String,
        val author: String?,
        val series: String?,
        val tag: String?,
        val format: String? = null,
    ) : CalibreIntent

    data object Refresh : CalibreIntent
    data object LoadMore : CalibreIntent
    data object DismissMessage : CalibreIntent
    data class OpenBookSheet(val bookId: Long) : CalibreIntent
    data object DismissBookSheet : CalibreIntent
    data class SelectSheetFormat(val format: String) : CalibreIntent
    data class DownloadAndRead(val bookId: Long, val format: String?) : CalibreIntent
    data class SelectSource(val id: String) : CalibreIntent
    data object ToggleViewMode : CalibreIntent
    data class SortChanged(val sort: LibSort, val descending: Boolean) : CalibreIntent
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
