package io.legado.app.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.feature.calibre.CalibreRoute
import io.legado.app.feature.explore.ExploreMainRoute
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import org.koin.androidx.compose.koinViewModel

/**
 * 「书库」Tab 容器：原「发现」作为内置子书库，加上用户添加的各个 Calibre 来源。
 * 子书库切换入口是顶栏标题（点一下弹 [LibrarySwitcherSheet]），不占额外导航位。
 */
@Composable
fun LibraryHomeRoute(
    onOpenExploreShow: (String?, String, String?) -> Unit,
    onOpenLogin: (String) -> Unit,
    onOpenEdit: (String) -> Unit,
    onOpenSearch: (String) -> Unit,
    onBookClick: (SearchBook, String?) -> Unit,
    onOpenBook: (String) -> Unit,
    onManageLibraries: () -> Unit,
    viewModel: LibraryHomeViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSwitcher by rememberSaveable { mutableStateOf(false) }
    if (!state.ready) return

    val openSwitcher: () -> Unit = { showSwitcher = true }
    val selectedCalibreId = state.selectedId.takeIf { it != LIBRARY_BUILTIN_EXPLORE }

    if (selectedCalibreId != null) {
        CalibreRoute(
            onBack = {},
            onOpenBook = onOpenBook,
            embedded = true,
            onTitleClick = openSwitcher,
            requestedSourceId = selectedCalibreId,
        )
    } else {
        ExploreMainRoute(
            onOpenExploreShow = onOpenExploreShow,
            onOpenLogin = onOpenLogin,
            onOpenEdit = onOpenEdit,
            onOpenSearch = onOpenSearch,
            onBookClick = onBookClick,
            onTitleClick = openSwitcher,
        )
    }

    if (showSwitcher) {
        LibrarySwitcherSheet(
            state = state,
            onDismiss = { showSwitcher = false },
            onSelect = { id ->
                showSwitcher = false
                viewModel.onIntent(LibraryHomeIntent.Select(id))
            },
            onAdd = {
                showSwitcher = false
                onManageLibraries()
            },
        )
    }
}

@Composable
private fun LibrarySwitcherSheet(
    state: LibraryHomeUiState,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
) {
    AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.library_switcher_title),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            state.items.forEach { item ->
                val title = if (item.isCalibre) item.title else stringResource(R.string.discovery)
                val subtitle = if (item.isCalibre) {
                    item.subtitle
                } else {
                    stringResource(R.string.library_builtin_explore_sub)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item.id) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.selectedId == item.id,
                        onClick = { onSelect(item.id) },
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = title, style = MaterialTheme.typography.bodyLarge)
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (item.isCalibre) {
                        Text(
                            text = stringResource(R.string.library_readonly),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            TextButton(
                onClick = onAdd,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                Text("＋ " + stringResource(R.string.library_add_calibre))
            }
            Text(
                text = stringResource(R.string.library_readonly_notice),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
    }
}
