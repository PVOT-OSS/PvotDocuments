// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.slides

import androidx.core.graphics.ColorUtils
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
import org.prauga.documents.formats.richtext.Bullets
import org.prauga.documents.formats.richtext.ParagraphAlign
import org.prauga.documents.formats.richtext.RunStyle
import org.prauga.documents.formats.richtext.TextPosition
import org.prauga.documents.formats.richtext.TextRun
import org.prauga.documents.formats.richtext.bulletLabel
import org.prauga.documents.formats.richtext.hexColor
import org.prauga.documents.formats.richtext.mergeRuns
import org.prauga.documents.formats.richtext.odfLengthPt
import org.prauga.documents.formats.xml.XmlNode
import org.prauga.documents.formats.xml.parseXmlTree

/**
 * Decorations on the master page are drawn behind each slide. Charts, embedded objects, notes and
 * animations are not drawn.
 *
 * [file] must be a private copy: the [Presentation] keeps it to read pictures from, and deletes it
 * when closed.
 */
fun parseOdp(file: File): Presentation {
    val result =
        ZipFile(file).use { zip ->
            fun tree(name: String) =
                zip.getEntry(name)?.let { e -> zip.getInputStream(e).use(::parseXmlTree) }
            val content = tree("content.xml") ?: error("Not an OpenDocument presentation")
            OdpReader(content, OdpStyles(content, tree("styles.xml"))).read()
        }
    return Presentation(result.slides, result.width, result.height, file)
}

private const val DEFAULT_SIZE_PT = 18f
private const val HAIRLINE_PT = 0.75f
private const val LEVEL_INDENT_PT = 24f
private const val GRADIENT_MIDPOINT = 0.5f

/** How far a style's parent chain is followed, against cycles. */
private const val MAX_STYLE_DEPTH = 16

/** Outline styles are numbered 1 to 9. */
private const val MAX_OUTLINE_LEVEL = 9

private const val PERCENT = 100f
private const val CHANNEL_MAX = 255
private const val ALPHA_SHIFT = 24
private const val RGB_MASK = 0x00FFFFFF
private const val NORMAL_WEIGHT = 400
private const val BOLD_WEIGHT = 600

private val WHITESPACE = Regex("[\\n\\r\\t]+")
private val ROTATE = Regex("rotate\\s*\\(\\s*(-?[\\d.]+)")
private val TRANSLATE = Regex("translate\\s*\\(\\s*([-\\d.]+\\w*)\\s+([-\\d.]+\\w*)")
private val OUTLINE_STYLE = Regex("^(.*-outline)\\d$")

private class OdpResult(val slides: List<Slide>, val width: Float, val height: Float)

/** Every style by name, from both files (content's automatic styles win on a clash). */
private class OdpStyles(content: XmlNode, stylesXml: XmlNode?) {
    private val styles = HashMap<String, XmlNode>()
    private val listStyles = HashMap<String, XmlNode>()
    private val pageLayoutMap = HashMap<String, XmlNode>()
    private val masterMap = HashMap<String, XmlNode>()
    private val gradients = HashMap<String, XmlNode>()
    val pageLayouts: Map<String, XmlNode> = pageLayoutMap
    val masters: Map<String, XmlNode> = masterMap

    init {
        for (root in listOfNotNull(stylesXml, content)) {
            for (section in
                listOf("office:styles", "office:automatic-styles", "office:master-styles")) {
                val node = root.child(section) ?: continue
                for (s in node.children) {
                    val name = s.attr("style:name") ?: s.attr("draw:name") ?: continue
                    when (s.name) {
                        "style:style",
                        "style:default-style" -> styles[name] = s
                        "text:list-style" -> listStyles[name] = s
                        "style:page-layout" -> pageLayoutMap[name] = s
                        "style:master-page" -> masterMap[name] = s
                        "draw:gradient" -> gradients[name] = s
                    }
                }
            }
        }
    }

    /**
     * A property of [element] ("style:graphic-properties"...) for style [name], looked up through
     * its parents.
     */
    fun prop(name: String?, element: String, attribute: String): String? =
        generateSequence(name?.let { styles[it] }) { style ->
                style.attr("style:parent-style-name")?.let { styles[it] }
            }
            .take(MAX_STYLE_DEPTH)
            .firstNotNullOfOrNull { it.child(element)?.attr(attribute) }

