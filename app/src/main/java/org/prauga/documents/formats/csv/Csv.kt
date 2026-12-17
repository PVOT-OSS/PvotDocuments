// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.csv

/**
 * [text] as rows of fields, RFC 4180 style: a quoted field may contain commas, newlines, and `""`
 * for a literal quote. Parses the whole text as one pass rather than splitting by line first, so a
 * quoted field spanning several lines doesn't get cut apart.
 */
fun parseCsv(text: String): List<List<String>> {
    val reader = CsvReader(text)
    var index = 0
    while (index < text.length) index = reader.read(index)
    return reader.finish()
}

private class CsvReader(private val text: String) {
    private val rows = mutableListOf<List<String>>()
    private var row = mutableListOf<String>()
    private val field = StringBuilder()
    private var inQuotes = false

    /** Reads the character at [index] and returns where the next one starts. */
    fun read(index: Int): Int {
        val char = text[index]
        when {
            inQuotes && char == '"' && text.getOrNull(index + 1) == '"' -> {
                field.append('"')
                return index + 2
            }
            inQuotes -> if (char == '"') inQuotes = false else field.append(char)
            else -> readUnquoted(char)
        }
        return index + 1
    }

    fun finish(): List<List<String>> {
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    private fun readUnquoted(char: Char) {
        when (char) {
            '"' -> inQuotes = true
            ',' -> endField()
            '\r' -> Unit
            '\n' -> endRow()
            else -> field.append(char)
        }
    }

    private fun endField() {
        row.add(field.toString())
        field.clear()
    }

    private fun endRow() {
        endField()
        rows.add(row)
        row = mutableListOf()
    }
}
