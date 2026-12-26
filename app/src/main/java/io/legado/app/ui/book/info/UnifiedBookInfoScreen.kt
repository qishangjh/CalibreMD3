package io.legado.app.ui.book.info

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.BookGroup
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.image.cover.BookCoverImage
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.topbar.GlassSmallTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarActionMenu
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.ui.widget.components.changeSource.ChangeSourceSheet
import io.legado.app.ui.widget.components.conflict.BookshelfConflictSheet
import io.legado.app.utils.HtmlFormatter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale

/**
 * 统一书籍详情页（书架书籍 / 书源书籍 / 搜索结果候选共用）：
 * 封面 + 标题/作者/来源 → 快捷动作（已在书架 / 阅读记录 / 换源 / 格式）→ 阅读记录
 * → 元数据卡 → 标签 → 简介 → 底部「阅读」。
 * 行为仍由原有 BookInfoViewModel 的 intent 驱动，换源只走 legado 书源。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun UnifiedBookInfoScreen(
    state: BookInfoUiState,
    groups: ImmutableList<BookGroup>,
    onIntent: (BookInfoIntent) -> Unit,
    onBack: () -> Unit,
    onOpenExplore: (title: String, url: String) -> Unit = { _, _ -> },
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    sharedCoverKey: String? = null,
) {
    val book = state.book
    var expandedIntro by rememberSaveable(book?.bookUrl) { mutableStateOf(false) }
    var showFormatSheet by rememberSaveable(book?.bookUrl) { mutableStateOf(false) }

    if (state.privateLocked) {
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
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("这是私密书籍", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "验证身份后才能查看详情",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onIntent(BookInfoIntent.RequestPrivateUnlock) }) {
                    Text("验证后查看")
                }
            }
        }
    } else {
        AppScaffold(
            topBar = {
                GlassSmallTopAppBar(
                    title = "书籍详情",
                    navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                    actions = {
                        if (state.inBookshelf) {
                            TopBarActionButton(
                                onClick = {
                                    onIntent(BookInfoIntent.MenuAction(BookInfoMenuAction.Edit))
                                },
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit),
                            )
                        }
                        TopBarActionButton(
                            onClick = {
                                onIntent(BookInfoIntent.MenuAction(BookInfoMenuAction.Share))
                            },
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.share),
                        )
                        TopBarActionMenu(
                            groups = unifiedOverflowGroups(state),
                            onAction = { id ->
                                val action = runCatching {
                                    BookInfoMenuAction.valueOf(id.removePrefix("unified:"))
                                }.getOrNull()
                                if (action != null) {
                                    onIntent(BookInfoIntent.MenuAction(action))
                                }
                            },
                        )
                    },
                )
            },
        ) { padding ->
            if (book == null) {
                Box(modifier = Modifier.fillMaxSize())
            } else {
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
                                    .aspectRatio(0.68f)
                                    .clickable { onIntent(BookInfoIntent.CoverClick) },
                            ) {
                                BookCoverImage(
                                    name = book.name,
                                    author = book.author,
                                    path = book.coverPath,
                                    sourceOrigin = book.origin,
                                    bookUrl = book.bookUrl,
                                    preferCache = book.isLocal,
                                    modifier = Modifier.fillMaxSize(),
                                    sharedCoverKey = sharedCoverKey,
                                    sharedTransitionScope = sharedTransitionScope,
                                    animatedVisibilityScope = animatedVisibilityScope,
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = book.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable {
                                        onIntent(BookInfoIntent.BookNameClick(false))
                                    },
                                )
                                if (book.author.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = book.author + if (book.realAuthor.isNotBlank() && book.realAuthor != book.author) {
                                            "（${book.realAuthor}）"
                                        } else {
                                            ""
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clickable {
                                            onIntent(BookInfoIntent.AuthorClick(false, book.author))
                                        },
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (state.inBookshelf) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                        },
                                    ) {
                                        Text(
                                            text = if (state.inBookshelf) "已在书架" else "未加入",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (state.inBookshelf) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = book.originName.ifBlank { book.origin },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // 快捷动作
                        val formatLabel = localFormatLabel(book)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickAction(
                                icon = if (state.inBookshelf) Icons.Outlined.Book else Icons.Default.BookmarkAdd,
                                label = if (state.inBookshelf) "已在书架" else "加入书架",
                                modifier = Modifier.weight(1f),
                                onClick = { onIntent(BookInfoIntent.ShelfClick) },
                            )
                            QuickAction(
                                icon = Icons.Default.Timeline,
                                label = "阅读记录",
                                modifier = Modifier.weight(1f),
                                onClick = { onIntent(BookInfoIntent.ReadRecordClick) },
                            )
                            QuickAction(
                                icon = Icons.Default.Shuffle,
                                label = "换源",
                                modifier = Modifier.weight(1f),
                                onClick = { onIntent(BookInfoIntent.ChangeSourceClick) },
                            )
                            QuickAction(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = "格式",
                                modifier = Modifier.weight(1f),
                                caption = formatLabel.ifBlank { null },
                                onClick = { showFormatSheet = true },
                            )
                        }

                        // 阅读记录卡
                        val hasProgress = book.durChapterIndex > 0 || !book.durChapterTitle.isNullOrBlank()
                        Spacer(Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (hasProgress) {
                                        onIntent(BookInfoIntent.ReadClick)
                                    } else {
                                        onIntent(BookInfoIntent.ReadRecordClick)
                                    }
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
                                    if (formatLabel.isNotBlank()) {
                                        Text(
                                            text = formatLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (hasProgress) {
                                    val percent = if (book.totalChapterNum > 0) {
                                        ((book.durChapterIndex + 1) * 100 / book.totalChapterNum).coerceIn(0, 100)
                                    } else {
                                        0
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth((percent / 100f).coerceIn(0.02f, 1f))
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(MaterialTheme.colorScheme.primary),
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = buildString {
                                            append("$percent%")
                                            if (book.totalChapterNum > 0) {
                                                append(" · 第 ${book.durChapterIndex + 1}/${book.totalChapterNum} 章")
                                            }
                                            book.durChapterTitle?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    Text(
                                        text = if (state.inBookshelf) "暂无阅读记录，点此继续阅读" else "加入书架后可记录阅读进度",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // 元数据卡
                        val metaRows = buildList {
                            book.originName.takeIf { it.isNotBlank() }?.let { add("来源" to it) }
                            state.groupNames?.takeIf { it.isNotBlank() }?.let { add("分组" to it) }
                            if (book.totalChapterNum > 0) add("章节" to "${book.totalChapterNum} 章")
                            book.latestChapterTitle?.takeIf { it.isNotBlank() }?.let { add("最新章节" to it) }
                            formatLabel.takeIf { it.isNotBlank() }?.let { add("格式" to it) }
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
                                        MetaInfoRow(label = label, value = value)
                                    }
                                }
                            }
                        }

                        // 标签
                        if (state.kindLabels.isNotEmpty()) {
                            Spacer(Modifier.height(18.dp))
                            SectionTitle("标签")
                            Spacer(Modifier.height(4.dp))
                            FlowRowCompat(state.kindLabels)
                        }

                        // 简介
                        val introText = remember(book.intro) { HtmlFormatter.formatIntroText(book.intro) }
                        if (!introText.isNullOrBlank()) {
                            Spacer(Modifier.height(14.dp))
                            SectionTitle("简介")
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = introText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                                maxLines = if (expandedIntro) Int.MAX_VALUE else 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (introText.length > 120 || introText.count { it == '\n' } > 4) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    TextButton(onClick = { expandedIntro = !expandedIntro }) {
                                        Text(if (expandedIntro) "收起" else "展开全部")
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
                            Button(
                                onClick = { onIntent(BookInfoIntent.ReadClick) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                val hasProgress = book.durChapterIndex > 0 || !book.durChapterTitle.isNullOrBlank()
                                Text(if (hasProgress) "继续阅读" else "阅读")
                            }
                        }
                    }
                }
            }
        }
    }

    // 详情页弹层（复用原 ViewModel 的 sheet 状态）
    when (val sheet = state.sheet) {
        is BookInfoSheet.SourcePicker -> ChangeSourceSheet(
            show = true,
            oldBook = sheet.oldBook,
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
            onReplace = { source, newBook, toc, options ->
                onIntent(BookInfoIntent.ReplaceWithSource(source, newBook, toc, options))
            },
            onAddAsNew = { newBook, toc ->
                onIntent(BookInfoIntent.AddSourceAsNewBook(newBook, toc))
            },
            onReplaceConflict = { oldBook, source, newBook, toc, options ->
                onIntent(
                    BookInfoIntent.ReplaceConflictingBook(
                        oldBook = oldBook,
                        source = source,
                        book = newBook,
                        toc = toc,
                        options = options,
                    )
                )
            },
        )
        BookInfoSheet.ReadRecord -> BookReadRecordSheet(
            show = true,
            totalReadTime = state.readRecordTotalTime,
            timelineDays = state.readRecordTimelineDays,
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
        )
        BookInfoSheet.ShelfDelete -> ShelfDeleteSheet(
            show = true,
            book = state.book?.toConflictSummary(),
            copies = state.shelfDuplicates,
            isLocal = state.book?.isLocal == true,
            initialDeleteOriginal = state.deleteOriginal,
            onOpenCopy = { onIntent(BookInfoIntent.OpenShelfDuplicate(it)) },
            onDelete = { onIntent(BookInfoIntent.ShelfDeleteConfirm(it)) },
            onDismissRequest = { onIntent(BookInfoIntent.DismissSheet) },
        )
        else -> Unit
    }

    BookshelfConflictSheet(
        conflict = state.shelfConflict,
        isResolving = state.isResolvingShelfConflict,
        onDismissRequest = { onIntent(BookInfoIntent.DismissShelfConflict) },
        onOpenExistingBook = { onIntent(BookInfoIntent.OpenShelfConflictBook(it)) },
        onCoexist = { existingBookUrl, options ->
            onIntent(BookInfoIntent.CoexistWithShelfConflict(existingBookUrl, options))
        },
        onMigrate = { existingBookUrl, options ->
            onIntent(BookInfoIntent.MigrateShelfConflict(existingBookUrl, options))
        },
    )

    if (state.showPrivatePasswordDialog) {
        var password by remember { mutableStateOf("") }
        AppAlertDialog(
            show = true,
            onDismissRequest = { onIntent(BookInfoIntent.DismissPrivatePassword) },
            title = stringResource(R.string.private_unlock_password_title),
            content = {
                AppTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.private_unlock_password_title),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmText = stringResource(R.string.ok),
            onConfirm = { onIntent(BookInfoIntent.SubmitPrivatePassword(password)) },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { onIntent(BookInfoIntent.DismissPrivatePassword) },
        )
    }

    if (showFormatSheet) {
        FormatInfoSheet(
            formatLabel = localFormatLabel(state.book),
            isLocal = state.book?.isLocal == true,
            onDismiss = { showFormatSheet = false },
        )
    }
}

private fun unifiedOverflowGroups(state: BookInfoUiState): ImmutableList<AppActionGroup> =
    persistentListOf(
        AppActionGroup(
            id = "unified_menu",
            actions = buildList {
                add(AppAction(id = "unified:${BookInfoMenuAction.Refresh.name}", label = "刷新"))
                add(AppAction(id = "unified:${BookInfoMenuAction.CopyBookUrl.name}", label = "复制链接"))
                add(AppAction(id = "unified:${BookInfoMenuAction.TogglePrivate.name}", label = "私密"))
            }.toImmutableList(),
        ),
    )

@Composable
private fun ShiftFormatCaption(caption: String?) {
    if (caption.isNullOrBlank()) return
    Text(
        text = caption,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            ShiftFormatCaption(caption)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun MetaInfoRow(label: String, value: String) {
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
            modifier = Modifier.width(64.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowCompat(labels: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEach { label ->
            AssistChip(onClick = {}, label = { Text(label) })
        }
    }
}

@Composable
private fun FormatInfoSheet(
    formatLabel: String,
    isLocal: Boolean,
    onDismiss: () -> Unit,
) {
    AppModalBottomSheetCompat(
        title = "格式",
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = if (isLocal) "本地文件 · ${formatLabel.ifBlank { "未知" }}" else "书源书籍 · 在线章节",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (isLocal) "当前书籍为本地文件格式。" else "在书源中阅读，不占用本地存储格式。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AppModalBottomSheetCompat(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = title,
    ) {
        content()
    }
}

private fun localFormatLabel(book: BookInfoBookUi?): String {
    if (book == null) return ""
    if (!book.isLocal) return "在线书源"
    val cleanUrl = book.bookUrl.substringBefore('?')
    val ext = cleanUrl.substringAfterLast('.', "")
    return ext.takeIf { it.isNotBlank() && it.length <= 5 }?.uppercase(Locale.US) ?: "本地文件"
}