    fun background(styleName: String?): SlideFill? = styleName?.let {
        fillOf(it, "style:drawing-page-properties")
    }

    fun fillOf(styleName: String?, element: String): SlideFill? {
        return when (prop(styleName, element, "draw:fill")) {
            "solid" ->
                hexColor(prop(styleName, element, "draw:fill-color"))?.let {
                    SlideFill.Solid(withOpacity(it, styleName, element))
                }
            "gradient" ->
                prop(styleName, element, "draw:fill-gradient-name")
                    ?.let { gradients[it] }
                    ?.let { g ->
                        val a = hexColor(g.attr("draw:start-color"))
                        val b = hexColor(g.attr("draw:end-color"))
                        if (a != null && b != null)
                            SlideFill.Solid(ColorUtils.blendARGB(a, b, GRADIENT_MIDPOINT))
                        else (a ?: b)?.let { SlideFill.Solid(it) }
                    }
            else -> null
        }
    }

    private fun withOpacity(color: Int, styleName: String?, element: String): Int {
        val opacity =
            prop(styleName, element, "draw:opacity")?.removeSuffix("%")?.toFloatOrNull()
                ?: return color
        val alpha = (opacity / PERCENT * CHANNEL_MAX).toInt().coerceIn(0, CHANNEL_MAX)
        return (color and RGB_MASK) or (alpha shl ALPHA_SHIFT)
    }

    fun lineOf(styleName: String?): SlideLine? {
        val stroke = prop(styleName, "style:graphic-properties", "draw:stroke")
        if (stroke == null || stroke == "none") return null
        val color =
            hexColor(prop(styleName, "style:graphic-properties", "svg:stroke-color"))
                ?: 0xFF000000.toInt()
        val width =
            odfLengthPt(prop(styleName, "style:graphic-properties", "svg:stroke-width"))?.takeIf {
                it > 0f
            } ?: HAIRLINE_PT
        return SlideLine(color, width)
    }

    /** The bullet for [level] of list style [name], or a plain bullet by level. */
    fun bulletFor(name: String?, level: Int): String? {
        val style = name?.let { listStyles[it] }
        val levelStyle =
            style?.children?.firstOrNull {
                (it.attr("text:level")?.toIntOrNull() ?: 1) == level + 1
            }
        return when (levelStyle?.name) {
            "text:list-level-style-bullet" ->
                levelStyle.attr("text:bullet-char")?.let { bulletLabel(it, level) }
            "text:list-level-style-number" -> null
            else -> Bullets[level % Bullets.size]
        }
    }

    /**
     * "Default-outline1" for a frame styled "Default-outline1" at level 0, "...outline3" at level
     * 2: the master's per-level outline styles.
     */
    fun outlineLevelStyle(frameStyle: String, level: Int): String? =
        generateSequence(frameStyle) { styles[it]?.attr("style:parent-style-name") }
            .take(MAX_STYLE_DEPTH)
            .firstNotNullOfOrNull { OUTLINE_STYLE.find(it) }
            ?.let { match ->
                "${match.groupValues[1]}${(level + 1).coerceIn(1, MAX_OUTLINE_LEVEL)}"
                    .takeIf { it in styles }
            }

    fun spanStyle(name: String?, base: RunStyle): RunStyle {
        if (name == null) return base
        fun t(attr: String) = prop(name, "style:text-properties", attr)
        return base.copy(
            bold = t("fo:font-weight")?.let(::isBold) ?: base.bold,
            italic = t("fo:font-style")?.let { it == "italic" || it == "oblique" } ?: base.italic,
            underline = t("style:text-underline-style")?.let { it != "none" } ?: base.underline,
            strike = t("style:text-line-through-style")?.let { it != "none" } ?: base.strike,
            color = hexColor(t("fo:color")) ?: base.color,
            highlight = t("fo:background-color")?.let(::highlightColor) ?: base.highlight,
            sizePt = scaledSize(t("fo:font-size"), base.sizePt),
        )
    }
}

