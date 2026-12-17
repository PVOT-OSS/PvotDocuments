// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.slides

import androidx.core.graphics.ColorUtils
import java.io.File
import java.util.zip.ZipFile
import org.prauga.documents.formats.richtext.ParagraphAlign
import org.prauga.documents.formats.richtext.RunStyle
import org.prauga.documents.formats.richtext.TextPosition
import org.prauga.documents.formats.richtext.TextRun
import org.prauga.documents.formats.richtext.bulletLabel
import org.prauga.documents.formats.richtext.hexColor
import org.prauga.documents.formats.richtext.listNumber
import org.prauga.documents.formats.richtext.mergeRuns
import org.prauga.documents.formats.xml.XmlNode
import org.prauga.documents.formats.xml.parseXmlTree

/**
 * Charts, SmartArt, video and animations are not drawn.
 *
 * [file] must be a private copy: the [Presentation] keeps it to read pictures from, and deletes it
 * when closed.
 */
fun parsePptx(file: File): Presentation {
    val (slides, size) = ZipFile(file).use { zip -> PptxReader(zip).read() }
    return Presentation(slides, size.first, size.second, file)
}

/** EMU (English Metric Units: 914,400 to the inch, 12,700 to the point) to points. */
private fun emu(value: String?): Float? = value?.toLongOrNull()?.let { it / EMU_PER_POINT }

private const val EMU_PER_POINT = 12_700f

/** DrawingML percentages are in thousandths of a percent. */
private const val PERCENT_SCALE = 100_000f

/** Font sizes and point spacing are in hundredths of a point. */
private const val HUNDREDTHS_PER_POINT = 100f

/** Rotation is in 60,000ths of a degree. */
private const val ROTATION_UNITS_PER_DEGREE = 60_000f

/** DrawingML has nine list levels. */
private const val LIST_LEVELS = 9

private const val DEFAULT_SIZE_PT = 18f
private const val DEFAULT_LINE_WIDTH = 0.75f
private const val GRADIENT_MIDPOINT = 0.5f
private const val STRONG_BAND_TINT = 0.2f
private const val LIGHT_BAND_TINT = 0.1f
private const val CHANNEL_MAX = 255
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val RGB_MASK = 0x00FFFFFF

/** [rels] are keyed by relationship id, with targets resolved to part paths. */
private class Part(val path: String, val xml: XmlNode, val rels: Map<String, Rel>)

private class Rel(val target: String, val external: Boolean, val type: String)

/** An affine map from a group's child coordinates to the slide's, as nested groups compose. */
private data class Transform(
    val sx: Float = 1f,
    val sy: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
) {
    fun apply(f: SlideFrame) =
        SlideFrame(f.x * sx + dx, f.y * sy + dy, f.width * sx, f.height * sy, f.rotation)

    fun then(inner: Transform) =
        Transform(inner.sx * sx, inner.sy * sy, inner.dx * sx + dx, inner.dy * sy + dy)
}

private class PptxReader(private val zip: ZipFile) {
    private val partCache = HashMap<String, Part?>()

    fun part(path: String): Part? =
        partCache.getOrPut(path) {
            val entry = zip.getEntry(path) ?: return@getOrPut null
            val xml = zip.getInputStream(entry).use(::parseXmlTree)
            Part(path, xml, rels(path))
        }

    private fun rels(path: String): Map<String, Rel> {
        val dir = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/$name.rels"
        val entry = zip.getEntry(relsPath) ?: return emptyMap()
        val xml = zip.getInputStream(entry).use(::parseXmlTree)
        return xml.children("Relationship")
            .mapNotNull { r ->
                val id = r.attr("Id") ?: return@mapNotNull null
                val target = r.attr("Target") ?: return@mapNotNull null
                val external = r.attr("TargetMode") == "External"
                id to
                    Rel(
                        if (external) target else resolvePath(dir, target),
                        external,
                        r.attr("Type").orEmpty(),
                    )
            }
            .toMap()
    }

    fun read(): Pair<List<Slide>, Pair<Float, Float>> {
        val presentation = part("ppt/presentation.xml") ?: error("Not a PowerPoint presentation")
        val size = presentation.xml.child("p:sldSz")
        val width = emu(size?.attr("cx")) ?: 720f
        val height = emu(size?.attr("cy")) ?: 540f
        val defaultText = presentation.xml.child("p:defaultTextStyle")
        val slides =
            presentation.xml.child("p:sldIdLst")?.children("p:sldId").orEmpty().mapNotNull { id ->
                val rel = presentation.rels[id.attr("r:id")] ?: return@mapNotNull null
                val slide = part(rel.target) ?: return@mapNotNull null
                if (slide.xml.attr("show") == "0") return@mapNotNull null
                runCatching { SlideBuilder(this, slide, defaultText).build() }.getOrNull()
            }
        // Slide numbers count only the slides that are shown.
        return slides.mapIndexed { i, s -> s.withSlideNumber(i + 1) } to (width to height)
    }
}

