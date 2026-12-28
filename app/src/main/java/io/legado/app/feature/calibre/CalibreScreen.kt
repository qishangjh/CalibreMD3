package io.legado.app.feature.calibre

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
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
import org.koin.androidx.compose.koinViewModel

private enum class SourceSheetPage { LIST, CHOOSE, WEBDAV, ONEDRIVE, CONTENT_SERVER, OPDS }

private data class SourceTypeChoice(
    val title: String,
    val subtitle: String,
    val page: SourceSheetPage?,
)

private val sourceTypeChoices = listOf(
    SourceTypeChoice("OneDrive", "Microsoft 账号 · 设备码授权", SourceSheetPage.ONEDRIVE),
    SourceTypeChoice("WebDAV / Nextcloud", "Basic 认证 · 支持坚果云等", SourceSheetPage.WEBDAV),
    SourceTypeChoice("Calibre Content Server", "局域网直连桌面 Calibre · OPDS + /get 直链", SourceSheetPage.CONTENT_SERVER),
    SourceTypeChoice("OPDS", "Calibre-Web / Kavita / Komga · 完整 OPDS 地址", SourceSheetPage.OPDS),
    SourceTypeChoice("Google Drive / Dropbox / Box", "云盘 OAuth 授权", null),
    SourceTypeChoice("FTP / SFTP / SMB", "自建服务器", null),
    SourceTypeChoice("Wi-Fi 接收", "桌面 Calibre 无线推书", null),
)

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
    viewModel: CalibreViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showSourceSheet by rememberSaveable { mutableStateOf(false) }
    var sheetPage by remember { mutableStateOf(SourceSheetPage.LIST) }
    var removeTarget by remember { mutableStateOf<LibrarySourceUi?>(null) }

    // 切换添加表单页时统一清空上一页遗留的错误/提示，避免错误文案残留到下一页
    LaunchedEffect(sheetPage) {
        viewModel.onIntent(CalibreIntent.DismissMessage)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is CalibreEffect.OpenReader -> onOpenBook(effect.bookUrl)
                is CalibreEffect.SourceAdded -> {
                    showSourceSheet = false
                    sheetPage = SourceSheetPage.LIST
                }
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
                placeholder = { Text("搜索书名、作者、系列、标签") },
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
                    label = "作者",
                    values = state.facets.authors,
                    selected = state.selAuthor,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, value, state.selSeries, state.selTag, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    label = "系列",
                    values = state.facets.series,
                    selected = state.selSeries,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, state.selAuthor, value, state.selTag, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    label = "标签",
                    values = state.facets.tags,
                    selected = state.selTag,
                    onSelect = { value ->
                        viewModel.onIntent(
                            CalibreIntent.FilterChanged(state.query, state.selAuthor, state.selSeries, value, state.selFormat),
                        )
                    },
                )
                FilterMenuChip(
                    label = "格式",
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
                    Text("正在读取书库…")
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
                TextButton(
                    onClick = { viewModel.onIntent(CalibreIntent.ToggleViewMode) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (state.listMode) "切换为网格视图" else "切换为列表视图",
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
                                ) { Text("加载更多（${state.books.size}/${state.total}）") }
                            }
                        }
                        if (!state.loading && state.books.isEmpty()) {
                            item {
                                CalibreEmptyContent(
                                    state = state,
                                    onRefresh = { viewModel.onIntent(CalibreIntent.Refresh) },
                                    onSwitchSource = {
                                        sheetPage = SourceSheetPage.LIST
                                        showSourceSheet = true
                                    },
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
                                ) { Text("加载更多（${state.books.size}/${state.total}）") }
                            }
                        }
                        if (!state.loading && state.books.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                CalibreEmptyContent(
                                    state = state,
                                    onRefresh = { viewModel.onIntent(CalibreIntent.Refresh) },
                                    onSwitchSource = {
                                        sheetPage = SourceSheetPage.LIST
                                        showSourceSheet = true
                                    },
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
                subtitle = "Calibre 书库",
                title = headerTitle,
                actions = {
                    TopBarActionButton(
                        onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新书库",
                    )
                },
                onTitleClick = onTitleClick,
            )
            content(PaddingValues(0.dp))
        } else {
            // 默认引擎/未开启横划顶栏时没有主壳顶栏，这里自绘一条，保持「点顶栏切换书库」可用。
            Column(modifier = Modifier.fillMaxSize()) {
                GlassMediumFlexibleTopAppBar(
                    title = (headerTitle?.ifBlank { null } ?: "书库") + if (onTitleClick != null) " ▾" else "",
                    subtitle = "Calibre 书库",
                    onTitleClick = onTitleClick,
                    actions = {
                        TopBarActionButton(
                            onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新书库",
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
                    title = state.activeSourceName?.let { "Calibre 书库 · $it" } ?: "Calibre 书库",
                    navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                    actions = {
                        IconButton(
                            onClick = {
                                sheetPage = SourceSheetPage.LIST
                                showSourceSheet = true
                            },
                            modifier = Modifier.semantics { contentDescription = "管理书库" },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                        }
                        IconButton(
                            onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                            modifier = Modifier.semantics { contentDescription = "刷新书库" },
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

    AppModalBottomSheet(
        show = showSourceSheet,
        onDismissRequest = {
            showSourceSheet = false
            sheetPage = SourceSheetPage.LIST
        },
        title = when (sheetPage) {
            SourceSheetPage.LIST -> "我的书库"
            SourceSheetPage.CHOOSE -> "添加书库"
            SourceSheetPage.WEBDAV -> "WebDAV / Nextcloud"
            SourceSheetPage.ONEDRIVE -> "OneDrive"
            SourceSheetPage.CONTENT_SERVER -> "Calibre Content Server"
            SourceSheetPage.OPDS -> "OPDS 目录"
        },
    ) {
        when (sheetPage) {
            SourceSheetPage.LIST -> SourceListPage(
                state = state,
                onSelect = { id ->
                    showSourceSheet = false
                    sheetPage = SourceSheetPage.LIST
                    viewModel.onIntent(CalibreIntent.SelectSource(id))
                },
                onAdd = { sheetPage = SourceSheetPage.CHOOSE },
                onAuthorize = { viewModel.onIntent(CalibreIntent.StartOneDriveAuth) },
                onRemove = { removeTarget = it },
            )
            SourceSheetPage.CHOOSE -> SourceTypePage(
                onBack = { sheetPage = SourceSheetPage.LIST },
                onPick = { page ->
                    viewModel.onIntent(CalibreIntent.DismissMessage)
                    sheetPage = page
                },
            )
            SourceSheetPage.WEBDAV -> WebDavFormPage(
                errorMessage = state.errorMessage,
                onBack = { sheetPage = SourceSheetPage.CHOOSE },
                onSubmit = { name, url, root, user, pass ->
                    viewModel.onIntent(CalibreIntent.AddWebDavSource(name, url, root, user, pass))
                },
            )
            SourceSheetPage.ONEDRIVE -> OneDriveFormPage(
                errorMessage = state.errorMessage,
                onBack = { sheetPage = SourceSheetPage.CHOOSE },
                onSubmit = { name, root, shared ->
                    viewModel.onIntent(CalibreIntent.AddOneDriveSource(name, root, shared))
                },
            )
            SourceSheetPage.CONTENT_SERVER -> CatalogFormPage(
                defaultName = "Calibre Content Server",
                urlLabel = "服务器地址",
                urlPlaceholder = "http://192.168.1.5:8080",
                urlHint = "填写内容服务器首页地址即可，自动使用 /opds 目录；正文走 /get 直链。开启认证时支持 Basic / Digest。",
                errorMessage = state.errorMessage,
                onBack = { sheetPage = SourceSheetPage.CHOOSE },
                onSubmit = { name, url, user, pass ->
                    viewModel.onIntent(CalibreIntent.AddContentServerSource(name, url, user, pass))
                },
            )
            SourceSheetPage.OPDS -> CatalogFormPage(
                defaultName = "OPDS 书库",
                urlLabel = "OPDS 地址",
                urlPlaceholder = "http://192.168.1.5:8083/opds",
                urlHint = "请填写完整 OPDS feed 地址，例如 Calibre-Web 的 /opds、Komga 的 /opds/v1.2/catalog、Kavita 的 /api/opds/<key>。",
                errorMessage = state.errorMessage,
                onBack = { sheetPage = SourceSheetPage.CHOOSE },
                onSubmit = { name, url, user, pass ->
                    viewModel.onIntent(CalibreIntent.AddOpdsSource(name, url, user, pass))
                },
            )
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
            title = { Text("OneDrive 授权") },
            text = {
                Column {
                    if (auth.requesting || auth.userCode.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("正在获取设备码…")
                        }
                    } else {
                        Text("1. 在浏览器打开以下地址：")
                        Text(auth.verificationUri.orEmpty(), color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text("2. 输入设备码：")
                        Text(
                            auth.userCode.orEmpty(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "授权完成后会自动关闭并同步书库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { openVerificationPage(context, auth.verificationUri) }) {
                            Text("打开浏览器")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onIntent(CalibreIntent.CancelOneDriveAuth) }) {
                    Text("取消")
                }
            },
        )
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("删除书库") },
            text = {
                Text(
                    "将从列表移除「${target.displayName}」，并清理该来源的本地缓存与书架关联；" +
                        "已导入本地书架的书籍会保留。不会删除云端文件。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.onIntent(CalibreIntent.RemoveSource(target.id))
                    removeTarget = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SourceListPage(
    state: CalibreUiState,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onAuthorize: () -> Unit,
    onRemove: (LibrarySourceUi) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("OneDrive 授权", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (state.oneDriveAuthorized) "已授权" else "未授权，添加或同步 OneDrive 书库前需先授权",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onAuthorize) {
                Text(if (state.oneDriveAuthorized) "重新授权" else "去授权")
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        state.sources.forEach { source ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(source.id) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = source.isActive, onClick = null)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(source.displayName, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        source.typeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { onRemove(source) },
                    modifier = Modifier.semantics { contentDescription = "删除书库 ${source.displayName}" },
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                }
            }
        }
        if (state.sources.isEmpty()) {
            Text(
                "还没有书库，点击下方按钮添加。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text("添加书库")
        }
    }
}

@Composable
private fun SourceTypePage(
    onBack: () -> Unit,
    onPick: (SourceSheetPage) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        sourceTypeChoices.forEach { choice ->
            val page = choice.page
            val enabled = page != null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (enabled) Modifier.clickable { onPick(page) } else Modifier)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        choice.title,
                        color = if (enabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                    Text(
                        choice.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!enabled) {
                    Text(
                        "即将支持",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        TextButton(onClick = onBack) { Text("返回书库列表") }
    }
}

@Composable
private fun WebDavFormPage(
    errorMessage: String?,
    onBack: () -> Unit,
    onSubmit: (String, String, String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("WebDAV 书库") }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var rootPath by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var saving by rememberSaveable { mutableStateOf(false) }
    // 提交失败（出现错误文案）后恢复可点击，避免一直卡在“保存中…”
    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) saving = false
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("服务器地址") },
            placeholder = { Text("https://dav.example.com/dav") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = rootPath,
            onValueChange = { rootPath = it },
            label = { Text("库目录（metadata.db 所在目录，留空为根）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码 / 应用专用密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onBack) { Text("取消") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    saving = true
                    onSubmit(name, baseUrl, rootPath, username, password)
                },
                enabled = !saving,
            ) {
                Text(if (saving) "保存中…" else "保存并同步")
            }
        }
    }
}

@Composable
private fun CatalogFormPage(
    defaultName: String,
    urlLabel: String,
    urlPlaceholder: String,
    urlHint: String,
    errorMessage: String?,
    onBack: () -> Unit,
    onSubmit: (String, String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var saving by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) saving = false
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text(urlLabel) },
            placeholder = { Text(urlPlaceholder) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            urlHint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("用户名（可选）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码（可选）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onBack) { Text("取消") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    saving = true
                    onSubmit(name, baseUrl, username, password)
                },
                enabled = !saving,
            ) {
                Text(if (saving) "保存中…" else "保存并同步")
            }
        }
    }
}

@Composable
private fun OneDriveFormPage(
    errorMessage: String?,
    onBack: () -> Unit,
    onSubmit: (String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("OneDrive 书库") }
    var rootPath by rememberSaveable { mutableStateOf("") }
    var sharedFolderId by rememberSaveable { mutableStateOf("") }
    var saving by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(errorMessage) {
        if (!errorMessage.isNullOrBlank()) saving = false
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = rootPath,
            onValueChange = { rootPath = it },
            label = { Text("库内目录（选填，留空为应用根目录）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = sharedFolderId,
            onValueChange = { sharedFolderId = it },
            label = { Text("共享库 ID（选填，形如 u!...）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onBack) { Text("取消") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    saving = true
                    onSubmit(name, rootPath, sharedFolderId)
                },
                enabled = !saving,
            ) {
                Text(if (saving) "保存中…" else "保存并同步")
            }
        }
    }
}

private fun openVerificationPage(context: Context, url: String?) {
    if (url.isNullOrBlank() || !url.startsWith("https://")) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
private fun FilterMenuChip(
    label: String,
    values: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { expanded = true },
            label = { Text(selected ?: label) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("全部$label") },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            values.forEach { value ->
                DropdownMenuItem(
                    text = { Text(value) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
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
    val cover by produceState<ImageBitmap?>(initialValue = null, book.id, book.coverPath, sourceKey) {
        value = loadCover(book.id, book.coverPath)
    }
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = "打开书籍 ${book.title}" },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = cover
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Text(
                    text = book.title.take(1),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

private data class CalibreSortChoice(val sort: LibSort, val descending: Boolean, val label: String)

private val CALIBRE_SORT_CHOICES = listOf(
    CalibreSortChoice(LibSort.TIMESTAMP, true, "加入时间"),
    CalibreSortChoice(LibSort.TITLE, false, "书名"),
    CalibreSortChoice(LibSort.AUTHOR, false, "作者"),
    CalibreSortChoice(LibSort.SERIES, false, "系列"),
    CalibreSortChoice(LibSort.RATING, true, "评分"),
    CalibreSortChoice(LibSort.SIZE, true, "文件大小"),
)

@Composable
private fun SortMenu(sort: LibSort, descending: Boolean, onSelect: (LibSort, Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = CALIBRE_SORT_CHOICES.firstOrNull { it.sort == sort && it.descending == descending }
        ?: CALIBRE_SORT_CHOICES.firstOrNull { it.sort == sort }
        ?: CALIBRE_SORT_CHOICES.first()
    Box {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Text(
                text = "排序：${current.label}",
                style = MaterialTheme.typography.labelMedium,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CALIBRE_SORT_CHOICES.forEach { choice ->
                val active = choice.sort == current.sort && choice.descending == current.descending
                DropdownMenuItem(
                    text = {
                        Text(if (active) "✓ ${choice.label}" else choice.label)
                    },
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
    onSwitchSource: () -> Unit,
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
                Text("还没有添加书库")
                Spacer(Modifier.height(8.dp))
                Text(
                    "添加 OneDrive、WebDAV、Calibre 服务器或 OPDS 书库后即可浏览",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onSwitchSource) { Text("添加书库") }
            }
            // 2) 有来源但没有活动来源/尚未加载：引导选择来源或重试
            !hasActiveSource -> {
                Text("尚未选择书库")
                Spacer(Modifier.height(8.dp))
                Text(
                    "请选择或添加一个书库",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onSwitchSource) { Text("切换或添加书库") }
            }
            // 3) 加载失败：展示错误并可重试
            !state.errorMessage.isNullOrBlank() -> {
                Text("加载书库失败")
                Spacer(Modifier.height(8.dp))
                Text(
                    state.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text("重试") }
                TextButton(onClick = onSwitchSource) { Text("切换或添加书库") }
            }
            // 4) 加载成功但无结果：区分筛选无匹配与空书库
            hasFilter -> {
                Text("没有符合条件的书籍")
                Spacer(Modifier.height(8.dp))
                Text(
                    "试试调整搜索关键字或筛选条件",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text("刷新书库") }
            }
            else -> {
                Text("这个书库还没有书籍")
                Spacer(Modifier.height(8.dp))
                Text(
                    "确认书库里有 metadata.db 与书籍文件后重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRefresh) { Text("刷新书库") }
                TextButton(onClick = onSwitchSource) { Text("切换或添加书库") }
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
    val cover by produceState<ImageBitmap?>(initialValue = null, book.id, book.coverPath, sourceKey) {
        value = loadCover(book.id, book.coverPath)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
            .semantics { contentDescription = "打开书籍 ${book.title}" },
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
            val bitmap = cover
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Text(
                    text = book.title.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
