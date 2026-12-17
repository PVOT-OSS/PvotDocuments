// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.sheet

import android.util.Xml
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

/**
 * OpenDocument stores each cell's displayed text alongside its value, so numbers and dates show
 * exactly as LibreOffice formatted them. Charts, images and notes aren't read.
 */
fun parseOds(file: File): Workbook =
    ZipFile(file).use { zip ->
        val content = zip.getEntry("content.xml") ?: error("Not an OpenDocument spreadsheet")
        zip.getInputStream(content).use(::readContent)
    }

private fun XmlPullParser.attr(name: String): String? {
    for (i in 0 until attributeCount) if (getAttributeName(i) == name) return getAttributeValue(i)
    return null
}

private fun isNumberChar(c: Char): Boolean = c.isDigit() || c == '.' || c == '-'

/** A length like "2.258cm", "0.889in", "64pt" or "1.2mm" in points. */
private fun lengthPt(value: String?): Float? {
    val unit = value?.dropWhile(::isNumberChar)
    val number = value?.takeWhile(::isNumberChar)?.toFloatOrNull() ?: return null
    return when (unit) {
        "cm" -> number * POINTS_PER_INCH / CM_PER_INCH
        "mm" -> number * POINTS_PER_INCH / MM_PER_INCH
        "in" -> number * POINTS_PER_INCH
        "pt" -> number
        "pc" -> number * POINTS_PER_PICA
        "px" -> number * POINTS_PER_PIXEL
        else -> null
    }
}

/** Column widths in Excel's "characters": about 7 points per character at the default font. */
private fun pointsToChars(pt: Float): Float = pt / POINTS_PER_CHAR

private fun parseColor(value: String?): Int? {
    if (value == null || !value.startsWith('#') || value.length != HEX_COLOR_LENGTH) return null
    return value.drop(1).toIntOrNull(HEX_RADIX)?.let { it or OPAQUE }
}

private fun readContent(input: InputStream): Workbook {
    val p =
        Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(input, null)
        }
    val styles = OdsStyles()
    val tables = OdsTableReader(styles)
    var reading = true
    while (reading && p.next() != XmlPullParser.END_DOCUMENT) {
        when (p.eventType) {
            XmlPullParser.START_TAG -> {
                styles.start(p)
                tables.start(p)
            }
            XmlPullParser.TEXT -> tables.characters(p.text)
            XmlPullParser.END_TAG ->
                if (p.name == "style:style") styles.end() else reading = tables.end(p.name)
        }
    }
    return Workbook(tables.sheets, styles.cellStyles, tables.truncated)
}

/** [draft] with the cell properties of the element [p] is on, if it is one that has them. */
private fun withCellProperties(draft: CellStyle, p: XmlPullParser): CellStyle =
    when (p.name) {
        "style:table-cell-properties" ->
            draft.copy(
                fill = parseColor(p.attr("fo:background-color")),
                wrap = p.attr("fo:wrap-option") == "wrap",
            )
        "style:text-properties" -> withTextProperties(draft, p)
        "style:paragraph-properties" -> draft.copy(align = cellAlign(p.attr("fo:text-align")))
        else -> draft
    }

/** The cell's text style from a `style:text-properties` element, on top of [draft]. */
private fun withTextProperties(draft: CellStyle, p: XmlPullParser): CellStyle =
    draft.copy(
        bold =
            p.attr("fo:font-weight").let {
                it == "bold" || (it?.toIntOrNull() ?: NORMAL_FONT_WEIGHT) >= MIN_BOLD_FONT_WEIGHT
            },
        italic = p.attr("fo:font-style") == "italic",
        underline = p.attr("style:text-underline-style").let { it != null && it != "none" },
        strike = p.attr("style:text-line-through-style").let { it != null && it != "none" },
        // Black is "automatic" in practice; leave it to the viewer.
        textColor = parseColor(p.attr("fo:color"))?.takeIf { it != BLACK },
    )

private fun cellAlign(value: String?): CellAlign =
    when (value) {
        "start",
        "left" -> CellAlign.Start
        "center" -> CellAlign.Center
        "end",
        "right" -> CellAlign.End
        else -> CellAlign.Auto
    }

/**
 * Automatic styles, by name: cell styles become indices into [cellStyles]; column and row styles
 * carry widths and heights.
 */
private class OdsStyles {
    val cellStyles = arrayListOf(CellStyle.Default)
    val cellStyleIndex = HashMap<String, Int>()
    val columnWidth = HashMap<String, Float>()
    val rowHeight = HashMap<String, Float>()
    val hiddenTableStyles = HashSet<String>()
    private var name: String? = null
    private var family: String? = null
    private var draft = CellStyle.Default

