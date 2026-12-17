// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Dp
import com.prauga.pvot.designsystem.motion.PvotDurations
import com.prauga.pvot.designsystem.motion.PvotMotion
import com.prauga.pvot.designsystem.theme.PvotSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.prauga.documents.R
import org.prauga.documents.viewer.DocumentColors

/**
 * Pages render lazily at list width as they scroll into view; when zoomed in, the visible part of
 * each on-screen page is re-rendered at the zoomed resolution once the gesture settles.
 */
@Composable
internal fun PdfView(
    document: PdfiumDocument,
    topPadding: Dp,
    search: PdfSearchState,
    navigation: PdfNavigationState,
    reading: PdfReadingSettings,
    selection: PdfSelectionState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Give cached renders and decoded pages back when the system is short of memory or the app
    // goes to the background; a large scanned PDF can otherwise hold a few hundred megabytes.
    DisposableEffect(document, context) {
        val callbacks =
            object : ComponentCallbacks2 {
                // From "running low" up: memory short while in use, or the app has been left. The
                // running levels are deprecated (newer Android sends only the hidden and background
                // ones), but older versions still send them.
                @Suppress("DEPRECATION")
                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) document.trimMemory()
                }

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Superseded by onTrimMemory")
                override fun onLowMemory() {
                    document.trimMemory()
                }
            }
        context.registerComponentCallbacks(callbacks)
        onDispose { context.unregisterComponentCallbacks(callbacks) }
    }
    PdfContent(
        document = document,
        topPadding = topPadding,
        search = search,
        navigation = navigation,
        reading = reading,
        selectionState = selection,
        modifier = modifier,
    )
}

