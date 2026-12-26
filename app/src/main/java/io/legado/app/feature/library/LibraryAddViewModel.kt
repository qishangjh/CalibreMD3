package io.legado.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.CalibreSourceManager
import io.legado.app.data.source.calibre.OneDriveAuthorizer
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.feature.calibre.OneDriveAuthUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「添加 Calibre 书库」流程：选来源类型 → OneDrive 设备码登录 / 各协议表单 → 写入来源列表。
 * 与 CalibreViewModel 解耦，不会在打开添加面板时自动刷新默认书库或触发授权。
 */
class LibraryAddViewModel(
    private val sources: CalibreSourceManager,
    private val authorizer: OneDriveAuthorizer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryAddUiState())
    val uiState: StateFlow<LibraryAddUiState> = _uiState.asStateFlow()

    private var authJob: Job? = null

    fun onIntent(intent: LibraryAddIntent) {
        when (intent) {
            LibraryAddIntent.DismissError -> _uiState.update { it.copy(errorMessage = null) }
            LibraryAddIntent.ConsumeAdded -> _uiState.value = LibraryAddUiState()
            LibraryAddIntent.CancelOneDriveAuth -> cancelAuth()
            is LibraryAddIntent.AddOneDrive -> addOneDrive(intent.name, intent.rootPath)
            is LibraryAddIntent.AddWebDav -> mutate {
                sources.addWebDav(intent.name, intent.baseUrl, intent.rootPath, intent.username, intent.password)
            }
            is LibraryAddIntent.AddContentServer -> mutate {
                sources.addContentServer(intent.name, intent.baseUrl, intent.username, intent.password)
            }
            is LibraryAddIntent.AddOpds -> mutate {
                sources.addOpds(intent.name, intent.baseUrl, intent.username, intent.password)
            }
        }
    }

    private fun addOneDrive(name: String, rootPath: String) {
        if (authJob?.isActive == true) return
        authJob = viewModelScope.launch {
            _uiState.update { it.copy(submitting = true, errorMessage = null) }
            try {
                val authorized = withContext(Dispatchers.IO) { authorizer.isAuthorized() }
                if (!authorized) {
                    _uiState.update { it.copy(auth = OneDriveAuthUi(requesting = true)) }
                    val session = withContext(Dispatchers.IO) { authorizer.requestDeviceCode() }
                    _uiState.update {
                        it.copy(
                            auth = OneDriveAuthUi(
                                requesting = false,
                                userCode = session.userCode,
                                verificationUri = session.verificationUri,
                            ),
                        )
                    }
                    withContext(Dispatchers.IO) { authorizer.awaitToken(session) }
                    _uiState.update { it.copy(auth = null) }
                }
                val config = withContext(Dispatchers.IO) { sources.addOneDrive(name, rootPath, null) }
                _uiState.update { it.copy(submitting = false, addedId = config.id, errorMessage = null) }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(submitting = false, auth = null) }
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        submitting = false,
                        auth = null,
                        errorMessage = "OneDrive 添加失败：${e.localizedMessage ?: "请重试"}",
                    )
                }
            }
        }
    }

    private fun mutate(block: suspend () -> LibrarySourceConfig) {
        if (_uiState.value.submitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(submitting = true, errorMessage = null) }
            try {
                val config = withContext(Dispatchers.IO) { block() }
                _uiState.update { it.copy(submitting = false, addedId = config.id, errorMessage = null) }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(submitting = false) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(submitting = false, errorMessage = e.localizedMessage ?: "保存书库失败") }
            }
        }
    }

    private fun cancelAuth() {
        authJob?.cancel()
        authJob = null
        _uiState.update { it.copy(submitting = false, auth = null) }
    }
}
