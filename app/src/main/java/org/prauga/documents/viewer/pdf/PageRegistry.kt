// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates

/**
 * The pages currently laid out, by index: where each is on screen and its text. Lets a finger
 * position anywhere over the document be turned into a character, whichever page it's over.
 */
internal class PageRegistry {
    val coordinates = HashMap<Int, LayoutCoordinates>()
    val texts = HashMap<Int, PageText>()

    fun text(page: Int): PageText? = texts[page]

    /**
     * The character nearest [windowPosition]: on the page under it, or the nearest page above or
     * below when it's in the gap between pages. [onlyPage] restricts it to one page.
     */
    fun charAt(
        windowPosition: Offset,
        onlyPage: Int? = null,
        skipWhitespace: Boolean = false,
    ): TextPos? {
        val (page, coords, pageText) =
            coordinates
                .mapNotNull { (page, coords) ->
                    texts[page]
                        ?.takeIf { coords.isAttached && (onlyPage == null || page == onlyPage) }
                        ?.let { Triple(page, coords, it) }
                }
                .minByOrNull { (_, coords) -> verticalDistance(coords, windowPosition.y) }
                ?: return null
        val local = coords.windowToLocal(windowPosition)
        return pageText.charNearest(local, coords.size, skipWhitespace)?.let { TextPos(page, it) }
    }

    /**
     * Where the start or end handle of a selection goes, in [overlay]'s coordinates: under the
     * first or last selected character. Null when that page isn't on screen.
     */
    @Suppress("UNUSED_PARAMETER")
    fun handlePosition(
        pos: TextPos,
        start: Boolean,
        overlay: LayoutCoordinates?,
        tick: Any,
    ): Offset? {
        val coords = coordinates[pos.page]?.takeIf { it.isAttached }
        val target = overlay?.takeIf { it.isAttached }
        val box =
            texts[pos.page]?.let {
                if (start) it.boxAtOrAfter(pos.char) else it.boxAtOrBefore(pos.char)
            }
        if (coords == null || target == null || box == null) return null
        val width = coords.size.width
        val height = coords.size.height
        val local = Offset((if (start) box.left else box.right) * width, box.bottom * height)
        val inOverlay = target.windowToLocal(coords.localToWindow(local))
        // Off the visible list: no handle rather than one floating over the bars.
        return inOverlay.takeIf { it.y >= 0f && it.y <= target.size.height }
    }
}

/** How far [windowY] is above or below the page at [coords]; zero over it. */
private fun verticalDistance(coords: LayoutCoordinates, windowY: Float): Float {
    val top = coords.localToWindow(Offset.Zero).y
    val bottom = coords.localToWindow(Offset(0f, coords.size.height.toFloat())).y
    return when {
        windowY < top -> top - windowY
        windowY > bottom -> windowY - bottom
        else -> 0f
    }
}