/** "../media/image1.png" against "ppt/slides" is "ppt/media/image1.png". */
private fun resolvePath(dir: String, target: String): String {
    if (target.startsWith("/")) return target.drop(1)
    val parts = ArrayList(dir.split('/').filter { it.isNotEmpty() })
    for (piece in target.split('/')) {
        when (piece) {
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            ".",
            "" -> {}
            else -> parts.add(piece)
        }
    }
    return parts.joinToString("/")
}

/** A slide built before its number is known; slide-number fields are filled in afterwards. */
private class PendingSlide(val background: SlideFill?, val shapes: List<SlideShape>) {
    fun withSlideNumber(n: Int): Slide = Slide(background, shapes.map { it.withNumber(n) })
}

private fun SlideShape.withNumber(n: Int): SlideShape =
    when (this) {
        is SlideShape.Shape -> copy(text = text?.withNumber(n))
        is SlideShape.Table ->
            copy(cells = cells.map { row -> row.map { it.copy(text = it.text.withNumber(n)) } })
        is SlideShape.Picture -> this
    }

private fun SlideText.withNumber(n: Int) =
    copy(
        paragraphs =
            paragraphs.map { p ->
                p.copy(
                    runs =
                        p.runs.map {
                            if (it.text == SLIDE_NUMBER_MARK) it.copy(text = n.toString()) else it
                        }
                )
            }
    )

/** Stands in for a slide-number field until the slide's number is known. */
private const val SLIDE_NUMBER_MARK = "\u0000#"

