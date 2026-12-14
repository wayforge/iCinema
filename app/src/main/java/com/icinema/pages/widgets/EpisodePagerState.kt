package com.icinema.pages.widgets

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Paging and identity-based restoration, independent of either screen's presentation. */
internal class EpisodePagerState(
    val pager: PagerState,
    val lists: List<LazyListState>,
    val targetId: String?,
    val relocated: Boolean,
    val navigate: (page: Int, position: Int?) -> Unit
)

@Composable
internal fun rememberEpisodePagerState(
    contextKey: String,
    ids: List<String>,
    targetId: String?,
    browseState: EpisodeBrowseState,
    onBrowseChange: (EpisodeBrowseState) -> Unit,
    columns: Int,
    inlineNavigation: Boolean = false
): EpisodePagerState {
    val latestBrowse by rememberUpdatedState(browseState)
    val notify by rememberUpdatedState(onBrowseChange)
    val target = targetId?.takeIf { it in ids } ?: ids.firstOrNull()
    return key(contextKey, target, ids, columns, inlineNavigation) {
        val initial = remember { reconcileEpisodeBrowse(latestBrowse, contextKey, ids, target) }
        val relocated = remember {
            latestBrowse.contextKey == contextKey && latestBrowse.firstVisibleItemId != null &&
                latestBrowse.firstVisibleItemId !in ids
        }
        val pageCount = episodeRangeCount(ids.size).coerceAtLeast(1)
        val pager = rememberPagerState(initialPage = initial.range.coerceIn(0, pageCount - 1)) { pageCount }
        val firstEpisodeRow = if (inlineNavigation) 1 else 0
        val lists = remember {
            List(pageCount) { page ->
                val bounds = episodeRangeBounds(page, ids.size)
                val anchor = ids.indexOf(initial.firstVisibleItemId)
                val row = if (page == initial.range && anchor in bounds) {
                    (anchor - bounds.first) / columns + firstEpisodeRow
                } else firstEpisodeRow
                LazyListState(
                    firstVisibleItemIndex = if (page == initial.range && initial.firstVisibleNavigation && inlineNavigation) 0 else row,
                    firstVisibleItemScrollOffset = if (page == initial.range) initial.offset else 0
                )
            }
        }
        val scope = rememberCoroutineScope()
        var navigationJob by remember { mutableStateOf<Job?>(null) }

        LaunchedEffect(pager, lists) {
            snapshotFlow {
                val page = pager.settledPage
                val list = lists[page]
                if (pager.isScrollInProgress) null else Triple(page, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            }.collect { viewport ->
                if (viewport == null) return@collect
                val (page, row, offset) = viewport
                val bounds = episodeRangeBounds(page, ids.size)
                val navigation = row < firstEpisodeRow
                val position = bounds.first + (row - firstEpisodeRow).coerceAtLeast(0) * columns
                val anchor = if (navigation) null else ids.getOrNull(position)?.takeIf { position in bounds }
                val next = EpisodeBrowseState(contextKey, target, page, anchor, offset,
                    activelyBrowsing = true, firstVisibleNavigation = navigation)
                if (next != latestBrowse) notify(next)
            }
        }

        EpisodePagerState(pager, lists, target, relocated) { page, position ->
            navigationJob?.cancel()
            navigationJob = scope.launch {
                val destination = page.coerceIn(0, pageCount - 1)
                if (pager.currentPage != destination) pager.animateScrollToPage(destination)
                if (position != null) {
                    val bounds = episodeRangeBounds(destination, ids.size)
                    val row = if (position < 0) 0 else (position - bounds.first).coerceAtLeast(0) / columns + firstEpisodeRow
                    lists[destination].animateScrollToItem(row)
                }
            }
        }
    }
}
