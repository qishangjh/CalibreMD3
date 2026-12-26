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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.topbar.GlassSmallTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import java.util.Locale

/**
 * 只读书籍元数据页（对齐 CaliMob 的 Book detail / Metadata details 信息结构）：
 * 封面 → 标题/作者/评分 → 元数据卡（系列、出版社、语言、年份、格式）→ 标签（可点击跳转筛选）
 * → 简介（可展开）→ 版本选择（格式、大小）→ 底部「下载并加入书架」。不含任何编辑 / 回写入口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibreBookDetailScreen(
    book: CalibreBookUiItem,
    selectedFormat: String?,
    loading: Boolean,
    errorMessage: String?,
    sourceKey: String,
    onBack: () -> Unit,
    onSelectFormat: (String) -> Unit,
    onDownloadAndRead: () -> Unit,
    onTagClick: (String) -> Unit,
    loadCover: suspend (Long) -> ImageBitmap?,
) {
    val cover by produceState<ImageBitmap?>(initialValue = null, book.id, sourceKey) {
        value = loadCover(book.id)
    }
    var expandedIntro by rememberSaveable(book.id) { mutableStateOf(false) }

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

                        // 封面
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                shadowElevation = 8.dp,
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .width(128.dp)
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
                                            style = MaterialTheme.typography.headlineLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(18.dp))
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (book.author.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = book.author,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (book.rating > 0) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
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

                        Spacer(Modifier.height(18.dp))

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
                            Spacer(Modifier.height(18.dp))
                        }

                        // 标签（点击跳转到该书库的标签筛选）
                        if (book.tagList.isNotEmpty()) {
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
                            Spacer(Modifier.height(10.dp))
                        }

                        // 简介
                        if (book.intro.isNotBlank()) {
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
                            Spacer(Modifier.height(10.dp))
                        }

                        // 版本选择
                        DetailSectionTitle("选择版本")
                        Spacer(Modifier.height(8.dp))
                        book.formatDetails.forEach { format ->
                            val selected = selectedFormat.equals(format.format, ignoreCase = true)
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
                            Button(
                                onClick = onDownloadAndRead,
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
                                Text(if (loading) "下载中…" else "下载并加入书架")
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "只读：仅从云端下载到本地并加入书架，不修改、不回写云端任何内容。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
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
