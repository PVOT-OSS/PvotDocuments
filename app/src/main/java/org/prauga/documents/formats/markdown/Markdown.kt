// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.markdown

private val HeadingRegex = Regex("^(#{1,6})\\s+(.*)$")
private val OrderedListRegex = Regex("^\\s*\\d+[.)]\\s+(.*)$")
private val UnorderedListRegex = Regex("^\\s*[-*+]\\s+(.*)$")

private const val MIN_RULE_CHARS = 3

/** `---`, `***` or `___`: three or more of the same rule character, spaces allowed between them. */
private fun isRuleLine(line: String): Boolean {
    val chars = line.filterNot { it == ' ' }
    return chars.length >= MIN_RULE_CHARS && chars[0] in "-*_" && chars.all { it == chars[0] }
}

/** Index of the fence closing the code block opened at [start], or [lines]' size if none does. */
private fun codeBlockEnd(lines: List<String>, start: Int): Int {
    var end = start + 1
    while (end < lines.size && !lines[end].startsWith("```")) end++
    return end
}

/**
 * Consecutive plain lines join into one paragraph with a space. Nested lists, tables and images
 * aren't parsed as blocks.
 */
fun parseMarkdown(text: String): List<MarkdownBlock> {
    val blocks = mutableListOf<MarkdownBlock>()
    val lines = text.lines()
    var index = 0
    val paragraph = StringBuilder()
    var orderedCounter = 1

    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraph.toString().trim()))
            paragraph.clear()
        }
    }

    while (index < lines.size) {
        val line = lines[index]
        if (!OrderedListRegex.matches(line)) orderedCounter = 1

        when {
            line.startsWith("```") -> {
                flushParagraph()
                val end = codeBlockEnd(lines, index)
                blocks.add(
                    MarkdownBlock.CodeBlock(lines.subList(index + 1, end).joinToString("\n"))
                )
                index = end
            }

            isRuleLine(line) -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Rule)
            }

            HeadingRegex.matches(line) -> {
                flushParagraph()
                val match = checkNotNull(HeadingRegex.find(line))
                blocks.add(
                    MarkdownBlock.Heading(match.groupValues[1].length, match.groupValues[2].trim())
                )
            }

            line.trimStart().startsWith(">") -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Quote(line.trimStart().removePrefix(">").trim()))
            }

            OrderedListRegex.matches(line) -> {
                flushParagraph()
                val content = checkNotNull(OrderedListRegex.find(line)).groupValues[1]
                blocks.add(
                    MarkdownBlock.ListItem(ordered = true, number = orderedCounter, text = content)
                )
                orderedCounter++
            }

            UnorderedListRegex.matches(line) -> {
                flushParagraph()
                val content = checkNotNull(UnorderedListRegex.find(line)).groupValues[1]
                blocks.add(MarkdownBlock.ListItem(ordered = false, number = null, text = content))
            }

            line.isBlank() -> flushParagraph()

            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
        index++
    }
    flushParagraph()
    return blocks
}
