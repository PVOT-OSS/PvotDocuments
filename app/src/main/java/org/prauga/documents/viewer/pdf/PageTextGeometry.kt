// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/**
 * The character whose box is closest to [position] (page-local pixels). Distance to a box is zero
 * inside it, and vertical distance counts double so a touch between two lines picks the line the
 * finger is actually on rather than the nearest letter on the line above.
 */
internal fun PageText.charNearest(
    position: Offset,
    size: IntSize,
    skipWhitespace: Boolean = false,
): Int? {
    if (size.width <= 0) return null
    var best: Int? = null
    var bestDistance = Float.MAX_VALUE
    boxes.forEachIndexed { i, box ->
        if (box == null) return@forEachIndexed
        if (skipWhitespace && text.getOrNull(i)?.isWhitespace() != false) return@forEachIndexed
        val x = position.x / size.width
        val y = position.y / size.height
        val dx =
            (if (x < box.left) box.left - x else if (x > box.right) x - box.right else 0f) *
                size.width
        val dy =
            (if (y < box.top) box.top - y else if (y > box.bottom) y - box.bottom else 0f) *
                size.height *
                2
        val distance = dx * dx + dy * dy
        if (distance < bestDistance) {
            bestDistance = distance
            best = i
        }
    }
    return best
}

/**
 * The run of letters and digits around character [index]; punctuation on its own is selected alone.
 */
internal fun PageText.wordAround(index: Int): IntRange {
    fun isWordChar(i: Int) = text.getOrNull(i)?.isLetterOrDigit() == true
    if (!isWordChar(index)) return index..index
    var first = index
    var last = index
    while (isWordChar(first - 1)) first--
    while (isWordChar(last + 1)) last++
    return first..last
}

internal fun PageText.boxAtOrAfter(index: Int): PageRect? =
    (index until boxes.size).firstNotNullOfOrNull { boxes[it] }

internal fun PageText.boxAtOrBefore(index: Int): PageRect? =
    (index downTo 0).firstNotNullOfOrNull { boxes.getOrNull(it) }

/**
 * One rectangle per line of the selection, merging each line's character boxes, rather than a
 * rectangle per character (which leaves gaps between letters and over the spaces).
 */
internal fun PageText.lineRects(first: Int, last: Int): List<PageRect> {
    val lines = ArrayList<PageRect>()
    var current: PageRect? = null
    for (i in first..last.coerceAtMost(boxes.lastIndex)) {
        val box = boxes[i] ?: continue
        val line = current
        val centre = (box.top + box.bottom) / 2f
        current =
            if (line != null && centre >= line.top && centre <= line.bottom) {
                PageRect(
                    minOf(line.left, box.left),
                    minOf(line.top, box.top),
                    maxOf(line.right, box.right),
                    maxOf(line.bottom, box.bottom),
                )
            } else {
                line?.let(lines::add)
                box
            }
    }
    current?.let(lines::add)
    return lines
}