private class SlideBuilder(
    reader: PptxReader,
    private val slide: Part,
    defaultText: XmlNode?,
) {
    private val layout: Part? =
        slide.rels.values
            .firstOrNull { it.type.endsWith("/slideLayout") }
            ?.let { reader.part(it.target) }
    private val master: Part? =
        layout
            ?.rels
            ?.values
            ?.firstOrNull { it.type.endsWith("/slideMaster") }
            ?.let { reader.part(it.target) }
    private val theme: Part? =
        master
            ?.rels
            ?.values
            ?.firstOrNull { it.type.endsWith("/theme") }
            ?.let { reader.part(it.target) }

    /** A slide or layout that brings its own color map overrides the master's. */
    private val colors =
        SlideColors(
            theme,
            sequenceOf(slide, layout).firstNotNullOfOrNull {
                it?.xml?.at("p:clrMapOvr", "a:overrideClrMapping")
            } ?: master?.xml?.child("p:clrMap"),
        )

    private val textBuilder = SlideTextBuilder(colors, slide.rels, master, defaultText)

    fun build(): PendingSlide {
        val shapes = ArrayList<SlideShape>()
        val showMaster =
            slide.xml.attr("showMasterSp") != "0" && layout?.xml?.attr("showMasterSp") != "0"
        if (showMaster) master?.let { shapes.addAll(tree(it, decorationsOnly = true)) }
        layout?.let { shapes.addAll(tree(it, decorationsOnly = true)) }
        shapes.addAll(tree(slide, decorationsOnly = false))
        return PendingSlide(background(), shapes)
    }

    private fun background(): SlideFill? =
        listOfNotNull(slide, layout, master).firstNotNullOfOrNull { part ->
            part.xml.at("p:cSld", "p:bg")?.let { bg ->
                fill(bg.child("p:bgPr"), part)
                    ?: colors.color(bg.child("p:bgRef"))?.let { SlideFill.Solid(it) }
            }
        }

    /**
     * A fill from a shape's properties: solid, the first stop of a gradient, a pattern's
     * foreground, or a picture. Null when there's none; [NoFill] when it's explicitly empty.
     */
    private fun fill(spPr: XmlNode?, part: Part): SlideFill? {
        if (spPr == null) return null
        val solid = spPr.child("a:solidFill")
        val stops =
            spPr.child("a:gradFill")?.child("a:gsLst")?.children("a:gs").orEmpty().mapNotNull {
                colors.color(it)
            }
        val pattern = spPr.child("a:pattFill")
        val blip = spPr.child("a:blipFill")
        val blipRel = blip?.let { part.rels[it.child("a:blip")?.attr("r:embed")] }
        return when {
            solid != null -> colors.color(solid)?.let { SlideFill.Solid(it) }
            stops.isNotEmpty() ->
                SlideFill.Solid(
                    if (stops.size == 1) stops[0]
                    else ColorUtils.blendARGB(stops.first(), stops.last(), GRADIENT_MIDPOINT)
                )
            pattern != null -> colors.color(pattern.child("a:fgClr"))?.let { SlideFill.Solid(it) }
            // An external picture isn't loaded; the fill falls through to what follows.
            blip != null && blipRel?.external != true ->
                blipRel?.let { SlideFill.Picture(it.target) }
            spPr.child("a:noFill") != null -> NoFill
            else -> null
        }
    }

    private fun tree(part: Part, decorationsOnly: Boolean): List<SlideShape> {
        val root = part.xml.at("p:cSld", "p:spTree") ?: return emptyList()
        val out = ArrayList<SlideShape>()
        walk(root, part, Transform(), decorationsOnly, out)
        return out
    }

    private fun walk(
        container: XmlNode,
        part: Part,
        transform: Transform,
        decorationsOnly: Boolean,
        out: MutableList<SlideShape>,
    ) {
        for (node in container.children) {
            // Placeholders on a master or layout are templates, not drawn.
            val drawn = !decorationsOnly || node.find("p:ph") == null
            when (node.name) {
                "p:sp",
                "p:cxnSp" -> if (drawn) shape(node, part, transform)?.let(out::add)
                "p:pic" -> if (drawn) picture(node, part, transform)?.let(out::add)
                "p:graphicFrame" -> table(node, part, transform)?.let(out::add)
                "p:grpSp" -> {
                    val xfrm = node.at("p:grpSpPr", "a:xfrm")
                    val inner = groupTransform(xfrm)
                    walk(node, part, transform.then(inner), decorationsOnly, out)
                }
                "mc:AlternateContent" ->
                    node.child("mc:Choice")?.let { walk(it, part, transform, decorationsOnly, out) }
            }
        }
    }

    private fun shape(node: XmlNode, part: Part, transform: Transform): SlideShape? {
        val ph = node.find("p:ph")?.let { Placeholder(it, layout, master) }
        val spPr = node.child("p:spPr")
        val xfrm =
            spPr?.child("a:xfrm")
                ?: ph?.onLayout?.at("p:spPr", "a:xfrm")
                ?: ph?.onMaster?.at("p:spPr", "a:xfrm")
        val frame = frame(xfrm) ?: return null
        val style = node.child("p:style")
        val fill = shapeFill(spPr, ph, style, part)
        val line = line(spPr?.child("a:ln"), style)
        val text =
            node
                .child("p:txBody")
                ?.let { textBuilder.text(it, ph, style) }
                ?.takeIf { t -> t.paragraphs.any { p -> p.runs.isNotEmpty() } }
        return if (fill == null && line == null && text == null) null
        else
            SlideShape.Shape(
                transform.apply(frame),
                geometry(spPr?.child("a:prstGeom")?.attr("prst"), node.name == "p:cxnSp"),
                fill,
                line,
                text,
                flipH = xfrm?.attr("flipH") == "1",
                flipV = xfrm?.attr("flipV") == "1",
            )
    }

    /** The shape's own fill, else its placeholder's, else the one its style refers to. */
    private fun shapeFill(
        spPr: XmlNode?,
        ph: Placeholder?,
        style: XmlNode?,
        part: Part,
    ): SlideFill? {
        val ownFill = fill(spPr, part)
        return when {
            ownFill === NoFill -> null
            ownFill != null -> ownFill
            ph != null ->
                (layout?.let { fill(ph.onLayout?.child("p:spPr"), it) }
                        ?: master?.let { fill(ph.onMaster?.child("p:spPr"), it) })
                    ?.takeIf { it !== NoFill }
            else ->
                style
                    ?.child("a:fillRef")
                    ?.takeIf { (it.attr("idx")?.toIntOrNull() ?: 0) > 0 }
                    ?.let { ref -> colors.color(ref)?.let { SlideFill.Solid(it) } }
        }
    }

    private fun line(ln: XmlNode?, style: XmlNode?): SlideLine? {
        val width = emu(ln?.attr("w")) ?: DEFAULT_LINE_WIDTH
        val solid = ln?.child("a:solidFill")
        val gradient = ln?.child("a:gradFill")
        val color =
            when {
                ln?.child("a:noFill") != null -> null
                solid != null -> colors.color(solid)
                gradient != null ->
                    gradient.child("a:gsLst")?.children("a:gs")?.firstOrNull()?.let(colors::color)
                else ->
                    style
                        ?.child("a:lnRef")
                        ?.takeIf { (it.attr("idx")?.toIntOrNull() ?: 0) > 0 }
                        ?.let(colors::color)
            }
        return color?.let { SlideLine(it, width) }
    }

    private fun picture(node: XmlNode, part: Part, transform: Transform): SlideShape? {
        val ph = node.find("p:ph")?.let { Placeholder(it, layout, master) }
        val xfrm =
            node.at("p:spPr", "a:xfrm")
                ?: ph?.onLayout?.at("p:spPr", "a:xfrm")
                ?: ph?.onMaster?.at("p:spPr", "a:xfrm")
        val frame = frame(xfrm)
        val blipFill = node.child("p:blipFill")
        val rel = part.rels[blipFill?.child("a:blip")?.attr("r:embed")]?.takeIf { !it.external }
        if (frame == null || blipFill == null || rel == null) return null
        val src = blipFill.child("a:srcRect")
        fun crop(n: String) = (src?.attr(n)?.toIntOrNull() ?: 0) / PERCENT_SCALE
        return SlideShape.Picture(
            transform.apply(frame),
            rel.target,
            crop("l"),
            crop("t"),
            crop("r"),
            crop("b"),
            node.find("p:cNvPr")?.attr("descr")?.takeIf { it.isNotBlank() },
        )
    }

    private fun table(node: XmlNode, part: Part, transform: Transform): SlideShape? {
        val tbl = node.find("a:tbl")
        val frame = frame(node.child("p:xfrm"))
        if (tbl == null || frame == null) return null
        val widths =
            tbl.child("a:tblGrid")?.children("a:gridCol")?.map { emu(it.attr("w")) ?: 0f }.orEmpty()
        val rows = tbl.children("a:tr")
        val heights = rows.map { emu(it.attr("h")) ?: 0f }
        val props = tbl.child("a:tblPr")
        val look =
            TableLook(
                firstRow = props?.attr("firstRow") == "1",
                banded = props?.attr("bandRow") == "1",
                accent = colors.scheme("accent1"),
            )
        val cells = rows.mapIndexed { r, row ->
            row.children("a:tc").map { tableCell(it, r, look, part) }
        }
        return SlideShape.Table(transform.apply(frame), widths, heights, cells)
    }

    private fun tableCell(tc: XmlNode, row: Int, look: TableLook, part: Part): SlideTableCell {
        val tcPr = tc.child("a:tcPr")
        val ownFill = fill(tcPr, part)
        val isHeader = look.isHeader(row)
        val text =
            tc.child("a:txBody")?.let { body ->
                textBuilder.text(
                    body,
                    null,
                    null,
                    defaultColor =
                        if (isHeader && look.accent != null && ownFill == null) 0xFFFFFFFF.toInt()
                        else null,
                    forceBold = isHeader,
                )
            } ?: SlideText(emptyList())
        return SlideTableCell(
            text.copy(
                insetLeft = emu(tcPr?.attr("marL")) ?: 7.2f,
                insetRight = emu(tcPr?.attr("marR")) ?: 7.2f,
                insetTop = emu(tcPr?.attr("marT")) ?: 3.6f,
                insetBottom = emu(tcPr?.attr("marB")) ?: 3.6f,
                anchor = anchor(tcPr?.attr("anchor")) ?: SlideTextAnchor.Top,
            ),
            look.fill(row, ownFill),
            colSpan = tc.attr("gridSpan")?.toIntOrNull() ?: 1,
            rowSpan = tc.attr("rowSpan")?.toIntOrNull() ?: 1,
            covered = tc.attr("hMerge") == "1" || tc.attr("vMerge") == "1",
        )
    }
}

