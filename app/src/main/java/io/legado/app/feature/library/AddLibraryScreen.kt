package io.legado.app.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.feature.calibre.OneDriveAuthUi
import org.koin.androidx.compose.koinViewModel

/**
 * 添加书库整页流程（照 CaliMob 的 Add your books）：
 * 来源选择 → OneDrive 设备码 / WebDAV 表单 / Content Server / OPDS → 目录选择与 metadata.db 探测 → 连接。
 */
@Composable
fun AddLibraryScreen(
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
    viewModel: LibraryAddViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.addedId) {
        val id = state.addedId ?: return@LaunchedEffect
        viewModel.onIntent(LibraryAddIntent.ConsumeAdded)
        onAdded(id)
    }

    Dialog(
        onDismissRequest = {
            viewModel.onIntent(LibraryAddIntent.Reset)
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                FlowTopBar(
                    title = pageTitle(state.page),
                    isRoot = state.page == AddLibraryPage.PICKER,
                    onBack = {
                        if (state.page == AddLibraryPage.PICKER) {
                            viewModel.onIntent(LibraryAddIntent.Reset)
                            onDismiss()
                        } else {
                            viewModel.onIntent(LibraryAddIntent.Back)
                        }
                    },
                )
                when (state.page) {
                    AddLibraryPage.PICKER -> AddSourcePickerPage(
                        onOpen = { viewModel.onIntent(LibraryAddIntent.OpenSource(it)) },
                    )
                    AddLibraryPage.ONEDRIVE -> OneDrivePage(state, viewModel, context)
                    AddLibraryPage.WEBDAV -> WebDavPage(state, viewModel)
                    AddLibraryPage.CONTENT_SERVER -> CatalogPage(state, viewModel, contentServer = true)
                    AddLibraryPage.OPDS -> CatalogPage(state, viewModel, contentServer = false)
                }
            }
        }
    }
}

private fun pageTitle(page: AddLibraryPage): String = when (page) {
    AddLibraryPage.PICKER -> "添加书库"
    AddLibraryPage.ONEDRIVE -> "OneDrive"
    AddLibraryPage.WEBDAV -> "WebDAV / Nextcloud"
    AddLibraryPage.CONTENT_SERVER -> "Calibre 服务器"
    AddLibraryPage.OPDS -> "OPDS"
}

@Composable
private fun FlowTopBar(title: String, isRoot: Boolean, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text(if (isRoot) "关闭" else "返回") }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider()
}

// ---------------- 来源选择 ----------------

