// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.sheet

/**
 * How a cell's text sits across its width. [Auto] is the spreadsheet default: numbers to the end,
 * text to the start.
 */
enum class CellAlign {
    Auto,
    Start,
    Center,
    End,
}