/**
 * Without reading table styles, approximates PowerPoint's default (Medium Style 2): an accent
 * header row with white text, and lightly tinted bands below it.
 */
private class TableLook(val firstRow: Boolean, val banded: Boolean, val accent: Int?) {
    fun isHeader(row: Int) = firstRow && row == 0

    fun fill(row: Int, own: SlideFill?): Int? =
        when {
            own === NoFill -> null
            own is SlideFill.Solid -> own.color
            accent == null -> null
            isHeader(row) -> accent
            banded && row % 2 == (if (firstRow) 1 else 0) ->
                ColorUtils.blendARGB(0xFFFFFFFF.toInt(), accent, STRONG_BAND_TINT)
            banded -> ColorUtils.blendARGB(0xFFFFFFFF.toInt(), accent, LIGHT_BAND_TINT)
            else -> null
        }
}

/** Resolves DrawingML colors against a theme's color scheme and a color map ("bg1" -> "lt1"). */
private class SlideColors(theme: Part?, colorMapNode: XmlNode?) {
    private val themeColors: Map<String, Int> =
        theme
            ?.xml
            ?.find("a:clrScheme")
            ?.children
            ?.filter { it.name != XmlNode.TEXT }
            ?.mapNotNull { c ->
                c.children
                    .firstOrNull { it.name != XmlNode.TEXT }
                    ?.let { baseColor(it, emptyMap()) }
                    ?.let { c.name.removePrefix("a:") to it }
            }
            ?.toMap()
            .orEmpty()

    private val colorMap: Map<String, String> =
        mapOf("bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2") +
            (colorMapNode?.let { m ->
                listOf(
                        "bg1",
                        "tx1",
                        "bg2",
                        "tx2",
                        "accent1",
                        "accent2",
                        "accent3",
                        "accent4",
                        "accent5",
                        "accent6",
                        "hlink",
                        "folHlink",
                    )
                    .mapNotNull { k -> m.attr(k)?.let { k to it } }
                    .toMap()
            } ?: emptyMap())

