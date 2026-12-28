package io.legado.app.feature.calibre

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.domain.model.LibSort
import io.legado.app.ui.theme.LocalBottomOverlayPadding
import io.legado.app.ui.widget.components.AppPullToRefresh
import io.legado.app.ui.widget.components.topbar.GlassSmallTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.ui.main.LocalMainPageIndex
import io.legado.app.ui.main.LocalMainPagerTopBarHost
import io.legado.app.ui.main.MainPagerPageChromeEffect
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import java.util.Locale
import kotlinx.coroutines.CancellationException
import org.koin.androidx.compose.koinViewModel

@Composable
fun CalibreRoute(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    embedded: Boolean = false,
    onTitleClick: (() -> Unit)? = null,
    requestedSourceId: String? = null,
    headerTitle: String? = null,
    /** 打开页面后自动按 id 打开某本书的详情（来自搜索结果的书库条目）。 */
    autoOpenBookId: Long? = null,
    /** 详情页关闭时直接返回上一页（搜索结果进详情场景），而不是只关弹层。 */
    finishOnDetailDismiss: Boolean = false,
    onOpenLegadoBook: (CalibreSwitchCandidateUi) -> Unit = {},
    /** 空状态「添加书库」回调；为 null 时隐藏该按钮（宿主没有添加流程时）。 */
    onRequestAddSource: (() -> Unit)? = null,
    /** 空状态「切换或添加书库」回调；为 null 时隐藏该按钮。 */
    onRequestSwitchSource: (() -> Unit)? = null,
    viewModel: CalibreViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is CalibreEffect.OpenReader -> onOpenBook(effect.bookUrl)
                is CalibreEffect.Message -> Unit
            }
        }
    }

    // 指定来源与当前活动来源不一致时（书库 Tab 切换子书库、或全局搜索命中非当前书库），
    // 等来源列表就绪后切换过去；目标来源不存在时不重复发送 SelectSource。
    LaunchedEffect(embedded, requestedSourceId, state.sources, state.activeSourceId) {
        val target = requestedSourceId ?: return@LaunchedEffect
        if (state.sources.isEmpty()) return@LaunchedEffect
        if (state.sources.none { it.id == target }) return@LaunchedEffect
        val active = state.activeSourceId ?: state.sources.firstOrNull { it.isActive }?.id
        if (active != target) {
            viewModel.onIntent(CalibreIntent.SelectSource(target))
        }
    }

    // 来自搜索结果：等目标来源就绪并切换完成后再按 id 打开详情；只触发一次。
    var autoOpened by rememberSaveable(autoOpenBookId) { mutableStateOf(false) }
    LaunchedEffect(autoOpenBookId, requestedSourceId, state.sources, state.activeSourceId) {
        val bookId = autoOpenBookId ?: return@LaunchedEffect
        if (autoOpened) return@LaunchedEffect
        val targetSource = requestedSourceId
        if (targetSource != null) {
            if (state.sources.isEmpty()) return@LaunchedEffect
            if (state.sources.none { it.id == targetSource }) return@LaunchedEffect
            if (state.activeSourceId != targetSource) return@LaunchedEffect
        }
        autoOpened = true
        viewModel.onIntent(CalibreIntent.OpenBookById(bookId))
    }

    val content: @Composable (PaddingValues) -> Unit = { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.onIntent(CalibreIntent.QueryChanged(it)) },
                placeholder = { Text(stringResource(R.string.calibre_search_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterMenuChip(
                    labelRes = R.string.calibre_filter_author,
                    values = state.facets.authors,
                    selected = state.selAuthor,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, value, state.selSeries, state.selTag, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    labelRes = R.string.calibre_filter_series,
                    values = state.facets.series,
                    selected = state.selSeries,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, state.selAuthor, value, state.selTag, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    labelRes = R.string.calibre_filter_tag,
                    values = state.facets.tags,
                    selected = state.selTag,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, state.selAuthor, state.selSeries, value, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    labelRes = R.string.calibre_filter_format,
                    values = state.facets.formats,
                    selected = state.selFormat,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, state.selAuthor, state.selSeries, state.selTag, value),
                        )
                    },
                )
            }
            state.syncMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            state.errorMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (state.loading) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.calibre_loading_library))
                }
            }
            val bottomOverlay = LocalBottomOverlayPadding.current
            val listBottomPadding = 120.dp.coerceAtLeast(bottomOverlay + 24.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortMenu(
                    sort = state.sort,
                    descending = state.descending,
                    onSelect = { sort, descending ->
                        viewModel.onIntent(CalibreIntent.SortChanged(sort, descending))
                    },
                )
                Spacer(Modifier.weight(1f))
                val viewModeState = stringResource(
                    if (state.listMode) {
                        R.string.calibre_a11y_view_mode_state_list
                    } else {
                        R.string.calibre_a11y_view_mode_state_grid
                    },
                )
                TextButton(
                    onClick = { viewModel.onIntent(CalibreIntent.ToggleViewMode) },
                    modifier = Modifier.semantics { stateDescription = viewModeState },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (state.listMode) {
                            stringResource(R.string.calibre_view_switch_to_grid)
                        } else {
                            stringResource(R.string.calibre_view_switch_to_list)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            val gridState = rememberLazyGridState()
            val listState = rememberLazyListState()
            // 触底自动翻页：提前 8 项预取，loadMore 自身带幂等守卫
            LaunchedEffect(state.listMode, state.activeSourceId) {
                if (state.listMode) {
                    snapshotFlow {
                        val info = listState.layoutInfo
                        val last = info.visibleItemsInfo.lastOrNull()?.index
                        Triple(last, info.totalItemsCount, listState.canScrollForward)
                    }.collect { (last, total, canScroll) ->
                        if (last != null && total > 0 && canScroll && last >= total - 8) {
                            viewModel.onIntent(CalibreIntent.LoadMore)
                        }
                    }
                } else {
                    snapshotFlow {
                        val info = gridState.layoutInfo
                        val last = info.visibleItemsInfo.lastOrNull()?.index
                        Triple(last, info.totalItemsCount, gridState.canScrollForward)
                    }.collect { (last, total, canScroll) ->
                        if (last != null && total > 0 && canScroll && last >= total - 9) {
                            viewModel.onIntent(CalibreIntent.LoadMore)
                        }
                    }
                }
            }
            AppPullToRefresh(
                isRefreshing = state.refreshing,
                onRefresh = { viewModel.onIntent(CalibreIntent.Refresh) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (state.listMode) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = listBottomPadding),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        lazyListItems(state.books, key = { it.id }) { book ->
                            CalibreListRow(
                                book = book,
                                loading = state.loadingBookId == book.id,
                                sourceKey = state.activeSourceId.orEmpty(),
                                loadCover = { id, path -> viewModel.loadCover(id, path) },
                                onClick = { viewModel.onIntent(CalibreIntent.OpenBookSheet(book.id)) },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                        if (state.loadingMore) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) { CircularProgressIndicator(Modifier.size(18.dp)) }
                            }
                        }
                        if (state.books.isNotEmpty() && state.books.size < state.total && !state.loadingMore) {
                            item {
                                TextButton(
                                    onClick = { viewModel.onIntent(CalibreIntent.LoadMore) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.calibre_load_more, state.books.size, state.total)) }
                            }
                        }
                        if (!state.loading && state.books.isEmpty()) {
                            item {
                                CalibreEmptyContent(
                                    state = state,
                                    onRefresh = { viewModel.onIntent(CalibreIntent.Refresh) },
                                    onRequestAddSource = onRequestAddSource,
                                    onRequestSwitchSource = onRequestSwitchSource,
                                )
                            }
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = listBottomPadding),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.books, key = { it.id }) { book ->
                            CalibreGridCard(
                                book = book,
                                loading = state.loadingBookId == book.id,
                                sourceKey = state.activeSourceId.orEmpty(),
                                loadCover = { id, path -> viewModel.loadCover(id, path) },
                                onClick = { viewModel.onIntent(CalibreIntent.OpenBookSheet(book.id)) },
                            )
                        }
                        if (state.loadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                                    CircularProgressIndicator(Modifier.size(18.dp))
                                }
                            }
                        }
                        if (state.books.isNotEmpty() && state.books.size < state.total && !state.loadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                TextButton(
                                    onClick = { viewModel.onIntent(CalibreIntent.LoadMore) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.calibre_load_more, state.books.size, state.total)) }
                            }
                        }
                        if (!state.loading && state.books.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                CalibreEmptyContent(
                                    state = state,
                                    onRefresh = { viewModel.onIntent(CalibreIntent.Refresh) },
                                    onRequestAddSource = onRequestAddSource,
                                    onRequestSwitchSource = onRequestSwitchSource,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (embedded) {
        val pagerTopBarHost = LocalMainPagerTopBarHost.current
        val mainPageIndex = LocalMainPageIndex.current
        if (pagerTopBarHost != null) {
            MainPagerPageChromeEffect(
                host = pagerTopBarHost,
                pageIndex = mainPageIndex,
                subtitle = stringResource(R.string.calibre_library_subtitle),
                title = headerTitle,
                actions = {
                    TopBarActionButton(
                        onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.calibre_refresh_library),
                    )
                },
                onTitleClick = onTitleClick,
            )
            content(PaddingValues(0.dp))
        } else {
            // 默认引擎/未开启横划顶栏时没有主壳顶栏，这里自绘一条，保持「点顶栏切换书库」可用。
            Column(modifier = Modifier.fillMaxSize()) {
                val defaultTitle = stringResource(R.string.calibre_library_title)
                GlassMediumFlexibleTopAppBar(
                    title = (headerTitle?.ifBlank { null } ?: defaultTitle) + if (onTitleClick != null) " ▾" else "",
                    subtitle = stringResource(R.string.calibre_library_subtitle),
                    onTitleClick = onTitleClick,
                    actions = {
                        TopBarActionButton(
                            onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.calibre_refresh_library),
                        )
                    },
                )
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    content(PaddingValues(0.dp))
                }
            }
        }
    } else {
        AppScaffold(
            topBar = {
                GlassSmallTopAppBar(
                    title = state.activeSourceName?.let {
                        stringResource(R.string.calibre_library_title_with_source, it)
                    } ?: stringResource(R.string.calibre_library_title),
                    navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                    actions = {
                        val refreshDesc = stringResource(R.string.calibre_refresh_library)
                        IconButton(
                            onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                            modifier = Modifier.semantics { contentDescription = refreshDesc },
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                        }
                    },
                )
            },
        ) { padding ->
            content(padding)
        }
    }

    val sheetBook = state.detailBook
        ?: state.sheetBookId?.let { id -> state.books.firstOrNull { it.id == id } }
    if (sheetBook != null) {
        CalibreBookDetailScreen(
            book = sheetBook,
            selectedFormat = state.sheetFormat,
            loading = state.loadingBookId == sheetBook.id,
            errorMessage = state.errorMessage,
            sourceKey = state.activeSourceId.orEmpty(),
            shelfFormats = state.shelfFormats,
            detailReading = state.detailReading,
            sourceCandidates = state.sourceCandidates,
            sourceSearching = state.sourceSearching,
            sourceSearched = state.sourceSearched,
            onBack = {
                viewModel.onIntent(CalibreIntent.DismissBookSheet)
                if (finishOnDetailDismiss) onBack()
            },
            onSelectFormat = { viewModel.onIntent(CalibreIntent.SelectSheetFormat(it)) },
            onDownloadAndRead = {
                viewModel.onIntent(CalibreIntent.DownloadAndRead(sheetBook.id, state.sheetFormat))
            },
            onAddToShelf = { format ->
                viewModel.onIntent(CalibreIntent.AddToShelf(sheetBook.id, format))
            },
            onOpenShelf = { format ->
                viewModel.onIntent(CalibreIntent.OpenShelfBook(sheetBook.id, format))
            },
            onRemoveFromShelf = { format ->
                viewModel.onIntent(CalibreIntent.RemoveFromShelf(sheetBook.id, format))
            },
            onFindSource = { id -> viewModel.onIntent(CalibreIntent.FindSource(id)) },
            onOpenLegadoBook = onOpenLegadoBook,
            onTagClick = { tag ->
                viewModel.onIntent(
                    CalibreIntent.FilterChanged(state.query, state.selAuthor, state.selSeries, tag, state.selFormat),
                )
                viewModel.onIntent(CalibreIntent.DismissBookSheet)
                if (finishOnDetailDismiss) onBack()
            },
            loadCover = { id, path -> viewModel.loadCover(id, path) },
        )
    }

    state.auth?.let { auth ->
        AlertDialog(
            onDismissRequest = { viewModel.onIntent(CalibreIntent.CancelOneDriveAuth) },
            title = { Text(stringResource(R.string.calibre_onedrive_auth_title)) },
            text = {
                Column {
                    if (auth.requesting || auth.userCode.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.calibre_onedrive_auth_requesting))
                        }
                    } else {
                        Text(stringResource(R.string.calibre_onedrive_auth_step1))
                        Text(auth.verificationUri.orEmpty(), color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.calibre_onedrive_auth_step2))
                        Text(
                            auth.userCode.orEmpty(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.calibre_onedrive_auth_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { openVerificationPage(context, auth.verificationUri) }) {
                            Text(stringResource(R.string.calibre_onedrive_open_browser))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onIntent(CalibreIntent.CancelOneDriveAuth) }) {
                    Text(stringResource(R.string.calibre_cancel))
                }
            },
        )
    }
}

