// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import org.prauga.documents.R

/**
 * The start and end handles of [selection]. They sit over the list rather than inside a page, so
 * dragging one across a page boundary doesn't drop it when the page it started on stops holding
 * that end. [onDrag] gets the finger and the end of the selection that stays put.
 */
@Composable
internal fun SelectionHandles(
    selection: DocSelection,
    pages: PageRegistry,
    listState: LazyListState,
    zoom: PdfZoomState,
    onDrag: (windowPosition: Offset, fixed: TextPos) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // State, not a plain holder: the handles can only be placed once the overlay has been laid
    // out, and that has to bring them back into composition.
    var overlay by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val handleColor = MaterialTheme.colorScheme.primary
    Box(modifier.onGloballyPositioned { overlay = it }) {
        for (start in listOf(true, false)) {
            val pos = if (start) selection.start else selection.end
            val fixed = if (start) selection.end else selection.start
            SelectionHandle(
                color = handleColor,
                position = {
                    pages.handlePosition(pos, start, overlay, scrollTick(listState, zoom))
                },
                onDrag = { windowPosition -> onDrag(windowPosition, fixed) },
                onDragEnd = onDragEnd,
                toWindow = { overlay?.takeIf { c -> c.isAttached }?.localToWindow(it) },
            )
        }
    }
}

/** Reads the scroll and zoom state, so a handle's position is recomputed as the document moves. */
private fun scrollTick(listState: LazyListState, zoom: PdfZoomState): Any =
    listOf(
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
        zoom.scale,
        zoom.offsetX,
        zoom.offsetY,
    )

/**
 * A selection handle, placed by [position] (in the overlay's coordinates; null hides it) and
 * reporting where the finger is dragged in window coordinates, so the selection can follow it onto
 * another page.
 */
@Composable
private fun SelectionHandle(
    color: Color,
    position: () -> Offset?,
    onDrag: (windowPosition: Offset) -> Unit,
    onDragEnd: () -> Unit,
    toWindow: (Offset) -> Offset?,
) {
    val currentOnDragEnd = rememberUpdatedState(onDragEnd)
    // If the handle leaves mid-drag (its text scrolled away), the drag ends with it, so
    // auto-scroll doesn't run on with no finger behind it.
    val dragging = remember { BooleanHolder() }
    DisposableEffect(Unit) {
        onDispose { if (dragging.value) currentOnDragEnd.value() }
    }
    val at = position() ?: return
    val handleSize = dimensionResource(R.dimen.pdf_selection_handle_size)
    val half = with(LocalDensity.current) { (handleSize / 2).roundToPx() }
    // The handle moves as the selection changes; keying the gesture on its position would restart
    // it, and drop the drag, on every move.
    val currentAt = rememberUpdatedState(at)
    val currentOnDrag = rememberUpdatedState(onDrag)
    val currentToWindow = rememberUpdatedState(toWindow)
    Box(
        modifier =
            Modifier.offset { IntOffset(at.x.roundToInt() - half, at.y.roundToInt()) }
                .size(handleSize)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { dragging.value = true },
                        onDragEnd = {
                            dragging.value = false
                            currentOnDragEnd.value()
                        },
                        onDragCancel = {
                            dragging.value = false
                            currentOnDragEnd.value()
                        },
                    ) { change, _ ->
                        change.consume()
                        val local = currentAt.value + change.position - Offset(half.toFloat(), 0f)
                        currentToWindow.value(local)?.let(currentOnDrag.value)
                    }
                }
                .clip(CircleShape)
                .background(color)
    )
}

private class BooleanHolder {
    var value = false
}
