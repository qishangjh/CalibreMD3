package io.legado.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.CalibreSourceManager
import io.legado.app.data.source.calibre.LibrarySelectionStore
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 「书库」Tab 的子书库切换：内置「发现」+ 每个 Calibre 来源。
 * 只负责选择状态与列表投影；真正的书库内容分别由 ExploreMainRoute / CalibreRoute 承载。
 */
class LibraryHomeViewModel(
    private val sources: CalibreSourceManager,
    private val selection: LibrarySelectionStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryHomeUiState())
    val uiState: StateFlow<LibraryHomeUiState> = _uiState.asStateFlow()

    private var storedSelection: String? = null
    private var restored = false

    init {
        viewModelScope.launch {
            runCatching { sources.init() }
            storedSelection = runCatching { selection.load() }.getOrNull()
            sources.sources.collect { configs ->
                val validIds = configs.map { it.id }.toSet()
                val valid: (String) -> Boolean = { it == LIBRARY_BUILTIN_EXPLORE || it in validIds }
                val current = _uiState.value
                val selected = when {
                    !restored -> storedSelection?.takeIf(valid) ?: LIBRARY_BUILTIN_EXPLORE
                    valid(current.selectedId) -> current.selectedId
                    storedSelection?.let(valid) == true -> storedSelection!!
                    else -> LIBRARY_BUILTIN_EXPLORE
                }
                restored = true
                _uiState.value = current.copy(
                    ready = true,
                    selectedId = selected,
                    items = buildItems(configs),
                )
            }
        }
    }

    fun onIntent(intent: LibraryHomeIntent) {
        when (intent) {
            is LibraryHomeIntent.Select -> select(intent.id)
        }
    }

    private fun select(id: String) {
        val current = _uiState.value
        val exists = id == LIBRARY_BUILTIN_EXPLORE || current.items.any { it.id == id }
        if (!exists || current.selectedId == id) return
        _uiState.value = current.copy(selectedId = id)
        viewModelScope.launch { runCatching { selection.save(id) } }
    }

    private fun buildItems(configs: List<LibrarySourceConfig>): kotlinx.collections.immutable.ImmutableList<LibraryItemUi> =
        buildList {
            add(LibraryItemUi(id = LIBRARY_BUILTIN_EXPLORE, title = "", subtitle = "", isCalibre = false))
            configs.forEach { config ->
                add(
                    LibraryItemUi(
                        id = config.id,
                        title = config.displayName,
                        subtitle = "${typeLabel(config.type)} · ${locationOf(config)}",
                        isCalibre = true,
                    ),
                )
            }
        }.toImmutableList()

    private fun locationOf(config: LibrarySourceConfig): String =
        config.rootPath.takeIf { it.isNotBlank() } ?: config.baseUrl

    private fun typeLabel(type: LibrarySourceType): String = when (type) {
        LibrarySourceType.ONEDRIVE -> "OneDrive"
        LibrarySourceType.WEBDAV -> "WebDAV"
        LibrarySourceType.CONTENT_SERVER -> "Content Server"
        LibrarySourceType.OPDS -> "OPDS"
    }
}
