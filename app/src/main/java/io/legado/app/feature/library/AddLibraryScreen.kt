package io.legado.app.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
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
                    titleRes = pageTitle(state.page),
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

@StringRes
private fun pageTitle(page: AddLibraryPage): Int = when (page) {
    AddLibraryPage.PICKER -> R.string.library_add_title
    AddLibraryPage.ONEDRIVE -> R.string.library_page_onedrive
    AddLibraryPage.WEBDAV -> R.string.library_page_webdav
    AddLibraryPage.CONTENT_SERVER -> R.string.library_page_content_server
    AddLibraryPage.OPDS -> R.string.library_page_opds
}

@Composable
private fun FlowTopBar(@StringRes titleRes: Int, isRoot: Boolean, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) {
            Text(
                if (isRoot) stringResource(R.string.library_close) else stringResource(R.string.library_back),
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(titleRes),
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
            Text(stringResource(R.string.library_picker_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.library_picker_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SectionLabel(R.string.library_picker_section_connect)
        }
        item {
            SourceRow(
                R.string.library_source_onedrive_title,
                R.string.library_source_onedrive_desc,
            ) { onOpen(AddLibraryPage.ONEDRIVE) }
        }
        item {
            SourceRow(
                R.string.library_source_webdav_title,
                R.string.library_source_webdav_desc,
            ) { onOpen(AddLibraryPage.WEBDAV) }
        }
        item {
            SourceRow(
                R.string.library_source_content_server_title,
                R.string.library_source_content_server_desc,
            ) { onOpen(AddLibraryPage.CONTENT_SERVER) }
        }
        item {
            SourceRow(
                R.string.library_source_opds_title,
                R.string.library_source_opds_desc,
            ) { onOpen(AddLibraryPage.OPDS) }
        }
        item {
            SourceRow(
                R.string.library_source_google_drive_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            SourceRow(
                R.string.library_source_dropbox_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            SourceRow(
                R.string.library_source_box_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            SourceRow(
                R.string.library_source_ftp_smb_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            SourceRow(
                R.string.library_source_sftp_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            SectionLabel(R.string.library_picker_section_wifi)
        }
        item {
            SourceRow(
                R.string.library_source_wifi_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            SourceRow(
                R.string.library_source_audiobookshelf_title,
                R.string.library_source_coming_soon,
                enabled = false,
            )
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(
                stringResource(R.string.library_picker_footer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(@StringRes textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
private fun SourceRow(
    @StringRes titleRes: Int,
    @StringRes subtitleRes: Int,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
) {
    val unavailableState = stringResource(R.string.library_a11y_source_unavailable)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics {
                        role = Role.Button
                        stateDescription = unavailableState
                        disabled()
                    }
                },
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
            )
            Text(
                text = stringResource(subtitleRes),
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
            state.busy -> BusyRow(state.status ?: stringResource(R.string.library_status_connecting))
            state.browsing -> FolderBrowser(state, viewModel)
            else -> {
                ErrorBlock(state.errorMessage)
                Box(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(onClick = { viewModel.onIntent(LibraryAddIntent.RetryOneDrive) }) {
                        Text(stringResource(R.string.library_onedrive_sign_in))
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
        Text(stringResource(R.string.library_onedrive_auth_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        if (auth.requesting || auth.userCode.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.library_onedrive_requesting_code))
            }
        } else {
            Text(stringResource(R.string.library_onedrive_auth_step1))
            Text(
                text = auth.verificationUri.orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            TextButton(onClick = onOpenBrowser) { Text(stringResource(R.string.library_open_browser)) }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.library_onedrive_auth_step2))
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
                    stringResource(R.string.library_onedrive_waiting_auth),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onCancel) { Text(stringResource(R.string.library_cancel)) }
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
            label = { Text(stringResource(R.string.library_field_server_url)) },
            placeholder = { Text("https://dav.example.com/dav") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.library_field_username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.library_field_password_app)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.library_webdav_hint),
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
            ) { Text(stringResource(R.string.library_test)) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { viewModel.onIntent(LibraryAddIntent.ConnectWebDav(baseUrl, username, password)) },
                enabled = !state.busy,
            ) { Text(stringResource(R.string.library_connect)) }
        }
        if (state.busy) BusyRow(state.status ?: stringResource(R.string.library_status_connecting))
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
            label = {
                Text(
                    if (contentServer) {
                        stringResource(R.string.library_field_server_url)
                    } else {
                        stringResource(R.string.library_field_opds_url)
                    },
                )
            },
            placeholder = {
                Text(if (contentServer) "http://192.168.1.5:8080" else "http://192.168.1.5:8083/opds")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (contentServer) {
                stringResource(R.string.library_content_server_hint)
            } else {
                stringResource(R.string.library_opds_hint)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.library_field_username_optional)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.library_field_password_optional)) },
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
            ) { Text(stringResource(R.string.library_test)) }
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
            ) { Text(stringResource(R.string.library_connect)) }
        }
        if (state.busy) BusyRow(state.status ?: stringResource(R.string.library_status_connecting))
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
                ) { Text(stringResource(R.string.library_up_folder)) }
            }
        }
        if (state.busy) {
            BusyRow(state.status ?: stringResource(R.string.library_status_connecting))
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
                TextButton(onClick = { viewModel.onIntent(LibraryAddIntent.RefreshFolder) }) {
                    Text(stringResource(R.string.library_retry))
                }
                TextButton(onClick = { viewModel.onIntent(LibraryAddIntent.Back) }) {
                    Text(stringResource(R.string.library_back))
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (state.libraryFound) {
                    stringResource(R.string.library_library_found)
                } else {
                    stringResource(R.string.library_not_library)
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (state.libraryFound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text(
                text = if (state.libraryFound) {
                    stringResource(R.string.library_library_found_hint)
                } else {
                    stringResource(R.string.library_not_library_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        if (state.folders.isEmpty()) {
            Text(
                stringResource(R.string.library_empty_folder),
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
                            .minimumInteractiveComponentSize()
                            .clickable(role = Role.Button) { viewModel.onIntent(LibraryAddIntent.EnterFolder(name)) }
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
            val connectDisabledState = when {
                state.busy -> stringResource(R.string.library_a11y_connect_disabled_scanning)
                !state.libraryFound -> stringResource(R.string.library_a11y_connect_disabled_no_library)
                else -> null
            }
            Button(
                onClick = { viewModel.onIntent(LibraryAddIntent.ConfirmFolder) },
                enabled = state.libraryFound && !state.busy,
                modifier = Modifier.semantics {
                    if (connectDisabledState != null) stateDescription = connectDisabledState
                },
            ) {
                Text(
                    if (state.busy) {
                        stringResource(R.string.library_status_connecting)
                    } else {
                        stringResource(R.string.library_connect)
                    },
                )
            }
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
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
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
            stringResource(R.string.library_test_success),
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
