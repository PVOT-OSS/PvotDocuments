// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.sheet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.prauga.pvot.coreui.PvotEmptyContent
import com.prauga.pvot.designsystem.components.PvotTabRow
import com.prauga.pvot.designsystem.theme.PvotSpacing
import kotlin.math.max
import kotlinx.coroutines.launch
import org.prauga.documents.R
import org.prauga.documents.formats.sheet.CellStyle
import org.prauga.documents.formats.sheet.Sheet
import org.prauga.documents.formats.sheet.SheetCell
import org.prauga.documents.formats.sheet.SheetRow
import org.prauga.documents.formats.sheet.Workbook
import org.prauga.documents.viewer.DocumentColors

// Strong skipping compares the rows by instance; they are the loaded document's and don't change.
@Suppress("UnstableCollections")
@Composable
fun CsvSheetView(rows: List<List<String>>, topPadding: Dp, modifier: Modifier = Modifier) {
    val workbook = remember(rows) { csvWorkbook(rows) }
    SpreadsheetView(workbook, topPadding, modifier)
}

private fun csvWorkbook(rows: List<List<String>>): Workbook {
    val header = CellStyle(bold = true)
    val sheetRows = rows.mapIndexed { r, cells ->
        SheetRow(
            r,
            cells.mapIndexedNotNull { c, text ->
                if (text.isEmpty()) null
                else SheetCell(c, text, if (r == 0) 1 else 0, text.toDoubleOrNull() != null)
            },
            null,
        )
    }
    val colCount = rows.maxOfOrNull { it.size } ?: 0
    val sheet =
        Sheet(
            name = "",
            rows = sheetRows.filter { it.cells.isNotEmpty() },
            rowCount = rows.size,
            colCount = colCount,
            colWidths = emptyMap(),
            defaultColWidth = CSV_COLUMN_WIDTH_CHARS,
            hiddenRows = emptySet(),
            merges = emptyList(),
        )
    return Workbook(listOf(sheet), listOf(CellStyle.Default, header), truncated = false)
}

/** CSV has no widths of its own; a little wider than Excel's default suits typical text columns. */
private const val CSV_COLUMN_WIDTH_CHARS = 14f

