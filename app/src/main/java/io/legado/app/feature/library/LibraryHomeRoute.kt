package io.legado.app.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
 * 子书库切换与添加都在顶栏弹出的底部弹层里完成，不依赖额外的整页入口。
 */
@Composable
fun LibraryHomeRoute(
    onOpenExploreShow: (String?, String, String?) -> Unit,
    onOpenLogin: (String) -> Unit,
    onOpenEdit: (String) -> Unit,
    onOpenSearch: (String) -> Unit,
    onBookClick: (SearchBook, String?) -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenLegadoBook: (io.legado.app.feature.calibre.CalibreSwitchCandidateUi) -> Unit = {},
    viewModel: LibraryHomeViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showSwitcher by rememberSaveable { mutableStateOf(false) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<LibraryItemUi?>(null) }
    if (!state.ready) return

    // 删除来源失败等一次性提示
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val openSwitcher: () -> Unit = { showSwitcher = true }
    val selectedCalibreId = state.selectedId.takeIf { it != LIBRARY_BUILTIN_EXPLORE }
    val fallbackLibraryTitle = stringResource(R.string.library_title_fallback)
    val discoveryTitle = stringResource(R.string.discovery)
    val currentTitle = state.items.firstOrNull { it.id == state.selectedId }?.let { item ->
        if (item.isCalibre) item.title.ifBlank { fallbackLibraryTitle } else discoveryTitle
    } ?: discoveryTitle

    if (selectedCalibreId != null) {
        CalibreRoute(
            onBack = {},
            onOpenBook = onOpenBook,
            embedded = true,
            onTitleClick = openSwitcher,
            requestedSourceId = selectedCalibreId,
            headerTitle = currentTitle,
            onOpenLegadoBook = onOpenLegadoBook,
            onRequestAddSource = { showAddSheet = true },
            onRequestSwitchSource = { showSwitcher = true },
        )
    } else {
        ExploreMainRoute(
            onOpenExploreShow = onOpenExploreShow,
            onOpenLogin = onOpenLogin,
            onOpenEdit = onOpenEdit,
            onOpenSearch = onOpenSearch,
            onBookClick = onBookClick,
            onTitleClick = openSwitcher,
            headerTitle = currentTitle,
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
                showAddSheet = true
            },
            onRemoveRequest = { item -> removeTarget = item },
        )
    }

    if (showAddSheet) {
        AddLibraryScreen(
            onDismiss = { showAddSheet = false },
            onAdded = { id ->
                showAddSheet = false
                viewModel.onIntent(LibraryHomeIntent.Select(id))
            },
        )
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text(stringResource(R.string.library_delete_title)) },
            text = {
                Text(stringResource(R.string.library_delete_message, target.title))
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.onIntent(LibraryHomeIntent.Remove(target.id))
                    removeTarget = null
                }) { Text(stringResource(R.string.library_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text(stringResource(R.string.library_cancel)) }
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
    onRemoveRequest: (LibraryItemUi) -> Unit,
) {
    AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.library_switcher_title),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            state.items.forEach { item ->
                val title = if (item.isCalibre) item.title else stringResource(R.string.discovery)
                val subtitle = if (item.isCalibre) {
                    item.subtitle
                } else {
                    stringResource(R.string.library_builtin_explore_sub)
                }
                val isSelected = state.selectedId == item.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable(role = Role.RadioButton) { onSelect(item.id) }
                        .semantics { this.selected = isSelected }
                        .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null,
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
                        val deleteDesc = stringResource(R.string.library_a11y_delete_source, item.title)
                        TextButton(
                            onClick = { onRemoveRequest(item) },
                            modifier = Modifier.semantics { contentDescription = deleteDesc },
                        ) { Text(stringResource(R.string.library_delete_confirm)) }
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
        }
    }
}
