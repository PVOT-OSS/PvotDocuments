// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.slides

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import org.prauga.documents.formats.richtext.ParagraphAlign
import org.prauga.documents.formats.richtext.RunStyle
import org.prauga.documents.formats.richtext.TextPosition
import org.prauga.documents.formats.slides.SlideParagraph
import org.prauga.documents.viewer.pdf.isOpenableLink

internal fun paragraphStyle(paragraph: SlideParagraph, fontSize: TextUnit, ink: Color): TextStyle =
    TextStyle(
        fontSize = fontSize,
        lineHeight = (LINE_HEIGHT_FACTOR * paragraph.lineSpacing).em,
        lineHeightStyle =
            LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        color = ink,
        textAlign =
            when (paragraph.align) {
                ParagraphAlign.Start -> TextAlign.Start
                ParagraphAlign.Center -> TextAlign.Center
                ParagraphAlign.End -> TextAlign.End
                ParagraphAlign.Justify -> TextAlign.Justify
            },
    )

internal const val DEFAULT_SIZE_PT = 18f
internal const val LINE_HEIGHT_FACTOR = 1.2f

internal fun slideText(
    paragraph: SlideParagraph,
    textScale: Float,
    density: Density,
    ink: Color,
    openLink: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    for (run in paragraph.runs) {
        val span = spanStyle(run.style, textScale, density, ink)
        val link = run.style.link?.takeIf(::isOpenableLink)
        if (link != null) {
            withLink(LinkAnnotation.Clickable(link, TextLinkStyles(span)) { openLink(link) }) {
                append(run.text)
            }
        } else {
            withStyle(span) { append(run.text) }
        }
    }
}

private fun spanStyle(s: RunStyle, textScale: Float, density: Density, ink: Color): SpanStyle =
    SpanStyle(
        fontSize = with(density) { ((s.sizePt ?: DEFAULT_SIZE_PT) * textScale).toSp() },
        fontWeight = if (s.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = textDecoration(s),
        color = s.color?.let { Color(it) } ?: ink,
        background = s.highlight?.let { Color(it) } ?: Color.Unspecified,
        baselineShift =
            when (s.position) {
                TextPosition.Superscript -> BaselineShift.Superscript
                TextPosition.Subscript -> BaselineShift.Subscript
                TextPosition.Normal -> null
            },
        fontFamily = if (s.monospace) FontFamily.Monospace else null,
    )

private fun textDecoration(s: RunStyle): TextDecoration? =
    when {
        s.underline && s.strike ->
            TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
        s.underline -> TextDecoration.Underline
        s.strike -> TextDecoration.LineThrough
        else -> null
    }
