// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.sheet

import android.util.Xml
import androidx.core.graphics.ColorUtils
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

/**
 * Formulas aren't recalculated: Excel stores each formula's last result next to it, and that's what
 * shows. Charts, images and comments aren't read.
 *
 * [file] must be a local copy: the parts sit in no fixed order in the zip (shared strings often
 * come after the sheets that use them), so it's read by random access.
 */
fun parseXlsx(file: File): Workbook =
    ZipFile(file).use { zip ->
        fun part(name: String): InputStream? = zip.getEntry(name)?.let(zip::getInputStream)

        val workbook =
            part("xl/workbook.xml")?.use(::readWorkbookPart) ?: error("Not an Excel workbook")
        val targets = part("xl/_rels/workbook.xml.rels")?.use(::readRelationships).orEmpty()
        val theme = part("xl/theme/theme1.xml")?.use(::readThemeColors).orEmpty()
        val stylesPart =
            part("xl/styles.xml")?.use { XlsxStylesReader(theme).read(it) } ?: XlsxStyles.Empty
        val strings = part("xl/sharedStrings.xml")?.use(::readSharedStrings).orEmpty()

        var cellBudget = MAX_CELLS
        var truncated = false
        val sheets =
            workbook.sheets.mapNotNull { ref ->
                if (ref.hidden) return@mapNotNull null
                val target = targets[ref.relId] ?: return@mapNotNull null
                // Chart sheets and dialog sheets have no cells.
                if (!target.contains("worksheets/")) return@mapNotNull null
                val path = if (target.startsWith("/")) target.drop(1) else "xl/$target"
                val stream = part(path) ?: return@mapNotNull null
                val parsed = stream.use {
                    XlsxWorksheetReader(
                            ref.name,
                            strings,
                            stylesPart,
                            workbook.date1904,
                            cellBudget,
                        )
                        .read(it)
                }
                cellBudget -= parsed.cellsRead
                if (parsed.truncated) truncated = true
                parsed.sheet
            }
        Workbook(sheets, stylesPart.cellStyles, truncated)
    }

private class SheetRef(val name: String, val relId: String, val hidden: Boolean)

private class WorkbookPart(val sheets: List<SheetRef>, val date1904: Boolean)

private fun parser(input: InputStream): XmlPullParser =
    Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(input, null)
    }

/**
 * Element name without its namespace prefix, so "x:sheet" and "sheet" read the same. Most files use
 * no prefix, and then nothing is allocated.
 */
private val XmlPullParser.local: String
    get() {
        val n = name
        val colon = n.indexOf(':')
        return if (colon < 0) n else n.substring(colon + 1)
    }

/**
 * The attribute [name], with or without a namespace prefix; compared in place, since this runs
 * several times for each of hundreds of thousands of cells.
 */
private fun XmlPullParser.attr(name: String): String? {
    for (i in 0 until attributeCount) {
        val n = getAttributeName(i)
        val matches =
            n == name ||
                n.indexOf(':').let { colon ->
                    colon >= 0 &&
                        n.length - colon - 1 == name.length &&
                        n.regionMatches(colon + 1, name, 0, name.length)
                }
        if (matches) return getAttributeValue(i)
    }
    return null
}

private fun readWorkbookPart(input: InputStream): WorkbookPart {
    val p = parser(input)
    val sheets = mutableListOf<SheetRef>()
    var date1904 = false
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        if (p.eventType != XmlPullParser.START_TAG) continue
        when (p.local) {
            "workbookPr" -> date1904 = p.attr("date1904").let { it == "1" || it == "true" }
            "sheet" ->
                sheets.add(
                    SheetRef(
                        name = p.attr("name").orEmpty(),
                        relId = p.attr("r:id") ?: p.attr("id").orEmpty(),
                        hidden = p.attr("state").let { it == "hidden" || it == "veryHidden" },
                    )
                )
        }
    }
    return WorkbookPart(sheets, date1904)
}

private fun readRelationships(input: InputStream): Map<String, String> {
    val p = parser(input)
    val map = HashMap<String, String>()
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        if (p.eventType == XmlPullParser.START_TAG && p.local == "Relationship") {
            val id = p.attr("Id")
            val target = p.attr("Target")
            if (id != null && target != null) map[id] = target
        }
    }
    return map
}

