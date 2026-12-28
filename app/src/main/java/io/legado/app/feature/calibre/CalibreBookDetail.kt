package io.legado.app.feature.calibre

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val cover by produceState<ImageBitmap?>(initialValue = null, book.id, book.coverPath, sourceKey) {
        value = loadCover(book.id, book.coverPath)
    }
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
                        title = "书籍详情",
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
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val bitmap = cover
                                    if (bitmap != null) {
                                        Image(
                                            bitmap = bitmap,
                                            contentDescription = "《${book.title}》封面",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.matchParentSize(),
                                        )
                                    } else {
                                        Text(
                                            text = book.title.take(1),
                                            style = MaterialTheme.typography.headlineMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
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
                                            text = if (anyInShelf) "已在书架" else "未加入",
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
                                label = if (anyInShelf) "已在书架" else "加入书架",
                                modifier = Modifier.weight(1f),
                                enabled = anyInShelf || selectedFormat != null,
                                onClick = {
                                    if (anyInShelf) showShelfSheet = true else onAddToShelf(selectedFormat)
                                },
                            )
                            QuickAction(
                                icon = Icons.Default.Timeline,
                                label = "阅读记录",
                                modifier = Modifier.weight(1f),
                                onClick = { showRecordSheet = true },
                            )
                            QuickAction(
                                icon = Icons.Default.Shuffle,
                                label = "换源",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    showSourceSheet = true
                                    onFindSource(book.id)
                                },
                            )
                            QuickAction(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = "格式",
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
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (detailReading != null) onOpenShelf(detailReading.format) else showRecordSheet = true
                                },
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "阅读记录",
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
                                    val chapterText = buildString {
                                        append("${detailReading.percent}%")
                                        if (detailReading.totalChapters > 0) {
                                            append(" · 第 ${detailReading.chapterIndex + 1}/${detailReading.totalChapters} 章")
                                        }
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
                                            text = "上次阅读 ${formatTime(detailReading.lastReadTime)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = if (anyInShelf) "暂无阅读记录，点此继续阅读" else "加入书架后可记录阅读进度",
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
                        val metaRows = buildList {
                            seriesText?.let { add("系列" to it) }
                            book.publisher?.takeIf { it.isNotBlank() }?.let { add("出版社" to it) }
                            book.languages.joinToString("、").takeIf { it.isNotBlank() }?.let { add("语言" to it) }
                            book.year?.let { add("年份" to it) }
                            book.formats.joinToString(" / ").takeIf { it.isNotBlank() }?.let { add("格式" to it) }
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
                            DetailSectionTitle("标签")
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                book.tagList.forEach { tag ->
                                    AssistChip(
                                        onClick = { onTagClick(tag) },
                                        label = { Text(tag) },
                                    )
                                }
                            }
                        }

                        // 简介
                        if (book.intro.isNotBlank()) {
                            Spacer(Modifier.height(14.dp))
                            DetailSectionTitle("简介")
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
                                        Text(if (expandedIntro) "收起" else "展开全部")
                                    }
                                }
                            }
                        }

                        // 选择版本
                        Spacer(Modifier.height(14.dp))
                        DetailSectionTitle("选择版本")
                        Spacer(Modifier.height(8.dp))
                        book.formatDetails.forEach { format ->
                            val selected = selectedFormat.equals(format.format, ignoreCase = true)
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
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectFormat(format.format) },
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
                                            text = "已在书架",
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
                                    text = "无可用格式",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                            Button(
                                onClick = {
                                    if (selectedInShelf) onOpenShelf(selectedFormat) else onDownloadAndRead()
                                },
                                enabled = !loading && selectedFormat != null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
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
                                    selectedFormat == null -> "无可用格式"
                                    loading -> "下载中…"
                                    selectedInShelf -> "继续阅读"
                                    else -> "下载并阅读"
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
            title = "选择格式",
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
                    val inShelf = shelfFormats.any { it.format.equals(format.format, ignoreCase = true) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectFormat(format.format)
                                showFormatSheet = false
                            }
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
                                text = formatSizeText(format.size) + if (inShelf) " · 已在书架" else "",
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
            title = "已在书架",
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
                                text = remember ?: "尚未开始阅读",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = {
                            showShelfSheet = false
                            onOpenShelf(entry.format)
                        }) { Text("继续阅读") }
                        TextButton(onClick = { onRemoveFromShelf(entry.format) }) { Text("移除") }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "移除只删除本地书架记录，不影响云端书库。",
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
            title = "阅读记录",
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
                        text = if (anyInShelf) "暂无阅读记录" else "加入书架后可记录阅读进度",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "${reading.format} · ${reading.percent}%" +
                            if (reading.totalChapters > 0) " · 第 ${reading.chapterIndex + 1}/${reading.totalChapters} 章" else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    reading.chapterTitle?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (reading.lastReadTime > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "上次阅读 ${formatTime(reading.lastReadTime)}",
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
                    ) { Text("继续阅读") }
                }
            }
        }
    }

    if (showSourceSheet) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showSourceSheet = false },
            title = "换源 · 书源",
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
                            Text("正在书源中搜索「${book.title}」…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    sourceCandidates.isEmpty() && sourceSearched -> {
                        Text(
                            text = "未在已启用的书源中找到同名书籍",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        sourceCandidates.forEach { candidate ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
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
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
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
            Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = contentColor)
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
