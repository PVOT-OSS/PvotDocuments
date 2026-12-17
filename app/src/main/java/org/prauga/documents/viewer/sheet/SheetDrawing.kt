// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.sheet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import org.prauga.documents.formats.sheet.CellAlign
import org.prauga.documents.formats.sheet.CellStyle
import org.prauga.documents.formats.sheet.Sheet
import org.prauga.documents.formats.sheet.SheetCell
import org.prauga.documents.formats.sheet.columnName

/** First column whose right edge is past [x]. */
private fun firstColumnAt(edges: FloatArray, x: Float): Int {
    var lo = 0
    var hi = edges.size - 2
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (edges[mid + 1] <= x) lo = mid + 1 else hi = mid
    }
    return lo.coerceAtLeast(0)
}

internal fun DrawScope.drawColumnHeader(
    edges: FloatArray,
    scrollX: Float,
    rowHeaderPx: Float,
    zoom: Float,
    measurer: TextMeasurer,
    look: SheetLook,
) {
    drawRect(look.headerBackground)
    val style =
        TextStyle(
            fontSize = look.textSize * zoom.coerceAtLeast(1f),
            color = look.headerText,
            textAlign = TextAlign.Center,
        )
    clipRect(left = rowHeaderPx) {
        var c = firstColumnAt(edges, scrollX)
        while (c < edges.size - 1) {
            val left = rowHeaderPx + edges[c] - scrollX
            if (left > size.width) break
            val width = edges[c + 1] - edges[c]
            if (width > 0f) {
                drawCellText(
                    measurer,
                    columnName(c),
                    style,
                    left,
                    0f,
                    width,
                    size.height,
                    wrap = false,
                    align = TextAlign.Center,
                )
                drawLine(look.grid, Offset(left + width, 0f), Offset(left + width, size.height))
            }
            c++
        }
    }
    drawLine(look.grid, Offset(0f, size.height), Offset(size.width, size.height))
}

internal fun DrawScope.drawSheetRow(sheet: Sheet, r: Int, paint: RowPaint) {
    val look = paint.look
    val rowHeaderPx = paint.rowHeaderPx
    clipRect(left = rowHeaderPx) {
        val firstVisible = firstColumnAt(paint.edges, paint.scrollX)
        drawColumnLines(r, firstVisible, paint)
        drawLine(look.grid, Offset(rowHeaderPx, size.height), Offset(size.width, size.height))
        sheet.row(r)?.cells?.let { cells -> drawCells(r, cells, firstVisible, paint) }
    }
    drawRect(look.headerBackground, size = Size(rowHeaderPx, size.height))
    drawCellText(
        paint.measurer,
        (r + 1).toString(),
        TextStyle(
            fontSize = look.textSize * paint.zoom.coerceAtLeast(1f),
            color = look.headerText,
            textAlign = TextAlign.Center,
        ),
        0f,
        0f,
        rowHeaderPx,
        size.height,
        wrap = false,
        align = TextAlign.Center,
    )
    drawLine(look.grid, Offset(rowHeaderPx, 0f), Offset(rowHeaderPx, size.height))
    drawLine(look.grid, Offset(0f, size.height), Offset(rowHeaderPx, size.height))
}

/** The grid line at the right of each visible column, except where a merge spans it. */
private fun DrawScope.drawColumnLines(r: Int, firstVisible: Int, paint: RowPaint) {
    val edges = paint.edges
    val merges = paint.merges
    var c = firstVisible
    while (c < edges.size - 1) {
        val right = paint.rowHeaderPx + edges[c + 1] - paint.scrollX
        if (right - (edges[c + 1] - edges[c]) > size.width) break
        if (merges.isEmpty || !merges.covered(r, c + 1) || merges.covered(r, c)) {
            drawLine(paint.look.grid, Offset(right, 0f), Offset(right, size.height))
        }
        c++
    }
}

