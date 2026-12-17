// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.prauga.pvot.designsystem.theme.PvotSpacing
import kotlin.math.roundToInt
import org.prauga.documents.R

// Strong skipping compares the highlight lists by instance, and they are only rebuilt when the
// search matches change.
@Suppress("UnstableCollections")
@Composable
internal fun PdfPageItem(
    document: PdfiumDocument,
    index: Int,
    zoomScale: () -> Float,
    viewportSettled: Int,
    highlights: List<PageRect>,
    currentHighlight: List<PageRect>?,
    selection: DocSelection?,
    pages: PageRegistry,
    onLongPress: (windowPosition: Offset) -> Unit,
    onLongPressDrag: (windowPosition: Offset) -> Unit,
    onLongPressEnd: () -> Unit,
    onClearSelection: () -> Unit,
    pageFilter: ColorFilter?,
    onDoubleTap: (windowPosition: Offset) -> Unit,
    onLinkTap: (PageLink) -> Unit,
) {
    val state = remember(index) { PageItemState() }
    PageRenderEffects(document, index, state, pages, zoomScale, viewportSettled)

    // The gesture coroutines below outlive recompositions, so they read these through State
    // rather than capturing whatever value was current when they started.
    val currentText = rememberUpdatedState(state.text)
    val currentSelection = rememberUpdatedState(selection)
    val currentLinks = rememberUpdatedState(state.links)
    // A selection drag that auto-scrolls can carry this page off screen; pinned, the list keeps it
    // (and so the drag) alive until the finger lifts.
    val pinnable = LocalPinnableContainer.current
    val pinned = remember { PinHolder() }
    DisposableEffect(Unit) { onDispose { pinned.release() } }
    val selectedRange = state.text?.let { selection?.rangeOn(index, it.text.lastIndex) }
    val pageDescription =
        stringResource(R.string.viewer_pdf_page_description, index + 1, document.pageCount)

    Box(modifier = Modifier.fillMaxWidth().padding(bottom = PvotSpacing.S)) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .aspectRatio(document.pageAspects[index])
                    // An unpainted PDF page is white (black in dark pages); this also shows while
                    // the page renders.
                    .background(pagePaper(pageFilter != null))
                    .onSizeChanged { state.size = it }
                    .onGloballyPositioned {
                        state.coordinates.value = it
                        pages.coordinates[index] = it
                    }
                    // TalkBack reads the page's text, which on screen is only a picture of it.
                    .semantics {
                        contentDescription = pageDescription
                        state.text?.let { text = AnnotatedString(it.text.replace("\r\n", "\n")) }
                    }
                    .longPressSelection(
                        key = index,
                        coordinates = state.coordinates,
                        canSelect = { currentText.value != null },
                        pin = { pinned.pin(pinnable) },
                        release = pinned::release,
                        onLongPress = onLongPress,
                        onLongPressDrag = onLongPressDrag,
                        onLongPressEnd = onLongPressEnd,
                    )
                    .pageTaps(
                        key = index,
                        coordinates = state.coordinates,
                        hasSelection = { currentSelection.value != null },
                        links = { currentLinks.value },
                        onDoubleTap = onDoubleTap,
                        onClearSelection = onClearSelection,
                        onLinkTap = onLinkTap,
                    )
        ) {
            PageCanvas(
                state = state,
                highlights = highlights,
                currentHighlight = currentHighlight,
                selectedRange = selectedRange,
                pageFilter = pageFilter,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
private fun PageRenderEffects(
    document: PdfiumDocument,
    index: Int,
    state: PageItemState,
    pages: PageRegistry,
    zoomScale: () -> Float,
    viewportSettled: Int,
) {
    LaunchedEffect(index, state.size) {
        val size = state.size
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        state.tile = null
        state.page =
            (document.cachedPage(index, size.width)
                    ?: document.renderPage(index, size.width, size.height))
                .asImageBitmap()
        state.text = document.pageText(index).also { pages.texts[index] = it }
        state.links = document.pageLinks(index)
    }
    DisposableEffect(index) {
        onDispose {
            pages.coordinates.remove(index)
            pages.texts.remove(index)
        }
    }
    LaunchedEffect(viewportSettled, state.size, state.page != null) {
        val scale = zoomScale()
        val coords = state.coordinates.value?.takeIf { it.isAttached }
        state.tile =
            if (scale > HI_RES_MIN_SCALE && state.page != null && coords != null) {
                document.renderVisibleTile(index, state.size, scale, coords)
            } else {
                null
            }
    }
}

// Strong skipping compares the highlight lists by instance, and they are only rebuilt when the
// search matches change.
@Suppress("UnstableCollections")
@Composable
private fun PageCanvas(
    state: PageItemState,
    highlights: List<PageRect>,
    currentHighlight: List<PageRect>?,
    selectedRange: IntRange?,
    pageFilter: ColorFilter?,
    modifier: Modifier = Modifier,
) {
    val highlightColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
    val currentHighlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val selectionColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
    Canvas(modifier = modifier) {
        drawPageImage(state.page, state.tile, pageFilter)
        drawRects(highlights, highlightColor)
        currentHighlight?.let { drawRects(it, currentHighlightColor) }
        val pageText = state.text
        if (selectedRange != null && pageText != null) {
            drawRects(pageText.lineRects(selectedRange.first, selectedRange.last), selectionColor)
        }
    }
}

private fun Modifier.longPressSelection(
    key: Any,
    coordinates: CoordinatesHolder,
    canSelect: () -> Boolean,
    pin: () -> Unit,
    release: () -> Unit,
    onLongPress: (windowPosition: Offset) -> Unit,
    onLongPressDrag: (windowPosition: Offset) -> Unit,
    onLongPressEnd: () -> Unit,
): Modifier =
    pointerInput(key) {
        fun toWindow(position: Offset) =
            coordinates.value?.takeIf { it.isAttached }?.localToWindow(position)
        detectDragGesturesAfterLongPress(
            onDragStart = { position ->
                if (canSelect()) {
                    pin()
                    toWindow(position)?.let(onLongPress)
                }
            },
            onDrag = { change, _ -> toWindow(change.position)?.let(onLongPressDrag) },
            onDragEnd = {
                release()
                onLongPressEnd()
            },
            onDragCancel = {
                release()
                onLongPressEnd()
            },
        )
    }

private fun Modifier.pageTaps(
    key: Any,
    coordinates: CoordinatesHolder,
    hasSelection: () -> Boolean,
    links: () -> List<PageLink>,
    onDoubleTap: (windowPosition: Offset) -> Unit,
    onClearSelection: () -> Unit,
    onLinkTap: (PageLink) -> Unit,
): Modifier =
    pointerInput(key) {
        // A long press belongs to text selection, but letting go of one also counts as a tap
        // here, and a tap clears the selection. So a press held past the long-press time isn't a
        // tap. (Passing onLongPress instead would have this detector swallow the rest of the
        // gesture, cancelling the selection drag.)
        val linkSlopPx = PvotSpacing.XS.toPx()
        var pressMillis = 0L
        val longPressMillis = viewConfiguration.longPressTimeoutMillis
        detectTapGestures(
            onPress = {
                val down = SystemClock.uptimeMillis()
                tryAwaitRelease()
                pressMillis = SystemClock.uptimeMillis() - down
            },
            onDoubleTap = { position ->
                coordinates.value
                    ?.takeIf { it.isAttached }
                    ?.let { onDoubleTap(it.localToWindow(position)) }
            },
            onTap = { position ->
                when {
                    pressMillis >= longPressMillis -> Unit
                    hasSelection() -> onClearSelection()
                    else ->
                        links().firstOrNull { it.isHit(position, size, linkSlopPx) }?.let(onLinkTap)
                }
            },
        )
    }

/**
 * Whether [position] (page-local pixels) is on the link, with [slopPx] around each box: link boxes
 * are often just the height of a line of small text.
 */
private fun PageLink.isHit(position: Offset, size: IntSize, slopPx: Float): Boolean =
    rects.any { r ->
        position.x >= r.left * size.width - slopPx &&
            position.x <= r.right * size.width + slopPx &&
            position.y >= r.top * size.height - slopPx &&
            position.y <= r.bottom * size.height + slopPx
    }

private fun DrawScope.drawPageImage(page: ImageBitmap?, tile: HiResTile?, filter: ColorFilter?) {
    page?.let { drawImage(it, colorFilter = filter) }
    tile?.let {
        drawImage(
            image = it.image,
            dstOffset = IntOffset(it.bounds.left.roundToInt(), it.bounds.top.roundToInt()),
            dstSize = IntSize(it.bounds.width.roundToInt(), it.bounds.height.roundToInt()),
            colorFilter = filter,
        )
    }
}

private fun DrawScope.drawRects(rects: List<PageRect>, color: Color) {
    for (r in rects) drawRect(color, r.topLeft(size), r.size(size))
}

/**
 * Re-renders the part of page [index] that's on screen at [scale], or null when none of it is.
 * [size] is the page's unzoomed size and [coords] its layout.
 */
private suspend fun PdfiumDocument.renderVisibleTile(
    index: Int,
    size: IntSize,
    scale: Float,
    coords: LayoutCoordinates,
): HiResTile? {
    val visible = coords.boundsInWindow()
    val topLeft = coords.windowToLocal(visible.topLeft)
    val bottomRight = coords.windowToLocal(visible.bottomRight)
    val fullWidth = (size.width * scale).roundToInt()
    val fullHeight = (size.height * scale).roundToInt()
    val left = (topLeft.x * scale).roundToInt().coerceIn(0, fullWidth)
    val top = (topLeft.y * scale).roundToInt().coerceIn(0, fullHeight)
    val right = (bottomRight.x * scale).roundToInt().coerceIn(left, fullWidth)
    val bottom = (bottomRight.y * scale).roundToInt().coerceIn(top, fullHeight)
    if (visible.isEmpty || right - left < 1 || bottom - top < 1) return null
    val image = renderRegion(index, fullWidth, fullHeight, left, top, right - left, bottom - top)
    return HiResTile(
        Rect(left / scale, top / scale, right / scale, bottom / scale),
        image.asImageBitmap(),
    )
}

private fun PageRect.topLeft(size: Size) = Offset(left * size.width, top * size.height)

private fun PageRect.size(size: Size) =
    Size((right - left) * size.width, (bottom - top) * size.height)

private const val HI_RES_MIN_SCALE = 1.01f

/**
 * The current zoom's sharp re-render of the part of a page that's on screen, and where it goes in
 * the page's own (unzoomed) pixel space.
 */
private class HiResTile(val bounds: Rect, val image: ImageBitmap)

/** A page's render state; the item is keyed by its page index, so this lives as long as it does. */
@Stable
private class PageItemState {
    var size by mutableStateOf(IntSize.Zero)
    var page by mutableStateOf<ImageBitmap?>(null)
    var tile by mutableStateOf<HiResTile?>(null)
    var text by mutableStateOf<PageText?>(null)
    var links by mutableStateOf<List<PageLink>>(emptyList())
    val coordinates = CoordinatesHolder()
}

/** Keeps a lazy list item composed while pinned, however far it scrolls away. */
private class PinHolder {
    private var handle: PinnableContainer.PinnedHandle? = null

    fun pin(container: PinnableContainer?) {
        if (handle == null) handle = container?.pin()
    }

    fun release() {
        handle?.release()
        handle = null
    }
}