// Only wiring is left here: the page list shares its zoom, search, navigation and selection state
// with every effect and overlay, so cutting it further would just pass that state around more.
@Suppress("LongMethod")
@Composable
private fun PdfContent(
    document: PdfiumDocument,
    topPadding: Dp,
    search: PdfSearchState,
    navigation: PdfNavigationState,
    reading: PdfReadingSettings,
    selectionState: PdfSelectionState,
    modifier: Modifier = Modifier,
) {
    val zoom = remember(document) { PdfZoomState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var matches by remember(document) { mutableStateOf<List<SearchMatch>>(emptyList()) }
    val matchesByPage = remember(matches) { matches.withIndex().groupBy { it.value.pageIndex } }

    // The pages on screen, to find which page and character a finger is over: a selection drag
    // or a handle can move from one page onto the next.
    val pages = remember(document) { PageRegistry() }
    val selection = remember(document) { PdfSelectionController(pages) }
    val viewportSettled by rememberViewportSettled(document, zoom, listState)

    val (pageStart, pageEnd) = pageSideMargins()
    val pageGapPx = with(density) { PvotSpacing.S.toPx() }
    val scroller = remember(document) { PageScroller(scope, listState, zoom, search) }
    SideEffect {
        scroller.pageStartPx = with(density) { pageStart.toPx() }
        scroller.pageEndPx = with(density) { pageEnd.toPx() }
    }

    SearchEffects(document, search, { matches }, { matches = it }, scroller::scrollToMatch)
    NavigationEffects(document, navigation, listState, zoom, pageGapPx) { page ->
        scroller.scrollToPagePoint(page, yFraction = 0f, placeAt = 0f)
    }
    KeepPlaceOnResize(document, listState, zoom)
    ReadingPositionEffects(document, reading, listState)

    // The list's box on screen, before the zoom transform, to place double taps in.
    val listCoordinates = remember { CoordinatesHolder() }
    var zoomJob by remember { mutableStateOf<Job?>(null) }

    fun toggleZoomAt(windowPosition: Offset) {
        val coords = listCoordinates.value?.takeIf { it.isAttached } ?: return
        zoomJob?.cancel()
        zoomJob = scope.launchZoomToggle(zoom, coords, windowPosition)
    }

    AutoScrollWhileDragging(
        selection = selection,
        listCoordinates = listCoordinates,
        topPadding = topPadding,
        selectionState = selectionState,
        listState = listState,
        zoom = zoom,
    )
    SelectionActions(document, selectionState, search, scope, selection)
    LaunchedEffect(selection.current) { selectionState.active = selection.current != null }
    BackHandler(enabled = selection.current != null) { selection.current = null }

    var pendingLink by remember(document) { mutableStateOf<String?>(null) }
    pendingLink?.let { link -> OpenLinkDialog(link, onDismiss = { pendingLink = null }) }

    Box(modifier = modifier) {
        PdfPageList(
            document = document,
            listState = listState,
            zoom = zoom,
            scope = scope,
            listCoordinates = listCoordinates,
            contentPadding =
                PaddingValues(
                    top = topPadding + PvotSpacing.M,
                    start = pageStart,
                    end = pageEnd,
                    // Room to scroll the last page clear of the search bar.
                    bottom = if (search.active) SearchBarClearance else PvotSpacing.M,
                ),
            matchesByPage = matchesByPage,
            currentMatch = search.currentMatch,
            viewportSettled = { viewportSettled },
            selection = { selection.current },
            pages = pages,
            pageFilter = reading.pageFilter,
            onLongPress = selection::longPress,
            onLongPressDrag = selection::longPressDrag,
            onLongPressEnd = selection::dragEnded,
            onClearSelection = { selection.current = null },
            onDoubleTap = ::toggleZoomAt,
            onLinkTap = { link ->
                val dest = link.destPage
                if (dest != null) navigation.goToPage(dest) else pendingLink = link.uri
            },
        )
        selection.current?.let { sel ->
            SelectionHandles(
                selection = sel,
                pages = pages,
                listState = listState,
                zoom = zoom,
                onDrag = selection::handleDrag,
                onDragEnd = selection::dragEnded,
                modifier = Modifier.matchParentSize(),
            )
        }
        PageOverviewLayer(document, navigation, topPadding, reading.pageFilter)
    }
}

// Strong skipping compares the matches map by instance, and it is only rebuilt when the search
// matches change.
@Suppress("UnstableCollections")
@Composable
private fun PdfPageList(
    document: PdfiumDocument,
    listState: LazyListState,
    zoom: PdfZoomState,
    scope: CoroutineScope,
    listCoordinates: CoordinatesHolder,
    contentPadding: PaddingValues,
    matchesByPage: Map<Int, List<IndexedValue<SearchMatch>>>,
    currentMatch: Int,
    viewportSettled: () -> Int,
    selection: () -> DocSelection?,
    pages: PageRegistry,
    pageFilter: ColorFilter?,
    onLongPress: (index: Int, windowPosition: Offset) -> Unit,
    onLongPressDrag: (windowPosition: Offset) -> Unit,
    onLongPressEnd: () -> Unit,
    onClearSelection: () -> Unit,
    onDoubleTap: (windowPosition: Offset) -> Unit,
    onLinkTap: (PageLink) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier =
            Modifier.fillMaxWidth()
                .onGloballyPositioned { listCoordinates.value = it }
                // The gesture sits outside graphicsLayer so it sees finger movement in screen
                // pixels. Inside the layer, movement arrives divided by the zoom factor, and a
                // page at 4x would only pan a quarter as far as the finger moved.
                .pinchZoom(zoom, listState, scope)
                // Block form, so zoom state is read in the draw phase: the parameter overload
                // reads it during composition and would recompose the whole list on every frame
                // of a pinch or pan.
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offsetX
                    translationY = zoom.offsetY
                },
        contentPadding = contentPadding,
    ) {
        items(count = document.pageCount, key = { it }) { index ->
            val pageMatches = matchesByPage[index].orEmpty()
            PdfPageItem(
                document = document,
                index = index,
                zoomScale = { zoom.scale },
                viewportSettled = viewportSettled(),
                highlights = pageMatches.flatMap { it.value.rects },
                currentHighlight =
                    pageMatches.firstOrNull { it.index == currentMatch }?.value?.rects,
                selection = selection(),
                pages = pages,
                onLongPress = { windowPosition -> onLongPress(index, windowPosition) },
                onLongPressDrag = onLongPressDrag,
                onLongPressEnd = onLongPressEnd,
                onClearSelection = onClearSelection,
                pageFilter = pageFilter,
                onDoubleTap = onDoubleTap,
                onLinkTap = onLinkTap,
            )
        }
    }
}

@Composable
private fun PageOverviewLayer(
    document: PdfiumDocument,
    navigation: PdfNavigationState,
    topPadding: Dp,
    pageFilter: ColorFilter?,
) {
    AnimatedVisibility(
        visible = navigation.overviewOpen,
        enter = fadeIn(tween(PvotDurations.Medium, easing = PvotMotion.Settle)),
        exit = fadeOut(tween(PvotDurations.Short)),
    ) {
        PdfPageOverview(
            document = document,
            currentPage = navigation.currentPage,
            topPadding = topPadding,
            pageFilter = pageFilter,
            onPick = { page ->
                navigation.overviewOpen = false
                navigation.goToPage(page)
            },
            onClose = { navigation.overviewOpen = false },
        )
    }
}

/**
 * The start and end margins of the pages. In landscape the camera cutout, and a three-button
 * navigation bar, sit at the sides; pages keep clear of them as well as the usual margin.
 */
@Composable
private fun pageSideMargins(): Pair<Dp, Dp> {
    val layoutDirection = LocalLayoutDirection.current
    val sideInsets =
        WindowInsets.displayCutout
            .union(WindowInsets.navigationBars)
            .only(WindowInsetsSides.Horizontal)
            .asPaddingValues()
    return PvotSpacing.L + sideInsets.calculateStartPadding(layoutDirection) to
        PvotSpacing.L + sideInsets.calculateEndPadding(layoutDirection)
}

/**
 * Animates to [DOUBLE_TAP_ZOOM] about [windowPosition], or back to the whole page when zoomed in.
 * [coords] is the list's box on screen, before the zoom transform.
 */
