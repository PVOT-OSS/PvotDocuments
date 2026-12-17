// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.prauga.documents.viewer.data.ReadingPosition

/**
 * Bumped once zoom and scroll have both been still for a moment: the cue for on-screen pages to
 * re-render their visible part at the current zoom. Waiting for the gesture to settle keeps renders
 * from piling up behind a pinch that's still moving.
 */
@Composable
internal fun rememberViewportSettled(
    document: PdfiumDocument,
    zoom: PdfZoomState,
    listState: LazyListState,
): State<Int> {
    val viewportSettled = remember(document) { mutableIntStateOf(0) }
    LaunchedEffect(document) {
        snapshotFlow {
            listOf(
                zoom.scale,
                zoom.offsetX,
                zoom.offsetY,
                listState.firstVisibleItemIndex.toFloat(),
                listState.firstVisibleItemScrollOffset.toFloat(),
            )
        }
            .collectLatest {
                delay(HI_RES_SETTLE_MILLIS)
                viewportSettled.intValue++
            }
    }
    return viewportSettled
}

/**
 * Runs the search for [PdfSearchState.query] and provides its step to the next or previous match.
 * [matches] reads the current matches, which [onMatchesChange] replaces.
 */
@Composable
internal fun SearchEffects(
    document: PdfiumDocument,
    search: PdfSearchState,
    matches: () -> List<SearchMatch>,
    onMatchesChange: (List<SearchMatch>) -> Unit,
    scrollToMatch: (SearchMatch) -> Unit,
) {
    LaunchedEffect(search.query, document) {
        val query = search.query
        if (query.isBlank()) {
            onMatchesChange(emptyList())
            search.matchCount = 0
            return@LaunchedEffect
        }
        delay(SEARCH_DEBOUNCE_MILLIS)
        val found = document.search(query)
        onMatchesChange(found)
        search.matchCount = found.size
        search.currentMatch = 0
        found.firstOrNull()?.let(scrollToMatch)
    }
    DisposableEffect(search, document) {
        search.available = true
        search.step = { delta ->
            val current = matches()
            if (current.isNotEmpty()) {
                search.currentMatch = Math.floorMod(search.currentMatch + delta, current.size)
                scrollToMatch(current[search.currentMatch])
            }
        }
        onDispose {
            search.available = false
            search.step = {}
        }
    }
}

/**
 * Reports the page count, outline and page on screen to [navigation], and shows its page indicator
 * while the document moves.
 */
@Composable
internal fun NavigationEffects(
    document: PdfiumDocument,
    navigation: PdfNavigationState,
    listState: LazyListState,
    zoom: PdfZoomState,
    pageGapPx: Float,
    goTo: (pageIndex: Int) -> Unit,
) {
    DisposableEffect(navigation, document) {
        navigation.pageCount = document.pageCount
        navigation.currentPage = 0
        navigation.goTo = goTo
        onDispose {
            navigation.pageCount = 0
            navigation.outline = emptyList()
            navigation.indicatorVisible = false
            navigation.goTo = {}
        }
    }
    LaunchedEffect(navigation, document) { navigation.outline = document.outline() }
    LaunchedEffect(navigation, document) {
        snapshotFlow { currentPage(listState, zoom, pageGapPx) }
            .collect { navigation.currentPage = it }
    }
    // The indicator shows while the document moves and for a moment after, including on open.
    LaunchedEffect(navigation, document) {
        snapshotFlow {
            listOf(
                listState.firstVisibleItemIndex.toFloat(),
                listState.firstVisibleItemScrollOffset.toFloat(),
                zoom.offsetY,
            )
        }
            .collectLatest {
                navigation.indicatorVisible = true
                delay(PAGE_INDICATOR_HIDE_MILLIS)
                navigation.indicatorVisible = false
            }
    }
}

/**
 * The page on screen is the one under the middle of the viewport; at the very end of the document,
 * where a short last page may never reach the middle, it's the last page.
 */