private class OdpReader(private val content: XmlNode, private val styles: OdpStyles) {
    fun read(): OdpResult {
        val pages =
            content.at("office:body", "office:presentation")?.children("draw:page").orEmpty()
        val firstMaster =
            pages.firstOrNull()?.attr("draw:master-page-name")?.let { styles.masters[it] }
                ?: styles.masters.values.firstOrNull()
        val layout =
            firstMaster
                ?.attr("style:page-layout-name")
                ?.let { styles.pageLayouts[it] }
                ?.child("style:page-layout-properties")
        val width = odfLengthPt(layout?.attr("fo:page-width")) ?: 793.7f
        val height = odfLengthPt(layout?.attr("fo:page-height")) ?: 446.4f
        var number = 0
        val slides = pages.mapNotNull { page ->
            val pageStyle = page.attr("draw:style-name")
            if (
                styles.prop(
                    pageStyle,
                    "style:drawing-page-properties",
                    "presentation:visibility",
                ) == "hidden"
            )
                return@mapNotNull null
            number++
            val master = page.attr("draw:master-page-name")?.let { styles.masters[it] }
            val shapes = ArrayList<SlideShape>()
            master?.let { m -> collectShapes(m, shapes, decorationsOnly = true, number) }
            collectShapes(page, shapes, decorationsOnly = false, number)
            Slide(
                styles.background(pageStyle) ?: styles.background(master?.attr("draw:style-name")),
                shapes,
            )
        }
        return OdpResult(slides, width, height)
    }

    private fun collectShapes(
        container: XmlNode,
        out: MutableList<SlideShape>,
        decorationsOnly: Boolean,
        number: Int,
    ) {
        for (node in container.children) {
            // Placeholders on the master are templates for the slides, not drawn.
            if (
                decorationsOnly &&
                    node.attr("presentation:class") != null &&
                    node.attr("presentation:placeholder") != "false"
            )
                continue
            when (node.name) {
                "draw:frame" -> frame(node, number)?.let(out::add)
                "draw:custom-shape",
                "draw:rect",
                "draw:ellipse",
                "draw:polygon",
                "draw:path" -> shape(node, number)?.let(out::add)
                "draw:line",
                "draw:connector" -> line(node)?.let(out::add)
                "draw:g" -> collectShapes(node, out, decorationsOnly, number)
            }
        }
    }

    private fun frame(node: XmlNode, number: Int): SlideShape? {
        val frame = frameOf(node) ?: return null
        val image = node.child("draw:image")
        val tableNode = node.child("table:table")
        val box = node.child("draw:text-box")
        return when {
            image != null -> picture(node, image, frame)
            tableNode != null -> table(tableNode, frame, number)
            box != null -> textFrame(node, box, frame, number)
            else -> null
        }
    }

    private fun textFrame(
        node: XmlNode,
        box: XmlNode,
        frame: SlideFrame,
        number: Int,
    ): SlideShape? {
        val styleName = node.attr("presentation:style-name") ?: node.attr("draw:style-name")
        val text =
            text(box, styleName, number, outline = node.attr("presentation:class") == "outline")
        val fill =
            styles.fillOf(node.attr("draw:style-name") ?: styleName, "style:graphic-properties")
        val line = styles.lineOf(node.attr("draw:style-name") ?: styleName)
        return if (text.paragraphs.none { it.runs.isNotEmpty() } && fill == null && line == null)
            null
        else SlideShape.Shape(frame, SlideGeometry.Rectangle, fill, line, text)
    }

    private fun shape(node: XmlNode, number: Int): SlideShape? {
        val frame = frameOf(node) ?: return null
        val styleName = node.attr("draw:style-name") ?: node.attr("presentation:style-name")
        val fill = styles.fillOf(styleName, "style:graphic-properties")
        val line = styles.lineOf(styleName)
        val text =
            text(node, styleName, number, outline = false).takeIf { t ->
                t.paragraphs.any { it.runs.isNotEmpty() }
            }
        // Text in a shape sits in its middle unless the style says otherwise.
        val explicitAnchor =
            styles.prop(styleName, "style:graphic-properties", "draw:textarea-vertical-align")
        return if (fill == null && line == null && text == null) null
        else
            SlideShape.Shape(
                frame,
                geometry(node),
                fill,
                line,
                if (explicitAnchor == null) text?.copy(anchor = SlideTextAnchor.Middle) else text,
            )
    }

