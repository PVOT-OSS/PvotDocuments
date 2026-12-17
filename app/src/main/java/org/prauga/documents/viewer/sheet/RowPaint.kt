// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.sheet

import androidx.compose.ui.text.TextMeasurer
import org.prauga.documents.formats.sheet.CellStyle

/** What drawing a row takes, at the grid's current zoom and sideways scroll. */
internal class RowPaint(
    val styles: List<CellStyle>,
    val edges: FloatArray,
    val scrollX: Float,
    val rowHeaderPx: Float,
    val zoom: Float,
    val measurer: TextMeasurer,
    val look: SheetLook,
    val merges: MergeIndex,
)
