package com.icinema.pages.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.icinema.ui.components.ICinemaIconAction
import kotlinx.coroutines.flow.first

data class EpisodeTarget(val videoId: Long, val sourceKey: String, val episodeIndex: Int) {
    val id: String get() = "$videoId/$sourceKey/$episodeIndex"
}

data class EpisodeItemUi(
    val target: EpisodeTarget,
    val title: String,
    val canCopy: Boolean = true,
    val canCast: Boolean = true,
    val canDownload: Boolean = true,
    val isDownloaded: Boolean = false
) {
    val id: String get() = target.id
    val displayTitle: String get() = title.ifBlank { "第${target.episodeIndex + 1}集" }
}

// Kept for the existing player adapter. New features use immutable EpisodeTarget instead.
data class EpisodePickerItem(val index: Int, val title: String, val canCast: Boolean = false, val canDownload: Boolean = false)

internal data class EpisodeSelectionColors(val container: Color, val content: Color)
internal fun episodeSelectionColors(scheme: ColorScheme) = EpisodeSelectionColors(scheme.primaryContainer, scheme.onPrimaryContainer)

private fun episodeColumns(width: Float, fontScale: Float, items: List<EpisodeItemUi>): Int {
    // Both siblings retain 48dp. Extra width protects labels at large font scales.
    return episodeColumnCount(width, fontScale, items.map { it.title })
}

@Composable
fun EpisodePreview(
    items: List<EpisodeItemUi>,
    targetId: String?,
    onPlay: (EpisodeTarget) -> Unit,
    onMore: (EpisodeTarget) -> Unit,
    modifier: Modifier = Modifier,
    resumeId: String? = null
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = episodeColumns(maxWidth.value, LocalDensity.current.fontScale, items)
        val bounds = episodePreviewBounds(items.indexOfFirst { it.id == targetId }.coerceAtLeast(0), items.size, columns)
        val visible = if (bounds.isEmpty()) emptyList() else items.slice(bounds)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            visible.chunked(columns).forEach { row ->
                EpisodeRow(row, columns, targetId, resumeId, onPlay, onMore)
            }
        }
    }
}