    fun start(p: XmlPullParser) {
        when (p.name) {
            "style:style" -> {
                name = p.attr("style:name")
                family = p.attr("style:family")
                draft = CellStyle.Default
            }
            "style:table-properties" ->
                if (family == "table" && p.attr("table:display") == "false") {
                    name?.let(hiddenTableStyles::add)
                }
            "style:table-column-properties" ->
                if (family == "table-column") {
                    storeLength(p, "style:column-width", columnWidth, ::pointsToChars)
                }
            "style:table-row-properties" ->
                if (family == "table-row") storeLength(p, "style:row-height", rowHeight) { it }
            else -> if (family == "table-cell") draft = withCellProperties(draft, p)
        }
    }

    private fun storeLength(
        p: XmlPullParser,
        attribute: String,
        into: MutableMap<String, Float>,
        convert: (Float) -> Float,
    ) {
        val styleName = name ?: return
        lengthPt(p.attr(attribute))?.let { into[styleName] = convert(it) }
    }

    fun end() {
        val styleName = name
        if (family == "table-cell" && styleName != null) {
            cellStyleIndex[styleName] = cellStyles.size
            cellStyles.add(draft)
        }
        name = null
        family = null
    }
}

/** The sheets of the document body, built up element by element as the parser reaches them. */
private class OdsTableReader(private val styles: OdsStyles) {
    val sheets = ArrayList<Sheet>()
    var truncated = false
        private set

    private var cellBudget = MAX_CELLS

    private var sheetName = ""
    private var sheetHidden = false
    private var rows = ArrayList<SheetRow>()
    private var colWidths = HashMap<Int, Float>()
    private var columnDefaultStyle = HashMap<Int, Int>()
    private var hiddenRows = HashSet<Int>()
    private var merges = ArrayList<CellRange>()
    private var nextColumn = 0
    private var rowIndex = 0

    private var rowRepeat = 1
    private var rowHidden = false
    private var rowHeightPt: Float? = null
    private var cells = ArrayList<SheetCell>()
    private var col = 0

    private var cellRepeat = 1
    private var cellStyle = 0
    private var cellNumeric = false
    private var colSpan = 1
    private var rowSpan = 1
    private val cellText = StringBuilder()
    private var paragraphs = 0
    private var inParagraph = 0
    private var inAnnotation = 0
    private var inCell = false

    private val inText: Boolean
        get() = inParagraph > 0 && inAnnotation == 0

    fun start(p: XmlPullParser) {
        when (p.name) {
            "table:table" -> startTable(p)
            "table:table-column" -> readColumn(p)
            "table:table-row" -> startRow(p)
            "table:table-cell",
            "table:covered-table-cell" -> startCell(p)
            "office:annotation" -> inAnnotation++
            "text:p",
            "text:s",
            "text:tab",
            "text:line-break" -> startText(p)
        }
    }

    private fun startText(p: XmlPullParser) {
        when (p.name) {
            "text:p" ->
                if (inCell && inAnnotation == 0) {
                    if (paragraphs > 0) cellText.append('\n')
                    paragraphs++
                    inParagraph++
                }
            "text:s" ->
                if (inText) repeat(p.attr("text:c")?.toIntOrNull() ?: 1) { cellText.append(' ') }
            "text:tab" -> if (inText) cellText.append('\t')
            "text:line-break" -> if (inText) cellText.append('\n')
        }
    }

    fun characters(value: String) {
        if (inText) cellText.append(value)
    }

    /** False once the cell budget has run out and reading should stop. */
    fun end(name: String): Boolean {
        when (name) {
            "office:annotation" -> inAnnotation--
            "text:p" -> if (inParagraph > 0) inParagraph--
            "table:table-cell",
            "table:covered-table-cell" -> {
                if (inCell) finishCell()
                inCell = false
            }
            "table:table-row" -> return endRow()
            "table:table" -> if (!sheetHidden) sheets.add(sheet())
        }
        return true
    }

    private fun startTable(p: XmlPullParser) {
        sheetName = p.attr("table:name").orEmpty()
        sheetHidden = p.attr("table:style-name") in styles.hiddenTableStyles
        rows = ArrayList()
        colWidths = HashMap()
        columnDefaultStyle = HashMap()
        hiddenRows = HashSet()
        merges = ArrayList()
        nextColumn = 0
        rowIndex = 0
    }

