// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.text

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import com.prauga.pvot.designsystem.theme.PvotShapes
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.R
import org.prauga.documents.formats.markdown.MarkdownBlock
import org.prauga.documents.formats.markdown.parseMarkdown

/**
 * One block per list row, so a long document scrolls lazily rather than laying out as one [Text].
 */
@Composable
fun MarkdownView(text: String, topPadding: Dp, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdown(text) }
    val linkColor = MaterialTheme.colorScheme.primary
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
            items(blocks) { block -> MarkdownBlockView(block = block, linkColor = linkColor) }
        }
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock, linkColor: Color) {
    val codeFontSize = MaterialTheme.typography.bodySmall.fontSize
    when (block) {
        is MarkdownBlock.Heading ->
            Text(
                text = inlineMarkdown(block.text, linkColor, codeFontSize),
                style = headingStyle(block.level),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = PvotSpacing.M, bottom = PvotSpacing.S),
            )

        is MarkdownBlock.Paragraph ->
            Text(
                text = inlineMarkdown(block.text, linkColor, codeFontSize),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(vertical = PvotSpacing.XS),
            )

        is MarkdownBlock.ListItem ->
            Text(
                text =
                    buildAnnotatedString {
                        append(if (block.ordered) "${block.number}.  " else "•  ")
                        append(inlineMarkdown(block.text, linkColor, codeFontSize))
                    },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier =
                    Modifier.padding(
                        start = PvotSpacing.S,
                        top = PvotSpacing.XS,
                        bottom = PvotSpacing.XS,
                    ),
            )

        is MarkdownBlock.CodeBlock -> CodeBlockView(block.text)

        is MarkdownBlock.Quote -> QuoteView(inlineMarkdown(block.text, linkColor, codeFontSize))

        MarkdownBlock.Rule ->
            HorizontalDivider(modifier = Modifier.padding(vertical = PvotSpacing.S))
    }
}

@Composable
private fun CodeBlockView(text: String) {
    Box(
        modifier =
            Modifier.padding(vertical = PvotSpacing.S)
                .background(MaterialTheme.colorScheme.surfaceVariant, PvotShapes.Small)
                .horizontalScroll(rememberScrollState())
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(PvotSpacing.M),
        )
    }
}

@Composable
private fun QuoteView(text: AnnotatedString) {
    Row(modifier = Modifier.padding(vertical = PvotSpacing.XS)) {
        Box(
            modifier =
                Modifier.width(dimensionResource(R.dimen.markdown_quote_bar_width))
                    .background(MaterialTheme.colorScheme.primary)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = PvotSpacing.S),
        )
    }
}

/** Headings 1 to 5 have their own styles; deeper ones share the smallest. */
@Composable
private fun headingStyle(level: Int): TextStyle {
    val typography = MaterialTheme.typography
    return listOf(
            typography.headlineMedium,
            typography.headlineSmall,
            typography.titleLarge,
            typography.titleMedium,
            typography.titleSmall,
        )
        .getOrElse(level - 1) { typography.labelLarge }
}

private val InlineRegex =
    Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`(.+?)`|\\[(.+?)]\\((.+?)\\)|\\*(.+?)\\*|_(.+?)_")

/**
 * The block parser leaves inline markers in the line; they're styled here, where theme colors are
 * known.
 */
private fun inlineMarkdown(
    line: String,
    linkColor: Color,
    codeFontSize: TextUnit,
): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (match in InlineRegex.findAll(line)) {
        if (match.range.first > last) append(line.substring(last, match.range.first))
        val groups = match.groups
        val bold = groups[1] ?: groups[2]
        val code = groups[3]
        val linkText = groups[4]
        val linkUrl = groups[5]
        val italic = groups[6] ?: groups[7]
        when {
            bold != null ->
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold.value) }
            code != null ->
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = codeFontSize)) {
                    append(code.value)
                }
            linkText != null && linkUrl != null ->
                withLink(LinkAnnotation.Url(linkUrl.value)) {
                    withStyle(
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                    ) {
                        append(linkText.value)
                    }
                }
            italic != null ->
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic.value) }
        }
        last = match.range.last + 1
    }
    if (last < line.length) append(line.substring(last))
}