    private fun line(node: XmlNode): SlideShape? {
        val ends = listOf("svg:x1", "svg:y1", "svg:x2", "svg:y2").map { odfLengthPt(node.attr(it)) }
        if (null in ends) return null
        val coords = ends.filterNotNull()
        val x1 = coords[0]
        val y1 = coords[1]
        val x2 = coords[2]
        val y2 = coords[3]
        val line =
            styles.lineOf(node.attr("draw:style-name"))
                ?: SlideLine(0xFF000000.toInt(), HAIRLINE_PT)
        return SlideShape.Shape(
            SlideFrame(
                minOf(x1, x2),
                minOf(y1, y2),
                abs(x2 - x1),
                abs(y2 - y1),
            ),
            SlideGeometry.Line,
            null,
            line,
            null,
            flipH = (x2 < x1) != (y2 < y1),
        )
    }

    private fun table(node: XmlNode, frame: SlideFrame, number: Int): SlideShape {
        val rows =
            node.children.filter { it.name == "table:table-row" } +
                node.children
                    .filter {
                        it.name == "table:table-header-rows" || it.name == "table:table-rows"
                    }
                    .flatMap { it.children("table:table-row") }
        val columns =
            node
                .children("table:table-column")
                .sumOf { it.attr("table:number-columns-repeated")?.toIntOrNull() ?: 1 }
                .takeIf { it > 0 }
                ?: rows.maxOfOrNull { it.children.count { c -> c.name.startsWith("table:") } }
                ?: 1
        val cells = rows.map { row ->
            row.children
                .filter { it.name == "table:table-cell" || it.name == "table:covered-table-cell" }
                .map { cell ->
                    val covered = cell.name == "table:covered-table-cell"
                    val style = cell.attr("table:style-name")
                    SlideTableCell(
                        text = text(cell, style, number, outline = false),
                        fill =
                            (styles.fillOf(style, "style:graphic-properties") as? SlideFill.Solid)
                                ?.color
                                ?: hexColor(
                                    styles.prop(
                                        style,
                                        "style:table-cell-properties",
                                        "fo:background-color",
                                    )
                                ),
                        colSpan = cell.attr("table:number-columns-spanned")?.toIntOrNull() ?: 1,
                        rowSpan = cell.attr("table:number-rows-spanned")?.toIntOrNull() ?: 1,
                        covered = covered,
                    )
                }
        }
        val rowHeight = if (rows.isEmpty()) frame.height else frame.height / rows.size
        return SlideShape.Table(
            frame,
            List(columns) { frame.width / columns },
            List(rows.size) { rowHeight },
            cells,
        )
    }

    private fun text(
        container: XmlNode,
        frameStyle: String?,
        number: Int,
        outline: Boolean,
    ): SlideText {
        val paragraphs = ArrayList<SlideParagraph>()
        readBlocks(container, frameStyle, number, outline, level = -1, listStyle = null, paragraphs)
        fun graphicProp(attr: String) = styles.prop(frameStyle, "style:graphic-properties", attr)
        val anchor =
            when (graphicProp("draw:textarea-vertical-align")) {
                "middle" -> SlideTextAnchor.Middle
                "bottom" -> SlideTextAnchor.Bottom
                else -> SlideTextAnchor.Top
            }
        fun pad(side: String) =
            odfLengthPt(graphicProp("fo:padding-$side")) ?: odfLengthPt(graphicProp("fo:padding"))
        return SlideText(
            paragraphs = paragraphs,
            anchor = anchor,
            insetLeft = pad("left") ?: 7.2f,
            insetTop = pad("top") ?: 3.6f,
            insetRight = pad("right") ?: 7.2f,
            insetBottom = pad("bottom") ?: 3.6f,
            wrap =
                graphicProp("draw:auto-grow-width") != "true" &&
                    graphicProp("fo:wrap-option") != "no-wrap",
        )
    }