private fun currentPage(listState: LazyListState, zoom: PdfZoomState, pageGapPx: Float): Int {
    val info = listState.layoutInfo
    val items = info.visibleItemsInfo
    return if (items.isEmpty()) {
        0
    } else if (!listState.canScrollForward && zoom.scale <= 1f) {
        items.last().index
    } else {
        val centre = info.viewportSize.height / 2f
        // The list point under the screen's centre, undoing the zoom about that centre.
        val listY = centre - zoom.offsetY / zoom.scale
        (items.firstOrNull { item ->
                val top = item.offset - info.viewportStartOffset
                listY >= top && listY < top + item.size + pageGapPx
            } ?: items.first())
            .index
    }
}

/**
 * When the width changes (rotation, split screen), pages change height, and a scroll offset kept in
 * pixels would land somewhere else on the page. So the place is kept as a fraction of the page and
 * put back once the list has been laid out at the new width. Zoom offsets are in pixels too, so
 * zoom goes back to the whole page.
 */
@Composable
internal fun KeepPlaceOnResize(
    document: PdfiumDocument,
    listState: LazyListState,
    zoom: PdfZoomState,
) {
    LaunchedEffect(document) {
        var lastWidth = 0
        var anchorPage = 0
        var anchorFraction = 0f
        snapshotFlow {
            Triple(
                listState.layoutInfo.viewportSize.width,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }
            .collect { (width, index, offset) ->
                if (width == 0) return@collect
                if (lastWidth != 0 && width != lastWidth) {
                    lastWidth = width
                    zoom.scale = 1f
                    zoom.offsetX = 0f
                    zoom.offsetY = 0f
                    // The old pixel offset may have carried the list past the anchor page, so go
                    // to it first; its new height is known once it has been laid out.
                    listState.scrollToItem(anchorPage)
                    val size = listState.awaitItemSize(anchorPage)
                    listState.scrollToItem(anchorPage, (anchorFraction * size).roundToInt())
                } else {
                    lastWidth = width
                    val size =
                        listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.index == index }
                            ?.size ?: return@collect
                    anchorPage = index
                    anchorFraction = offset.toFloat() / size.coerceAtLeast(1)
                }
            }
    }
}

/**
 * Reopening a document picks up where reading stopped. Nothing is saved until the old position has
 * been restored, so the first frame at page 1 can't overwrite it.
 */
@Composable
internal fun ReadingPositionEffects(
    document: PdfiumDocument,
    reading: PdfReadingSettings,
    listState: LazyListState,
) {
    var positionRestored by remember(document) { mutableStateOf(false) }
    LaunchedEffect(document) {
        reading.initialPosition
            ?.takeIf { it.page in 0 until document.pageCount }
            ?.let { position ->
                listState.scrollToItem(position.page)
                // The offset is a fraction of the page's height, known once the page has been laid
                // out.
                val size = listState.awaitItemSize(position.page)
                listState.scrollToItem(position.page, (position.offsetFraction * size).roundToInt())
            }
        positionRestored = true
    }
    fun currentPosition(): ReadingPosition? {
        val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
        if (!positionRestored || first == null) return null
        val offset = listState.firstVisibleItemScrollOffset.toFloat() / first.size.coerceAtLeast(1)
        return ReadingPosition(listState.firstVisibleItemIndex, offset.coerceIn(0f, 1f))
    }
    val savePosition = rememberUpdatedState(reading.onPositionChange)
    LaunchedEffect(document) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collectLatest {
                delay(SAVE_POSITION_MILLIS)
                currentPosition()?.let(savePosition.value)
            }
    }
    DisposableEffect(document) { onDispose { currentPosition()?.let(savePosition.value) } }
}

/** The laid-out height of item [index], waiting briefly for it to be laid out; 0 if it isn't. */
private suspend fun LazyListState.awaitItemSize(index: Int): Int =
    withTimeoutOrNull(RESTORE_LAYOUT_TIMEOUT_MILLIS) {
        snapshotFlow { layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size }
            .filterNotNull()
            .first()
    } ?: 0

private const val SAVE_POSITION_MILLIS = 1000L
private const val RESTORE_LAYOUT_TIMEOUT_MILLIS = 1000L
private const val SEARCH_DEBOUNCE_MILLIS = 250L
private const val HI_RES_SETTLE_MILLIS = 150L
private const val PAGE_INDICATOR_HIDE_MILLIS = 1500L