    private fun readColumn(p: XmlPullParser) {
        val repeat = p.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1
        val hidden = p.attr("table:visibility").let { it == "collapse" || it == "filter" }
        val width = if (hidden) 0f else p.attr("table:style-name")?.let { styles.columnWidth[it] }
        val defaultStyle =
            p.attr("table:default-cell-style-name")?.let { styles.cellStyleIndex[it] }
        for (k in 0 until minOf(repeat, MAX_COLUMN_REPEAT)) {
            width?.let { colWidths[nextColumn + k] = it }
            defaultStyle?.let { columnDefaultStyle[nextColumn + k] = it }
        }
        nextColumn += repeat
    }

    private fun startRow(p: XmlPullParser) {
        rowRepeat = p.attr("table:number-rows-repeated")?.toIntOrNull() ?: 1
        rowHidden = p.attr("table:visibility").let { it == "collapse" || it == "filter" }
        rowHeightPt = p.attr("table:style-name")?.let { styles.rowHeight[it] }
        cells = ArrayList()
        col = 0
    }

    private fun startCell(p: XmlPullParser) {
        inCell = true
        cellRepeat = p.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1
        cellStyle = p.attr("table:style-name")?.let { styles.cellStyleIndex[it] } ?: 0
        cellNumeric = p.attr("office:value-type") in NUMERIC_TYPES
        colSpan = p.attr("table:number-columns-spanned")?.toIntOrNull() ?: 1
        rowSpan = p.attr("table:number-rows-spanned")?.toIntOrNull() ?: 1
        cellText.clear()
        paragraphs = 0
    }

    private fun finishCell() {
        val value = cellText.toString()
        val style = cellStyle.takeIf { it != 0 } ?: columnDefaultStyle[col] ?: 0
        val worthKeeping = value.isNotEmpty() || styles.cellStyles[style].fill != null
        if (worthKeeping) {
            // A repeated cell with content really is repeated; empty repeats are just a gap, and
            // the last cell of a row is often "repeated" out to column 1024.
            val count =
                if (value.isEmpty() && cellRepeat > MAX_COLUMN_REPEAT) 1
                else minOf(cellRepeat, MAX_COLUMN_REPEAT)
            for (k in 0 until count) cells.add(SheetCell(col + k, value, style, cellNumeric))
            if (colSpan > 1 || rowSpan > 1)
                merges.add(CellRange(rowIndex, col, rowIndex + rowSpan - 1, col + colSpan - 1))
        }
        col += cellRepeat
    }

    private fun endRow(): Boolean {
        val repeats = minOf(rowRepeat, MAX_ROW_REPEAT)
        if (rowHidden) for (k in 0 until repeats) hiddenRows.add(rowIndex + k)
        if (cells.isNotEmpty()) {
            // Repeated rows with content are rare (a filled band); empty ones are the "rest of the
            // sheet" filler, often a million rows long.
            for (k in 0 until repeats) {
                val copy =
                    if (k == 0) cells
                    else cells.map { SheetCell(it.col, it.text, it.style, it.numeric) }
                rows.add(SheetRow(rowIndex + k, copy, rowHeightPt))
                cellBudget -= copy.size
            }
            if (cellBudget <= 0) {
                truncated = true
                sheets.add(sheet())
                return false
            }
        }
        rowIndex += rowRepeat
        return true
    }

    private fun sheet(): Sheet =
        buildSheet(
            sheetName,
            rows,
            styles.cellStyles,
            colWidths,
            DEFAULT_COL_WIDTH_CHARS,
            hiddenRows,
            merges,
        )
}

private val NUMERIC_TYPES = setOf("float", "percentage", "currency", "date", "time")

/**
 * Caps on OpenDocument's run-length repeats: they compress whole empty sheet areas, and expanding a
 * million-row filler would only waste memory.
 */
private const val MAX_COLUMN_REPEAT = 1024
private const val MAX_ROW_REPEAT = 1024

private const val POINTS_PER_CHAR = 5.25f
private const val POINTS_PER_INCH = 72f
private const val CM_PER_INCH = 2.54f
private const val MM_PER_INCH = 25.4f
private const val POINTS_PER_PICA = 12f
private const val POINTS_PER_PIXEL = 0.75f
private const val HEX_COLOR_LENGTH = 7
private const val HEX_RADIX = 16
private const val OPAQUE = 0xFF000000.toInt()
private const val BLACK = OPAQUE
private const val NORMAL_FONT_WEIGHT = 400
private const val MIN_BOLD_FONT_WEIGHT = 600
