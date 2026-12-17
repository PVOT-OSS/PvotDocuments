// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.common

enum class ViewerFormat {
    PlainText,
    Code,
    Json,
    Csv,
    Markdown,
    Html,
    Pdf,
    Docx,
    Odt,
    Spreadsheet,
    Slides,
    Epub,
    Binary,
}

private val CodeExtensions =
    setOf(
        "kt",
        "kts",
        "java",
        "py",
        "js",
        "ts",
        "jsx",
        "tsx",
        "c",
        "cpp",
        "h",
        "hpp",
        "cs",
        "go",
        "rs",
        "rb",
        "php",
        "swift",
        "sh",
        "bash",
        "yml",
        "yaml",
        "toml",
        "xml",
        "gradle",
        "properties",
        "ini",
        "css",
        "scss",
        "sql",
    )

private val FormatByExtension =
    mapOf(
        "txt" to ViewerFormat.PlainText,
        "json" to ViewerFormat.Json,
        "csv" to ViewerFormat.Csv,
        "md" to ViewerFormat.Markdown,
        "markdown" to ViewerFormat.Markdown,
        "html" to ViewerFormat.Html,
        "htm" to ViewerFormat.Html,
        "pdf" to ViewerFormat.Pdf,
        "docx" to ViewerFormat.Docx,
        "odt" to ViewerFormat.Odt,
        "epub" to ViewerFormat.Epub,
        "pptx" to ViewerFormat.Slides,
        "odp" to ViewerFormat.Slides,
        "xlsx" to ViewerFormat.Spreadsheet,
        "xlsm" to ViewerFormat.Spreadsheet,
        "ods" to ViewerFormat.Spreadsheet,
    )

private val FormatByMimeType =
    mapOf(
        "application/json" to ViewerFormat.Json,
        "text/csv" to ViewerFormat.Csv,
        "application/csv" to ViewerFormat.Csv,
        "text/markdown" to ViewerFormat.Markdown,
        "text/html" to ViewerFormat.Html,
        "application/pdf" to ViewerFormat.Pdf,
        "application/vnd.oasis.opendocument.text" to ViewerFormat.Odt,
        "application/epub+zip" to ViewerFormat.Epub,
        "application/vnd.oasis.opendocument.presentation" to ViewerFormat.Slides,
        "application/vnd.oasis.opendocument.spreadsheet" to ViewerFormat.Spreadsheet,
    )

/** Checked in order: the first part the MIME type contains wins. */
private val FormatByMimeTypePart =
    listOf(
        "wordprocessingml" to ViewerFormat.Docx,
        "presentationml.presentation" to ViewerFormat.Slides,
        "spreadsheetml" to ViewerFormat.Spreadsheet,
    )

private const val MACRO_ENABLED_SHEET_MIME_TYPE = "application/vnd.ms-excel.sheet.macroEnabled.12"

/** Extension first, MIME type as a fallback, for the same reason as [documentKind]. */
fun viewerFormat(name: String, mimeType: String): ViewerFormat {
    val extension = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    return FormatByExtension[extension]
        ?: ViewerFormat.Code.takeIf { extension in CodeExtensions }
        ?: mimeTypeFormat(mimeType)
}

private fun mimeTypeFormat(mimeType: String): ViewerFormat =
    FormatByMimeType[mimeType]
        ?: FormatByMimeTypePart.firstOrNull { (part, _) -> mimeType.contains(part) }?.second
        ?: when {
            mimeType.equals(MACRO_ENABLED_SHEET_MIME_TYPE, ignoreCase = true) ->
                ViewerFormat.Spreadsheet
            mimeType.startsWith("text/") -> ViewerFormat.PlainText
            else -> ViewerFormat.Binary
        }
