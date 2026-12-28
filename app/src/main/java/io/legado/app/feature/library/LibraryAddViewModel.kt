package io.legado.app.feature.library

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.repository.CalibreSourceManager
import io.legado.app.data.repository.contentServerEntryUrl
import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveAuthorizer
import io.legado.app.data.source.calibre.OneDriveBlobStore
import io.legado.app.data.source.calibre.OneDriveDefaults
import io.legado.app.data.source.calibre.OneDriveTokenStore
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.data.source.calibre.WebDavBlobStore
import io.legado.app.data.source.calibre.opds.OpdsClient
import io.legado.app.domain.gateway.BlobStore
import io.legado.app.feature.calibre.OneDriveAuthUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 「添加 Calibre 书库」流程，对齐 CaliMob：
 * 选来源 → （OneDrive 设备码登录）→ Connecting… → Listing folders… → Looking for the library… →
 * 目录里有 metadata.db 才允许连接。WebDAV 走同一套目录选择；Content Server / OPDS 走表单 + 测试。
 */
class LibraryAddViewModel(
    app: Application,
    private val sources: CalibreSourceManager,
    private val authorizer: OneDriveAuthorizer,
    private val authClient: OneDriveAuthClient,
    private val tokenStore: OneDriveTokenStore,
    private val transport: HttpTransport,
) : BaseViewModel(app) {

    private val _uiState = MutableStateFlow(LibraryAddUiState())
    val uiState: StateFlow<LibraryAddUiState> = _uiState.asStateFlow()

    private var authJob: Job? = null
    private var browseJob: Job? = null
    /** 测试连接/添加/保存来源等一次性动作任务；离开页面时必须取消。 */
    private var actionJob: Job? = null
    /** 动作代次：重置/切页/发起新动作时递增，旧协程据此放弃写状态与保存来源。 */
    private var actionGeneration = 0
    private var session: BrowseSession? = null

    private data class BrowseSession(
        val page: AddLibraryPage,
        val title: String,
        val store: BlobStore,
        val baseUrl: String = "",
        val username: String = "",
        val password: String = "",
    )

    fun onIntent(intent: LibraryAddIntent) {
        when (intent) {
            LibraryAddIntent.Reset -> resetAll()
            LibraryAddIntent.ConsumeAdded -> resetAll()
            LibraryAddIntent.CancelOneDriveAuth -> cancelAuth()
            LibraryAddIntent.Back -> backToPicker()
            is LibraryAddIntent.OpenSource -> openSource(intent.page)
            LibraryAddIntent.RetryOneDrive -> startOneDrive()
            LibraryAddIntent.RefreshFolder -> refreshFolder()
            is LibraryAddIntent.EnterFolder -> enterFolder(intent.name)
            LibraryAddIntent.UpFolder -> upFolder()
            LibraryAddIntent.ConfirmFolder -> confirmFolder()
            is LibraryAddIntent.TestWebDav ->
                runWebDav(intent.baseUrl, intent.username, intent.password, connect = false)
            is LibraryAddIntent.ConnectWebDav ->
                runWebDav(intent.baseUrl, intent.username, intent.password, connect = true)
            is LibraryAddIntent.TestContentServer ->
                runCatalog(AddLibraryPage.CONTENT_SERVER, intent.baseUrl, intent.username, intent.password, connect = false)
            is LibraryAddIntent.ConnectContentServer ->
                runCatalog(AddLibraryPage.CONTENT_SERVER, intent.baseUrl, intent.username, intent.password, connect = true)
            is LibraryAddIntent.TestOpds ->
                runCatalog(AddLibraryPage.OPDS, intent.baseUrl, intent.username, intent.password, connect = false)
            is LibraryAddIntent.ConnectOpds ->
                runCatalog(AddLibraryPage.OPDS, intent.baseUrl, intent.username, intent.password, connect = true)
        }
    }

    private fun resetAll() {
        cancelPendingWork()
        session = null
        _uiState.value = LibraryAddUiState()
    }

    private fun cancelAuth() {
        cancelPendingWork()
        session = null
        _uiState.value = LibraryAddUiState()
    }

    private fun backToPicker() {
        cancelPendingWork()
        session = null
        _uiState.value = LibraryAddUiState()
    }

    private fun openSource(page: AddLibraryPage) {
        cancelPendingWork()
        session = null
        _uiState.value = LibraryAddUiState(page = page)
        if (page == AddLibraryPage.ONEDRIVE) startOneDrive()
    }

    /** 取消在途授权/浏览/动作任务并递增动作代次，使旧协程不再写回状态或保存来源。 */
    private fun cancelPendingWork() {
        authJob?.cancel(); authJob = null
        browseJob?.cancel(); browseJob = null
        actionJob?.cancel(); actionJob = null
        actionGeneration++
    }

    private suspend fun actionStillValid(gen: Int, page: AddLibraryPage? = null): Boolean {
        currentCoroutineContext().ensureActive()
        if (gen != actionGeneration) return false
        return page == null || _uiState.value.page == page
    }

    // ---------------- OneDrive ----------------

    private fun startOneDrive() {
        if (authJob?.isActive == true || browseJob?.isActive == true) return
        actionJob?.cancel(); actionJob = null
        actionGeneration++
        _uiState.update {
            it.copy(
                page = AddLibraryPage.ONEDRIVE,
                busy = true,
                status = context.getString(R.string.library_status_connecting),
                errorMessage = null,
                testOk = null,
                auth = null,
                browsing = false,
                path = "/",
                folders = persistentListOf(),
                libraryFound = false,
            )
        }
        authJob = viewModelScope.launch {
            try {
                val authorized = withContext(Dispatchers.IO) { authorizer.isAuthorized() }
                if (!authorized) {
                    _uiState.update { it.copy(auth = OneDriveAuthUi(requesting = true)) }
                    val device = withContext(Dispatchers.IO) { authorizer.requestDeviceCode() }
                    _uiState.update {
                        it.copy(
                            auth = OneDriveAuthUi(
                                requesting = false,
                                userCode = device.userCode,
                                verificationUri = device.verificationUri,
                            ),
                        )
                    }
                    withContext(Dispatchers.IO) { authorizer.awaitToken(device) }
                    _uiState.update { it.copy(auth = null) }
                }
                beginBrowse(
                    BrowseSession(AddLibraryPage.ONEDRIVE, "OneDrive", oneDriveStore()),
                    "/",
                )
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busy = false, status = null, auth = null) }
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        status = null,
                        auth = null,
                        errorMessage = context.getString(
                            R.string.library_error_onedrive_failed,
                            e.message ?: context.getString(R.string.library_error_retry),
                        ),
                    )
                }
            }
        }
    }

    private fun oneDriveStore(): OneDriveBlobStore = OneDriveBlobStore(
        transport = transport,
        auth = authClient,
        tokenStore = tokenStore,
        clientId = OneDriveDefaults.clientId(
            BuildConfig.CALIBRE_ONEDRIVE_CLIENT_ID,
            BuildConfig.CALIBRE_ONEDRIVE_ACCOUNT_TYPE,
        ),
        driveRoot = OneDriveDefaults.driveRoot(BuildConfig.CALIBRE_ONEDRIVE_ACCESS_MODE),
    )

    // ---------------- WebDAV ----------------

    private fun runWebDav(baseUrlRaw: String, usernameRaw: String, password: String, connect: Boolean) {
        if (_uiState.value.busy) return
        val baseUrl = baseUrlRaw.trim().trimEnd('/')
        val username = usernameRaw.trim()
        validateHttpUrl(baseUrl, R.string.library_field_server_url)?.let { message ->
            _uiState.update { it.copy(errorMessage = message, testOk = null) }
            return
        }
        if (connect) {
            val store = try {
                WebDavBlobStore(
                    baseUrl = baseUrl,
                    username = username,
                    password = password,
                    transport = transport,
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        errorMessage = e.message ?: context.getString(R.string.library_error_invalid_url),
                        testOk = null,
                    )
                }
                return
            }
            actionJob?.cancel(); actionJob = null
            actionGeneration++
            _uiState.update {
                it.copy(
                    testOk = null,
                    errorMessage = null,
                    browsing = false,
                    libraryFound = false,
                    folders = persistentListOf(),
                    path = "/",
                )
            }
            beginBrowse(
                BrowseSession(AddLibraryPage.WEBDAV, "WebDAV", store, baseUrl, username, password),
                "/",
            )
        } else {
            val gen = ++actionGeneration
            actionJob?.cancel()
            actionJob = viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        busy = true,
                        status = context.getString(R.string.library_status_connecting),
                        errorMessage = null,
                        testOk = null,
                    )
                }
                try {
                    withContext(Dispatchers.IO) {
                        withTimeout(LIST_TIMEOUT_MS) {
                            WebDavBlobStore(baseUrl, username, password, transport).list("/")
                        }
                    }
                    if (!actionStillValid(gen)) return@launch
                    _uiState.update { it.copy(busy = false, status = null, testOk = true) }
                } catch (e: TimeoutCancellationException) {
                    if (gen == actionGeneration) {
                        _uiState.update {
                            it.copy(
                                busy = false,
                                status = null,
                                testOk = false,
                                errorMessage = context.getString(R.string.library_error_timeout),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (gen == actionGeneration) {
                        _uiState.update { it.copy(busy = false, status = null, testOk = false, errorMessage = friendly(e)) }
                    }
                }
            }
        }
    }

    // ---------------- Content Server / OPDS ----------------

    private fun runCatalog(page: AddLibraryPage, baseUrlRaw: String, usernameRaw: String, password: String, connect: Boolean) {
        if (_uiState.value.busy) return
        val baseUrl = baseUrlRaw.trim().trimEnd('/')
        val username = usernameRaw.trim()
        val labelRes = if (page == AddLibraryPage.CONTENT_SERVER) {
            R.string.library_field_server_url
        } else {
            R.string.library_field_opds_url
        }
        validateHttpUrl(baseUrl, labelRes)?.let { message ->
            _uiState.update { it.copy(errorMessage = message, testOk = null) }
            return
        }
        val gen = ++actionGeneration
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    status = context.getString(R.string.library_status_connecting),
                    errorMessage = null,
                    testOk = null,
                )
            }
            try {
                withContext(Dispatchers.IO) { probeCatalog(page, baseUrl, username, password) }
                if (!actionStillValid(gen, page)) return@launch
                if (!connect) {
                    _uiState.update { it.copy(busy = false, status = null, testOk = true) }
                } else {
                    val config = withContext(Dispatchers.IO) {
                        if (!actionStillValid(gen, page)) return@withContext null
                        if (page == AddLibraryPage.CONTENT_SERVER) {
                            sources.addContentServer("", baseUrl, username, password)
                        } else {
                            sources.addOpds("", baseUrl, username, password)
                        }
                    }
                    if (config == null || !actionStillValid(gen, page)) return@launch
                    _uiState.update { it.copy(busy = false, status = null, testOk = true, addedId = config.id) }
                }
            } catch (e: TimeoutCancellationException) {
                if (gen == actionGeneration) {
                    _uiState.update {
                        it.copy(
                            busy = false,
                            status = null,
                            testOk = false,
                            errorMessage = context.getString(R.string.library_error_timeout),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == actionGeneration) {
                    _uiState.update { it.copy(busy = false, status = null, testOk = false, errorMessage = friendly(e)) }
                }
            }
        }
    }

    private suspend fun probeCatalog(page: AddLibraryPage, baseUrl: String, username: String, password: String) {
        val client = OpdsClient(transport, baseUrl, username, password)
        val entry = if (page == AddLibraryPage.CONTENT_SERVER) contentServerEntryUrl(baseUrl) else baseUrl
        withTimeout(LIST_TIMEOUT_MS) { client.fetchFeed(entry) }
    }

    // ---------------- 目录浏览 ----------------

    private fun beginBrowse(target: BrowseSession, path: String) {
        session = target
        browseJob?.cancel()
        browseJob = viewModelScope.launch {
            try {
                loadFolder(target, path)
            } catch (e: TimeoutCancellationException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        status = null,
                        errorMessage = context.getString(R.string.library_error_timeout),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, status = null, errorMessage = friendly(e)) }
            }
        }
    }

    private suspend fun loadFolder(target: BrowseSession, path: String) {
        _uiState.update {
            it.copy(
                busy = true,
                status = context.getString(R.string.library_status_listing_folders),
                errorMessage = null,
                testOk = null,
                libraryFound = false,
            )
        }
        val entries = withContext(Dispatchers.IO) {
            withTimeout(LIST_TIMEOUT_MS) { target.store.list(path) }
        }
        _uiState.update { it.copy(status = context.getString(R.string.library_status_looking_library)) }
        val folders = entries.asSequence().filter { it.isDir }.map { it.name }.sorted().toList()
        val found = entries.any { !it.isDir && it.name.equals("metadata.db", ignoreCase = true) }
        _uiState.update {
            it.copy(
                busy = false,
                status = null,
                browsing = true,
                browserTitle = target.title,
                path = path,
                folders = folders.toImmutableList(),
                libraryFound = found,
            )
        }
    }

    private fun refreshFolder() {
        val target = session ?: return
        if (_uiState.value.busy) return
        beginBrowse(target, _uiState.value.path)
    }

    private fun enterFolder(name: String) {
        val target = session ?: return
        if (_uiState.value.busy) return
        val base = _uiState.value.path.trimEnd('/')
        val next = if (base.isEmpty()) "/$name" else "$base/$name"
        beginBrowse(target, next)
    }

    private fun upFolder() {
        val target = session ?: return
        if (_uiState.value.busy) return
        val path = _uiState.value.path.trimEnd('/')
        if (path.isEmpty()) return
        val parent = path.substringBeforeLast('/', "").ifEmpty { "/" }
        beginBrowse(target, parent)
    }

    private fun confirmFolder() {
        val target = session ?: return
        val state = _uiState.value
        if (!state.libraryFound) {
            _uiState.update {
                it.copy(errorMessage = context.getString(R.string.library_error_not_library))
            }
            return
        }
        if (state.busy) return
        val relative = state.path.trim('/')
        val name = relative.substringAfterLast('/').ifBlank { target.title }
        val gen = ++actionGeneration
        actionJob?.cancel()
        actionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    status = context.getString(R.string.library_status_connecting),
                    errorMessage = null,
                )
            }
            try {
                val config = withContext(Dispatchers.IO) {
                    if (!actionStillValid(gen)) return@withContext null
                    when (target.page) {
                        AddLibraryPage.ONEDRIVE -> sources.addOneDrive(name, relative, null)
                        AddLibraryPage.WEBDAV ->
                            sources.addWebDav(name, target.baseUrl, relative, target.username, target.password)
                        else -> error(context.getString(R.string.library_error_unsupported_source))
                    }
                }
                if (config == null || !actionStillValid(gen)) return@launch
                _uiState.update { it.copy(busy = false, status = null, addedId = config.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == actionGeneration) {
                    _uiState.update {
                        it.copy(
                            busy = false,
                            status = null,
                            errorMessage = e.message ?: context.getString(R.string.library_error_save_failed),
                        )
                    }
                }
            }
        }
    }

    // ---------------- 辅助 ----------------

    private fun validateHttpUrl(url: String, @StringRes labelRes: Int): String? {
        val label = context.getString(labelRes)
        return when {
            url.isBlank() -> context.getString(R.string.library_error_url_required, label)
            !url.startsWith("http://") && !url.startsWith("https://") ->
                context.getString(R.string.library_error_url_scheme, label)
            else -> null
        }
    }

    private fun friendly(e: Throwable): String = when (e) {
        is SourceAuthRequiredException ->
            e.message ?: context.getString(R.string.library_error_bad_credentials)
        is LibrarySourceException ->
            e.message ?: context.getString(R.string.library_error_connect_failed)
        else -> e.message ?: context.getString(R.string.library_error_connect_failed)
    }

    private companion object {
        const val LIST_TIMEOUT_MS = 30_000L
    }
}
