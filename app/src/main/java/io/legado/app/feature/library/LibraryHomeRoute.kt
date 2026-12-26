package io.legado.app.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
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
    viewModel: LibraryHomeViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSwitcher by rememberSaveable { mutableStateOf(false) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<LibraryItemUi?>(null) }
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
                showAddSheet = true
            },
            onRemoveRequest = { item -> removeTarget = item },
        )
    }

    if (showAddSheet) {
        LibraryAddSheet(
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
            title = { Text("删除书库") },
            text = { Text("将从列表移除「${target.title}」，不会删除云端文件。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.onIntent(LibraryHomeIntent.Remove(target.id))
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item.id) }
                        .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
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
                        TextButton(onClick = { onRemoveRequest(item) }) { Text("删除") }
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

private enum class AddStep { PICKER, ONEDRIVE, WEBDAV, CONTENT_SERVER, OPDS }

@Composable
private fun LibraryAddSheet(
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
    viewModel: LibraryAddViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableStateOf(AddStep.PICKER) }
    val context = LocalContext.current

    LaunchedEffect(state.addedId) {
        val id = state.addedId
        if (id != null) {
            viewModel.onIntent(LibraryAddIntent.ConsumeAdded)
            step = AddStep.PICKER
            onAdded(id)
        }
    }

    AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = when (step) {
            AddStep.PICKER -> "添加 Calibre 书库"
            AddStep.ONEDRIVE -> "OneDrive"
            AddStep.WEBDAV -> "WebDAV / Nextcloud"
            AddStep.CONTENT_SERVER -> "Calibre Content Server"
            AddStep.OPDS -> "OPDS"
        },
    ) {
        when (step) {
            AddStep.PICKER -> AddSourcePicker(onPick = { step = it })
            AddStep.ONEDRIVE -> OneDriveAddForm(
                state = state,
                onBack = { step = AddStep.PICKER },
                onSubmit = { name, root -> viewModel.onIntent(LibraryAddIntent.AddOneDrive(name, root)) },
            )
            AddStep.WEBDAV -> WebDavAddForm(
                state = state,
                onBack = { step = AddStep.PICKER },
                onSubmit = { name, url, root, user, pass ->
                    viewModel.onIntent(LibraryAddIntent.AddWebDav(name, url, root, user, pass))
                },
            )
            AddStep.CONTENT_SERVER -> CatalogAddForm(
                state = state,
                defaultName = "Calibre Content Server",
                urlLabel = "服务器地址",
                urlPlaceholder = "http://192.168.1.5:8080",
                urlHint = "填内容服务器首页，自动走 /opds 与 /get 直链；支持 Basic / Digest。",
                onBack = { step = AddStep.PICKER },
                onSubmit = { name, url, user, pass ->
                    viewModel.onIntent(LibraryAddIntent.AddContentServer(name, url, user, pass))
                },
            )
            AddStep.OPDS -> CatalogAddForm(
                state = state,
                defaultName = "OPDS 书库",
                urlLabel = "OPDS 地址",
                urlPlaceholder = "http://192.168.1.5:8083/opds",
                urlHint = "填完整 OPDS feed 地址，例如 Calibre-Web 的 /opds、Komga 的 /opds/v1.2/catalog。",
                onBack = { step = AddStep.PICKER },
                onSubmit = { name, url, user, pass ->
                    viewModel.onIntent(LibraryAddIntent.AddOpds(name, url, user, pass))
                },
            )
        }
    }

    state.auth?.let { auth ->
        AlertDialog(
            onDismissRequest = { viewModel.onIntent(LibraryAddIntent.CancelOneDriveAuth) },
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
                            "授权完成后会自动添加 OneDrive 书库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { openBrowser(context, auth.verificationUri) }) {
                            Text("打开浏览器")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onIntent(LibraryAddIntent.CancelOneDriveAuth) }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun AddSourcePicker(onPick: (AddStep) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 20.dp),
    ) {
        AddSourceRow("OneDrive", "Microsoft 账号 · 设备码登录", onClick = { onPick(AddStep.ONEDRIVE) })
        AddSourceRow("WebDAV / Nextcloud", "坚果云 · Alist 等", onClick = { onPick(AddStep.WEBDAV) })
        AddSourceRow("Calibre Content Server", "局域网桌面端 · /opds", onClick = { onPick(AddStep.CONTENT_SERVER) })
        AddSourceRow("OPDS", "Calibre-Web / Kavita / Komga", onClick = { onPick(AddStep.OPDS) })
        AddSourceRow("Google Drive / Dropbox / Box", "即将支持", enabled = false, onClick = {})
        AddSourceRow("FTP / SFTP / SMB", "即将支持", enabled = false, onClick = {})
        Spacer(Modifier.height(8.dp))
        Text(
            "添加的 Calibre 书库均为只读：只读元数据与格式文件，不回写 metadata.db。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AddSourceRow(title: String, subtitle: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FormActions(
    submitting: Boolean,
    submitLabel: String,
    onBack: () -> Unit,
    onSubmit: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onSubmit, enabled = !submitting) {
            if (submitting) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(submitLabel)
        }
    }
}

@Composable
private fun OneDriveAddForm(
    state: LibraryAddUiState,
    onBack: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("OneDrive 书库") }
    var rootPath by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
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
            label = { Text("库目录（选填，留空为应用目录根）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!state.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(state.errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "点下方按钮后会弹出设备码：到浏览器打开 microsoft.com/devicelist 输入代码即可完成登录。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        FormActions(
            submitting = state.submitting,
            submitLabel = if (state.submitting) "登录 / 添加中…" else "登录 OneDrive 并添加",
            onBack = onBack,
            onSubmit = { onSubmit(name, rootPath) },
        )
    }
}

@Composable
private fun WebDavAddForm(
    state: LibraryAddUiState,
    onBack: () -> Unit,
    onSubmit: (String, String, String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("WebDAV 书库") }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var rootPath by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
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
        if (!state.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(state.errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        FormActions(
            submitting = state.submitting,
            submitLabel = "添加书库",
            onBack = onBack,
            onSubmit = { onSubmit(name, baseUrl, rootPath, username, password) },
        )
    }
}

@Composable
private fun CatalogAddForm(
    state: LibraryAddUiState,
    defaultName: String,
    urlLabel: String,
    urlPlaceholder: String,
    urlHint: String,
    onBack: () -> Unit,
    onSubmit: (String, String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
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
        Text(urlHint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("用户名（选填）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码（选填）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!state.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(state.errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        FormActions(
            submitting = state.submitting,
            submitLabel = "添加书库",
            onBack = onBack,
            onSubmit = { onSubmit(name, baseUrl, username, password) },
        )
    }
}

private fun openBrowser(context: Context, url: String?) {
    if (url.isNullOrBlank()) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
