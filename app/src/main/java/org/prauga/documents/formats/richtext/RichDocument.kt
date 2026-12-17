// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.richtext

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import timber.log.Timber

/**
 * A parsed word-processor document, and the package it came from — kept open while it's viewed so
 * images are read only when they scroll into view, rather than all held in memory at once. [close]
 * deletes the private copy.
 */
class RichDocument(
    val blocks: List<DocBlock>,
    private val packageFile: File,
    /**
     * The document's default font size in points; runs at this size leave [RunStyle.sizePt] null,
     * so a heading without a size of its own still looks like a heading.
     */
    val defaultSizePt: Float,
) : Closeable {
    private val zip by lazy { ZipFile(packageFile) }

    /**
     * The picture at [path], decoded at no more than [maxWidthPx] wide. Null if it's missing or not
     * a format Android can decode (EMF and WMF drawings, for one).
     */
    @Synchronized
    fun image(path: String, maxWidthPx: Int): Bitmap? = runCatching {
        val entry = zip.getEntry(path) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidthPx) sample *= 2
        zip.getInputStream(entry).use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }
    }
        .getOrNull()

    override fun close() {
        runCatching { zip.close() }
            .onFailure { Timber.w("Could not close a document package: %s", it.javaClass.name) }
        packageFile.delete()
    }
}

/** Points per EMU, the unit Office drawings are sized in (914,400 to the inch). */
internal const val POINTS_PER_EMU = 72f / 914_400f

private const val ALPHABET_SIZE = 26
private const val ZERO_PAD_BELOW = 10
private const val ROMAN_LIMIT = 4000
private const val HEX_RGB_LENGTH = 6
internal const val HEX_RADIX = 16
internal const val MAX_HEADING_LEVEL = 6

/** Word's symbol fonts put their glyphs in this private-use block; elsewhere they mean nothing. */
internal const val SYMBOL_FONT_FIRST = 0xF000
internal const val SYMBOL_FONT_LAST = 0xF0FF
private const val OPAQUE_ALPHA = 0xFF000000.toInt()

/**
 * A list counter as a label in [format]: "decimal", "lowerLetter", "upperRoman" and so on, the
 * names DOCX uses (ODT's "1", "a", "I" are mapped to them).
 */
internal fun listNumber(n: Int, format: String): String =
    when (format) {
        "lowerLetter" -> letters(n).lowercase()
        "upperLetter" -> letters(n)
        "lowerRoman" -> roman(n).lowercase()
        "upperRoman" -> roman(n)
        "decimalZero" -> if (n < ZERO_PAD_BELOW) "0$n" else n.toString()
        "none" -> ""
        else -> n.toString()
    }

private fun letters(n: Int): String {
    val out = StringBuilder()
    var v = n
    while (v > 0) {
        val rem = (v - 1) % ALPHABET_SIZE
        out.append('A' + rem)
        v = (v - 1) / ALPHABET_SIZE
    }
    return out.reverse().toString()
}

private fun roman(n: Int): String {
    if (n <= 0 || n >= ROMAN_LIMIT) return n.toString()
    val values = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
    val symbols = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
    val out = StringBuilder()
    var v = n
    for (i in values.indices) while (v >= values[i]) {
        out.append(symbols[i])
        v -= values[i]
    }
    return out.toString()
}

/** A hex color like "FF0000" or "#ff0000" as opaque ARGB, or null for "auto" and anything else. */
internal fun hexColor(value: String?): Int? {
    val hex = value?.removePrefix("#")?.takeIf { it.length == HEX_RGB_LENGTH } ?: return null
    return hex.toIntOrNull(HEX_RADIX)?.let { it or OPAQUE_ALPHA }
}

/**
 * The heading level a lowercased style name implies: "title", "subtitle", "heading 2" and the like.
 */
internal fun namedHeadingLevel(name: String): Int? =
    when {
        name == "title" -> 1
        name == "subtitle" -> 2
        name.startsWith("heading") ->
            name.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, MAX_HEADING_LEVEL)
        else -> null
    }

/**
 * A bullet's character, or a plain one by level when Word used a symbol-font glyph that only means
 * something in that font.
 */
internal fun bulletLabel(text: String, level: Int): String {
    val ch = text.firstOrNull()
    if (ch == null || ch.code in SYMBOL_FONT_FIRST..SYMBOL_FONT_LAST || ch.isWhitespace())
        return Bullets[level % Bullets.size]
    return text
}

internal val Bullets = listOf("•", "◦", "▪")

/** Adjacent runs with the same style joined, so the viewer builds fewer spans. */
internal fun mergeRuns(runs: List<TextRun>): List<TextRun> {
    if (runs.size < 2) return runs
    val out = ArrayList<TextRun>(runs.size)
    for (run in runs) {
        val last = out.lastOrNull()
        if (last != null && last.style == run.style)
            out[out.lastIndex] = TextRun(last.text + run.text, run.style)
        else out.add(run)
    }
    return out
}

internal fun XmlPullParser.attr(name: String): String? {
    for (i in 0 until attributeCount) if (getAttributeName(i) == name) return getAttributeValue(i)
    return null
}

internal fun XmlPullParser.skipElement() {
    var depth = 1
    while (depth > 0) {
        when (next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.END_DOCUMENT -> return
        }
    }
}

/**
 * Calls [onEvent] with each parser event after the current start tag, up to its matching [endTag]
 * at the same depth or the end of the document.
 */
internal inline fun XmlPullParser.readUntilEnd(endTag: String, onEvent: (Int) -> Unit) {
    val start = depth
    var event = next()
    while (event != XmlPullParser.END_DOCUMENT && !isEndOf(endTag, start)) {
        onEvent(event)
        event = next()
    }
}

internal fun XmlPullParser.isEndOf(endTag: String, startDepth: Int): Boolean =
    eventType == XmlPullParser.END_TAG && name == endTag && depth == startDepth