/** Every `<si>`'s text in order, rich-text runs joined, phonetic hints left out. */
private fun readSharedStrings(input: InputStream): List<String> {
    val p = parser(input)
    val strings = ArrayList<String>()
    val current = StringBuilder()
    var inText = false
    var phonetic = 0
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        when (p.eventType) {
            XmlPullParser.START_TAG ->
                when (p.local) {
                    "si" -> current.clear()
                    "t" -> inText = phonetic == 0
                    "rPh" -> phonetic++
                }
            XmlPullParser.TEXT -> if (inText) current.append(p.text)
            XmlPullParser.END_TAG ->
                when (p.local) {
                    "t" -> inText = false
                    "rPh" -> phonetic--
                    "si" -> strings.add(current.toString())
                }
        }
    }
    return strings
}

/**
 * The theme's twelve colors, in the order cell colors index them: Excel swaps the first two pairs,
 * so theme index 0 is the light background and 1 the dark text.
 */
private fun readThemeColors(input: InputStream): List<Int> {
    val p = parser(input)
    val byName = HashMap<String, Int>()
    var current: String? = null
    var inScheme = false
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        when (p.eventType) {
            XmlPullParser.START_TAG ->
                when (val tag = p.local) {
                    "clrScheme" -> inScheme = true
                    in THEME_COLOR_ORDER -> if (inScheme) current = tag
                    else -> {
                        val name = current
                        val color = p.schemeColor()
                        if (name != null && color != null) byName[name] = color
                    }
                }
            XmlPullParser.END_TAG ->
                when (p.local) {
                    "clrScheme" -> inScheme = false
                    current -> current = null
                }
        }
    }
    return THEME_COLOR_ORDER.map { byName[it] ?: OPAQUE_ALPHA }
}

/** An `srgbClr` or `sysClr` element's color as ARGB, or null for any other element. */
private fun XmlPullParser.schemeColor(): Int? {
    val hex =
        when (local) {
            "srgbClr" -> attr("val")
            "sysClr" ->
                attr("lastClr") ?: attr("val")?.let { if (it == "window") "FFFFFF" else "000000" }
            else -> null
        }
    return hex?.let { OPAQUE_ALPHA or it.toInt(HEX_RADIX) }
}

private class XlsxFont(
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strike: Boolean,
    val color: Int?,
)

private class XlsxStyles(val cellStyles: List<CellStyle>, val numberFormats: List<String>) {
    companion object {
        val Empty = XlsxStyles(listOf(CellStyle.Default), listOf("General"))
    }
}

/**
 * `styles.xml`'s cell formats (`cellXfs`) resolved into [CellStyle]s and number format codes, one
 * per style index a cell's `s` attribute names.
 */
private class XlsxStylesReader(private val theme: List<Int>) {
    private val customFormats = HashMap<Int, String>()
    private val fonts = ArrayList<XlsxFont>()
    private val fills = ArrayList<Int?>()
    private val styles = ArrayList<CellStyle>()
    private val formats = ArrayList<String>()

    private var section = ""
    private var bold = false
    private var italic = false
    private var underline = false
    private var strike = false
    private var fontColor: Int? = null
    private var solid = false
    private var fillColor: Int? = null
    private var xfFormat = 0
    private var xfFont = 0
    private var xfFill = 0
    private var align = CellAlign.Auto
    private var wrap = false

