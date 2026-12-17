// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.richtext

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prauga.pvot.designsystem.theme.PvotShapes
import com.prauga.pvot.designsystem.theme.PvotSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.prauga.documents.R
import org.prauga.documents.formats.richtext.DocBlock
import org.prauga.documents.formats.richtext.DocImage
import org.prauga.documents.formats.richtext.DocPageBreak
import org.prauga.documents.formats.richtext.DocParagraph
import org.prauga.documents.formats.richtext.DocTable
import org.prauga.documents.formats.richtext.ListMarker
import org.prauga.documents.formats.richtext.ParagraphAlign
import org.prauga.documents.formats.richtext.RichDocument
import org.prauga.documents.viewer.DocumentColors
import org.prauga.documents.viewer.pdf.OpenLinkDialog

/** Reflowed to the screen's width rather than laid out as pages. */
@Composable
fun RichDocumentView(document: RichDocument, topPadding: Dp, modifier: Modifier = Modifier) {
    val bodyPt = remember(document) { bodySizePt(document.blocks, document.defaultSizePt) }
    var pendingLink by remember(document) { mutableStateOf<String?>(null) }
    pendingLink?.let { OpenLinkDialog(it, onDismiss = { pendingLink = null }) }
    val scale = TextScale(bodyPt, MaterialTheme.typography.bodyLarge.fontSize)
    val openLink: (String) -> Unit = { link -> pendingLink = link }
    SelectionContainer {
        LazyColumn(
            modifier = modifier,
            contentPadding =
                PaddingValues(
                    top = topPadding + PvotSpacing.L,
                    start = PvotSpacing.L,
                    end = PvotSpacing.L,
                    bottom = PvotSpacing.L,
                ),
        ) {
            items(document.blocks) { block -> Block(block, document, scale, openLink) }
        }
    }
}

/**
 * The size most of the document's body text is set in (runs without a size are at [defaultPt]): the
 * base that other sizes are scaled from.
 */
private fun bodySizePt(blocks: List<DocBlock>, defaultPt: Float): Float {
    val counts = HashMap<Float, Int>()
    for (block in blocks) {
        if (block !is DocParagraph || block.heading != null) continue
        for (run in block.runs) {
            val size = run.style.sizePt ?: defaultPt
            counts[size] = (counts[size] ?: 0) + run.text.length
        }
    }
    return counts.maxByOrNull { it.value }?.key ?: defaultPt
}

/**
 * [openLink] opens a link from the document, after asking; [cellFill] is the fill of the table cell
 * the block sits in, so its text color is checked against that.
 */
@Composable
private fun Block(
    block: DocBlock,
    document: RichDocument,
    scale: TextScale,
    openLink: (String) -> Unit,
    cellFill: Color? = null,
) {
    when (block) {
        is DocParagraph -> Paragraph(block, scale, openLink, cellFill)
        is DocTable -> Table(block, document, scale, openLink)
        is DocImage -> Picture(block, document)
        DocPageBreak ->
            Box(
                Modifier.fillMaxWidth()
                    .padding(vertical = PvotSpacing.M)
                    .height(dimensionResource(R.dimen.document_rule))
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
    }
}

@Composable
private fun Paragraph(
    paragraph: DocParagraph,
    scale: TextScale,
    openLink: (String) -> Unit,
    cellFill: Color?,
) {
    if (paragraph.isEmpty && paragraph.list == null) {
        Box(Modifier.height(PvotSpacing.S))
        return
    }
    val text = rememberParagraphText(paragraph, scale, openLink, cellFill)
    val style = paragraphStyle(paragraph)
    val verticalSpace = if (paragraph.heading != null) PvotSpacing.S else PvotSpacing.XS
    val list = paragraph.list
    if (list == null) {
        Text(
            text = text,
            style = style,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        start = PvotSpacing.L * paragraph.indentLevel,
                        top = verticalSpace,
                        bottom = verticalSpace,
                    ),
        )
    } else {
        ListParagraph(list, text, style)
    }
}

/** The marker hangs in its own column, so wrapped lines align with the item's text. */
@Composable
private fun ListParagraph(list: ListMarker, text: AnnotatedString, style: TextStyle) {
    Row(
        Modifier.fillMaxWidth()
            .padding(
                start = PvotSpacing.L * list.level,
                top = PvotSpacing.XS / 2,
                bottom = PvotSpacing.XS / 2,
            )
    ) {
        Text(
            text = list.label,
            style = style.copy(textAlign = TextAlign.End),
            modifier = Modifier.width(ListMarkerWidth),
        )
        Text(
            text = text,
            style = style,
            modifier = Modifier.weight(1f).padding(start = PvotSpacing.S),
        )
    }
}