private fun DrawScope.drawCells(
    r: Int,
    cells: List<SheetCell>,
    firstVisible: Int,
    paint: RowPaint,
) {
    val edges = paint.edges
    val merges = paint.merges
    // Start from a cell that may spill text into the first visible column.
    var i = cells.binarySearchBy(firstVisible) { it.col }.let { if (it < 0) -it - 1 else it }
    i = (i - 1).coerceAtLeast(0)
    while (i < cells.size) {
        val cell = cells[i]
        val left = paint.rowHeaderPx + edges[cell.col.coerceAtMost(edges.size - 1)] - paint.scrollX
        if (left > size.width) break
        val hidden = cell.col >= edges.size - 1 || (!merges.isEmpty && merges.covered(r, cell.col))
        if (!hidden) {
            val nextCol = cells.getOrNull(i + 1)?.col ?: (edges.size - 1)
            drawCell(r, cell, nextCol, left, paint)
        }
        i++
    }
}

/** [cell], whose left edge is at [left]; its text can spill as far as column [nextCol]. */
private fun DrawScope.drawCell(
    r: Int,
    cell: SheetCell,
    nextCol: Int,
    left: Float,
    paint: RowPaint,
) {
    val edges = paint.edges
    val style = paint.styles.getOrElse(cell.style) { CellStyle.Default }
    val merge = if (paint.merges.isEmpty) null else paint.merges.startingAt(r, cell.col)
    val ownRight = edges[(merge?.lastCol ?: cell.col).coerceAtMost(edges.size - 2) + 1]
    val ownWidth = ownRight - edges[cell.col]
    if (ownWidth <= 0f) return
    style.fill?.let { drawRect(Color(it), Offset(left, 0f), Size(ownWidth, size.height)) }
    if (cell.text.isEmpty()) return
    val align =
        when (style.align) {
            CellAlign.Start -> TextAlign.Start
            CellAlign.Center -> TextAlign.Center
            CellAlign.End -> TextAlign.End
            CellAlign.Auto -> if (cell.numeric) TextAlign.End else TextAlign.Start
        }
    // Text that doesn't fit spills over empty neighbours to the right, as in a spreadsheet;
    // numbers, wrapped text and centered text stay in their cell.
    val spills = !cell.numeric && !style.wrap && align == TextAlign.Start && merge == null
    val drawWidth =
        if (spills) edges[nextCol.coerceAtMost(edges.size - 1)] - edges[cell.col] else ownWidth
    val pad = paint.look.cellPadding.toPx() * paint.zoom
    clipRect(left = left, right = left + drawWidth) {
        drawCellText(
            paint.measurer,
            cell.text,
            cellTextStyle(style, align, paint),
            left + pad,
            0f,
            drawWidth - pad * 2,
            size.height,
            style.wrap,
            align,
        )
    }
}

private fun cellTextStyle(style: CellStyle, align: TextAlign, paint: RowPaint): TextStyle =
    TextStyle(
        fontSize = paint.look.textSize * paint.zoom,
        color = readableTextColor(style, paint.look),
        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration =
            when {
                style.underline && style.strike ->
                    TextDecoration.combine(
                        listOf(TextDecoration.Underline, TextDecoration.LineThrough)
                    )
                style.underline -> TextDecoration.Underline
                style.strike -> TextDecoration.LineThrough
                else -> null
            },
        textAlign = align,
    )

/** A sheet made on white paper often spells out black text, which would vanish on a dark theme. */
private fun readableTextColor(style: CellStyle, look: SheetLook): Color {
    val background = style.fill?.let { Color(it) } ?: look.background
    val own = style.textColor?.let { Color(it) }
    return when {
        own != null && contrast(own, background) >= MIN_CONTRAST -> own
        style.fill == null -> look.text
        background.luminance() > MID_LUMINANCE -> look.ink
        else -> look.paper
    }
}

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return if (la > lb) la / lb else lb / la
}

private const val MIN_CONTRAST = 2.5f
private const val MID_LUMINANCE = 0.5f

private fun DrawScope.drawCellText(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    wrap: Boolean,
    align: TextAlign,
) {
    if (width <= 1f || height <= 1f) return
    val layout: TextLayoutResult =
        measurer.measure(
            text = if (wrap) text else text.replace('\n', ' '),
            style = style.copy(textAlign = align),
            overflow = TextOverflow.Clip,
            softWrap = wrap,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            constraints = Constraints(minWidth = width.toInt(), maxWidth = width.toInt()),
        )
    val y = if (wrap) top else top + (height - layout.size.height) / 2f
    drawText(layout, topLeft = Offset(left, y))
}