    fun read(input: InputStream): XlsxStyles {
        val p = parser(input)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> start(p)
                XmlPullParser.END_TAG -> end(p.local)
            }
        }
        return if (styles.isEmpty()) XlsxStyles.Empty else XlsxStyles(styles, formats)
    }

    private fun start(p: XmlPullParser) {
        when (val tag = p.local) {
            "numFmt" ->
                p.attr("numFmtId")?.toIntOrNull()?.let { id ->
                    customFormats[id] = p.attr("formatCode").orEmpty()
                }
            in STYLE_SECTIONS -> section = tag
            else ->
                when (section) {
                    "fonts" -> startFontChild(p, tag)
                    "fills" -> startFillChild(p, tag)
                    "cellXfs" -> startXfChild(p, tag)
                }
        }
    }

    private fun startFontChild(p: XmlPullParser, tag: String) {
        when (tag) {
            "font" -> {
                bold = false
                italic = false
                underline = false
                strike = false
                fontColor = null
            }
            "b" -> bold = isOn(p)
            "i" -> italic = isOn(p)
            "u" -> underline = p.attr("val") != "none"
            "strike" -> strike = isOn(p)
            "color" -> fontColor = resolveColor(p)
        }
    }

    private fun startFillChild(p: XmlPullParser, tag: String) {
        when (tag) {
            "fill" -> {
                solid = false
                fillColor = null
            }
            "patternFill" -> solid = p.attr("patternType").let { it != null && it != "none" }
            "fgColor" -> fillColor = resolveColor(p)
        }
    }

    private fun startXfChild(p: XmlPullParser, tag: String) {
        when (tag) {
            "xf" -> {
                xfFormat = p.attr("numFmtId")?.toIntOrNull() ?: 0
                xfFont = p.attr("fontId")?.toIntOrNull() ?: 0
                xfFill = p.attr("fillId")?.toIntOrNull() ?: 0
                align = CellAlign.Auto
                wrap = false
            }
            "alignment" -> {
                align =
                    when (p.attr("horizontal")) {
                        "left" -> CellAlign.Start
                        "center",
                        "centerContinuous" -> CellAlign.Center
                        "right" -> CellAlign.End
                        else -> CellAlign.Auto
                    }
                wrap = p.attr("wrapText").let { it == "1" || it == "true" }
            }
        }
    }

    private fun end(tag: String) {
        when (tag) {
            in STYLE_SECTIONS -> section = ""
            "font" ->
                if (section == "fonts")
                    fonts.add(XlsxFont(bold, italic, underline, strike, fontColor))
            "fill" -> if (section == "fills") fills.add(if (solid) fillColor else null)
            "xf" -> if (section == "cellXfs") addCellStyle()
        }
    }

    private fun addCellStyle() {
        val font = fonts.getOrNull(xfFont)
        styles.add(
            CellStyle(
                bold = font?.bold ?: false,
                italic = font?.italic ?: false,
                underline = font?.underline ?: false,
                strike = font?.strike ?: false,
                textColor = font?.color,
                fill = fills.getOrNull(xfFill),
                align = align,
                wrap = wrap,
            )
        )
        formats.add(customFormats[xfFormat] ?: BuiltInNumberFormats[xfFormat] ?: "General")
    }

    /** A font flag such as `<b/>`, which is on when the element has no `val`. */
    private fun isOn(p: XmlPullParser): Boolean =
        p.attr("val").let { it == null || it == "1" || it == "true" }

    /**
     * A `color`/`fgColor` element as ARGB, or null for "automatic" (the theme's own text or
     * background — left to the viewer, which knows whether it's showing light or dark).
     */
    private fun resolveColor(p: XmlPullParser): Int? {
        val automatic = p.attr("auto").let { it == "1" || it == "true" }
        val base = if (automatic) null else baseColor(p)
        val tint = p.attr("tint")?.toDoubleOrNull() ?: 0.0
        return base?.let { if (tint == 0.0) it else applyTint(it, tint) }
    }

    private fun baseColor(p: XmlPullParser): Int? {
        val rgb =
            p.attr("rgb")?.let { rgb ->
                val hex = rgb.takeLast(ARGB_HEX_DIGITS).padStart(ARGB_HEX_DIGITS, 'F')
                hex.toLongOrNull(HEX_RADIX)?.toInt()?.let { it or OPAQUE_ALPHA }
            }
        val themeIndex = p.attr("theme")?.toIntOrNull()
        return when {
            rgb != null -> rgb
            // Theme 0 and 1 are the document's own background and text: leave those to the viewer.
            themeIndex != null && themeIndex <= 1 -> null
            // Indexed 64 and 65 are the system foreground and background: automatic.
            else ->
                themeIndex?.let(theme::getOrNull)
                    ?: p.attr("indexed")?.toIntOrNull()?.let(INDEXED_COLORS::getOrNull)
        }
    }
}