    /** A theme color by its scheme name ("accent1", "hlink"), through the color map. */
    fun scheme(name: String): Int? = themeColors[colorMap[name] ?: name] ?: themeColors[name]

    /** The color element inside [parent] (solidFill, a color reference...), resolved to ARGB. */
    fun color(parent: XmlNode?): Int? {
        val c = parent?.children?.firstOrNull { it.name in COLOR_ELEMENTS } ?: return null
        return baseColor(c, colorMap)?.let { applyModifiers(it, c) }
    }

    private fun baseColor(c: XmlNode, map: Map<String, String>): Int? =
        when (c.name) {
            "a:srgbClr" -> c.attr("val")?.let(::hexColor)
            "a:sysClr" ->
                (c.attr("lastClr") ?: if (c.attr("val") == "window") "FFFFFF" else "000000").let(
                    ::hexColor
                )
            "a:schemeClr" ->
                c.attr("val")?.let { name ->
                    val mapped = map[name] ?: name
                    themeColors[mapped] ?: themeColors[name]
                }
            "a:prstClr" -> PresetColors[c.attr("val")]
            "a:scrgbClr" -> {
                fun pct(n: String) =
                    ((c.attr(n)?.toIntOrNull() ?: 0) / PERCENT_SCALE * CHANNEL_MAX)
                        .toInt()
                        .coerceIn(0, CHANNEL_MAX)
                0xFF000000.toInt() or
                    (pct("r") shl RED_SHIFT) or
                    (pct("g") shl GREEN_SHIFT) or
                    pct("b")
            }
            else -> null
        }

    /**
     * DrawingML's color modifiers: lightness scaled and offset, tints toward white, shades toward
     * black, and transparency.
     */
    private fun applyModifiers(argb: Int, c: XmlNode): Int {
        var color = argb
        var alpha = CHANNEL_MAX
        val hsl = FloatArray(3)
        for (m in c.children) {
            val v = (m.attr("val")?.toIntOrNull() ?: continue) / PERCENT_SCALE
            when (m.name) {
                "a:lumMod" -> {
                    ColorUtils.colorToHSL(color, hsl)
                    hsl[2] = (hsl[2] * v).coerceIn(0f, 1f)
                    color = ColorUtils.HSLToColor(hsl)
                }
                "a:lumOff" -> {
                    ColorUtils.colorToHSL(color, hsl)
                    hsl[2] = (hsl[2] + v).coerceIn(0f, 1f)
                    color = ColorUtils.HSLToColor(hsl)
                }
                "a:tint" -> color = ColorUtils.blendARGB(0xFFFFFFFF.toInt(), color, v)
                "a:shade" -> color = ColorUtils.blendARGB(0xFF000000.toInt(), color, v)
                "a:satMod" -> {
                    ColorUtils.colorToHSL(color, hsl)
                    hsl[1] = (hsl[1] * v).coerceIn(0f, 1f)
                    color = ColorUtils.HSLToColor(hsl)
                }
                "a:alpha" -> alpha = (v * CHANNEL_MAX).toInt().coerceIn(0, CHANNEL_MAX)
            }
        }
        return (color and RGB_MASK) or (alpha shl ALPHA_SHIFT)
    }

    private companion object {
        val COLOR_ELEMENTS =
            setOf("a:srgbClr", "a:schemeClr", "a:sysClr", "a:prstClr", "a:scrgbClr", "a:hslClr")
    }
}

/**
 * A placeholder's type and index, and the matching placeholders on the layout and master it
 * inherits from.
 */
private class Placeholder(ph: XmlNode, layout: Part?, master: Part?) {
    val type: String = ph.attr("type") ?: "body"
    private val idx: String? = ph.attr("idx")
    val onLayout: XmlNode? = layout?.let { find(it, layoutOnly = true) }
    val onMaster: XmlNode? = master?.let { find(it, layoutOnly = false) }

    /**
     * On a layout, the placeholder with the same index, else the same type; on the master, the one
     * of the same broad type (a subtitle inherits from the body placeholder).
     */
    private fun find(part: Part, layoutOnly: Boolean): XmlNode? {
        val shapes = ArrayList<XmlNode>()
        collect(part.xml.at("p:cSld", "p:spTree"), shapes)
        fun typeOf(n: XmlNode) = n.find("p:ph")?.attr("type") ?: "body"
        return if (layoutOnly) {
            idx?.let { i -> shapes.firstOrNull { it.find("p:ph")?.attr("idx") == i } }
                ?: shapes.firstOrNull { typeOf(it) == type }
        } else {
            shapes.firstOrNull { masterType(typeOf(it)) == masterType(type) }
        }
    }