@Composable
fun SpreadsheetView(workbook: Workbook, topPadding: Dp, modifier: Modifier = Modifier) {
    var selected by remember(workbook) { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize().padding(top = topPadding)) {
        if (workbook.sheets.size > 1) {
            PvotTabRow(
                tabs = workbook.sheets.map { it.name },
                selectedIndex = selected,
                onSelect = { selected = it },
                scrollable = true,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background),
            )
        }
        val sheet = workbook.sheets.getOrNull(selected)
        if (sheet == null || sheet.rowCount == 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PvotEmptyContent(message = stringResource(R.string.viewer_sheet_empty))
            }
        } else {
            // Keyed on the sheet, so each tab starts at its own top-left.
            key(selected) {
                SheetGrid(sheet, workbook.styles, Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * Sizes at zoom 1, in dp, from the sheet's own units: Excel's widths count characters of the
 * default font, about 7px each plus 5px of padding, and heights are in points.
 */
private const val PX_PER_CHAR = 7f
private const val COLUMN_PADDING = 5f
private val MinRowHeight: Dp
    @Composable get() = dimensionResource(R.dimen.sheet_min_row_height)
private val HeaderHeight: Dp
    @Composable get() = dimensionResource(R.dimen.sheet_header_height)
private val RowHeaderWidth: Dp
    @Composable get() = dimensionResource(R.dimen.sheet_row_header_width)
private const val MIN_ZOOM = 0.5f
private const val MAX_ZOOM = 3f

// Strong skipping compares the styles by instance; they are the loaded workbook's and don't change.
@Suppress("UnstableCollections")
@Composable
private fun SheetGrid(sheet: Sheet, styles: List<CellStyle>, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var zoom by remember(sheet) { mutableFloatStateOf(1f) }
    var scrollX by remember(sheet) { mutableFloatStateOf(0f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val listState = rememberLazyListState()
    val measurer = rememberTextMeasurer(cacheSize = TEXT_CACHE_SIZE)
    val scope = rememberCoroutineScope()

    val edges = remember(sheet, zoom, density) { columnEdges(sheet, zoom, density) }
    val rowHeaderPx = with(density) { RowHeaderWidth.toPx() } * zoom.coerceAtLeast(1f)
    val headerPx = with(density) { HeaderHeight.toPx() } * zoom.coerceAtLeast(1f)
    val maxScrollX = (edges.last() - (viewport.width - rowHeaderPx)).coerceAtLeast(0f)
    if (scrollX > maxScrollX) scrollX = maxScrollX

    val horizontal = rememberScrollableState { delta ->
        val next = (scrollX - delta).coerceIn(0f, maxScrollX)
        val consumed = scrollX - next
        scrollX = next
        consumed
    }

    val merges = remember(sheet) { MergeIndex(sheet.merges) }
    val look = sheetLook()
    val sheetDescription =
        stringResource(R.string.viewer_sheet_description, sheet.rowCount, sheet.colCount)

    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { viewport = it }
            .semantics { contentDescription = sheetDescription }
            .pinchToZoom(sheet) { factor, centroidX ->
                val old = zoom
                val new = (old * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
                val focusX = centroidX - rowHeaderPx
                scrollX = ((scrollX + focusX) * (new / old) - focusX).coerceAtLeast(0f)
                zoom = new
                // Keep roughly the same rows in view as they grow or shrink.
                val first = listState.firstVisibleItemIndex
                val offset = (listState.firstVisibleItemScrollOffset * (new / old)).toInt()
                scope.launch { listState.scrollToItem(first, offset) }
            }
            .scrollable(horizontal, Orientation.Horizontal)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(top = with(density) { headerPx.toDp() }, bottom = PvotSpacing.L),
        ) {
            items(count = sheet.rowCount, key = { it }) { r ->
                SheetRowItem(sheet, r, zoom) {
                    RowPaint(styles, edges, scrollX, rowHeaderPx, zoom, measurer, look, merges)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(with(density) { headerPx.toDp() })) {
            drawColumnHeader(edges, scrollX, rowHeaderPx, zoom, measurer, look)
        }
    }
}

/**
 * Column edges in px at [zoom]; edges[c] is column c's left edge after the row header. A few empty
 * columns follow the used ones, as in a spreadsheet, for text to spill into.
 */
private fun columnEdges(sheet: Sheet, zoom: Float, density: Density): FloatArray {
    val columns = sheet.colCount + TRAILING_COLUMNS
    return FloatArray(columns + 1).also { e ->
        for (c in 0 until columns) {
            val chars = sheet.colWidth(c)
            val widthDp = if (chars <= 0f) 0f else chars * PX_PER_CHAR + COLUMN_PADDING
            e[c + 1] = e[c] + with(density) { widthDp.dp.toPx() } * zoom
        }
    }
}

@Composable
private fun sheetLook(): SheetLook =
    SheetLook(
        background = MaterialTheme.colorScheme.background,
        text = MaterialTheme.colorScheme.onSurface,
        headerBackground = MaterialTheme.colorScheme.surfaceContainer,
        headerText = MaterialTheme.colorScheme.onSurfaceVariant,
        grid = MaterialTheme.colorScheme.outlineVariant,
        ink = DocumentColors.ink,
        paper = DocumentColors.paper,
        textSize = MaterialTheme.typography.bodySmall.fontSize,
        cellPadding = dimensionResource(R.dimen.sheet_cell_padding),
    )

/**
 * Pinch zooms the whole grid around the fingers, reporting each change's factor and the x of the
 * fingers' centroid; one finger is left to scrolling.
 */
private fun Modifier.pinchToZoom(
    key: Any,
    onZoom: (factor: Float, centroidX: Float) -> Unit,
): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } >= 2) {
                    val factor = event.calculateZoom()
                    if (factor != 1f) onZoom(factor, event.calculateCentroid().x)
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }

/** Row [r], drawn by [paint]; read when it's drawn, so scrolling sideways only redraws it. */
@Composable
private fun SheetRowItem(sheet: Sheet, r: Int, zoom: Float, paint: () -> RowPaint) {
    if (r in sheet.hiddenRows) {
        Spacer(Modifier.height(Dp.Hairline))
    } else {
        val density = LocalDensity.current
        val heightPx =
            max(
                with(density) { MinRowHeight.toPx() },
                sheet.row(r)?.heightPt?.let { with(density) { (it * PT_TO_DP).dp.toPx() } } ?: 0f,
            ) * zoom
        Canvas(Modifier.fillMaxWidth().height(with(density) { heightPx.toDp() })) {
            drawSheetRow(sheet, r, paint())
        }
    }
}

/** Points to dp: a point is 1/72 inch, a dp 1/160, so 1pt is about 1.33dp. */
private const val PT_TO_DP = 4f / 3f

private const val TEXT_CACHE_SIZE = 512

private const val TRAILING_COLUMNS = 3
