package io.legado.app.feature.calibre

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.CalibreShelfRepository
import io.legado.app.data.repository.CalibreSourceManager
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.CalibreSearchSource
import io.legado.app.data.source.calibre.LibrarySourceException
import io.legado.app.data.source.calibre.OneDriveAuthRequiredException
import io.legado.app.data.source.calibre.OneDriveAuthorizer
import io.legado.app.data.source.calibre.SourceAuthRequiredException
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.CalibreBook
import io.legado.app.domain.model.LibFacets
import io.legado.app.domain.model.LibFilter
import io.legado.app.domain.model.LibSort
import io.legado.app.domain.model.LibrarySourceConfig
import io.legado.app.domain.model.LibrarySourceType
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.BookSearchControl
import io.legado.app.domain.usecase.BookSearchRequest
import io.legado.app.domain.usecase.SearchBooksUseCase
import io.legado.app.domain.usecase.SearchRunEvent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private const val PAGE_SIZE = 80
private const val MAX_SOURCE_CANDIDATES = 30
private const val QUERY_DEBOUNCE_MS = 300L

/** 书库页状态宿主：经来源管理器与 Gateway 访问书库，不直连 DAO/网络。 */
class CalibreViewModel(
    private val sources: CalibreSourceManager,
    private val authorizer: OneDriveAuthorizer,
    private val covers: CalibreCoverLoader,
    private val shelfRepository: CalibreShelfRepository,
    private val searchBooks: SearchBooksUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CalibreUiState())
    val uiState: StateFlow<CalibreUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<CalibreEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<CalibreEffect> = _effects.asSharedFlow()

    private var filter = defaultFilter()
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var loadGeneration = 0
    /** loadMore 的原子抢占标记，避免重复 append 同一 offset。 */
    private val loadingMoreClaim = AtomicBoolean(false)
    private var loadMoreJob: Job? = null
    private var sourceMutationJob: Job? = null
    private var authJob: Job? = null
    private var sourceSearchJob: Job? = null
    /** 仅本地记住的默认格式（bookId → FORMAT），不回写云端元数据。 */
    private val preferredFormats = mutableMapOf<Long, String>()

    init {
        viewModelScope.launch {
            val initError = runCatching { withContext(Dispatchers.IO) { sources.init() } }.exceptionOrNull()
            if (initError != null) {
                _uiState.update { it.copy(errorMessage = "读取书库配置失败：${initError.localizedMessage ?: "未知错误"}") }
                return@launch
            }
            syncSourceState()
            // 来源列表变化（例如在「书库」Tab 新增来源后进入内嵌页）时同步 state.sources；
            // 不在这里改 activeSourceId，避免抢在 SelectSource 之前把活动来源标成目标导致跳过刷新。
            launch {
                sources.sources.collect { configs -> updateSourceList(configs) }
            }
            refresh()
        }
    }

    fun onIntent(intent: CalibreIntent) {
        when (intent) {
            is CalibreIntent.QueryChanged -> {
                filter = filter.copy(query = intent.value, offset = 0)
                _uiState.update { it.copy(query = intent.value) }
                scheduleQueryLoad()
            }
            is CalibreIntent.FilterChanged -> {
                filter = filter.copy(
                    query = intent.query,
                    author = intent.author,
                    series = intent.series,
                    tag = intent.tag,
                    format = intent.format,
                    offset = 0,
                )
                _uiState.update {
                    it.copy(
                        query = intent.query,
                        selAuthor = intent.author,
                        selSeries = intent.series,
                        selTag = intent.tag,
                        selFormat = intent.format,
                    )
                }
                loadFirstPage()
            }
            is CalibreIntent.SortChanged -> {
                filter = filter.copy(sort = intent.sort, descending = intent.descending, offset = 0)
                _uiState.update { it.copy(sort = intent.sort, descending = intent.descending) }
                loadFirstPage()
            }
            CalibreIntent.Refresh -> refresh()
            CalibreIntent.LoadMore -> loadMore()
            CalibreIntent.DismissMessage -> _uiState.update { it.copy(syncMessage = null, errorMessage = null) }
            is CalibreIntent.OpenBookSheet -> openBookSheet(intent.bookId)
            is CalibreIntent.OpenBookById -> openBookById(intent.bookId)
            CalibreIntent.DismissBookSheet -> _uiState.update {
                it.copy(
                    sheetBookId = null,
                    sheetFormat = null,
                    detailBook = null,
                    shelfFormats = persistentListOf(),
                    detailReading = null,
                    sourceCandidates = persistentListOf(),
                    sourceSearching = false,
                    sourceSearched = false,
                    errorMessage = null,
                )
            }
            is CalibreIntent.SelectSheetFormat -> _uiState.update { it.copy(sheetFormat = intent.format) }
            is CalibreIntent.DownloadAndRead -> downloadAndRead(intent.bookId, intent.format)
            is CalibreIntent.AddToShelf -> addToShelf(intent.bookId, intent.format)
            is CalibreIntent.OpenShelfBook -> openShelfBook(intent.bookId, intent.format)
            is CalibreIntent.RemoveFromShelf -> removeFromShelf(intent.bookId, intent.format)
            is CalibreIntent.FindSource -> findSource(intent.bookId)
            CalibreIntent.ClearSourceSearch -> {
                sourceSearchJob?.cancel()
                sourceSearchJob = null
                _uiState.update {
                    it.copy(sourceCandidates = persistentListOf(), sourceSearching = false, sourceSearched = false)
                }
            }
            is CalibreIntent.SelectSource -> selectSource(intent.id)
            CalibreIntent.ToggleViewMode -> _uiState.update { it.copy(listMode = !it.listMode) }
            is CalibreIntent.AddWebDavSource -> addWebDav(intent)
            is CalibreIntent.AddOneDriveSource -> addOneDrive(intent)
            is CalibreIntent.AddContentServerSource -> addCatalog(
                name = intent.name,
                baseUrl = intent.baseUrl,
                username = intent.username,
                password = intent.password,
                add = { n, u, user, pass -> sources.addContentServer(n, u, user, pass) },
            )
            is CalibreIntent.AddOpdsSource -> addCatalog(
                name = intent.name,
                baseUrl = intent.baseUrl,
                username = intent.username,
                password = intent.password,
                add = { n, u, user, pass -> sources.addOpds(n, u, user, pass) },
            )
            is CalibreIntent.RemoveSource -> removeSource(intent.id)
            CalibreIntent.StartOneDriveAuth -> beginOneDriveAuth()
            CalibreIntent.CancelOneDriveAuth -> cancelOneDriveAuth()
        }
    }

    private fun selectSource(id: String) {
        val gen = ++loadGeneration
        loadJob?.cancel()
        cancelLoadMore()
        loadJob = viewModelScope.launch {
            val selected = try {
                withContext(Dispatchers.IO) { sources.select(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateIfCurrent(gen) {
                    it.copy(errorMessage = "切换书库失败：${e.localizedMessage ?: "未知错误"}")
                }
                return@launch
            }
            if (!selected) {
                updateIfCurrent(gen) { it.copy(errorMessage = "切换书库失败：书库不存在") }
                return@launch
            }
            filter = defaultFilter()
            updateIfCurrent(gen) {
                it.copy(
                    books = persistentListOf(),
                    total = 0,
                    facets = CalibreFacetsUi(),
                    query = "",
                    selAuthor = null,
                    selSeries = null,
                    selTag = null,
                    selFormat = null,
                    sort = LibSort.TIMESTAMP,
                    descending = true,
                    loadingMore = false,
                    syncMessage = null,
                    errorMessage = null,
                )
            }
            syncSourceState()
            doRefresh(gen)
        }
    }

    private fun addWebDav(intent: CalibreIntent.AddWebDavSource) {
        if (sourceMutationJob?.isActive == true) return
        sourceMutationJob = viewModelScope.launch {
            try {
                val config = withContext(Dispatchers.IO) {
                    sources.addWebDav(
                        name = intent.name,
                        baseUrl = intent.baseUrl,
                        rootPath = intent.rootPath,
                        username = intent.username,
                        password = intent.password,
                    )
                }
                _effects.tryEmit(CalibreEffect.SourceAdded(config.displayName))
                selectSource(config.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(errorMessage = e.message ?: "请检查填写内容") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "保存书库失败：${e.localizedMessage ?: "未知错误"}") }
            }
        }
    }

    private fun addCatalog(
        name: String,
        baseUrl: String,
        username: String,
        password: String,
        add: suspend (String, String, String, String) -> LibrarySourceConfig,
    ) {
        if (sourceMutationJob?.isActive == true) return
        sourceMutationJob = viewModelScope.launch {
            try {
                val config = withContext(Dispatchers.IO) { add(name, baseUrl, username, password) }
                _effects.tryEmit(CalibreEffect.SourceAdded(config.displayName))
                selectSource(config.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(errorMessage = e.message ?: "请检查填写内容") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "保存书库失败：${e.localizedMessage ?: "未知错误"}") }
            }
        }
    }

    private fun addOneDrive(intent: CalibreIntent.AddOneDriveSource) {
        if (sourceMutationJob?.isActive == true) return
        sourceMutationJob = viewModelScope.launch {
            try {
                val config = withContext(Dispatchers.IO) {
                    sources.addOneDrive(
                        name = intent.name,
                        rootPath = intent.rootPath,
                        sharedFolderId = intent.sharedFolderId,
                    )
                }
                _effects.tryEmit(CalibreEffect.SourceAdded(config.displayName))
                selectSource(config.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(errorMessage = e.message ?: "请检查填写内容") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "保存书库失败：${e.localizedMessage ?: "未知错误"}") }
            }
        }
    }

    private fun removeSource(id: String) {
        viewModelScope.launch {
            val wasActive = sources.activeId.value == id
            val removed = try {
                withContext(Dispatchers.IO) { sources.remove(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = "删除书库失败：${e.localizedMessage ?: "未知错误"}")
                }
                return@launch
            }
            if (!removed) return@launch
            syncSourceState()
            if (wasActive) {
                val gen = ++loadGeneration
                loadJob?.cancel()
                cancelLoadMore()
                filter = defaultFilter()
                updateIfCurrent(gen) {
                    it.copy(
                        books = persistentListOf(),
                        total = 0,
                        facets = CalibreFacetsUi(),
                        query = "",
                        selAuthor = null,
                        selSeries = null,
                        selTag = null,
                        selFormat = null,
                        sort = LibSort.TIMESTAMP,
                        descending = true,
                        loadingMore = false,
                        syncMessage = null,
                        errorMessage = null,
                    )
                }
                doRefresh(gen)
            }
        }
    }

    private fun beginOneDriveAuth() {
        if (authJob?.isActive == true) return
        authJob = viewModelScope.launch {
            _uiState.update { it.copy(auth = OneDriveAuthUi(requesting = true)) }
            try {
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
                _uiState.update { it.copy(auth = null, errorMessage = null) }
                syncSourceState()
                refresh()
            } catch (e: CancellationException) {
                _uiState.update { it.copy(auth = null) }
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        auth = null,
                        errorMessage = "OneDrive 授权失败：${e.localizedMessage ?: "请重试"}",
                    )
                }
            }
        }
    }

    private fun cancelOneDriveAuth() {
        authJob?.cancel()
        authJob = null
        _uiState.update { it.copy(auth = null) }
    }

    /** 封面：内存/磁盘缓存命中即返回；否则经当前来源的网关只读拉取。 */
    suspend fun loadCover(bookId: Long, coverPath: String?): ImageBitmap? {
        val sourceKey = sources.activeId.value ?: "default"
        covers.memoryGet(sourceKey, bookId)?.let { return it }
        return withContext(Dispatchers.IO) {
            covers.load(sourceKey, bookId, coverPath) {
                val runtime = sources.activeRuntime()
                if (runtime == null || sources.activeId.value != sourceKey) {
                    // 抛出而非返回 null：来源切换/不可用属于临时失败，不应记 missing
                    throw IllegalStateException("书库不可用")
                }
                runtime.gateway.cover(bookId, coverPath)
            }
        }
    }

    private fun openBookSheet(bookId: Long) {
        val state = _uiState.value
        val book = state.books.firstOrNull { it.id == bookId }
            ?: state.detailBook?.takeIf { it.id == bookId }
            ?: return
        _uiState.update {
            it.copy(
                sheetBookId = bookId,
                sheetFormat = defaultFormatFor(book),
                detailBook = book,
                shelfFormats = persistentListOf(),
                detailReading = null,
                sourceCandidates = persistentListOf(),
                sourceSearching = false,
                sourceSearched = false,
                errorMessage = null,
            )
        }
        refreshDetailShelf(bookId)
    }

    /** 从搜索结果等入口按 id 打开详情：当前列表没加载到这本书时从网关补取。 */
    private fun openBookById(bookId: Long) {
        val state = _uiState.value
        val cached = state.books.firstOrNull { it.id == bookId } ?: state.detailBook?.takeIf { it.id == bookId }
        if (cached != null) {
            openBookSheet(bookId)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loadingBookId = bookId, errorMessage = null) }
            try {
                val ui = withContext(Dispatchers.IO) {
                    val runtime = sources.activeRuntime() ?: throw IllegalStateException("尚未选择书库")
                    val book = runtime.gateway.findBook(bookId) ?: throw IllegalStateException("书籍不存在，请刷新书库")
                    toUiItem(book)
                }
                _uiState.update {
                    it.copy(
                        loadingBookId = null,
                        sheetBookId = bookId,
                        sheetFormat = defaultFormatFor(ui),
                        detailBook = ui,
                        shelfFormats = persistentListOf(),
                        detailReading = null,
                        errorMessage = null,
                    )
                }
                refreshDetailShelf(bookId)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(loadingBookId = null) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loadingBookId = null, errorMessage = e.localizedMessage ?: "无法打开书籍") }
            }
        }
    }

    /** 本地记住的默认格式优先，其次按 EPUB > MOBI > AZW3 > PDF > TXT 选择。 */
    private fun defaultFormatFor(book: CalibreBookUiItem): String? {
        val preferred = preferredFormats[book.id]
        if (preferred != null) {
            book.formatDetails.firstOrNull { it.format.equals(preferred, ignoreCase = true) }?.let { return it.format }
        }
        return CalibreBookLauncher.DEFAULT_PRIORITY.firstNotNullOfOrNull { priority ->
            book.formatDetails.firstOrNull { it.format.equals(priority, ignoreCase = true) }?.format
        } ?: book.formatDetails.firstOrNull()?.format
    }

    private fun resolveFormat(bookId: Long, format: String?): String? {
        val chosen = format?.takeIf { it.isNotBlank() }
            ?: (_uiState.value.detailBook ?: _uiState.value.books.firstOrNull { it.id == bookId })
                ?.let { defaultFormatFor(it) }
        if (chosen != null) preferredFormats[bookId] = chosen
        return chosen
    }

    /** 读取该书在本地书架的记录与阅读进度。 */
    private fun refreshDetailShelf(bookId: Long) {
        viewModelScope.launch {
            val sourceId = sources.activeId.value ?: return@launch
            val entries = shelfRepository.entries(sourceId, bookId).map { entry ->
                CalibreShelfFormatUi(
                    format = entry.format,
                    bookUrl = entry.bookUrl,
                    chapterTitle = entry.chapterTitle,
                    chapterIndex = entry.chapterIndex,
                    totalChapters = entry.totalChapters,
                    lastReadTime = entry.lastReadTime,
                )
            }
            val readingEntry = entries
                .filter { it.chapterIndex > 0 || !it.chapterTitle.isNullOrBlank() }
                .maxByOrNull { it.lastReadTime }
            val reading = readingEntry?.let {
                CalibreReadingUi(
                    format = it.format,
                    chapterTitle = it.chapterTitle,
                    chapterIndex = it.chapterIndex,
                    totalChapters = it.totalChapters,
                    lastReadTime = it.lastReadTime,
                )
            }
            if (_uiState.value.sheetBookId == bookId) {
                _uiState.update {
                    it.copy(
                        shelfFormats = entries.sortedBy { entry -> entry.format }.toImmutableList(),
                        detailReading = reading,
                    )
                }
            }
        }
    }

    private suspend fun prepareBook(bookId: Long, format: String?): Pair<String, String> {
        val chosen = resolveFormat(bookId, format) ?: throw IllegalStateException("该书没有可用格式")
        return withContext(Dispatchers.IO) {
            val sourceId = sources.activeId.value ?: throw IllegalStateException("尚未选择书库")
            val runtime = sources.activeRuntime() ?: throw IllegalStateException("尚未选择书库")
            val book = runtime.gateway.findBook(bookId) ?: throw IllegalStateException("书籍不存在，请刷新书库")
            val bookUrl = runtime.launcher.prepare(book, chosen)
            // 回写 Calibre 元数据（标签/作者/简介），修复本地导入后元数据缺失、无标签
            shelfRepository.applyMetadata(bookUrl, book)
            sourceId to bookUrl
        }
    }

    private fun handleBookFailure(e: Exception, prefix: String) {
        when (e) {
            is OneDriveAuthRequiredException -> {
                _uiState.update { it.copy(loadingBookId = null, errorMessage = "授权失效，请重新授权") }
                beginOneDriveAuth()
            }
            is SourceAuthRequiredException -> {
                _uiState.update { it.copy(loadingBookId = null, errorMessage = "认证失败，请检查来源的账号和密码") }
            }
            is LibrarySourceException -> {
                _uiState.update {
                    it.copy(loadingBookId = null, errorMessage = "$prefix：${e.localizedMessage ?: "下载失败"}")
                }
            }
            else -> {
                _uiState.update {
                    it.copy(loadingBookId = null, errorMessage = "$prefix：${e.localizedMessage ?: "下载或导入失败"}")
                }
            }
        }
    }

    private fun downloadAndRead(bookId: Long, format: String?) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadingBookId = bookId, errorMessage = null) }
            try {
                val chosen = resolveFormat(bookId, format) ?: throw IllegalStateException("该书没有可用格式")
                val (sourceId, bookUrl) = prepareBook(bookId, chosen)
                shelfRepository.saveLink(sourceId, bookId, chosen, bookUrl)
                _uiState.update {
                    it.copy(
                        loadingBookId = null,
                        sheetBookId = null,
                        sheetFormat = null,
                        detailBook = null,
                        shelfFormats = persistentListOf(),
                        detailReading = null,
                    )
                }
                _effects.tryEmit(CalibreEffect.OpenReader(bookUrl))
            } catch (e: CancellationException) {
                _uiState.update { it.copy(loadingBookId = null) }
                throw e
            } catch (e: Exception) {
                handleBookFailure(e, "无法打开书籍")
            }
        }
    }

    /** 只下载并加入本地书架，不自动打开阅读器。 */
    private fun addToShelf(bookId: Long, format: String?) {
        if (_uiState.value.loadingBookId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(loadingBookId = bookId, errorMessage = null) }
            try {
                val chosen = resolveFormat(bookId, format) ?: throw IllegalStateException("该书没有可用格式")
                val (sourceId, bookUrl) = prepareBook(bookId, chosen)
                shelfRepository.saveLink(sourceId, bookId, chosen, bookUrl)
                _uiState.update { it.copy(loadingBookId = null) }
                refreshDetailShelf(bookId)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(loadingBookId = null) }
                throw e
            } catch (e: Exception) {
                handleBookFailure(e, "加入书架失败")
            }
        }
    }

    private fun openShelfBook(bookId: Long, format: String?) {
        val chosen = format?.takeIf { it.isNotBlank() } ?: resolveFormat(bookId, null)
        val entry = _uiState.value.shelfFormats.firstOrNull { it.format.equals(chosen, ignoreCase = true) }
        if (entry != null) {
            _effects.tryEmit(CalibreEffect.OpenReader(entry.bookUrl))
        } else {
            downloadAndRead(bookId, chosen)
        }
    }

    private fun removeFromShelf(bookId: Long, format: String) {
        viewModelScope.launch {
            val sourceId = sources.activeId.value ?: return@launch
            shelfRepository.remove(sourceId, bookId, format)
            refreshDetailShelf(bookId)
        }
    }

    /** 换源：仅在 legado 网络书源中按书名搜索候选，搜到一批就更新一批。 */
    private fun findSource(bookId: Long) {
        val book = _uiState.value.detailBook ?: _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        val keyword = book.title.trim()
        if (keyword.isEmpty()) return
        sourceSearchJob?.cancel()
        sourceSearchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(sourceCandidates = persistentListOf(), sourceSearching = true, sourceSearched = false)
            }
            val collected = LinkedHashMap<String, CalibreSwitchCandidateUi>()
            val failure = runCatching {
                withContext(Dispatchers.IO) {
                    val request = BookSearchRequest(
                        keyword = keyword,
                        page = 1,
                        scope = BookSearchScope(""),
                        matchMode = MatchMode.DEFAULT,
                        concurrency = 6,
                        // 换源只搜网络书源，排除内置 Calibre 书库来源，避免每次换源都触发全量书库搜索
                        excludeCalibre = true,
                    )
                    searchBooks.execute(request, BookSearchControl()).collect { event ->
                        if (event is SearchRunEvent.Progress) {
                            var changed = false
                            event.upsertBooks.forEach { sb ->
                                if (sb.origin != CalibreSearchSource.URL && sb.origin.isNotBlank() &&
                                    collected.size < MAX_SOURCE_CANDIDATES &&
                                    collected.put(
                                        sb.bookUrl,
                                        CalibreSwitchCandidateUi(
                                            name = sb.name,
                                            author = sb.author,
                                            bookUrl = sb.bookUrl,
                                            origin = sb.origin,
                                            originName = sb.originName.ifBlank { sb.origin },
                                        ),
                                    ) == null
                                ) {
                                    changed = true
                                }
                            }
                            if (changed) {
                                val snapshot = collected.values.toList()
                                _uiState.update { it.copy(sourceCandidates = snapshot.toImmutableList()) }
                            }
                        }
                    }
                }
            }.exceptionOrNull()
            if (failure is CancellationException) throw failure
            _uiState.update {
                it.copy(
                    sourceSearching = false,
                    sourceSearched = true,
                    errorMessage = if (failure != null && collected.isEmpty()) {
                        "换源搜索失败：${failure.localizedMessage ?: "请稍后重试"}"
                    } else {
                        it.errorMessage
                    },
                )
            }
        }
    }

    private fun refresh() {
        val gen = ++loadGeneration
        loadJob?.cancel()
        cancelLoadMore()
        loadJob = viewModelScope.launch { doRefresh(gen) }
    }

    private suspend fun doRefresh(gen: Int) {
        updateIfCurrent(gen) { it.copy(refreshing = true, loadingMore = false, errorMessage = null) }
        try {
            val runtime = withContext(Dispatchers.IO) { sources.activeRuntime() }
            if (runtime == null) {
                updateIfCurrent(gen) { it.copy(refreshing = false, loading = false) }
                return
            }
            // 快照先行：先恢复磁盘 / 内存里的旧快照并立即出首屏，再后台刷新
            val hasSnapshot = withContext(Dispatchers.IO) {
                runCatching { runtime.gateway.restoreSnapshot() || runtime.gateway.isReady() }.getOrDefault(false)
            }
            if (hasSnapshot) {
                val cachedPage = runCatching {
                    withContext(Dispatchers.IO) { runtime.gateway.books(filter.copy(offset = 0)) }
                }.getOrNull()
                if (cachedPage != null) {
                    updateIfCurrent(gen) {
                        it.copy(
                            books = cachedPage.books.map(::toUiItem).toImmutableList(),
                            total = cachedPage.total,
                            facets = cachedPage.facets.toUi(),
                            loading = false,
                        )
                    }
                }
            }
            val result = withContext(Dispatchers.IO) { runtime.gateway.refresh() }
            if (result.updated) covers.clearMissing()
            val message = when {
                result.error != null -> if (result.usedCachedSnapshot) {
                    "使用上次同步的书库：${result.error}"
                } else {
                    "同步失败：${result.error}"
                }
                result.updated -> if (result.truncated) {
                    "已同步 ${result.bookCount} 本书（目录超过上限，结果可能不完整）"
                } else {
                    "已同步 ${result.bookCount} 本书"
                }
                // 快照未变化时静默结束，不打断浏览
                hasSnapshot -> null
                else -> "书库已是最新"
            }
            if (message != null) {
                updateIfCurrent(gen) { it.copy(syncMessage = message) }
            }
            if (result.updated || !hasSnapshot) {
                val page = withContext(Dispatchers.IO) { runtime.gateway.books(filter.copy(offset = 0)) }
                updateIfCurrent(gen) {
                    it.copy(
                        books = page.books.map(::toUiItem).toImmutableList(),
                        total = page.total,
                        facets = page.facets.toUi(),
                        loading = false,
                        refreshing = false,
                    )
                }
            } else {
                updateIfCurrent(gen) { it.copy(loading = false, refreshing = false) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OneDriveAuthRequiredException) {
            updateIfCurrent(gen) {
                it.copy(refreshing = false, loading = false, errorMessage = "OneDrive 尚未授权或授权已失效")
            }
            if (gen == loadGeneration) beginOneDriveAuth()
        } catch (e: SourceAuthRequiredException) {
            updateIfCurrent(gen) {
                it.copy(refreshing = false, loading = false, errorMessage = "认证失败，请检查来源的账号和密码")
            }
        } catch (e: Exception) {
            updateIfCurrent(gen) {
                it.copy(refreshing = false, loading = false, errorMessage = e.localizedMessage ?: "同步失败")
            }
        }
    }

    /** 搜索输入去抖：立即作废在途结果（gen 递增），停顿 300ms 后才查首屏。 */
    private fun scheduleQueryLoad() {
        val gen = ++loadGeneration
        loadJob?.cancel()
        loadJob = null
        cancelLoadMore()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(QUERY_DEBOUNCE_MS)
            if (gen != loadGeneration) return@launch
            loadJob = launchFirstPage(gen)
        }
    }

    private fun loadFirstPage() {
        searchJob?.cancel()
        searchJob = null
        val gen = ++loadGeneration
        loadJob?.cancel()
        cancelLoadMore()
        loadJob = launchFirstPage(gen)
    }

    private fun launchFirstPage(gen: Int): Job = viewModelScope.launch {
        updateIfCurrent(gen) { it.copy(loading = true, loadingMore = false, errorMessage = null) }
        try {
            val page = withContext(Dispatchers.IO) {
                val runtime = sources.activeRuntime() ?: return@withContext null
                runtime.gateway.books(filter.copy(offset = 0))
            }
            if (page == null) {
                updateIfCurrent(gen) { it.copy(loading = false, loadingMore = false) }
                return@launch
            }
            updateIfCurrent(gen) {
                it.copy(
                    books = page.books.map(::toUiItem).toImmutableList(),
                    total = page.total,
                    facets = page.facets.toUi(),
                    loading = false,
                    loadingMore = false,
                    refreshing = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OneDriveAuthRequiredException) {
            updateIfCurrent(gen) { it.copy(loading = false, loadingMore = false, refreshing = false) }
            if (gen == loadGeneration) beginOneDriveAuth()
        } catch (e: SourceAuthRequiredException) {
            updateIfCurrent(gen) {
                it.copy(
                    loading = false,
                    loadingMore = false,
                    refreshing = false,
                    errorMessage = "认证失败，请检查来源的账号和密码",
                )
            }
        } catch (e: Exception) {
            updateIfCurrent(gen) {
                it.copy(loading = false, loadingMore = false, refreshing = false, errorMessage = e.localizedMessage)
            }
        }
    }

    private fun loadMore() {
        // 只对 loadingMore 做原子抢占，避免整表 equals 比较与重复 append
        if (!loadingMoreClaim.compareAndSet(false, true)) return
        val state = _uiState.value
        if (state.loading || state.loadingMore || state.books.size >= state.total) {
            loadingMoreClaim.set(false)
            return
        }
        val gen = loadGeneration
        val offset = state.books.size
        _uiState.update { it.copy(loadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    val runtime = sources.activeRuntime() ?: return@withContext null
                    runtime.gateway.books(filter.copy(offset = offset))
                }
                if (page == null) {
                    updateIfCurrent(gen) { it.copy(loadingMore = false) }
                    return@launch
                }
                updateIfCurrent(gen) { current ->
                    val existingIds = current.books.mapTo(HashSet()) { it.id }
                    val appended = page.books.map(::toUiItem).filter { it.id !in existingIds }
                    current.copy(
                        books = (current.books + appended).toImmutableList(),
                        total = page.total,
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OneDriveAuthRequiredException) {
                updateIfCurrent(gen) { it.copy(loadingMore = false) }
                if (gen == loadGeneration) beginOneDriveAuth()
            } catch (e: SourceAuthRequiredException) {
                updateIfCurrent(gen) { it.copy(loadingMore = false, errorMessage = "认证失败，请检查来源的账号和密码") }
            } catch (e: Exception) {
                updateIfCurrent(gen) { it.copy(loadingMore = false, errorMessage = e.localizedMessage) }
            } finally {
                // 被作废的分页已由入口复位；仅同代次内才释放抢占标记，避免覆盖新分页
                if (gen == loadGeneration) {
                    loadingMoreClaim.set(false)
                    _uiState.update { it.copy(loadingMore = false) }
                }
            }
        }
    }

    /** 作废在途分页：取消协程、释放抢占标记并立即复位 loadingMore，避免底部转圈卡死。 */
    private fun cancelLoadMore() {
        loadMoreJob?.cancel()
        loadMoreJob = null
        loadingMoreClaim.set(false)
        _uiState.update { it.copy(loadingMore = false) }
    }

    private suspend fun syncSourceState() {
        val list = sources.sources.value
        val activeId = sources.activeId.value
        val authorized = runCatching {
            withContext(Dispatchers.IO) { authorizer.isAuthorized() }
        }.getOrDefault(false)
        _uiState.update { state ->
            state.copy(
                sources = list.toSourceUi(activeId),
                activeSourceName = list.firstOrNull { it.id == activeId }?.displayName,
                activeSourceId = activeId,
                oneDriveAuthorized = authorized,
            )
        }
    }

    /** 来源列表变化时只刷新列表投影，保留当前 activeSourceId（切换与刷新仍由 selectSource 驱动）。 */
    private fun updateSourceList(list: List<LibrarySourceConfig>) {
        _uiState.update { state ->
            val activeId = state.activeSourceId
            state.copy(
                sources = list.toSourceUi(activeId),
                activeSourceName = list.firstOrNull { it.id == activeId }?.displayName ?: state.activeSourceName,
            )
        }
    }

    private fun List<LibrarySourceConfig>.toSourceUi(activeId: String?): ImmutableList<LibrarySourceUi> =
        map { config ->
            LibrarySourceUi(
                id = config.id,
                displayName = config.displayName,
                typeLabel = config.type.displayLabel(),
                isActive = config.id == activeId,
            )
        }.toImmutableList()

    private fun updateIfCurrent(gen: Int, transform: (CalibreUiState) -> CalibreUiState) {
        if (gen == loadGeneration) _uiState.update(transform)
    }
}

private fun LibrarySourceType.displayLabel(): String = when (this) {
    LibrarySourceType.ONEDRIVE -> "OneDrive"
    LibrarySourceType.WEBDAV -> "WebDAV / Nextcloud"
    LibrarySourceType.CONTENT_SERVER -> "Calibre Content Server"
    LibrarySourceType.OPDS -> "OPDS"
}

private fun defaultFilter(): LibFilter =
    LibFilter(sort = LibSort.TIMESTAMP, descending = true, limit = PAGE_SIZE)

private fun toUiItem(book: CalibreBook): CalibreBookUiItem = CalibreBookUiItem(
    id = book.id,
    title = book.title,
    author = book.authors.joinToString("、"),
    series = book.series,
    seriesIndex = book.seriesIndex,
    tags = book.tags.joinToString("、"),
    rating = book.rating,
    hasCover = book.hasCover,
    coverPath = book.coverPath,
    intro = book.intro,
    publisher = book.publisher,
    languages = book.languages.toImmutableList(),
    year = book.timestamp.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) },
    tagList = book.tags.toImmutableList(),
    formats = book.formats.map { it.format }.toImmutableList(),
    formatDetails = book.formats.map { CalibreFormatUi(it.format, it.name, it.size) }.toImmutableList(),
)

private fun LibFacets.toUi(): CalibreFacetsUi = CalibreFacetsUi(
    authors = authors.toImmutableList(),
    series = series.toImmutableList(),
    tags = tags.toImmutableList(),
    publishers = publishers.toImmutableList(),
    formats = formats.toImmutableList(),
    languages = languages.toImmutableList(),
)