@Composable
private fun rememberParagraphText(
    paragraph: DocParagraph,
    scale: TextScale,
    openLink: (String) -> Unit,
    cellFill: Color?,
): AnnotatedString {
    val background = cellFill ?: MaterialTheme.colorScheme.background
    val defaultColor = MaterialTheme.colorScheme.onBackground
    val linkColor = MaterialTheme.colorScheme.primary
    val ink = DocumentColors.ink
    val paper = DocumentColors.paper
    return remember(paragraph, scale, background, defaultColor, linkColor, ink, paper) {
        val colors = RunColors(background, defaultColor, linkColor, ink, paper)
        buildParagraphText(paragraph.runs, scale, colors, openLink)
    }
}

@Composable
private fun paragraphStyle(paragraph: DocParagraph): TextStyle {
    val baseStyle =
        paragraph.heading?.let { headingStyle(it) } ?: MaterialTheme.typography.bodyLarge
    return baseStyle.copy(
        color = MaterialTheme.colorScheme.onBackground,
        fontWeight = if (paragraph.heading != null) FontWeight.Bold else baseStyle.fontWeight,
        textAlign =
            when (paragraph.align) {
                ParagraphAlign.Start -> TextAlign.Start
                ParagraphAlign.Center -> TextAlign.Center
                ParagraphAlign.End -> TextAlign.End
                ParagraphAlign.Justify -> TextAlign.Justify
            },
    )
}

private val ListMarkerWidth: Dp
    @Composable get() = dimensionResource(R.dimen.document_list_marker_width)

/** Headings 1 to 4 have their own styles; deeper ones share the smallest. */
@Composable
private fun headingStyle(level: Int): TextStyle {
    val typography = MaterialTheme.typography
    return listOf(
            typography.headlineMedium,
            typography.headlineSmall,
            typography.titleLarge,
            typography.titleMedium,
        )
        .getOrElse(level - 1) { typography.titleSmall }
}

@Composable
private fun Table(
    table: DocTable,
    document: RichDocument,
    scale: TextScale,
    openLink: (String) -> Unit,
) {
    val columns = table.columnCount.coerceAtLeast(1)
    val grid = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = PvotSpacing.S)) {
        // Columns share the width, but never get narrower than a readable minimum; a wider
        // table scrolls sideways.
        val columnWidth = maxOf(maxWidth / columns, MinColumnWidth)
        Column(
            Modifier.horizontalScroll(rememberScrollState())
                .border(dimensionResource(R.dimen.document_rule), grid)
        ) {
            for (row in table.rows) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    for (cell in row) {
                        Box(
                            Modifier.width(columnWidth * cell.colSpan)
                                .fillMaxHeight()
                                .then(
                                    if (cell.fill != null && !cell.covered)
                                        Modifier.background(Color(cell.fill))
                                    else Modifier
                                )
                                .border(dimensionResource(R.dimen.document_grid_line), grid)
                                .padding(PvotSpacing.S)
                        ) {
                            val fill = cell.fill?.let { Color(it) }
                            Column(verticalArrangement = Arrangement.Top) {
                                for (block in cell.blocks) {
                                    Block(block, document, scale, openLink, fill)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val MinColumnWidth: Dp
    @Composable get() = dimensionResource(R.dimen.document_table_min_column_width)

/**
 * A picture, read from the document when it comes into view and decoded at screen width. Shown at
 * its intended size when that fits, otherwise scaled down to the width.
 */
@Composable
private fun Picture(image: DocImage, document: RichDocument) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(vertical = PvotSpacing.S),
        contentAlignment = Alignment.Center,
    ) {
        val maxWidthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val bitmap by
            produceState<ImageBitmap?>(null, image, document) {
                value =
                    withContext(Dispatchers.IO) {
                        document.image(image.path, maxWidthPx)?.asImageBitmap()
                    }
            }
        val intendedWidth = image.widthPt?.let { (it * PT_TO_DP).dp }
        val width = intendedWidth?.coerceAtMost(maxWidth) ?: maxWidth
        val aspect =
            image.widthPt?.let { w -> image.heightPt?.takeIf { it > 0f }?.let { w / it } }
                ?: bitmap?.let { it.width.toFloat() / it.height }
                ?: DEFAULT_IMAGE_ASPECT
        val description = image.description
        val current = bitmap
        val box =
            Modifier.widthIn(max = width)
                .fillMaxWidth()
                .aspectRatio(aspect)
                .then(
                    if (description != null) Modifier.semantics { contentDescription = description }
                    else Modifier
                )
        if (current == null) {
            Box(box.background(MaterialTheme.colorScheme.surfaceVariant, PvotShapes.Small))
        } else {
            Image(
                bitmap = current,
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = box,
            )
        }
    }
}

/** Points to dp: a point is 1/72 inch, a dp 1/160. */
private const val PT_TO_DP = 160f / 72f

private const val DEFAULT_IMAGE_ASPECT = 4f / 3f
