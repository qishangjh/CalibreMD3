package io.legado.app.feature.calibre

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibSort
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE_SIZE = 50

/** 书库页状态宿主：只经 CalibreLibraryGateway 访问元数据，不直连 DAO/网络。 */
class CalibreViewModel(
    private val gateway: CalibreLibraryGateway,
    private val launcher: CalibreBookLauncher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CalibreUiState())
    val uiState: StateFlow<CalibreUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<CalibreEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<CalibreEffect> = _effects.asSharedFlow()

    private var filter = LibFilter(limit = PAGE_SIZE)

    init {
        onIntent(CalibreIntent.Refresh)
    }

    fun onIntent(intent: CalibreIntent) {
        when (intent) {
            is CalibreIntent.QueryChanged -> {
                filter = filter.copy(query = intent.value, offset = 0)
                _uiState.update { it.copy(query = intent.value) }
                loadFirstPage()
            }
            is CalibreIntent.FilterChanged -> {
                filter = LibFilter(
                    query = intent.query,
                    author = intent.author,
                    series = intent.series,
                    tag = intent.tag,
                    sort = LibSort.TITLE,
                    limit = PAGE_SIZE,
                )
                _uiState.update { it.copy(query = intent.query) }
                loadFirstPage()
            }
            CalibreIntent.Refresh -> refresh()
            CalibreIntent.LoadMore -> loadMore()
            CalibreIntent.DismissMessage -> _uiState.update { it.copy(syncMessage = null, errorMessage = null) }
            is CalibreIntent.OpenBook -> launchBook(intent.bookId)
        }
    }

    private fun launchBook(bookId: Long) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadingBookId = bookId, errorMessage = null) }
            try {
                val book = withContext(Dispatchers.IO) { gateway.findBook(bookId) }
                    ?: throw IllegalStateException("书籍不存在，请刷新书库")
                val bookUrl = withContext(Dispatchers.IO) { launcher.prepare(book) }
                _uiState.update { it.copy(loadingBookId = null) }
                _effects.tryEmit(CalibreEffect.OpenReader(bookUrl))
            } catch (e: OneDriveAuthRequiredException) {
                _uiState.update { it.copy(loadingBookId = null, errorMessage = "授权失效，请重新授权") }
                _effects.tryEmit(CalibreEffect.RequestAuthorization)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(loadingBookId = null, errorMessage = "无法打开书籍：${e.localizedMessage ?: "下载或导入失败"}")
                }
            }
        }
    }

    private fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true, errorMessage = null) }
            try {
                val result = withContext(Dispatchers.IO) { gateway.refresh() }
                val message = when {
                    result.error != null -> "使用上次同步的书库：${result.error}"
                    result.usedCachedSnapshot -> "书库已是最新"
                    else -> "已同步 ${result.bookCount} 本书"
                }
                _uiState.update { it.copy(syncMessage = message) }
                loadFirstPage()
            } catch (e: OneDriveAuthRequiredException) {
                _effects.tryEmit(CalibreEffect.RequestAuthorization)
                _uiState.update { it.copy(refreshing = false, errorMessage = "OneDrive 授权失效，请重新授权") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(refreshing = false, errorMessage = e.localizedMessage ?: "同步失败") }
            }
        }
    }

    private fun loadFirstPage() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.IO) { gateway.books(filter.copy(offset = 0)) }
            }.onSuccess { page ->
                _uiState.update {
                    it.copy(
                        books = page.books.map(::toUiItem).toImmutableList(),
                        total = page.total,
                        facets = page.facets.toUi(),
                        loading = false,
                        refreshing = false,
                    )
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                _uiState.update { it.copy(loading = false, refreshing = false, errorMessage = e.localizedMessage) }
                if (e is OneDriveAuthRequiredException) _effects.tryEmit(CalibreEffect.RequestAuthorization)
            }
        }
    }

    private fun loadMore() {
        val state = _uiState.value
        if (state.loadingMore || state.books.size >= state.total) return
        viewModelScope.launch {
            _uiState.update { it.copy(loadingMore = true) }
            runCatching {
                withContext(Dispatchers.IO) { gateway.books(filter.copy(offset = state.books.size)) }
            }.onSuccess { page ->
                _uiState.update {
                    it.copy(
                        books = (it.books + page.books.map(::toUiItem)).toImmutableList(),
                        total = page.total,
                        loadingMore = false,
                    )
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                _uiState.update { it.copy(loadingMore = false, errorMessage = e.localizedMessage) }
            }
        }
    }
}

private fun toUiItem(book: CalibreBook): CalibreBookUiItem = CalibreBookUiItem(
    id = book.id,
    title = book.title,
    author = book.authors.joinToString("、"),
    series = book.series,
    seriesIndex = book.seriesIndex,
    tags = book.tags.joinToString("、"),
    rating = book.rating,
    hasCover = book.hasCover,
    coverPath = book.coverPath,
    formats = book.formats.map { it.format }.toImmutableList(),
)

private fun LibFacets.toUi(): CalibreFacetsUi = CalibreFacetsUi(
    authors = authors.toImmutableList(),
    series = series.toImmutableList(),
    tags = tags.toImmutableList(),
    publishers = publishers.toImmutableList(),
    formats = formats.toImmutableList(),
    languages = languages.toImmutableList(),
)
