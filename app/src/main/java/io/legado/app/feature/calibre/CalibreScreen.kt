package io.legado.app.feature.calibre

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.topbar.GlassSmallTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel

@Composable
fun CalibreRoute(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    viewModel: CalibreViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedAuthor by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSeries by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            if (effect is CalibreEffect.OpenReader) onOpenBook(effect.bookUrl)
        }
    }

    AppScaffold(
        topBar = {
            GlassSmallTopAppBar(
                title = "Calibre 书库",
                navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.onIntent(CalibreIntent.Refresh) },
                        modifier = Modifier.semantics { contentDescription = "同步书库" },
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.onIntent(CalibreIntent.QueryChanged(it)) },
                label = { Text("搜索书名、作者、系列、标签或简介") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            FacetRow(
                label = "作者",
                values = state.facets.authors,
                selected = selectedAuthor,
                onSelect = { value ->
                    selectedAuthor = value
                    viewModel.onIntent(
                        CalibreIntent.FilterChanged(state.query, value, selectedSeries, selectedTag),
                    )
                },
            )
            FacetRow(
                label = "系列",
                values = state.facets.series,
                selected = selectedSeries,
                onSelect = { value ->
                    selectedSeries = value
                    viewModel.onIntent(
                        CalibreIntent.FilterChanged(state.query, selectedAuthor, value, selectedTag),
                    )
                },
            )
            FacetRow(
                label = "标签",
                values = state.facets.tags,
                selected = selectedTag,
                onSelect = { value ->
                    selectedTag = value
                    viewModel.onIntent(
                        CalibreIntent.FilterChanged(state.query, selectedAuthor, selectedSeries, value),
                    )
                },
            )
            HorizontalDivider()
            state.syncMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            state.errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            if (state.loading) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取书库…")
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.books, key = { it.id }) { book ->
                    BookRow(
                        book = book,
                        loading = state.loadingBookId == book.id,
                        onClick = { viewModel.onIntent(CalibreIntent.OpenBook(book.id)) },
                    )
                }
                if (state.loadingMore) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(Modifier.size(18.dp))
                        }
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
                        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("暂无书籍")
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { viewModel.onIntent(CalibreIntent.Refresh) }) { Text("同步书库") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FacetRow(
    label: String,
    values: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    if (values.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            values.take(8).forEach { value ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(if (selected == value) null else value) },
                    label = { Text(value, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun BookRow(book: CalibreBookUiItem, loading: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "打开书籍 ${book.title}" },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
            }
            // 封面路径由 BlobStore 按需加载；首版先展示占位，后续接入封面缓存链。
            Column(modifier = Modifier.weight(1f)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                if (book.author.isNotEmpty()) {
                    Text(book.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val meta = listOfNotNull(
                    book.series?.let { "$it #${book.seriesIndex}" },
                    book.tags.takeIf { it.isNotEmpty() },
                    book.formats.joinToString("/").takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}