    private fun collect(node: XmlNode?, out: MutableList<XmlNode>) {
        node ?: return
        for (c in node.children) {
            if ((c.name == "p:sp" || c.name == "p:pic") && c.find("p:ph") != null) out.add(c)
            else if (c.name == "p:grpSp") collect(c, out)
        }
    }

    private fun masterType(type: String): String =
        when (type) {
            "ctrTitle" -> "title"
            "subTitle",
            "obj" -> "body"
            else -> type
        }

    val textStyle: String =
        when (type) {
            "title",
            "ctrTitle" -> "p:titleStyle"
            "body",
            "subTitle",
            "obj" -> "p:bodyStyle"
            else -> "p:otherStyle"
        }
}

/** What a text body imposes on its runs: a table header's color and bold, a shape style's color. */
private class TextLook(val styleColor: Int?, val defaultColor: Int?, val forceBold: Boolean)

private class SlideTextBuilder(
    private val colors: SlideColors,
    private val slideRels: Map<String, Rel>,
    private val master: Part?,
    private val defaultText: XmlNode?,
) {
    fun text(
        body: XmlNode,
        ph: Placeholder?,
        style: XmlNode?,
        defaultColor: Int? = null,
        forceBold: Boolean = false,
    ): SlideText {
        val bodyPr = body.child("a:bodyPr")
        val inheritedBodyPr =
            listOfNotNull(
                bodyPr,
                ph?.onLayout?.at("p:txBody", "a:bodyPr"),
                ph?.onMaster?.at("p:txBody", "a:bodyPr"),
            )
        fun bodyAttr(n: String) = inheritedBodyPr.firstNotNullOfOrNull { it.attr(n) }
        val autofit = bodyPr?.child("a:normAutofit")
        val fontScale = autofit?.attr("fontScale")?.toIntOrNull()?.div(PERCENT_SCALE) ?: 1f
        val spacingCut = autofit?.attr("lnSpcReduction")?.toIntOrNull()?.div(PERCENT_SCALE) ?: 0f
        // A shape's own style may name its text color (white text on an accent shape).
        val look =
            TextLook(style?.child("a:fontRef")?.let { colors.color(it) }, defaultColor, forceBold)
        val counters = IntArray(LIST_LEVELS)
        val levelChain = levelChains(body, ph)
        val paragraphs =
            body.children("a:p").map { p ->
                paragraph(p, levelChain, look, counters, fontScale, spacingCut)
            }
        return SlideText(
            paragraphs = paragraphs,
            anchor = anchor(bodyAttr("anchor")) ?: SlideTextAnchor.Top,
            insetLeft = emu(bodyAttr("lIns")) ?: 7.2f,
            insetTop = emu(bodyAttr("tIns")) ?: 3.6f,
            insetRight = emu(bodyAttr("rIns")) ?: 7.2f,
            insetBottom = emu(bodyAttr("bIns")) ?: 3.6f,
            fontScale = fontScale,
            wrap = bodyAttr("wrap") != "none",
        )
    }

    /**
     * The level properties (`a:lvl{n}pPr`) that apply to a paragraph at a level, nearest first: the
     * shape's own list style, the layout's and master's placeholder, the master's text style, and
     * the presentation's defaults.
     */
    private fun levelChains(body: XmlNode, ph: Placeholder?): (Int) -> List<XmlNode> = { level ->
        val name = "a:lvl${level + 1}pPr"
        val styleName = ph?.textStyle ?: "p:otherStyle"
        listOfNotNull(
            body.at("a:lstStyle", name),
            ph?.onLayout?.at("p:txBody", "a:lstStyle", name),
            ph?.onMaster?.at("p:txBody", "a:lstStyle", name),
            master?.xml?.at("p:txStyles", styleName, name),
            defaultText?.child(name),
        )
    }

    private fun paragraph(
        p: XmlNode,
        levelChain: (Int) -> List<XmlNode>,
        look: TextLook,
        counters: IntArray,
        fontScale: Float,
        spacingCut: Float,
    ): SlideParagraph {
        val pPr = p.child("a:pPr")
        val level = (pPr?.attr("lvl")?.toIntOrNull() ?: 0).coerceIn(0, LIST_LEVELS - 1)
        val chain = listOfNotNull(pPr) + levelChain(level)
        fun pAttr(n: String) = chain.firstNotNullOfOrNull { it.attr(n) }
        fun pChild(vararg names: String): XmlNode? = chain.firstNotNullOfOrNull { c ->
            names.firstNotNullOfOrNull { c.child(it) }
        }
        val runDefaults = chain.mapNotNull { it.child("a:defRPr") }
        val sizePt =
            runDefaults
                .firstNotNullOfOrNull { it.attr("sz")?.toIntOrNull() }
                ?.div(HUNDREDTHS_PER_POINT) ?: DEFAULT_SIZE_PT
        val runs = runs(p, runDefaults, look, sizePt)
        val bullet =
            bullet(pChild("a:buAutoNum", "a:buChar", "a:buNone"), runs.isEmpty(), level, counters)
        val spaceBefore =
            pChild("a:spcBef")?.let { s ->
                s.child("a:spcPts")?.attr("val")?.toIntOrNull()?.div(HUNDREDTHS_PER_POINT)
                    ?: s.child("a:spcPct")?.attr("val")?.toIntOrNull()?.let {
                        it / PERCENT_SCALE * sizePt
                    }
            } ?: 0f
        val lineSpacing =
            pChild("a:lnSpc")?.child("a:spcPct")?.attr("val")?.toIntOrNull()?.div(PERCENT_SCALE)
                ?: 1f
        return SlideParagraph(
            runs = mergeRuns(runs.filter { it.text.isNotEmpty() }),
            align = paragraphAlign(pAttr("algn")),
            bullet = bullet,
            level = level,
            spaceBeforePt = spaceBefore * fontScale,
            lineSpacing = (lineSpacing - spacingCut).coerceAtLeast(MIN_LINE_SPACING),
            emptySizePt =
                (p.child("a:endParaRPr")?.attr("sz")?.toIntOrNull()?.div(HUNDREDTHS_PER_POINT)
                    ?: sizePt) * fontScale,
            marginLeftPt = emu(pAttr("marL")) ?: 0f,
            indentPt = emu(pAttr("indent")) ?: 0f,
        )
    }

    private fun runs(
        p: XmlNode,
        defaults: List<XmlNode>,
        look: TextLook,
        sizePt: Float,
    ): List<TextRun> =
        p.children.mapNotNull { c ->
            val text =
                when (c.name) {
                    "a:r" -> c.child("a:t")?.allText().orEmpty()
                    "a:br" -> "\n"
                    "a:fld" ->
                        if (c.attr("type") == "slidenum") SLIDE_NUMBER_MARK
                        else c.child("a:t")?.allText().orEmpty()
                    else -> null
                }
            text?.let { TextRun(it, runStyle(c.child("a:rPr"), defaults, look, sizePt)) }
        }

    private fun bullet(autoNum: XmlNode?, empty: Boolean, level: Int, counters: IntArray): String? {
        val label =
            when {
                empty -> null
                autoNum?.name == "a:buChar" -> autoNum.attr("char")?.let { bulletLabel(it, level) }
                autoNum?.name == "a:buAutoNum" -> {
                    val start = autoNum.attr("startAt")?.toIntOrNull() ?: 1
                    counters[level] = if (counters[level] == 0) start else counters[level] + 1
                    autoNumber(counters[level], autoNum.attr("type").orEmpty())
                }
                else -> null
            }
        // Numbering restarts when a paragraph without it intervenes at this level.
        if (autoNum?.name != "a:buAutoNum") counters[level] = 0
        for (deeper in level + 1 until LIST_LEVELS) counters[deeper] = 0
        return label
    }

    private fun runStyle(
        rPr: XmlNode?,
        defaults: List<XmlNode>,
        look: TextLook,
        paragraphSize: Float,
    ): RunStyle {
        val chain = listOfNotNull(rPr) + defaults
        fun attr(n: String) = chain.firstNotNullOfOrNull { it.attr(n) }
        val link =
            rPr?.child("a:hlinkClick")
                ?.attr("r:id")
                ?.let { slideRels[it] }
                ?.takeIf { it.external }
                ?.target
        val baseline = attr("baseline")?.toIntOrNull() ?: 0
        val typeface = chain.firstNotNullOfOrNull { it.child("a:latin")?.attr("typeface") }
        val underline = attr("u")
        val strike = attr("strike")
        return RunStyle(
            bold = look.forceBold || attr("b") == "1",
            italic = attr("i") == "1",
            underline = (underline != null && underline != "none") || link != null,
            strike = strike != null && strike != "noStrike",
            color = runColor(rPr, defaults, look, link != null),
            highlight = rPr?.child("a:highlight")?.let { colors.color(it) },
            sizePt = attr("sz")?.toIntOrNull()?.div(HUNDREDTHS_PER_POINT) ?: paragraphSize,
            position =
                when {
                    baseline > 0 -> TextPosition.Superscript
                    baseline < 0 -> TextPosition.Subscript
                    else -> TextPosition.Normal
                },
            monospace =
                typeface != null &&
                    listOf("Courier", "Consolas", "Mono").any {
                        typeface.contains(it, ignoreCase = true)
                    },
            link = link,
        )
    }

    // A link without its own color takes the theme's link color, as PowerPoint draws it.
    private fun runColor(
        rPr: XmlNode?,
        defaults: List<XmlNode>,
        look: TextLook,
        isLink: Boolean,
    ): Int? =
        rPr?.child("a:solidFill")?.let { colors.color(it) }
            ?: look.defaultColor
            ?: (if (isLink) colors.scheme("hlink") else null)
            ?: look.styleColor
            ?: defaults.firstNotNullOfOrNull { d ->
                d.child("a:solidFill")?.let { colors.color(it) }
            }
}

