// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset

/**
 * The document's text selection, and the long-press or handle drag changing it. [pages] turns a
 * finger position anywhere over the document into a character.
 */
@Stable
internal class PdfSelectionController(private val pages: PageRegistry) {
    var current by mutableStateOf<DocSelection?>(null)

    /** The finger of the selection drag being held, in window coordinates; null when none is. */
    var dragFinger by mutableStateOf<Offset?>(null)
        private set

    // The word a long press landed on, which a drag from that press extends from.
    private var pressedWord by mutableStateOf<DocSelection?>(null)

    // The current drag's "apply the selection at this finger position", re-run as auto-scroll
    // moves the text under a finger that's holding still.
    private var apply: (Offset) -> Unit = {}

    fun longPress(page: Int, windowPosition: Offset) {
        pages.wordAt(windowPosition, page)?.let { sel ->
            pressedWord = sel
            current = sel
        }
    }

    fun longPressDrag(windowPosition: Offset) {
        val word = pressedWord
        if (word != null && current != null) {
            dragTo(windowPosition) { finger ->
                pages.charAt(finger)?.let { current = word.extendedTo(it) }
            }
        }
    }

    /** A selection handle dragged to [windowPosition], the other end staying at [fixed]. */
    fun handleDrag(windowPosition: Offset, fixed: TextPos) {
        dragTo(windowPosition) { finger ->
            pages.charAt(finger)?.let { current = DocSelection(fixed, it) }
        }
    }

    fun dragEnded() {
        dragFinger = null
    }

    /** Applies the drag again at [finger], after auto-scroll has moved the text under it. */
    fun reapply(finger: Offset) {
        apply(finger)
    }

    private fun dragTo(windowPosition: Offset, apply: (Offset) -> Unit) {
        this.apply = apply
        dragFinger = windowPosition
        apply(windowPosition)
    }
}

/** The word under [windowPosition] on [page], selected, or null when there's no text there. */
private fun PageRegistry.wordAt(windowPosition: Offset, page: Int): DocSelection? =
    charAt(windowPosition, onlyPage = page, skipWhitespace = true)?.let { pos ->
        text(page)?.wordAround(pos.char)?.let { word ->
            DocSelection(TextPos(page, word.first), TextPos(page, word.last))
        }
    }

/**
 * This pressed word's selection dragged to [pos]. Dragging back past the pressed word keeps all of
 * that word, by anchoring on its far end.
 */
private fun DocSelection.extendedTo(pos: TextPos): DocSelection =
    if (pos < start) DocSelection(end, pos) else DocSelection(start, maxOf(pos, end))