private fun CoroutineScope.launchZoomToggle(
    zoom: PdfZoomState,
    coords: LayoutCoordinates,
    windowPosition: Offset,
): Job {
    val point = coords.windowToLocal(windowPosition)
    val width = coords.size.width.toFloat()
    val height = coords.size.height.toFloat()
    val fromCentre = point - Offset(width / 2f, height / 2f)
    val startScale = zoom.scale
    val startX = zoom.offsetX
    val startY = zoom.offsetY
    val target = if (startScale > 1.01f) 1f else DOUBLE_TAP_ZOOM
    return launch {
        animate(
            startScale,
            target,
            animationSpec = tween(PvotDurations.Medium, easing = PvotMotion.Settle),
        ) { value, _ ->
            // Same anchoring as a pinch: the tapped point stays under the finger.
            val ratio = value / startScale
            val maxX = width * (value - 1f) / 2f
            val maxY = height * (value - 1f) / 2f
            zoom.scale = value
            zoom.offsetX = (fromCentre.x - (fromCentre.x - startX) * ratio).coerceIn(-maxX, maxX)
            zoom.offsetY = (fromCentre.y - (fromCentre.y - startY) * ratio).coerceIn(-maxY, maxY)
        }
    }
}

/** Scrolls the page list to points on its pages; a new scroll cancels the one still running. */
private class PageScroller(
    private val scope: CoroutineScope,
    private val listState: LazyListState,
    private val zoom: PdfZoomState,
    private val search: PdfSearchState,
) {
    var pageStartPx = 0f
    var pageEndPx = 0f
    private var job: Job? = null

    /**
     * Scrolls so the point at [yFraction] down page [pageIndex] lands [placeAt] of the way down the
     * visible area (below the top bar, above the search bar when it's open), at the current zoom.
     * With [xFraction], a zoomed-in view also pans sideways to bring that point on screen. Measured
     * from the live layout, so the keyboard or the search bar changing the viewport doesn't throw
     * it off.
     */
    fun scrollToPagePoint(
        pageIndex: Int,
        yFraction: Float,
        placeAt: Float,
        xFraction: Float? = null,
    ) {
        job?.cancel()
        job = scope.launch {
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == pageIndex }) {
                listState.scrollToItem(pageIndex)
            }
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == pageIndex } ?: return@launch
            val width = info.viewportSize.width.toFloat()
            val height = info.viewportSize.height.toFloat()
            val pageWidth = width - pageStartPx - pageEndPx
            // List coordinates: from the top-left of the list's own (unzoomed) box.
            val pointY = item.offset - info.viewportStartOffset + yFraction * item.size
            // Screen = (list - centre) * scale + centre + offset; graphicsLayer zooms about the
            // centre.
            val s = zoom.scale
            val visibleTop = info.beforeContentPadding.toFloat()
            // The search bar, riding on the keyboard, floats over the bottom of the list.
            val barHeight = if (search.active) search.barHeightPx else 0
            val visibleBottom = (height - barHeight).coerceAtLeast(visibleTop + 1f)
            val targetY = visibleTop + (visibleBottom - visibleTop) * placeAt
            if (s > 1f && xFraction != null) {
                val pointX = pageStartPx + xFraction * pageWidth
                val maxX = width * (s - 1f) / 2f
                zoom.offsetX = (-(pointX - width / 2f) * s).coerceIn(-maxX, maxX)
            }
            val delta = pointY - height / 2f - (targetY - height / 2f - zoom.offsetY) / s
            listState.animateScrollBy(delta)
        }
    }

    /** Brings [match] a third of the way down the visible area, where the eye lands first. */
    fun scrollToMatch(match: SearchMatch) {
        val rect = match.rects.first()
        scrollToPagePoint(
            pageIndex = match.pageIndex,
            yFraction = (rect.top + rect.bottom) / 2f,
            placeAt = 1f / 3f,
            xFraction = (rect.left + rect.right) / 2f,
        )
    }
}

/**
 * Inverts lightness while keeping hue (an inversion followed by a 180° hue turn), so black text on
 * white turns light on black but red stays red and blue stays blue. Each row sums to -1 on the
 * colour channels with an offset of 255: white maps to black and black to white.
 */
@Suppress("MagicNumber") // Matrix coefficients, explained above as a whole.
internal val DarkPageFilter =
    ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.574f,
                -1.430f,
                -0.144f,
                0f,
                255f,
                -0.426f,
                -0.430f,
                -0.144f,
                0f,
                255f,
                -0.426f,
                -1.430f,
                0.856f,
                0f,
                255f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        )
    )

@Composable
internal fun pagePaper(dark: Boolean): Color =
    if (dark) DocumentColors.darkPaper else DocumentColors.paper

private const val DOUBLE_TAP_ZOOM = 2.5f

private val SearchBarClearance: Dp
    @Composable get() = dimensionResource(R.dimen.pdf_search_bar_clearance)