private fun openVerificationPage(context: Context, url: String?) {
    if (url.isNullOrBlank() || !url.startsWith("https://")) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
private fun FilterMenuChip(
    @StringRes labelRes: Int,
    values: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(labelRes)
    val currentSelected = selected
    val stateText = if (currentSelected != null) {
        stringResource(R.string.calibre_a11y_filter_selected, currentSelected)
    } else {
        stringResource(R.string.calibre_a11y_filter_none)
    }
    Box {
        FilterChip(
            selected = currentSelected != null,
            onClick = { expanded = true },
            label = { Text(currentSelected ?: label) },
            modifier = Modifier.semantics { stateDescription = stateText },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.calibre_filter_all, label)) },
                modifier = Modifier.semantics { this.selected = currentSelected == null },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            values.forEach { value ->
                DropdownMenuItem(
                    text = { Text(value) },
                    modifier = Modifier.semantics { this.selected = value == currentSelected },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

/** 封面加载状态：区分加载中、无封面、加载失败与成功，供列表占位与详情页重试使用。 */
internal sealed interface CalibreCoverUiState {
    data object Loading : CalibreCoverUiState
    data object Empty : CalibreCoverUiState
    data object Error : CalibreCoverUiState
    data class Success(val bitmap: ImageBitmap) : CalibreCoverUiState
}

@Composable
internal fun rememberCoverState(
    bookId: Long,
    coverPath: String?,
    sourceKey: String,
    loadCover: suspend (Long, String?) -> ImageBitmap?,
    reloadKey: Int = 0,
): State<CalibreCoverUiState> = produceState<CalibreCoverUiState>(
    initialValue = if (coverPath == null) CalibreCoverUiState.Empty else CalibreCoverUiState.Loading,
    bookId,
    coverPath,
    sourceKey,
    reloadKey,
) {
    value = if (coverPath == null) {
        CalibreCoverUiState.Empty
    } else {
        try {
            val bitmap = loadCover(bookId, coverPath)
            if (bitmap != null) CalibreCoverUiState.Success(bitmap) else CalibreCoverUiState.Error
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CalibreCoverUiState.Error
        }
    }
}

@Composable
private fun CalibreGridCard(
    book: CalibreBookUiItem,
    loading: Boolean,
    sourceKey: String,
    loadCover: suspend (Long, String?) -> ImageBitmap?,
    onClick: () -> Unit,
) {
    val coverState by rememberCoverState(book.id, book.coverPath, sourceKey, loadCover)
    val openDesc = stringResource(R.string.calibre_open_book_desc, book.title)
    Column(
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = openDesc },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val cover = coverState
            if (cover is CalibreCoverUiState.Success) {
                Image(
                    bitmap = cover.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Text(
                    text = book.title.take(1),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            }
        }
        Spacer(Modifier.height(6.dp))
        // 封面下方只保留一行「书名：作者」，作者为空时只显示书名。
        Text(
            text = if (book.author.isNotBlank()) "${book.title}：${book.author}" else book.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class CalibreSortChoice(val sort: LibSort, val descending: Boolean, @StringRes val labelRes: Int)

private val CALIBRE_SORT_CHOICES = listOf(
    CalibreSortChoice(LibSort.TIMESTAMP, true, R.string.calibre_sort_added),
    CalibreSortChoice(LibSort.TITLE, false, R.string.calibre_sort_title),
    CalibreSortChoice(LibSort.AUTHOR, false, R.string.calibre_sort_author),
    CalibreSortChoice(LibSort.SERIES, false, R.string.calibre_sort_series),
    CalibreSortChoice(LibSort.RATING, true, R.string.calibre_sort_rating),
    CalibreSortChoice(LibSort.SIZE, true, R.string.calibre_sort_size),
)

@Composable
private fun SortMenu(sort: LibSort, descending: Boolean, onSelect: (LibSort, Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = CALIBRE_SORT_CHOICES.firstOrNull { it.sort == sort && it.descending == descending }
        ?: CALIBRE_SORT_CHOICES.firstOrNull { it.sort == sort }
        ?: CALIBRE_SORT_CHOICES.first()
    val currentLabel = stringResource(current.labelRes)
    val sortState = stringResource(R.string.calibre_a11y_sort_current, currentLabel)
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.semantics { stateDescription = sortState },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Text(
                text = stringResource(R.string.calibre_sort_by, currentLabel),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CALIBRE_SORT_CHOICES.forEach { choice ->
                val active = choice.sort == current.sort && choice.descending == current.descending
                val label = stringResource(choice.labelRes)
                DropdownMenuItem(
                    text = {
                        Text(if (active) "✓ $label" else label)
                    },
                    modifier = Modifier.semantics { selected = active },
                    onClick = {
                        expanded = false
                        onSelect(choice.sort, choice.descending)
                    },
                )
            }
        }
    }
}

@Composable
private fun CalibreEmptyContent(
    state: CalibreUiState,
    onRefresh: () -> Unit,
    onRequestAddSource: (() -> Unit)?,
    onRequestSwitchSource: (() -> Unit)?,
) {
    val hasSources = state.sources.isNotEmpty()
    val hasActiveSource = state.activeSourceId != null
    val hasFilter = state.query.isNotBlank() || state.selAuthor != null || state.selSeries != null ||
        state.selTag != null || state.selFormat != null
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            // 1) 没有任何来源：引导添加书库
            !hasSources -> {
                Text(stringResource(R.string.calibre_empty_no_library))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.calibre_empty_no_library_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onRequestAddSource != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRequestAddSource) { Text(stringResource(R.string.calibre_add_library)) }
                }
            }
            // 2) 有来源但没有活动来源/尚未加载：引导选择来源或重试
            !hasActiveSource -> {
                Text(stringResource(R.string.calibre_empty_no_active))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.calibre_empty_no_active_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onRequestSwitchSource != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRequestSwitchSource) { Text(stringResource(R.string.calibre_switch_or_add_library)) }
                }
            }
            // 3) 加载失败：展示错误并可重试
            !state.errorMessage.isNullOrBlank() -> {
                Text(stringResource(R.string.calibre_empty_load_failed))
                Spacer(Modifier.height(8.dp))
                Text(
                    state.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.calibre_retry)) }
                if (onRequestSwitchSource != null) {
                    TextButton(onClick = onRequestSwitchSource) { Text(stringResource(R.string.calibre_switch_or_add_library)) }
                }
            }
            // 4) 加载成功但无结果：区分筛选无匹配与空书库
            hasFilter -> {
                Text(stringResource(R.string.calibre_empty_no_match))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.calibre_empty_no_match_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.calibre_refresh_library)) }
            }
            else -> {
                Text(stringResource(R.string.calibre_empty_library))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.calibre_empty_library_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.calibre_refresh_library)) }
                if (onRequestSwitchSource != null) {
                    TextButton(onClick = onRequestSwitchSource) { Text(stringResource(R.string.calibre_switch_or_add_library)) }
                }
            }
        }
    }
}

@Composable
private fun CalibreListRow(
    book: CalibreBookUiItem,
    loading: Boolean,
    sourceKey: String,
    loadCover: suspend (Long, String?) -> ImageBitmap?,
    onClick: () -> Unit,
) {
    val coverState by rememberCoverState(book.id, book.coverPath, sourceKey, loadCover)
    val openDesc = stringResource(R.string.calibre_open_book_desc, book.title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp)
            .semantics { contentDescription = openDesc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .aspectRatio(0.7f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val cover = coverState
            if (cover is CalibreCoverUiState.Success) {
                Image(
                    bitmap = cover.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Text(
                    text = book.title.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (book.author.isNotBlank()) {
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!book.series.isNullOrBlank()) {
                Text(
                    text = book.series.orEmpty() +
                        if (book.seriesIndex > 0) "  #${formatSeriesIndex(book.seriesIndex)}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (book.formats.isNotEmpty()) {
                Text(
                    text = book.formats.joinToString(" / "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatSeriesIndex(index: Double): String =
    if (index % 1.0 == 0.0) index.toLong().toString() else String.format(Locale.US, "%.1f", index)
