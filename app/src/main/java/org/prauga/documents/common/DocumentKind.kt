// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.common

import androidx.annotation.ColorRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import org.prauga.documents.R
import org.prauga.documents.formats.slides.Presentation

/**
 * [color] is a fixed per-type color, not a `MaterialTheme.colorScheme` role, so a PDF reads red in
 * any theme; the theme has no role for a file type. [Other] uses the theme's primary instead.
 */
enum class DocumentKind(@param:ColorRes private val colorRes: Int?) {
    Pdf(R.color.document_kind_pdf),
    Word(R.color.document_kind_word),
    Spreadsheet(R.color.document_kind_spreadsheet),
    Presentation(R.color.document_kind_presentation),
    Html(R.color.document_kind_html),
    Book(R.color.document_kind_book),
    PlainText(R.color.document_kind_text),
    Other(null);

    @Composable
    fun color(): Color = colorRes?.let { colorResource(it) } ?: MaterialTheme.colorScheme.primary

    val labelRes: Int
        get() =
            when (this) {
                Pdf -> R.string.document_kind_pdf
                Word -> R.string.document_kind_word
                Spreadsheet -> R.string.document_kind_spreadsheet
                Presentation -> R.string.document_kind_presentation
                Html -> R.string.document_kind_html
                Book -> R.string.document_kind_book
                PlainText -> R.string.document_kind_text
                Other -> R.string.document_kind_other
            }
}

/** Extension first: a provider sometimes reports [mimeType] as `application/octet-stream`. */
fun documentKind(name: String, mimeType: String): DocumentKind =
    when (name.substringAfterLast('.', missingDelimiterValue = "").lowercase()) {
        "pdf" -> DocumentKind.Pdf
        "doc",
        "docx",
        "odt" -> DocumentKind.Word
        "xls",
        "xlsx",
        "xlsm",
        "ods",
        "csv" -> DocumentKind.Spreadsheet
        "ppt",
        "pptx",
        "odp" -> DocumentKind.Presentation
        "html",
        "htm" -> DocumentKind.Html
        "epub",
        "mobi",
        "azw3",
        "fb2" -> DocumentKind.Book
        "txt",
        "md",
        "markdown" -> DocumentKind.PlainText
        else -> mimeTypeKind(mimeType)
    }

private val KindByMimeType =
    mapOf(
        "application/pdf" to DocumentKind.Pdf,
        "application/msword" to DocumentKind.Word,
        "application/vnd.oasis.opendocument.text" to DocumentKind.Word,
        "application/vnd.oasis.opendocument.spreadsheet" to DocumentKind.Spreadsheet,
        "text/csv" to DocumentKind.Spreadsheet,
        "application/csv" to DocumentKind.Spreadsheet,
        "application/vnd.ms-powerpoint" to DocumentKind.Presentation,
        "application/vnd.oasis.opendocument.presentation" to DocumentKind.Presentation,
        "text/html" to DocumentKind.Html,
        "application/epub+zip" to DocumentKind.Book,
    )

/** Checked in order: the first part the MIME type contains wins. */
private val KindByMimeTypePart =
    listOf(
        "wordprocessingml" to DocumentKind.Word,
        "spreadsheetml" to DocumentKind.Spreadsheet,
        "presentationml" to DocumentKind.Presentation,
    )

private fun mimeTypeKind(mimeType: String): DocumentKind =
    KindByMimeType[mimeType]
        ?: KindByMimeTypePart.firstOrNull { (part, _) -> mimeType.contains(part) }?.second
        ?: if (mimeType.startsWith("text/")) DocumentKind.PlainText else DocumentKind.Other