/** Each range is a swipeable page with its own vertical scroll position. */
@Composable
fun EpisodePickerContent(
    items: List<EpisodeItemUi>,
    contextKey: String,
    currentId: String?,
    browseState: EpisodeBrowseState,
    onBrowseChange: (EpisodeBrowseState) -> Unit,
    onPlay: (EpisodeTarget) -> Unit,
    onMore: (EpisodeTarget) -> Unit,
    modifier: Modifier = Modifier,
    resumeId: String? = null,
    returnLabel: String = "回到续看",
    statusLabel: String? = null,
    relocationId: String? = currentId
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val columns = episodeColumns(maxWidth.value, fontScale, items)
        // Keep controls fixed only when there is room below them for multiple episode rows.
        val inlineNavigation = maxHeight < 300.dp ||
            (maxHeight < 440.dp && (fontScale >= 1.5f || maxWidth < 280.dp))
        val ids = remember(items) { items.map { it.id } }
        val target = relocationId?.takeIf { it in ids } ?: ids.firstOrNull()
        key(contextKey, target, ids, columns, inlineNavigation) {
            val paging = rememberEpisodePagerState(contextKey, ids, target, browseState, onBrowseChange, columns, inlineNavigation)
            val pagerState = paging.pager

            val navigation: @Composable () -> Unit = {
                EpisodeNavigation(items, pagerState.currentPage, ids.indexOf(target).coerceAtLeast(0), returnLabel, statusLabel,
                    onJump = { position -> paging.navigate(episodeRangeIndex(position, ids.size), position) },
                    onSelectRange = { page -> paging.navigate(page, null) })
            }
            Column(Modifier.fillMaxSize()) {
                if (paging.relocated) {
                    Text("剧集已更新，已回到有效剧集",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall)
                }
                if (inlineNavigation) {
                    if (items.isNotEmpty()) {
                        TextButton(onClick = { paging.navigate(pagerState.currentPage, -1) }) { Text("选集导航") }
                    }
                } else navigation()
                HorizontalPager(state = pagerState, modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalAlignment = Alignment.Top) { page ->
                    val bounds = episodeRangeBounds(page, items.size)
                    val rows = remember(items, bounds, columns) { items.slice(bounds).chunked(columns) }
                    LazyColumn(
                        state = paging.lists[page], modifier = Modifier.fillMaxSize().testTag("episode-list"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        if (inlineNavigation) item(key = "navigation") { navigation() }
                        items(rows, key = { it.first().id }) { row ->
                            EpisodeRow(row, columns, currentId, resumeId, onPlay, onMore)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeNavigation(
    entries: List<EpisodeItemUi>, selectedRange: Int, targetPosition: Int, returnLabel: String,
    statusLabel: String?, onJump: (Int) -> Unit, onSelectRange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        statusLabel?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(onClick = { onJump(0) }, enabled = entries.isNotEmpty(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                    Icon(Icons.Default.SkipPrevious, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("首集")
                }
                FilledTonalButton(onClick = { onJump(targetPosition) }, enabled = entries.isNotEmpty(),
                    modifier = Modifier.weight(1.5f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                    Icon(Icons.Default.MyLocation, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(returnLabel)
                }
                FilledTonalButton(onClick = { onJump(entries.lastIndex) }, enabled = entries.isNotEmpty(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                    Text("末集")
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.SkipNext, null, Modifier.size(18.dp))
                }
            }
        }
        val rangeCount = episodeRangeCount(entries.size)
        if (rangeCount > 1) {
            val range = selectedRange.coerceIn(0, rangeCount - 1)
            val rangeList = rememberLazyListState(initialFirstVisibleItemIndex = range)
            LaunchedEffect(range, rangeCount) {
                val layout = rangeList.layoutInfo
                val chip = layout.visibleItemsInfo.firstOrNull { it.index == range }
                if (chip == null || chip.offset < layout.viewportStartOffset ||
                    chip.offset + chip.size > layout.viewportEndOffset
                ) rangeList.scrollToItem(range)
            }
            LazyRow(state = rangeList, modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                items(rangeCount, key = { it }) { index ->
                    val bounds = episodeRangeBounds(index, entries.size)
                    val selected = index == range
                    Column(
                        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                            .selectable(selected, role = Role.Tab, onClick = { onSelectRange(index) }),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${bounds.first + 1}–${bounds.last + 1}",
                            modifier = Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.width(20.dp).height(3.dp).background(
                            if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            MaterialTheme.shapes.extraSmall))
                    }
                }
            }
        }
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun EpisodeRow(
    row: List<EpisodeItemUi>, columns: Int, currentId: String?, resumeId: String?,
    onPlay: (EpisodeTarget) -> Unit, onMore: (EpisodeTarget) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        row.forEach { item ->
            key(item.id) { EpisodeCell(item, item.id == currentId, item.id == resumeId, onPlay, onMore, Modifier.weight(1f)) }
        }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun EpisodeCell(
    item: EpisodeItemUi, current: Boolean, resume: Boolean,
    onPlay: (EpisodeTarget) -> Unit, onMore: (EpisodeTarget) -> Unit, modifier: Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val colors = episodeSelectionColors(scheme)
    val label = item.displayTitle
    Surface(modifier, shape = MaterialTheme.shapes.extraSmall,
        border = if (current) BorderStroke(1.dp, scheme.primary) else null,
        color = if (current) colors.container else scheme.surfaceContainerLow,
        contentColor = if (current) colors.content else scheme.onSurface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).widthIn(min = 48.dp).heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = "播放$label"
                    selected = current
                    val states = listOfNotNull(if (current) "当前剧集" else if (resume) "上次观看" else null,
                        if (item.isDownloaded) "已下载" else null)
                    if (states.isNotEmpty()) stateDescription = states.joinToString("，")
                }.clickable(role = Role.Button) { onPlay(item.target) }
                .padding(horizontal = if (isShortEpisodeTitle(item.title)) 6.dp else 12.dp, vertical = 8.dp),
                horizontalArrangement = if (isShortEpisodeTitle(item.title)) Arrangement.Center else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically) {
                if (current) Icon(Icons.Default.PlayArrow, null, Modifier.size(14.dp))
                Text(if (isShortEpisodeTitle(item.title)) denseEpisodeLabel(item.title, item.target.episodeIndex) else label,
                    modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge)
                if (item.isDownloaded) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.DownloadDone, "${label}已下载", Modifier.size(14.dp))
                }
            }
            if (item.canCopy || item.canCast || item.canDownload) {
                val moreFocus = remember { FocusRequester() }
                val windowInfo = LocalWindowInfo.current
                var restoreMoreFocus by remember { mutableStateOf(false) }
                if (restoreMoreFocus) {
                    LaunchedEffect(windowInfo) {
                        // Wait for the native actions window to take focus and return it to this window.
                        snapshotFlow { windowInfo.isWindowFocused }.first { !it }
                        snapshotFlow { windowInfo.isWindowFocused }.first { it }
                        withFrameNanos { }
                        if (windowInfo.isWindowFocused) moreFocus.requestFocus()
                        restoreMoreFocus = false
                    }
                }
                ICinemaIconAction("${label}更多", Icons.Default.MoreVert, {
                    moreFocus.requestFocus()
                    restoreMoreFocus = true
                    onMore(item.target)
                }, Modifier.size(48.dp).focusRequester(moreFocus))
            }
        }
    }
}

/** Native action window; the invoking cell restores focus after this window closes. */
@Composable
fun EpisodeActionsDialog(
    item: EpisodeItemUi, onDismiss: () -> Unit,
    onCopy: (() -> Unit)? = null, onCast: (() -> Unit)? = null, onDownload: (() -> Unit)? = null
) {
    AlertDialog(onDismissRequest = onDismiss,
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(item.displayTitle, style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
            if (item.canDownload && onDownload != null) TextButton(onClick = onDownload) { Text("下载") }
            if (item.canCast && onCast != null) TextButton(onClick = onCast) { Text("投屏") }
            if (item.canCopy && onCopy != null) TextButton(onClick = onCopy) { Text("复制链接") }
        } }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

/** Shared 70%-height bottom sheet / right-side landscape panel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodePickerModal(
    onDismiss: () -> Unit, modifier: Modifier = Modifier, title: String = "全部选集",
    sidePanel: Boolean = false, closeFocusRequester: FocusRequester? = null,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    val sheetHeight = LocalConfiguration.current.screenHeightDp.dp * .7f
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                ICinemaIconAction("关闭选集", Icons.Default.Close, onDismiss,
                    if (closeFocusRequester != null) Modifier.focusRequester(closeFocusRequester) else Modifier)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).padding(start = 16.dp, end = 16.dp, top = 4.dp)) { content() }
        }
    }
    if (sidePanel) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.CenterEnd) {
                Surface(modifier.height(sheetHeight).fillMaxWidth(.48f),
                    color = MaterialTheme.colorScheme.background,
                    shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)) { body() }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) }, dragHandle = null) {
            EpisodeSheetSystemBars()
            Box(modifier.fillMaxWidth().height(sheetHeight).navigationBarsPadding()) { body() }
        }
    }
}

/** The sheet owns a separate window; the Activity's edge-to-edge policy does not apply to it. */
@Composable
private fun EpisodeSheetSystemBars() {
    val view = LocalView.current
    val contentColor = MaterialTheme.colorScheme.onBackground
    SideEffect {
        val window = generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars =
                contentColor.red < .5f && contentColor.green < .5f && contentColor.blue < .5f
        }
    }
}

/** Compatibility entry for the old player. Do not use positional indices in new adapters. */
@Composable
fun EpisodePicker(
    episodes: List<EpisodePickerItem>, selectedEpisode: Int, selectedRange: Int,
    onSelectRange: (Int) -> Unit, onSelectEpisode: (Int) -> Unit, modifier: Modifier = Modifier,
    onCopyEpisodeLink: ((Int, String) -> Unit)? = null, onCastEpisode: ((Int) -> Unit)? = null,
    onDownloadEpisode: ((Int) -> Unit)? = null, showCastActions: Boolean = onCastEpisode != null,
    denseColumns: Int = 6, infoColumns: Int = 2
) {
    val entries = episodes.map { EpisodeItemUi(EpisodeTarget(0, "legacy", it.index), it.title,
        onCopyEpisodeLink != null, showCastActions && it.canCast && onCastEpisode != null, it.canDownload && onDownloadEpisode != null) }
    var menu by remember { mutableStateOf<EpisodeTarget?>(null) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = episodeColumns(maxWidth.value, LocalDensity.current.fontScale, entries)
        val count = episodeRangeCount(entries.size)
        val range = selectedRange.coerceIn(0, (count - 1).coerceAtLeast(0))
        val bounds = episodeRangeBounds(range, entries.size)
        val visible = if (bounds.isEmpty()) emptyList() else entries.slice(bounds)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (count > 1) {
                val ranges = rememberLazyListState()
                LaunchedEffect(range) { ranges.scrollToItem(range) }
                LazyRow(Modifier.testTag("legacy-episode-ranges"), state = ranges,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(count, key = { it }) { index ->
                        val rangeBounds = episodeRangeBounds(index, entries.size)
                        FilterChip(selected = range == index, onClick = { onSelectRange(index) },
                            label = { Text("${entries[rangeBounds.first].displayTitle}–${entries[rangeBounds.last].displayTitle}") })
                    }
                }
            }
            visible.chunked(columns).forEach { row ->
                EpisodeRow(row, columns, entries.firstOrNull { it.target.episodeIndex == selectedEpisode }?.id,
                    null, { onSelectEpisode(it.episodeIndex) }, { menu = it })
            }
        }
    }
    entries.firstOrNull { it.target == menu }?.let { item ->
        EpisodeActionsDialog(item, { menu = null },
            onCopy = { menu = null; onCopyEpisodeLink?.invoke(item.target.episodeIndex, item.displayTitle) },
            onCast = { menu = null; onCastEpisode?.invoke(item.target.episodeIndex) },
            onDownload = { menu = null; onDownloadEpisode?.invoke(item.target.episodeIndex) })
    }
}
