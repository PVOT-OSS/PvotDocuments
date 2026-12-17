// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import org.prauga.documents.formats.richtext.RunStyle
import org.prauga.documents.formats.richtext.TextPosition
import org.prauga.documents.formats.richtext.TextRun
import org.prauga.documents.viewer.pdf.isOpenableLink

internal fun buildParagraphText(
    runs: List<TextRun>,
    scale: TextScale,
    colors: RunColors,
    openLink: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    for (run in runs) {
        val s = run.style
        val span = spanStyle(s, scale, colors)
        val link = s.link?.takeIf(::isOpenableLink)
        if (link != null) {
            withLink(LinkAnnotation.Clickable(link, TextLinkStyles(span)) { openLink(link) }) {
                append(run.text)
            }
        } else if (s.position != TextPosition.Normal) {
            withStyle(span.copy(fontSize = SmallPositionSize)) { append(run.text) }
        } else {
            withStyle(span) { append(run.text) }
        }
    }
}

private fun spanStyle(s: RunStyle, scale: TextScale, colors: RunColors): SpanStyle {
    val highlight = s.highlight?.let { Color(it) }
    return SpanStyle(
        fontWeight = if (s.bold) FontWeight.Bold else null,
        fontStyle = if (s.italic) FontStyle.Italic else null,
        textDecoration = textDecoration(s),
        color =
            if (s.link != null && s.color == null) {
                colors.link
            } else {
                readableColor(
                    s.color?.let { Color(it) },
                    highlight ?: colors.background,
                    colors.default,
                    colors.ink,
                    colors.paper,
                )
            },
        background = highlight ?: Color.Unspecified,
        fontSize = fontSize(s, scale),
        baselineShift =
            when (s.position) {
                TextPosition.Superscript -> BaselineShift.Superscript
                TextPosition.Subscript -> BaselineShift.Subscript
                TextPosition.Normal -> null
            },
        fontFamily = if (s.monospace) FontFamily.Monospace else null,
    )
}

private fun textDecoration(s: RunStyle): TextDecoration? =
    when {
        s.underline && s.strike ->
            TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
        s.underline -> TextDecoration.Underline
        s.strike -> TextDecoration.LineThrough
        else -> null
    }

private fun fontSize(s: RunStyle, scale: TextScale): TextUnit =
    s.sizePt
        ?.takeIf { scale.bodySize != TextUnit.Unspecified }
        ?.let { scale.bodySize * (it / scale.bodyPt).coerceIn(MIN_SCALE, MAX_SCALE) }
        ?: TextUnit.Unspecified

private const val MIN_SCALE = 0.6f
private const val MAX_SCALE = 3f
private val SmallPositionSize = 0.75.em

/**
 * Documents written on white paper often spell out black text, which would vanish on a dark theme.
 */
private fun readableColor(
    own: Color?,
    behind: Color,
    default: Color,
    ink: Color,
    paper: Color,
): Color =
    when {
        own != null && contrast(own, behind) >= MIN_CONTRAST -> own
        behind == Color.Unspecified || contrast(default, behind) >= MIN_CONTRAST -> default
        behind.luminance() > MID_LUMINANCE -> ink
        else -> paper
    }

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return if (la > lb) la / lb else lb / la
}

private const val MIN_CONTRAST = 2.5f
private const val MID_LUMINANCE = 0.5f
