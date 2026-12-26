package io.legado.app.feature.library

import androidx.compose.runtime.Stable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** 书库 Tab 内置子书库「发现」的固定 id；其余子书库 id 为 Calibre 来源 id。 */
const val LIBRARY_BUILTIN_EXPLORE = "builtin:explore"

@Stable
data class LibraryItemUi(
    val id: String,
    /** 内置「发现」为空串，由 UI 解析文案；Calibre 来源为本地显示名。 */
    val title: String,
    val subtitle: String,
    val isCalibre: Boolean,
)

@Stable
data class LibraryHomeUiState(
    val ready: Boolean = false,
    val selectedId: String = LIBRARY_BUILTIN_EXPLORE,
    val items: ImmutableList<LibraryItemUi> = persistentListOf(),
)

sealed interface LibraryHomeIntent {
    data class Select(val id: String) : LibraryHomeIntent
    data class Remove(val id: String) : LibraryHomeIntent
}