    private fun readBlocks(
        container: XmlNode,
        frameStyle: String?,
        number: Int,
        outline: Boolean,
        level: Int,
        listStyle: String?,
        out: MutableList<SlideParagraph>,
    ) {
        var firstInItem = true
        for (node in container.children) {
            when (node.name) {
                "text:p",
                "text:h" -> {
                    val bullet =
                        if (level >= 0 && firstInItem) styles.bulletFor(listStyle, level) else null
                    out.add(
                        paragraph(node, frameStyle, number, bullet, level.coerceAtLeast(0), outline)
                    )
                    if (level >= 0) firstInItem = false
                }
                "text:list" ->
                    readBlocks(
                        node,
                        frameStyle,
                        number,
                        outline,
                        level + 1,
                        node.attr("text:style-name") ?: listStyle,
                        out,
                    )
                "text:list-item",
                "text:list-header" -> {
                    readBlocks(node, frameStyle, number, outline, level, listStyle, out)
                }
            }
        }
    }

    private fun paragraph(
        node: XmlNode,
        frameStyle: String?,
        number: Int,
        bullet: String?,
        level: Int,
        outline: Boolean,
    ): SlideParagraph {
        val pStyle = node.attr("text:style-name")
        // Outline paragraphs take their size from the master's per-level outline style.
        val levelStyle =
            if (outline) frameStyle?.let { styles.outlineLevelStyle(it, level) } else null
        val styleChain = listOfNotNull(pStyle, levelStyle, frameStyle)
        fun textProp(attr: String): String? = styleChain.firstNotNullOfOrNull {
            styles.prop(it, "style:text-properties", attr)
        }
        fun paraProp(attr: String): String? = styleChain.firstNotNullOfOrNull {
            styles.prop(it, "style:paragraph-properties", attr)
        }
        val base = baseRun(::textProp)
        val runs = ArrayList<TextRun>()
        inline(node, base, null, number, runs)
        return SlideParagraph(
            runs = mergeRuns(runs.filter { it.text.isNotEmpty() }),
            align =
                when (paraProp("fo:text-align")) {
                    "center" -> ParagraphAlign.Center
                    "end",
                    "right" -> ParagraphAlign.End
                    "justify" -> ParagraphAlign.Justify
                    else -> ParagraphAlign.Start
                },
            bullet = bullet,
            level = level,
            spaceBeforePt = odfLengthPt(paraProp("fo:margin-top")) ?: 0f,
            emptySizePt = base.sizePt,
            marginLeftPt = odfLengthPt(paraProp("fo:margin-left")) ?: (level * LEVEL_INDENT_PT),
            indentPt = odfLengthPt(paraProp("fo:text-indent")) ?: 0f,
        )
    }

    private fun inline(
        node: XmlNode,
        style: RunStyle,
        link: String?,
        number: Int,
        out: MutableList<TextRun>,
    ) {
        for (c in node.children) {
            when (c.name) {
                XmlNode.TEXT ->
                    out.add(
                        TextRun(
                            c.text.replace(WHITESPACE, " "),
                            style.copy(link = link, underline = style.underline || link != null),
                        )
                    )
                "text:span" ->
                    inline(c, styles.spanStyle(c.attr("text:style-name"), style), link, number, out)
                "text:a" ->
                    inline(
                        c,
                        style,
                        c.attr("xlink:href")?.takeIf { !it.startsWith("#") } ?: link,
                        number,
                        out,
                    )
                "text:s" ->
                    out.add(TextRun(" ".repeat(c.attr("text:c")?.toIntOrNull() ?: 1), style))
                "text:tab" -> out.add(TextRun("\t", style))
                "text:line-break" -> out.add(TextRun("\n", style))
                "text:page-number" -> out.add(TextRun(number.toString(), style))
            }
        }
    }
}

private fun frameOf(node: XmlNode): SlideFrame? {
    val w = odfLengthPt(node.attr("svg:width"))
    val h = odfLengthPt(node.attr("svg:height"))
    if (w == null || h == null) return null
    val x = odfLengthPt(node.attr("svg:x")) ?: 0f
    val y = odfLengthPt(node.attr("svg:y")) ?: 0f
    return node.attr("draw:transform")?.let { rotatedFrame(it, x, y, w, h) }
        ?: SlideFrame(x, y, w, h)
}

