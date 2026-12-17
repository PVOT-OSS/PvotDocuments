// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.prauga.documents.R

/** Provides [selectionState]'s copy, share, search and select-all actions for [selection]. */
@Composable
internal fun SelectionActions(
    document: PdfiumDocument,
    selectionState: PdfSelectionState,
    search: PdfSearchState,
    scope: CoroutineScope,
    selection: PdfSelectionController,
) {
    val clipboard = LocalClipboard.current
    val clipLabel = stringResource(R.string.viewer_pdf_clip_label)
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.viewer_pdf_share_selection)
    val truncatedMessage =
        pluralStringResource(
            R.plurals.viewer_pdf_selection_truncated,
            SELECTION_TEXT_LIMIT,
            SELECTION_TEXT_LIMIT,
        )
    fun withSelection(action: suspend (DocSelection) -> Unit) {
        selection.current?.let { sel -> scope.launch { action(sel) } }
    }

    DisposableEffect(selectionState, document) {
        selectionState.onCopy = {
            withSelection { sel ->
                val (text, truncated) = document.selectedText(sel)
                clipboard.setClipEntry(ClipData.newPlainText(clipLabel, text).toClipEntry())
                selection.current = null
                if (truncated) selectionState.notice = truncatedMessage
            }
        }
        selectionState.onShare = {
            withSelection { sel ->
                val (text, truncated) = document.selectedText(sel)
                if (truncated) selectionState.notice = truncatedMessage
                context.shareText(text, shareTitle)
                selection.current = null
            }
        }
        selectionState.onSearch = {
            withSelection { sel ->
                val query = searchQueryFrom(document.selectedText(sel).first)
                selection.current = null
                if (query.isNotEmpty()) {
                    search.query = query
                    search.open()
                }
            }
        }
        selectionState.onSelectAll = {
            scope.launch {
                val lastPage = document.pageCount - 1
                val lastChar = document.pageText(lastPage).text.lastIndex.coerceAtLeast(0)
                selection.current = DocSelection(TextPos(0, 0), TextPos(lastPage, lastChar))
            }
        }
        onDispose {
            selectionState.active = false
            selectionState.onCopy = {}
            selectionState.onShare = {}
            selectionState.onSearch = {}
            selectionState.onSelectAll = {}
        }
    }
}

private fun Context.shareText(text: String, chooserTitle: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, chooserTitle))
}

/**
 * A search query is one line of text: the PDF keeps line breaks between lines, so a query joining
 * two lines would never match. The first line it is.
 */
private fun searchQueryFrom(selected: String): String =
    selected
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
        .take(SEARCH_FROM_SELECTION_LIMIT)
        .trim()

/**
 * The selected text, a line break between pages, and whether it was cut short. It stops at
 * [SELECTION_TEXT_LIMIT] characters: the clipboard and the share sheet both go through a
 * size-limited binder transaction, and stopping early saves reading every page of a long document.
 */
private suspend fun PdfiumDocument.selectedText(sel: DocSelection): Pair<String, Boolean> {
    val text = StringBuilder()
    var truncated = false
    for (page in sel.start.page..sel.end.page) {
        val pageText = pageText(page)
        sel.rangeOn(page, pageText.text.lastIndex)?.let { range ->
            if (text.isNotEmpty()) text.append('\n')
            text.append(
                pageText.text,
                range.first,
                (range.last + 1).coerceAtMost(pageText.text.length),
            )
        }
        if (text.length >= SELECTION_TEXT_LIMIT) {
            truncated = text.length > SELECTION_TEXT_LIMIT || page < sel.end.page
            text.setLength(SELECTION_TEXT_LIMIT)
            break
        }
    }
    return text.toString().replace("\r\n", "\n").trim() to truncated
}

/**
 * Auto-scrolls while a selection drag is held near the top or bottom of the visible document: the
 * finger can't reach text that's off screen, so the document comes to it. While it scrolls, the
 * selection keeps following whatever is now under the still finger.
 */
@Composable
internal fun AutoScrollWhileDragging(
    selection: PdfSelectionController,
    listCoordinates: CoordinatesHolder,
    topPadding: Dp,
    selectionState: PdfSelectionState,
    listState: LazyListState,
    zoom: PdfZoomState,
) {
    val density = LocalDensity.current
    val topPaddingPx = with(density) { topPadding.toPx() }
    val edgeZonePx = with(density) { AutoScrollEdge.toPx() }
    val maxScrollPx = with(density) { AutoScrollMaxSpeed.toPx() }
    val dragging = selection.dragFinger != null
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1_000_000_000f
            last = now
            val finger = selection.dragFinger ?: break
            val coords = listCoordinates.value?.takeIf { it.isAttached }
            // The visible document: below the top bar, above the selection bar.
            val depth =
                coords?.let {
                    val top = it.localToWindow(Offset.Zero).y + topPaddingPx
                    val bottom =
                        it.localToWindow(Offset(0f, it.size.height.toFloat())).y -
                            selectionState.barHeightPx
                    edgeDepth(finger.y, top, bottom, edgeZonePx)
                } ?: 0f
            if (depth != 0f) {
                // Faster the deeper into the edge; the list scrolls in unzoomed units.
                val scrolled =
                    listState.dispatchRawDelta(depth * maxScrollPx * seconds / zoom.scale)
                if (scrolled != 0f) selection.reapply(finger)
            }
        }
    }
}

/** How far into the top (negative) or bottom (positive) edge zone [y] is, from -1 to 1. */
private fun edgeDepth(y: Float, top: Float, bottom: Float, edgeZonePx: Float): Float =
    when {
        y < top + edgeZonePx -> -((top + edgeZonePx - y) / edgeZonePx)
        y > bottom - edgeZonePx -> (y - (bottom - edgeZonePx)) / edgeZonePx
        else -> 0f
    }.coerceIn(-1f, 1f)

private const val SELECTION_TEXT_LIMIT = 100_000
private const val SEARCH_FROM_SELECTION_LIMIT = 100

/** How close to the top or bottom of the visible document a selection drag starts scrolling. */
private val AutoScrollEdge: Dp
    @Composable get() = dimensionResource(R.dimen.pdf_auto_scroll_edge)

/** Auto-scroll speed per second with the finger right at the edge. */
private val AutoScrollMaxSpeed: Dp
    @Composable get() = dimensionResource(R.dimen.pdf_auto_scroll_max_speed)