private fun groupTransform(xfrm: XmlNode?): Transform {
    if (xfrm == null) return Transform()
    val off = xfrm.child("a:off")
    val ext = xfrm.child("a:ext")
    val chOff = xfrm.child("a:chOff")
    val chExt = xfrm.child("a:chExt")
    val x = emu(off?.attr("x")) ?: 0f
    val y = emu(off?.attr("y")) ?: 0f
    val cx = emu(ext?.attr("cx")) ?: 0f
    val cy = emu(ext?.attr("cy")) ?: 0f
    val chx = emu(chOff?.attr("x")) ?: x
    val chy = emu(chOff?.attr("y")) ?: y
    val chcx = emu(chExt?.attr("cx"))?.takeIf { it > 0f } ?: cx.takeIf { it > 0f } ?: 1f
    val chcy = emu(chExt?.attr("cy"))?.takeIf { it > 0f } ?: cy.takeIf { it > 0f } ?: 1f
    val sx = if (cx > 0f) cx / chcx else 1f
    val sy = if (cy > 0f) cy / chcy else 1f
    return Transform(sx, sy, x - chx * sx, y - chy * sy)
}

private fun frame(xfrm: XmlNode?): SlideFrame? {
    val off = xfrm?.child("a:off")
    val ext = xfrm?.child("a:ext")
    if (off == null || ext == null) return null
    return SlideFrame(
        emu(off.attr("x")) ?: 0f,
        emu(off.attr("y")) ?: 0f,
        emu(ext.attr("cx")) ?: 0f,
        emu(ext.attr("cy")) ?: 0f,
        (xfrm.attr("rot")?.toFloatOrNull() ?: 0f) / ROTATION_UNITS_PER_DEGREE,
    )
}

