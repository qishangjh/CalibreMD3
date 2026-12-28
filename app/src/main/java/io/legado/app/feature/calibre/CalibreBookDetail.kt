package io.legado.app.feature.calibre

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.topbar.GlassSmallTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.collections.immutable.ImmutableList

/**
 * 统一的只读元数据页（对齐 CaliMob 的 Book detail / Metadata details 信息结构）：
 * 封面 → 标题/作者/评分 → 快捷动作（已在书架 / 阅读记录 / 换源 / 格式）→ 阅读记录
 * → 元数据卡 → 标签（点击跳筛选）→ 简介 → 版本选择 → 底部主按钮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibreBookDetailScreen(
    book: CalibreBookUiItem,
    selectedFormat: String?,
    loading: Boolean,
    errorMessage: String?,
    sourceKey: String,
    shelfFormats: ImmutableList<CalibreShelfFormatUi>,
    detailReading: CalibreReadingUi?,
    sourceCandidates: ImmutableList<CalibreSwitchCandidateUi>,
    sourceSearching: Boolean,
    sourceSearched: Boolean,
    onBack: () -> Unit,
    onSelectFormat: (String) -> Unit,
    onDownloadAndRead: () -> Unit,
    onAddToShelf: (String?) -> Unit,
    onOpenShelf: (String?) -> Unit,
    onRemoveFromShelf: (String) -> Unit,
    onFindSource: (Long) -> Unit,
    onOpenLegadoBook: (CalibreSwitchCandidateUi) -> Unit,
    onTagClick: (String) -> Unit,
    loadCover: suspend (Long, String?) -> ImageBitmap?,
) {
    var coverReloadKey by rememberSaveable(book.id) { mutableStateOf(0) }
    val coverState by rememberCoverState(book.id, book.coverPath, sourceKey, loadCover, coverReloadKey)
    var expandedIntro by rememberSaveable(book.id) { mutableStateOf(false) }
    var showFormatSheet by rememberSaveable(book.id) { mutableStateOf(false) }
    var showShelfSheet by rememberSaveable(book.id) { mutableStateOf(false) }
    var showRecordSheet by rememberSaveable(book.id) { mutableStateOf(false) }
    var showSourceSheet by rememberSaveable(book.id) { mutableStateOf(false) }

    val selectedInShelf = shelfFormats.any { it.format.equals(selectedFormat, ignoreCase = true) }
    val anyInShelf = shelfFormats.isNotEmpty()

    // 移除最后一个“已在书架”的格式后，自动关闭书架弹层，避免停留在空列表
    LaunchedEffect(shelfFormats.isEmpty()) {
        if (shelfFormats.isEmpty()) showShelfSheet = false
    }

    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AppScaffold(
                topBar = {
                    GlassSmallTopAppBar(
                        title = stringResource(R.string.calibre_detail_title),
                        navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                    )
                },
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp),
                    ) {
                        Spacer(Modifier.height(16.dp))

                        // 封面 + 基础信息
                        Row(verticalAlignment = Alignment.Top) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                shadowElevation = 8.dp,
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .width(104.dp)
                                    .aspectRatio(0.68f),
                            ) {
                                val cover = coverState
                                val coverFailed = cover is CalibreCoverUiState.Error
                                val coverRetryLabel = stringResource(R.string.calibre_a11y_cover_retry_action)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .then(
                                            if (coverFailed) {
                                                Modifier.clickable(
                                                    onClickLabel = coverRetryLabel,
                                                    role = Role.Button,
                                                ) { coverReloadKey += 1 }
                                            } else {
                                                Modifier
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (cover is CalibreCoverUiState.Success) {
                                        Image(
                                            bitmap = cover.bitmap,
                                            contentDescription = stringResource(R.string.calibre_cover_desc, book.title),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.matchParentSize(),
                                        )
                                    } else {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                text = book.title.take(1),
                                                style = MaterialTheme.typography.headlineMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.clearAndSetSemantics {},
                                            )
                                            if (coverFailed) {
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    text = stringResource(R.string.calibre_cover_retry),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (book.author.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = book.author,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (book.rating > 0) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = ratingStars(book.rating),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "${book.rating}/5",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (anyInShelf) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                        },
                                    ) {
                                        Text(
                                            text = if (anyInShelf) stringResource(R.string.calibre_in_shelf) else stringResource(R.string.calibre_not_in_shelf),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (anyInShelf) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // 快捷动作
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickAction(
                                icon = Icons.Default.BookmarkAdd,
                                label = if (anyInShelf) stringResource(R.string.calibre_in_shelf) else stringResource(R.string.calibre_add_to_shelf),
                                modifier = Modifier.weight(1f),
                                enabled = anyInShelf || selectedFormat != null,
                                disabledStateRes = R.string.calibre_a11y_disabled_no_format,
                                onClick = {
                                    if (anyInShelf) showShelfSheet = true else onAddToShelf(selectedFormat)
                                },
                            )
                            QuickAction(
                                icon = Icons.Default.Timeline,
                                label = stringResource(R.string.calibre_reading_history),
                                modifier = Modifier.weight(1f),
                                onClick = { showRecordSheet = true },
                            )
                            QuickAction(
                                icon = Icons.Default.Shuffle,
                                label = stringResource(R.string.calibre_find_source),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showSourceSheet = true
                                    onFindSource(book.id)
                                },
                            )
                            QuickAction(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = stringResource(R.string.calibre_format),
                                modifier = Modifier.weight(1f),
                                onClick = { showFormatSheet = true },
                                caption = selectedFormat,
                            )
                        }

                        // 阅读记录卡
                        Spacer(Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    if (detailReading != null) onOpenShelf(detailReading.format) else showRecordSheet = true
                                },
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = stringResource(R.string.calibre_reading_history),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    detailReading?.format?.let { fmt ->
                                        Text(
                                            text = fmt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (detailReading != null) {
                                    val progress = (detailReading.percent / 100f).coerceIn(0f, 1f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(progress.takeIf { it > 0f } ?: 0.02f)
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(MaterialTheme.colorScheme.primary),
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    val chapterProgress = if (detailReading.totalChapters > 0) {
                                        stringResource(
                                            R.string.calibre_chapter_progress_suffix,
                                            detailReading.chapterIndex + 1,
                                            detailReading.totalChapters,
                                        )
                                    } else {
                                        ""
                                    }
                                    val chapterText = buildString {
                                        append("${detailReading.percent}%")
                                        append(chapterProgress)
                                        detailReading.chapterTitle?.takeIf { it.isNotBlank() }?.let {
                                            append(" · $it")
                                        }
                                    }
                                    Text(
                                        text = chapterText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (detailReading.lastReadTime > 0) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.calibre_last_read, formatTime(detailReading.lastReadTime)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = if (anyInShelf) {
                                            stringResource(R.string.calibre_no_reading_tap)
                                        } else {
                                            stringResource(R.string.calibre_add_shelf_to_track)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // 元数据卡
                        val seriesText = book.series?.let { series ->
                            if (book.seriesIndex > 0) "$series  #${formatIndex(book.seriesIndex)}" else series
                        }
                        val metaSeries = stringResource(R.string.calibre_meta_series)
                        val metaPublisher = stringResource(R.string.calibre_meta_publisher)
                        val metaLanguage = stringResource(R.string.calibre_meta_language)
                        val metaYear = stringResource(R.string.calibre_meta_year)
                        val metaFormats = stringResource(R.string.calibre_meta_formats)
                        val listSeparator = stringResource(R.string.calibre_list_separator)
                        val metaRows = buildList {
                            seriesText?.let { add(metaSeries to it) }
                            book.publisher?.takeIf { it.isNotBlank() }?.let { add(metaPublisher to it) }
                            book.languages.joinToString(listSeparator).takeIf { it.isNotBlank() }?.let { add(metaLanguage to it) }
                            book.year?.let { add(metaYear to it) }
                            book.formats.joinToString(" / ").takeIf { it.isNotBlank() }?.let { add(metaFormats to it) }
                        }
                        if (metaRows.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                    metaRows.forEachIndexed { index, (label, value) ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                            )
                                        }
                                        MetaRow(label = label, value = value)
                                    }
                                }
                            }
                        }

                        // 标签
                        if (book.tagList.isNotEmpty()) {
                            Spacer(Modifier.height(18.dp))
                            DetailSectionTitle(stringResource(R.string.calibre_section_tags))
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                book.tagList.forEach { tag ->
                                    AssistChip(
                                        onClick = { onTagClick(tag) },
                                        label = { Text(tag) },
                                        modifier = Modifier.semantics { role = Role.Button },
                                    )
                                }
                            }
                        }

                        // 简介
                        if (book.intro.isNotBlank()) {
                            Spacer(Modifier.height(14.dp))
                            DetailSectionTitle(stringResource(R.string.calibre_section_intro))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = book.intro,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                                maxLines = if (expandedIntro) Int.MAX_VALUE else 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (book.intro.length > 120 || book.intro.count { it == '\n' } > 4) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    TextButton(onClick = { expandedIntro = !expandedIntro }) {
                                        Text(if (expandedIntro) stringResource(R.string.calibre_collapse) else stringResource(R.string.calibre_expand))
                                    }
                                }
                            }
                        }

                        // 选择版本
                        Spacer(Modifier.height(14.dp))
                        DetailSectionTitle(stringResource(R.string.calibre_section_versions))
                        Spacer(Modifier.height(8.dp))
                        book.formatDetails.forEach { format ->
                            val selected = selectedFormat.equals(format.format, ignoreCase = true)
                            val isSelected = selected
                            val inShelf = shelfFormats.any { it.format.equals(format.format, ignoreCase = true) }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(role = Role.RadioButton) { onSelectFormat(format.format) }
                                    .semantics { this.selected = isSelected },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selected,
                                        onClick = { onSelectFormat(format.format) },
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = format.format,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = formatSizeText(format.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (inShelf) {
                                        Text(
                                            text = stringResource(R.string.calibre_in_shelf),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }

                    // 底部主按钮
                    HorizontalDivider()
                    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                        ) {
                            if (!errorMessage.isNullOrBlank()) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                            if (selectedFormat == null) {
                                Text(
                                    text = stringResource(R.string.calibre_no_format),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                            val buttonDisabledState = when {
                                selectedFormat == null -> stringResource(R.string.calibre_a11y_disabled_no_format)
                                loading -> stringResource(R.string.calibre_downloading)
                                else -> null
                            }
                            Button(
                                onClick = {
                                    if (selectedInShelf) onOpenShelf(selectedFormat) else onDownloadAndRead()
                                },
                                enabled = !loading && selectedFormat != null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .semantics {
                                        if (buttonDisabledState != null) stateDescription = buttonDisabledState
                                    },
                            ) {
                                if (loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                val label = when {
                                    selectedFormat == null -> stringResource(R.string.calibre_no_format)
                                    loading -> stringResource(R.string.calibre_downloading)
                                    selectedInShelf -> stringResource(R.string.calibre_continue_reading)
                                    else -> stringResource(R.string.calibre_download_and_read)
                                }
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFormatSheet) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showFormatSheet = false },
            title = stringResource(R.string.calibre_choose_format),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                book.formatDetails.forEach { format ->
                    val selected = selectedFormat.equals(format.format, ignoreCase = true)
                    val isSelected = selected
                    val inShelf = shelfFormats.any { it.format.equals(format.format, ignoreCase = true) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable(role = Role.RadioButton) {
                                onSelectFormat(format.format)
                                showFormatSheet = false
                            }
                            .semantics { this.selected = isSelected }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = {
                                onSelectFormat(format.format)
                                showFormatSheet = false
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(format.format, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = formatSizeText(format.size) + if (inShelf) stringResource(R.string.calibre_in_shelf_suffix) else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showShelfSheet) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showShelfSheet = false },
            title = stringResource(R.string.calibre_in_shelf),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                shelfFormats.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.format, style = MaterialTheme.typography.bodyLarge)
                            val remember = entry.chapterTitle?.takeIf { it.isNotBlank() }
                            Text(
                                text = remember ?: stringResource(R.string.calibre_not_started),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = {
                            showShelfSheet = false
                            onOpenShelf(entry.format)
                        }) { Text(stringResource(R.string.calibre_continue_reading)) }
                        TextButton(onClick = { onRemoveFromShelf(entry.format) }) { Text(stringResource(R.string.calibre_remove)) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.calibre_remove_shelf_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showRecordSheet) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showRecordSheet = false },
            title = stringResource(R.string.calibre_reading_history),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                val reading = detailReading
                if (reading == null) {
                    Text(
                        text = if (anyInShelf) stringResource(R.string.calibre_no_reading) else stringResource(R.string.calibre_add_shelf_to_track),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val recordProgress = if (reading.totalChapters > 0) {
                        stringResource(
                            R.string.calibre_chapter_progress_suffix,
                            reading.chapterIndex + 1,
                            reading.totalChapters,
                        )
                    } else {
                        ""
                    }
                    Text(
                        text = "${reading.format} · ${reading.percent}%" + recordProgress,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    reading.chapterTitle?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (reading.lastReadTime > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.calibre_last_read, formatTime(reading.lastReadTime)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            showRecordSheet = false
                            onOpenShelf(reading.format)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.calibre_continue_reading)) }
                }
            }
        }
    }

    if (showSourceSheet) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showSourceSheet = false },
            title = stringResource(R.string.calibre_find_source_title),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
            ) {
                when {
                    sourceSearching -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(R.string.calibre_find_source_searching, book.title),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    sourceCandidates.isEmpty() && sourceSearched -> {
                        Text(
                            text = stringResource(R.string.calibre_find_source_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        sourceCandidates.forEach { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clickable(role = Role.Button) {
                                        showSourceSheet = false
                                        onOpenLegadoBook(candidate)
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        candidate.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOf(candidate.author, candidate.originName)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    enabled: Boolean = true,
    @StringRes disabledStateRes: Int? = null,
    onClick: () -> Unit,
) {
    val disabledState = disabledStateRes?.let { stringResource(it) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .minimumInteractiveComponentSize()
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics {
                        role = Role.Button
                        disabled()
                        if (disabledState != null) stateDescription = disabledState
                    }
                },
            ),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val contentColor = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            }
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = contentColor)
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, color = contentColor)
            if (!caption.isNullOrBlank()) {
                Text(
                    caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DetailSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun ratingStars(rating: Int): String {
    val filled = rating.coerceIn(0, 5)
    return "★".repeat(filled) + "☆".repeat(5 - filled)
}

private fun formatIndex(index: Double): String =
    if (index % 1.0 == 0.0) index.toLong().toString() else String.format(Locale.US, "%.1f", index)

private fun formatSizeText(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatTime(time: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(time))