@Composable
private fun AddSourcePickerPage(onOpen: (AddLibraryPage) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        item {
            Text("选择添加方式", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "连接你的 Calibre 书库",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SectionLabel("连接 Calibre 书库")
        }
        item { SourceRow("OneDrive", "微软账号 · 设备码登录") { onOpen(AddLibraryPage.ONEDRIVE) } }
        item { SourceRow("WebDAV / Nextcloud", "坚果云、Nextcloud 等") { onOpen(AddLibraryPage.WEBDAV) } }
        item { SourceRow("Calibre 服务器", "电脑上的 Content Server") { onOpen(AddLibraryPage.CONTENT_SERVER) } }
        item { SourceRow("OPDS", "Calibre-Web / Kavita / Komga") { onOpen(AddLibraryPage.OPDS) } }
        item { SourceRow("Google Drive", "即将支持", enabled = false) }
        item { SourceRow("Dropbox", "即将支持", enabled = false) }
        item { SourceRow("Box", "即将支持", enabled = false) }
        item { SourceRow("FTP / SMB", "即将支持", enabled = false) }
        item { SourceRow("SFTP", "即将支持", enabled = false) }
        item {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            SectionLabel("通过 Wi-Fi 接收")
        }
        item { SourceRow("无线设备（Calibre 发送）", "即将支持", enabled = false) }
        item { SourceRow("Audiobookshelf", "即将支持", enabled = false) }
        item {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(
                "支持 OneDrive、WebDAV / Nextcloud、Calibre 服务器与 OPDS。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
private fun SourceRow(
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------- OneDrive ----------------

@Composable
private fun OneDrivePage(state: LibraryAddUiState, viewModel: LibraryAddViewModel, context: Context) {
    Column(Modifier.fillMaxSize()) {
        state.auth?.let { auth ->
            OneDriveAuthPanel(
                auth = auth,
                onOpenBrowser = { openBrowser(context, auth.verificationUri) },
                onCancel = { viewModel.onIntent(LibraryAddIntent.CancelOneDriveAuth) },
            )
            return@Column
        }
        when {
            state.busy -> BusyRow(state.status ?: "连接中…")
            state.browsing -> FolderBrowser(state, viewModel)
            else -> {
                ErrorBlock(state.errorMessage)
                Box(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(onClick = { viewModel.onIntent(LibraryAddIntent.RetryOneDrive) }) {
                        Text("用 OneDrive 登录")
                    }
                }
            }
        }
    }
}

@Composable
private fun OneDriveAuthPanel(auth: OneDriveAuthUi, onOpenBrowser: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text("登录 OneDrive", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        if (auth.requesting || auth.userCode.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在获取设备码…")
            }
        } else {
            Text("1. 在浏览器打开以下地址并登录 Microsoft 账号：")
            Text(
                text = auth.verificationUri.orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            TextButton(onClick = onOpenBrowser) { Text("打开浏览器") }
            Spacer(Modifier.height(8.dp))
            Text("2. 输入设备码：")
            Text(
                text = auth.userCode.orEmpty(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "等待授权完成…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onCancel) { Text("取消") }
    }
}

// ---------------- WebDAV ----------------

@Composable
private fun WebDavPage(state: LibraryAddUiState, viewModel: LibraryAddViewModel) {
    if (state.browsing) {
        FolderBrowser(state, viewModel)
        return
    }
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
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
        Spacer(Modifier.height(6.dp))
        Text(
            "连接后会列出目录，选择包含 metadata.db 的书库文件夹。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TestResult(state)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = { viewModel.onIntent(LibraryAddIntent.TestWebDav(baseUrl, username, password)) },
                enabled = !state.busy,
            ) { Text("测试") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { viewModel.onIntent(LibraryAddIntent.ConnectWebDav(baseUrl, username, password)) },
                enabled = !state.busy,
            ) { Text("连接") }
        }
        if (state.busy) BusyRow(state.status ?: "连接中…")
    }
}

// ---------------- Content Server / OPDS ----------------

@Composable
private fun CatalogPage(state: LibraryAddUiState, viewModel: LibraryAddViewModel, contentServer: Boolean) {
    var baseUrl by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text(if (contentServer) "服务器地址" else "OPDS 地址") },
            placeholder = {
                Text(if (contentServer) "http://192.168.1.5:8080" else "http://192.168.1.5:8083/opds")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (contentServer) {
                "填电脑上 Calibre 内容服务器首页，自动走 /opds 与 /get；支持 Basic / Digest。"
            } else {
                "填完整 OPDS feed 地址，例如 Calibre-Web 的 /opds、Komga 的 /opds/v1.2/catalog。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        TestResult(state)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = {
                    if (contentServer) {
                        viewModel.onIntent(LibraryAddIntent.TestContentServer(baseUrl, username, password))
                    } else {
                        viewModel.onIntent(LibraryAddIntent.TestOpds(baseUrl, username, password))
                    }
                },
                enabled = !state.busy,
            ) { Text("测试") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    if (contentServer) {
                        viewModel.onIntent(LibraryAddIntent.ConnectContentServer(baseUrl, username, password))
                    } else {
                        viewModel.onIntent(LibraryAddIntent.ConnectOpds(baseUrl, username, password))
                    }
                },
                enabled = !state.busy,
            ) { Text("连接") }
        }
        if (state.busy) BusyRow(state.status ?: "连接中…")
    }
}

// ---------------- 目录选择 ----------------

@Composable
private fun FolderBrowser(state: LibraryAddUiState, viewModel: LibraryAddViewModel) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.path,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.path != "/") {
                TextButton(
                    onClick = { viewModel.onIntent(LibraryAddIntent.UpFolder) },
                    enabled = !state.busy,
                ) { Text("上一级") }
            }
        }
        if (state.busy) {
            BusyRow(state.status ?: "连接中…")
            return@Column
        }
        if (!state.errorMessage.isNullOrBlank()) {
            Text(
                text = state.errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = { viewModel.onIntent(LibraryAddIntent.RefreshFolder) }) { Text("重试") }
                TextButton(onClick = { viewModel.onIntent(LibraryAddIntent.Back) }) { Text("返回") }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (state.libraryFound) "找到 Calibre 书库" else "这里不是 Calibre 书库",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (state.libraryFound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text(
                text = if (state.libraryFound) {
                    "点「连接」打开此书库"
                } else {
                    "请选择包含 metadata.db 的目录，而不是单本书的文件"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        if (state.folders.isEmpty()) {
            Text(
                "空文件夹",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(state.folders, key = { it }) { name ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.onIntent(LibraryAddIntent.EnterFolder(name)) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Button(
                onClick = { viewModel.onIntent(LibraryAddIntent.ConfirmFolder) },
                enabled = state.libraryFound && !state.busy,
            ) { Text(if (state.busy) "连接中…" else "连接") }
        }
    }
}

// ---------------- 公共 ----------------

@Composable
private fun BusyRow(status: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ErrorBlock(message: String?) {
    if (!message.isNullOrBlank()) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun TestResult(state: LibraryAddUiState) {
    Spacer(Modifier.height(8.dp))
    when {
        state.testOk == true -> Text(
            "连接成功",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodySmall,
        )
        !state.errorMessage.isNullOrBlank() -> Text(
            state.errorMessage,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun openBrowser(context: Context, url: String?) {
    if (url.isNullOrBlank()) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