private fun geometry(prst: String?, connector: Boolean): SlideGeometry =
    when (prst) {
        null,
        "rect" -> if (connector) SlideGeometry.Line else SlideGeometry.Rectangle
        "roundRect",
        "snipRoundRect",
        "round2SameRect" -> SlideGeometry.RoundRectangle
        "ellipse",
        "circle" -> SlideGeometry.Ellipse
        "line",
        "straightConnector1" -> SlideGeometry.Line
        "triangle",
        "rtTriangle" -> SlideGeometry.Triangle
        "rightArrow" -> SlideGeometry.RightArrow
        "chevron",
        "homePlate" -> SlideGeometry.Chevron
        "diamond" -> SlideGeometry.Diamond
        else ->
            if (prst.startsWith("bentConnector") || prst.startsWith("curvedConnector"))
                SlideGeometry.Line
            else SlideGeometry.Rectangle
    }

private fun anchor(value: String?): SlideTextAnchor? =
    when (value) {
        "t" -> SlideTextAnchor.Top
        "ctr" -> SlideTextAnchor.Middle
        "b" -> SlideTextAnchor.Bottom
        else -> null
    }

/** Marks a fill explicitly turned off, so it isn't replaced by an inherited one. */
private val NoFill = SlideFill.Solid(0)

/** DrawingML's auto-numbering schemes ("arabicPeriod", "alphaLcParenR", "romanUcPeriod"...). */
private fun autoNumber(n: Int, scheme: String): String {
    val format =
        when {
            scheme.startsWith("alphaLc") -> "lowerLetter"
            scheme.startsWith("alphaUc") -> "upperLetter"
            scheme.startsWith("romanLc") -> "lowerRoman"
            scheme.startsWith("romanUc") -> "upperRoman"
            else -> "decimal"
        }
    val number = listNumber(n, format)
    return when {
        scheme.endsWith("ParenBoth") -> "($number)"
        scheme.endsWith("ParenR") -> "$number)"
        scheme.endsWith("Plain") -> number
        scheme.endsWith("Minus") -> "- $number -"
        else -> "$number."
    }
}

private val PresetColors: Map<String?, Int> =
    mapOf(
        "black" to 0xFF000000.toInt(),
        "white" to 0xFFFFFFFF.toInt(),
        "red" to 0xFFFF0000.toInt(),
        "green" to 0xFF008000.toInt(),
        "blue" to 0xFF0000FF.toInt(),
        "yellow" to 0xFFFFFF00.toInt(),
        "gray" to 0xFF808080.toInt(),
        "orange" to 0xFFFFA500.toInt(),
        "purple" to 0xFF800080.toInt(),
    )

private fun paragraphAlign(value: String?): ParagraphAlign =
    when (value) {
        "ctr" -> ParagraphAlign.Center
        "r" -> ParagraphAlign.End
        "just",
        "dist" -> ParagraphAlign.Justify
        else -> ParagraphAlign.Start
    }

private const val MIN_LINE_SPACING = 0.5f