/**
 * draw:transform="rotate (r) translate (x y)": the angle is in radians, counter-clockwise. Null
 * when the transform isn't a rotation and translation.
 */
private fun rotatedFrame(transform: String, x: Float, y: Float, w: Float, h: Float): SlideFrame? {
    val angle = ROTATE.find(transform)?.groupValues?.get(1)?.toFloatOrNull()
    val tx = TRANSLATE.find(transform)
    if (angle == null || tx == null) return null
    val px = odfLengthPt(tx.groupValues[1]) ?: x
    val py = odfLengthPt(tx.groupValues[2]) ?: y
    // The translate places the rotated top-left corner; recover the unrotated frame
    // by rotating that corner back around the shape's centre.
    val rad = angle.toDouble()
    val cx = px + (w / 2) * Math.cos(rad).toFloat() + (h / 2) * Math.sin(rad).toFloat()
    val cy = py - (w / 2) * Math.sin(rad).toFloat() + (h / 2) * Math.cos(rad).toFloat()
    return SlideFrame(cx - w / 2, cy - h / 2, w, h, (-Math.toDegrees(rad)).toFloat())
}

private fun picture(node: XmlNode, image: XmlNode, frame: SlideFrame): SlideShape? =
    image
        .attr("xlink:href")
        ?.takeIf { !it.contains("://") }
        ?.removePrefix("./")
        ?.let { href ->
            SlideShape.Picture(
                frame,
                href,
                description =
                    node.child("svg:desc")?.allText() ?: node.child("svg:title")?.allText(),
            )
        }

private fun geometry(node: XmlNode): SlideGeometry =
    when (node.name) {
        "draw:ellipse" -> SlideGeometry.Ellipse
        "draw:rect" ->
            if (node.attr("draw:corner-radius") != null) SlideGeometry.RoundRectangle
            else SlideGeometry.Rectangle
        else ->
            when (node.child("draw:enhanced-geometry")?.attr("draw:type")) {
                "ellipse",
                "circle" -> SlideGeometry.Ellipse
                "round-rectangle",
                "round-quadrat" -> SlideGeometry.RoundRectangle
                "isosceles-triangle",
                "right-triangle" -> SlideGeometry.Triangle
                "right-arrow" -> SlideGeometry.RightArrow
                "chevron",
                "pentagon-right" -> SlideGeometry.Chevron
                "diamond" -> SlideGeometry.Diamond
                else -> SlideGeometry.Rectangle
            }
    }

private fun baseRun(textProp: (String) -> String?) =
    RunStyle(
        bold = textProp("fo:font-weight")?.let(::isBold) ?: false,
        italic = textProp("fo:font-style").let { it == "italic" || it == "oblique" },
        underline = textProp("style:text-underline-style").let { it != null && it != "none" },
        strike = textProp("style:text-line-through-style").let { it != null && it != "none" },
        color = hexColor(textProp("fo:color")),
        sizePt = odfLengthPt(textProp("fo:font-size")) ?: DEFAULT_SIZE_PT,
        position = textProp("style:text-position")?.let(::textPosition) ?: TextPosition.Normal,
    )

private fun isBold(weight: String): Boolean =
    weight == "bold" || (weight.toIntOrNull() ?: NORMAL_WEIGHT) >= BOLD_WEIGHT

private fun textPosition(value: String): TextPosition =
    when {
        value.startsWith("super") || value.startsWith("33%") -> TextPosition.Superscript
        value.startsWith("sub") || value.startsWith("-33%") -> TextPosition.Subscript
        else -> TextPosition.Normal
    }

private fun highlightColor(value: String): Int? =
    if (value == "transparent") null else hexColor(value)

/** A font size as a length, or as a percentage of [base]. */
private fun scaledSize(value: String?, base: Float?): Float? =
    odfLengthPt(value)
        ?: value?.removeSuffix("%")?.toFloatOrNull()?.let { pct -> base?.times(pct / PERCENT) }
        ?: base
