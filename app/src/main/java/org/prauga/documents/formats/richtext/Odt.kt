// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.richtext

import android.util.Xml
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

/**
 * Notes and comments aren't shown.
 *
 * [file] must be a private copy: the [RichDocument] keeps it to read images from, and deletes it
 * when closed.
 */
fun parseOdt(file: File): RichDocument {
    val styles = OdtStyles()
    val blocks =
        ZipFile(file).use { zip ->
            val content = zip.getEntry("content.xml") ?: error("Not an OpenDocument text file")
            zip.getEntry("styles.xml")?.let { entry ->
                zip.getInputStream(entry).use { styles.read(it, stopAtBody = false) }
            }
            zip.getInputStream(content).use { input ->
                val p =
                    Xml.newPullParser().apply {
                        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                        setInput(input, null)
                    }
                styles.readFrom(p)
                OdtBodyReader(p, styles).read()
            }
        }
    return RichDocument(blocks, file, styles.defaultText.sizePt ?: ODF_DEFAULT_SIZE_PT)
}

/** LibreOffice's default body font size, when a document doesn't set one. */
private const val ODF_DEFAULT_SIZE_PT = 12f

private const val POINTS_PER_INCH = 72f
private const val CM_PER_INCH = 2.54f
private const val MM_PER_INCH = 25.4f
private const val POINTS_PER_PICA = 12f
private const val POINTS_PER_PX = 0.75f
private const val NORMAL_FONT_WEIGHT = 400
private const val BOLD_FONT_WEIGHT = 600

/** Deeper than any real style hierarchy; stops a parent cycle from looping forever. */
private const val MAX_STYLE_CHAIN = 16

private const val LIST_LEVELS = 10

/** A length like "2.5cm", "1in", "12pt" or "4mm" in points. */
internal fun odfLengthPt(value: String?): Float? {
    val text = value.orEmpty()
    val isNumberChar: (Char) -> Boolean = { it.isDigit() || it == '.' || it == '-' }
    val number = text.takeWhile(isNumberChar).toFloatOrNull() ?: return null
    return when (text.dropWhile(isNumberChar)) {
        "cm" -> number * POINTS_PER_INCH / CM_PER_INCH
        "mm" -> number * POINTS_PER_INCH / MM_PER_INCH
        "in" -> number * POINTS_PER_INCH
        "pt" -> number
        "pc" -> number * POINTS_PER_PICA
        "px" -> number * POINTS_PER_PX
        else -> null
    }
}

private fun paragraphAlignOf(value: String?): ParagraphAlign? =
    when (value) {
        "center" -> ParagraphAlign.Center
        "end",
        "right" -> ParagraphAlign.End
        "justify" -> ParagraphAlign.Justify
        "start",
        "left" -> ParagraphAlign.Start
        else -> null
    }

private fun isBoldWeight(value: String): Boolean =
    value == "bold" || (value.toIntOrNull() ?: NORMAL_FONT_WEIGHT) >= BOLD_FONT_WEIGHT

private fun textPositionOf(value: String): TextPosition =
    when {
        value.startsWith("super") || value.startsWith("33%") -> TextPosition.Superscript
        value.startsWith("sub") || value.startsWith("-33%") -> TextPosition.Subscript
        else -> TextPosition.Normal
    }

/**
 * Text properties as a style sets them; null is "not set here", so styles layer over their parents.
 * A [color] of 0 means explicitly automatic.
 */
private data class OdtText(
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val color: Int? = null,
    val highlight: Int? = null,
    val sizePt: Float? = null,
    val position: TextPosition? = null,
    val monospace: Boolean? = null,
) {
    fun over(base: OdtText) =
        OdtText(
            bold ?: base.bold,
            italic ?: base.italic,
            underline ?: base.underline,
            strike ?: base.strike,
            color ?: base.color,
            highlight ?: base.highlight,
            sizePt ?: base.sizePt,
            position ?: base.position,
            monospace ?: base.monospace,
        )

    fun toStyle(link: String?) =
        RunStyle(
            bold = bold ?: false,
            italic = italic ?: false,
            underline = underline ?: (link != null),
            strike = strike ?: false,
            color = color?.takeIf { it != 0 },
            highlight = highlight,
            sizePt = sizePt,
            position = position ?: TextPosition.Normal,
            monospace = monospace ?: false,
            link = link,
        )
}