/**
 * Excel's tint: lighten toward white (positive) or darken toward black (negative), in HSL
 * lightness.
 */
private fun applyTint(argb: Int, tint: Double): Int {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(argb, hsl)
    val l = hsl[2].toDouble()
    hsl[2] = (if (tint < 0) l * (1 + tint) else l * (1 - tint) + tint).toFloat().coerceIn(0f, 1f)
    return ColorUtils.HSLToColor(hsl)
}

private class ParsedSheet(val sheet: Sheet, val cellsRead: Int, val truncated: Boolean)

private class XlsxWorksheetReader(
    private val name: String,
    private val strings: List<String>,
    private val styles: XlsxStyles,
    private val date1904: Boolean,
    private val budget: Int,
) {
    private val rows = ArrayList<SheetRow>()
    private val colWidths = HashMap<Int, Float>()
    private val hiddenRows = HashSet<Int>()
    private val merges = ArrayList<CellRange>()
    private var defaultWidth = DEFAULT_COL_WIDTH_CHARS
    private var cellsRead = 0
    private var truncated = false

    private var rowIndex = -1
    private var rowHeight: Float? = null
    private var cells = ArrayList<SheetCell>()
    private var nextCol = 0
    private var cellCol = 0
    private var cellType = "n"
    private var cellStyle = 0
    private val value = StringBuilder()
    private var inValue = false
    private var inInline = false

    fun read(input: InputStream): ParsedSheet {
        val p = parser(input)
        while (!truncated && p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> start(p)
                XmlPullParser.TEXT -> if (inValue) value.append(p.text)
                XmlPullParser.END_TAG -> end(p.local)
            }
        }
        val sheet =
            buildSheet(name, rows, styles.cellStyles, colWidths, defaultWidth, hiddenRows, merges)
        return ParsedSheet(sheet, cellsRead, truncated)
    }

    private fun start(p: XmlPullParser) {
        when (p.local) {
            "sheetFormatPr" -> readDefaultWidth(p)
            "col" -> readColumn(p)
            "row" -> startRow(p)
            "c" -> {
                cellCol = p.attr("r")?.let(::columnOf)?.takeIf { it >= 0 } ?: nextCol
                cellType = p.attr("t") ?: "n"
                cellStyle = p.attr("s")?.toIntOrNull() ?: 0
                value.clear()
            }
            "v" -> inValue = true
            "is" -> inInline = true
            "t" -> if (inInline) inValue = true
            "mergeCell" -> p.attr("ref")?.let(::parseRange)?.let(merges::add)
        }
    }

    private fun end(tag: String) {
        when (tag) {
            "v" -> inValue = false
            "t" -> if (inInline) inValue = false
            "is" -> inInline = false
            "c" -> endCell()
            "row" -> endRow()
        }
    }

    private fun readDefaultWidth(p: XmlPullParser) {
        val explicit = p.attr("defaultColWidth")?.toFloatOrNull()
        val base = p.attr("baseColWidth")?.toFloatOrNull()
        when {
            explicit != null -> defaultWidth = explicit
            base != null -> defaultWidth = base + COLUMN_PADDING_CHARS
        }
    }

    private fun readColumn(p: XmlPullParser) {
        val min = p.attr("min")?.toIntOrNull()?.minus(1)
        val max = p.attr("max")?.toIntOrNull()?.minus(1)
        val hidden = p.attr("hidden").let { it == "1" || it == "true" }
        val width = if (hidden) 0f else p.attr("width")?.toFloatOrNull()
        if (min == null || max == null || width == null) return
        // Formatting applied to whole columns spans to column 16384; only keep what a sheet could
        // plausibly show.
        for (c in min..minOf(max, min + MAX_COLUMN_SPAN)) colWidths[c] = width
    }

    private fun startRow(p: XmlPullParser) {
        rowIndex = (p.attr("r")?.toIntOrNull()?.minus(1)) ?: (rowIndex + 1)
        rowHeight = p.attr("ht")?.toFloatOrNull()
        if (p.attr("hidden").let { it == "1" || it == "true" }) hiddenRows.add(rowIndex)
        cells = ArrayList()
        nextCol = 0
    }

    private fun endCell() {
        val raw = value.toString()
        val text = cellText(raw)
        val numeric = cellType == "n" && raw.isNotBlank()
        if (text.isNotEmpty() || cellStyle != 0) {
            cells.add(
                SheetCell(
                    cellCol,
                    text,
                    cellStyle.coerceIn(0, styles.cellStyles.lastIndex),
                    numeric,
                )
            )
        }
        nextCol = cellCol + 1
    }

    private fun cellText(raw: String): String =
        when (cellType) {
            "s" -> raw.trim().toIntOrNull()?.let { strings.getOrNull(it) }.orEmpty()
            "str",
            "inlineStr",
            "e" -> raw
            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
            "d" -> raw
            else ->
                parseNumber(raw)?.let {
                    formatSheetNumber(
                        it,
                        styles.numberFormats.getOrNull(cellStyle) ?: "General",
                        date1904,
                    )
                } ?: raw
        }

    private fun endRow() {
        if (cells.isEmpty()) return
        cells.sortBy { it.col }
        rows.add(SheetRow(rowIndex, cells, rowHeight))
        cellsRead += cells.size
        if (cellsRead >= budget) truncated = true
    }
}

