// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.sheet

import org.prauga.documents.formats.sheet.CellRange

internal class MergeIndex(merges: List<CellRange>) {
    private val byStartRow: Map<Int, List<CellRange>> = merges.groupBy { it.firstRow }

    // Every row a merge spans, so a lookup only checks the merges on that row; spans are capped,
    // since a merge down a whole column would otherwise list a million rows.
    private val byRow: Map<Int, List<CellRange>> =
        HashMap<Int, MutableList<CellRange>>().also { map ->
            for (m in merges) {
                val lastRow = minOf(m.lastRow, m.firstRow + MAX_MERGE_ROWS)
                for (r in m.firstRow..lastRow) map.getOrPut(r) { ArrayList() }.add(m)
            }
        }

    fun startingAt(row: Int, col: Int): CellRange? =
        byStartRow[row]?.firstOrNull { it.firstCol == col }

    /** Whether ([row], [col]) is inside a merge but not its top-left cell. */
    fun covered(row: Int, col: Int): Boolean =
        byRow[row]?.any {
            col in it.firstCol..it.lastCol && !(row == it.firstRow && col == it.firstCol)
        } ?: false

    val isEmpty: Boolean = merges.isEmpty()
}

private const val MAX_MERGE_ROWS = 10_000