private class OdtStyle(
    val parent: String?,
    val text: OdtText,
    val align: ParagraphAlign?,
    val breakBefore: Boolean,
    val outlineLevel: Int?,
    val displayName: String?,
    val fill: Int?,
    val listStyle: String?,
)

private class PendingStyle(p: XmlPullParser) {
    val isDefault = p.name == "style:default-style"
    val name = p.attr("style:name")
    val family = p.attr("style:family")
    private val parent = p.attr("style:parent-style-name")
    private val displayName = p.attr("style:display-name")
    private val outlineLevel = p.attr("style:default-outline-level")?.toIntOrNull()
    private val listStyle = p.attr("style:list-style-name")
    var text = OdtText()
    var align: ParagraphAlign? = null
    var breakBefore = false
    var fill: Int? = null

    fun toStyle() =
        OdtStyle(parent, text, align, breakBefore, outlineLevel, displayName, fill, listStyle)
}

private class ListLevel(
    val bullet: String?,
    val format: String,
    val prefix: String,
    val suffix: String,
    val start: Int,
)

/** Every named and automatic style, plus list styles, from both `styles.xml` and `content.xml`. */
private class OdtStyles {
    val styles = HashMap<String, OdtStyle>()
    val lists = HashMap<String, MutableMap<Int, ListLevel>>()
    var defaultText = OdtText()

    fun read(input: InputStream, stopAtBody: Boolean) {
        val p =
            Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                setInput(input, null)
            }
        readUntilBody(p, stopAtBody)
    }

    /** Reads `content.xml`'s automatic styles, leaving [p] at the start of `office:body`. */
    fun readFrom(p: XmlPullParser) = readUntilBody(p, stopAtBody = true)

    private fun readUntilBody(p: XmlPullParser, stopAtBody: Boolean) {
        var style: PendingStyle? = null
        var listName: String? = null
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG ->
                    when (p.name) {
                        "office:body" -> if (stopAtBody) return
                        "style:style",
                        "style:default-style" -> style = PendingStyle(p)
                        "style:text-properties",
                        "style:paragraph-properties",
                        "style:table-cell-properties" -> readProperties(p, style)
                        "text:list-style" ->
                            listName =
                                p.attr("style:name")?.also { lists.putIfAbsent(it, HashMap()) }
                        "text:list-level-style-bullet",
                        "text:list-level-style-number" ->
                            listName?.let {
                                lists[it]?.put(
                                    (p.attr("text:level")?.toIntOrNull() ?: 1) - 1,
                                    listLevel(p),
                                )
                            }
                    }
                XmlPullParser.END_TAG ->
                    when (p.name) {
                        "style:style",
                        "style:default-style" -> {
                            style?.let(::store)
                            style = null
                        }
                        "text:list-style" -> listName = null
                    }
            }
        }
    }

    /** Properties outside a style, or in one without a family, are ignored. */
    private fun readProperties(p: XmlPullParser, style: PendingStyle?) {
        if (style?.family == null) return
        when (p.name) {
            "style:text-properties" -> style.text = textProperties(p)
            "style:paragraph-properties" -> {
                style.align = paragraphAlignOf(p.attr("fo:text-align"))
                style.breakBefore = p.attr("fo:break-before") == "page"
                style.fill = hexColor(p.attr("fo:background-color")) ?: style.fill
            }
            "style:table-cell-properties" -> style.fill = hexColor(p.attr("fo:background-color"))
        }
    }

    private fun listLevel(p: XmlPullParser): ListLevel {
        if (p.name == "text:list-level-style-bullet") {
            return ListLevel(p.attr("text:bullet-char") ?: "•", "", "", "", 1)
        }
        val format =
            when (p.attr("style:num-format")) {
                "a" -> "lowerLetter"
                "A" -> "upperLetter"
                "i" -> "lowerRoman"
                "I" -> "upperRoman"
                "",
                null -> "none"
                else -> "decimal"
            }
        return ListLevel(
            null,
            format,
            p.attr("style:num-prefix").orEmpty(),
            p.attr("style:num-suffix").orEmpty(),
            p.attr("text:start-value")?.toIntOrNull() ?: 1,
        )
    }

    private fun store(style: PendingStyle) {
        if (style.isDefault && style.family == "paragraph")
            defaultText = style.text.over(defaultText)
        style.name?.let { styles[it] = style.toStyle() }
    }

    private fun textProperties(p: XmlPullParser) =
        OdtText(
            bold = p.attr("fo:font-weight")?.let(::isBoldWeight),
            italic = p.attr("fo:font-style")?.let { it == "italic" || it == "oblique" },
            underline = p.attr("style:text-underline-style")?.let { it != "none" },
            strike = p.attr("style:text-line-through-style")?.let { it != "none" },
            color =
                hexColor(p.attr("fo:color"))
                    ?: p.attr("style:use-window-font-color")?.let { if (it == "true") 0 else null },
            highlight =
                p.attr("fo:background-color")?.let {
                    if (it == "transparent") null else hexColor(it)
                },
            sizePt = p.attr("fo:font-size")?.let(::odfLengthPt),
            position = p.attr("style:text-position")?.let(::textPositionOf),
            monospace =
                p.attr("style:font-name")?.let { font ->
                    MonospaceNames.any { font.contains(it, ignoreCase = true) }
                },
        )

    fun chain(name: String?): List<OdtStyle> {
        val out = ArrayList<OdtStyle>()
        var current = name
        while (current != null && out.size < MAX_STYLE_CHAIN) {
            val style = styles[current] ?: break
            out.add(style)
            current = style.parent
        }
        return out
    }

    fun text(name: String?): OdtText = chain(name).fold(OdtText()) { acc, s -> acc.over(s.text) }

    /** 1..6 when the paragraph style (or one it inherits) is a heading or title style. */
    fun headingOf(name: String?): Int? {
        val styleChain = chain(name)
        styleChain
            .firstNotNullOfOrNull { it.outlineLevel }
            ?.let {
                return it.coerceIn(1, MAX_HEADING_LEVEL)
            }
        val names =
            listOfNotNull(name) +
                styleChain.mapNotNull { it.parent } +
                styleChain.mapNotNull { it.displayName }
        return names.firstNotNullOfOrNull { namedHeadingLevel(it.lowercase().replace("_20_", " ")) }
    }

    companion object {
        val MonospaceNames =
            listOf("Courier", "Mono", "Consolas", "Menlo", "Liberation Mono", "DejaVu Sans Mono")
    }
}