/**
 * [raw] as a number, or null. Not [String.toDoubleOrNull], which screens the text with a regular
 * expression first: across a few hundred thousand cells that alone took seconds.
 */
private fun parseNumber(raw: String): Double? {
    if (raw.isEmpty()) return null
    return try {
        raw.toDouble()
    } catch (_: NumberFormatException) {
        null
    }
}

/** How many columns a single `<col>` range is allowed to fill in, past its first. */
private const val MAX_COLUMN_SPAN = 1024

/**
 * What Excel adds to `baseColWidth` for cell margins and gridlines when no default width is set.
 */
private const val COLUMN_PADDING_CHARS = 0.71f

private const val OPAQUE_ALPHA = 0xFF000000.toInt()

private const val HEX_RADIX = 16

private const val ARGB_HEX_DIGITS = 8

/** The theme color slots, in the order a cell's `theme` index counts them. */
private val THEME_COLOR_ORDER =
    listOf(
        "lt1",
        "dk1",
        "lt2",
        "dk2",
        "accent1",
        "accent2",
        "accent3",
        "accent4",
        "accent5",
        "accent6",
        "hlink",
        "folHlink",
    )

private val STYLE_SECTIONS = setOf("fonts", "fills", "cellXfs", "cellStyleXfs", "dxfs")

/** Excel's legacy 64-color palette, which older files index into. */
// RGB values from the spreadsheet format's fixed indexedColors table.
@Suppress("MagicNumber")
private val INDEXED_COLORS: List<Int> =
    listOf(
            0x000000,
            0xFFFFFF,
            0xFF0000,
            0x00FF00,
            0x0000FF,
            0xFFFF00,
            0xFF00FF,
            0x00FFFF,
            0x000000,
            0xFFFFFF,
            0xFF0000,
            0x00FF00,
            0x0000FF,
            0xFFFF00,
            0xFF00FF,
            0x00FFFF,
            0x800000,
            0x008000,
            0x000080,
            0x808000,
            0x800080,
            0x008080,
            0xC0C0C0,
            0x808080,
            0x9999FF,
            0x993366,
            0xFFFFCC,
            0xCCFFFF,
            0x660066,
            0xFF8080,
            0x0066CC,
            0xCCCCFF,
            0x000080,
            0xFF00FF,
            0xFFFF00,
            0x00FFFF,
            0x800080,
            0x800000,
            0x008080,
            0x0000FF,
            0x00CCFF,
            0xCCFFFF,
            0xCCFFCC,
            0xFFFF99,
            0x99CCFF,
            0xFF99CC,
            0xCC99FF,
            0xFFCC99,
            0x3366FF,
            0x33CCCC,
            0x99CC00,
            0xFFCC00,
            0xFF9900,
            0xFF6600,
            0x666699,
            0x969696,
            0x003366,
            0x339966,
            0x003300,
            0x333300,
            0x993300,
            0x993366,
            0x333399,
            0x333333,
        )
        .map { it or OPAQUE_ALPHA }