/** Reads `office:text` into blocks, keeping list counters as it goes. */
private class OdtBodyReader(private val p: XmlPullParser, private val styles: OdtStyles) {
    /** Counters per list style, one per level. */
    private val counters = HashMap<String, IntArray>()

    fun read(): List<DocBlock> {
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "office:text")
                return body("office:text", null, 0)
        }
        return emptyList()
    }

    /**
     * Blocks until the end of [endTag]. [list] and [level] are set inside a list item, which gives
     * its first paragraph a marker. Unknown containers (sections, indexes) are walked through.
     */
    private fun body(endTag: String, list: ListContext?, level: Int): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val start = p.depth
        while (true) {
            when (p.next()) {
                XmlPullParser.END_DOCUMENT -> return blocks
                XmlPullParser.END_TAG -> if (p.name == endTag && p.depth == start) return blocks
                XmlPullParser.START_TAG ->
                    when (p.name) {
                        "text:p",
                        "text:h" -> paragraph(blocks, list?.takeMarker(level))
                        "text:list" -> blocks.addAll(listBlock(list, level))
                        "table:table" -> blocks.add(table())
                        "text:sequence-decls",
                        "office:forms",
                        "text:tracked-changes",
                        "office:annotation",
                        "text:index-title-template",
                        "text:table-of-content-source",
                        "text:alphabetical-index-source",
                        "text:illustration-index-source",
                        "text:user-index-source" -> p.skipElement()
                    }
            }
        }
    }

    /**
     * The list a list item belongs to: its style, and whether the item's marker has been used by
     * its first paragraph yet.
     */
    private class ListContext(
        val styleName: String?,
        val marker: ListMarker?,
        private var markerUsed: Boolean = false,
    ) {
        /**
         * An item's first paragraph carries its marker; any after it line up with its text, under
         * an empty marker.
         */
        fun takeMarker(level: Int): ListMarker? {
            val taken = if (markerUsed) ListMarker("", level) else marker
            markerUsed = true
            return taken
        }
    }

    private fun listBlock(parent: ListContext?, parentLevel: Int): List<DocBlock> {
        val level = if (parent == null) 0 else parentLevel + 1
        val styleName = p.attr("text:style-name") ?: parent?.styleName
        val continues =
            p.attr("text:continue-numbering") == "true" || p.attr("text:continue-list") != null
        // A new top-level list starts its numbering again, unless it says it continues.
        if (level == 0 && !continues && styleName != null) counters.remove(styleName)
        val blocks = ArrayList<DocBlock>()
        val start = p.depth
        while (true) {
            when (p.next()) {
                XmlPullParser.END_DOCUMENT -> return blocks
                XmlPullParser.END_TAG ->
                    if (p.name == "text:list" && p.depth == start) return blocks
                XmlPullParser.START_TAG ->
                    when (p.name) {
                        "text:list-item" -> {
                            val marker =
                                marker(styleName, level, p.attr("text:start-value")?.toIntOrNull())
                            blocks.addAll(
                                body("text:list-item", ListContext(styleName, marker), level)
                            )
                        }
                        "text:list-header" ->
                            blocks.addAll(
                                body(
                                    "text:list-header",
                                    ListContext(styleName, null, markerUsed = true),
                                    level,
                                )
                            )
                    }
            }
        }
    }

    private fun marker(styleName: String?, level: Int, startValue: Int?): ListMarker {
        val levels = styleName?.let { styles.lists[it] }
        val definition = levels?.get(level)
        if (definition == null || definition.bullet != null) {
            return ListMarker(
                definition?.bullet?.let { bulletLabel(it, level) } ?: Bullets[level % Bullets.size],
                level,
            )
        }
        val counts =
            counters.getOrPut(styleName) {
                IntArray(LIST_LEVELS) { lvl -> (levels[lvl]?.start ?: 1) - 1 }
            }
        val lvl = level.coerceIn(0, LIST_LEVELS - 1)
        counts[lvl] = startValue ?: (counts[lvl] + 1)
        for (deeper in lvl + 1 until LIST_LEVELS) counts[deeper] = (levels[deeper]?.start ?: 1) - 1
        val label =
            definition.prefix + listNumber(counts[lvl], definition.format) + definition.suffix
        return ListMarker(label, level)
    }

    private fun paragraph(out: MutableList<DocBlock>, marker: ListMarker?) {
        val isHeading = p.name == "text:h"
        val endTag = p.name
        val styleName = p.attr("text:style-name")
        val outline = p.attr("text:outline-level")?.toIntOrNull()
        // The default size stays unset on runs: the viewer treats it as body size.
        val base = styles.text(styleName).over(styles.defaultText.copy(sizePt = null))
        val runs = ArrayList<TextRun>()
        val after = ArrayList<DocBlock>()
        readInline(endTag, base, null, runs, after)

        val chain = styles.chain(styleName)
        val heading =
            if (isHeading)
                (outline ?: styles.headingOf(styleName) ?: 1).coerceIn(1, MAX_HEADING_LEVEL)
            else styles.headingOf(styleName)
        val paragraph =
            DocParagraph(
                runs = mergeRuns(runs),
                heading = heading,
                align = chain.firstNotNullOfOrNull { it.align } ?: ParagraphAlign.Start,
                list = marker,
            )
        if (chain.any { it.breakBefore } && out.isNotEmpty()) out.add(DocPageBreak)
        if (!(paragraph.isEmpty && after.isNotEmpty() && marker == null)) out.add(paragraph)
        out.addAll(after)
    }

    /**
     * Inline content until [endTag]: text, spans, links, spaces, tabs and breaks into [runs];
     * pictures and text boxes into [after].
     */
    private fun readInline(
        endTag: String,
        style: OdtText,
        link: String?,
        runs: MutableList<TextRun>,
        after: MutableList<DocBlock>,
    ) {
        p.readUntilEnd(endTag) { event ->
            when (event) {
                XmlPullParser.TEXT ->
                    if (p.text.isNotEmpty())
                        runs.add(TextRun(collapse(p.text), style.toStyle(link)))
                XmlPullParser.START_TAG ->
                    when (p.name) {
                        "text:span" -> {
                            val spanStyle = styles.text(p.attr("text:style-name")).over(style)
                            readInline("text:span", spanStyle, link, runs, after)
                        }
                        "text:a" -> {
                            val href = p.attr("xlink:href")?.takeIf { !it.startsWith("#") }
                            readInline(
                                "text:a",
                                styles.text(p.attr("text:style-name")).over(style),
                                href ?: link,
                                runs,
                                after,
                            )
                        }
                        "text:s" ->
                            runs.add(
                                TextRun(
                                    " ".repeat(p.attr("text:c")?.toIntOrNull() ?: 1),
                                    style.toStyle(link),
                                )
                            )
                        "text:tab" -> runs.add(TextRun("\t", style.toStyle(link)))
                        "text:line-break" -> runs.add(TextRun("\n", style.toStyle(link)))
                        "draw:frame" -> frame(after)
                        "text:note",
                        "office:annotation",
                        "text:bookmark-ref",
                        "text:tracked-changes" -> p.skipElement()
                    }
            }
        }
    }

    /** XML whitespace in ODF text collapses to single spaces; real runs of spaces are `text:s`. */
    private fun collapse(text: String): String =
        if (text.any { it == '\n' || it == '\r' || it == '\t' }) text.replace(Whitespace, " ")
        else text

    private fun frame(after: MutableList<DocBlock>) {
        val widthPt = odfLengthPt(p.attr("svg:width"))
        val heightPt = odfLengthPt(p.attr("svg:height"))
        var description: String? = p.attr("draw:name")
        var image: String? = null
        p.readUntilEnd("draw:frame") { event ->
            if (event == XmlPullParser.START_TAG)
                when (p.name) {
                    // A frame may carry several renditions of one picture; the first is enough.
                    "draw:image" ->
                        if (image == null)
                            image =
                                p.attr("xlink:href")
                                    ?.takeIf { !it.contains("://") }
                                    ?.removePrefix("./")
                    "draw:text-box" -> after.addAll(body("draw:text-box", null, 0))
                    "svg:desc",
                    "svg:title" -> {
                        if (p.next() == XmlPullParser.TEXT) description = p.text
                    }
                }
        }
        image?.let { after.add(DocImage(it, widthPt, heightPt, description)) }
    }

    private fun table(): DocTable {
        val rows = ArrayList<List<DocTableCell>>()
        p.readUntilEnd("table:table") { event ->
            if (event == XmlPullParser.START_TAG && p.name == "table:table-row")
                rows.add(tableRow())
        }
        return DocTable(rows)
    }

    private fun tableRow(): List<DocTableCell> {
        val cells = ArrayList<DocTableCell>()
        p.readUntilEnd("table:table-row") { event ->
            if (event == XmlPullParser.START_TAG)
                when (p.name) {
                    "table:table-cell" -> {
                        val span =
                            p.attr("table:number-columns-spanned")?.toIntOrNull()?.coerceAtLeast(1)
                                ?: 1
                        val repeat =
                            (p.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1).coerceIn(
                                1,
                                MaxRepeat,
                            )
                        val fill =
                            styles.chain(p.attr("table:style-name")).firstNotNullOfOrNull {
                                it.fill
                            }
                        val blocks = body("table:table-cell", null, 0)
                        repeat(repeat) { cells.add(DocTableCell(blocks, span, fill)) }
                    }
                    "table:covered-table-cell" -> {
                        val repeat =
                            (p.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1).coerceIn(
                                1,
                                MaxRepeat,
                            )
                        p.skipElement()
                        // Covered by a cell to the left (column span) or above (row span): the
                        // spanning cell already accounts for columns, so only rows need a
                        // filler.
                        if (cells.isEmpty() || cells.last().colSpan == 1)
                            repeat(repeat) {
                                cells.add(DocTableCell(emptyList(), 1, null, covered = true))
                            }
                    }
                }
        }
        return cells
    }

    private companion object {
        const val MaxRepeat = 64
        val Whitespace = Regex("[\\s]+")
    }
}
