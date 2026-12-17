// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.formats.sheet

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** Excel's built-in number formats by id, the ones a file uses without spelling them out. */
// Ids from the ECMA-376 table of built-in number formats.
@Suppress("MagicNumber")
internal val BuiltInNumberFormats: Map<Int, String> =
    mapOf(
        0 to "General",
        1 to "0",
        2 to "0.00",
        3 to "#,##0",
        4 to "#,##0.00",
        9 to "0%",
        10 to "0.00%",
        11 to "0.00E+00",
        12 to "# ?/?",
        13 to "# ??/??",
        14 to "dd-mm-yyyy",
        15 to "d-mmm-yy",
        16 to "d-mmm",
        17 to "mmm-yy",
        18 to "h:mm AM/PM",
        19 to "h:mm:ss AM/PM",
        20 to "h:mm",
        21 to "h:mm:ss",
        22 to "dd-mm-yyyy h:mm",
        37 to "#,##0 ;(#,##0)",
        38 to "#,##0 ;(#,##0)",
        39 to "#,##0.00;(#,##0.00)",
        40 to "#,##0.00;(#,##0.00)",
        45 to "mm:ss",
        46 to "[h]:mm:ss",
        47 to "mm:ss.0",
        48 to "##0.0E+0",
        49 to "@",
    )

/**
 * Fractions and conditions fall back to General rather than guessing. [date1904] is the workbook's
 * date system.
 */
fun formatSheetNumber(value: Double, code: String, date1904: Boolean = false): String {
    if (code.isBlank() || code.equals("General", ignoreCase = true)) return generalNumber(value)
    val compiled =
        checkNotNull(compiledCodes.get()).getOrPut(code) { splitSections(code).map(::cleanSection) }
    // Up to four sections: positive; negative; zero; text. A negative value in its own section
    // shows without its sign — the section carries its own, or parentheses.
    val (cleaned, shown) =
        when {
            value < 0 && compiled.size > NEGATIVE_SECTION -> compiled[NEGATIVE_SECTION] to -value
            value == 0.0 && compiled.size > ZERO_SECTION -> compiled[ZERO_SECTION] to value
            else -> compiled[0] to value
        }
    return runCatching {
        when {
            cleaned.isConditional -> generalNumber(value)
            isDateFormat(cleaned.text) -> formatDate(shown, cleaned.text, date1904)
            cleaned.text.contains('/') && cleaned.text.contains('?') -> generalNumber(value)
            cleaned.text == "@" -> generalNumber(value)
            else ->
                formatPattern(shown, cleaned.text, negativeSign = value < 0 && compiled.size < 2)
        }
    }
        .getOrElse { generalNumber(value) }
}

/**
 * Each format code split into sections and cleaned, kept per thread: a workbook uses a handful of
 * codes across all its cells.
 */
private val compiledCodes = ThreadLocal.withInitial { HashMap<String, List<CleanSection>>() }

/**
 * General format: up to 11 significant digits, no trailing zeros, scientific when very large or
 * very small — Excel's own rule of thumb.
 */
fun generalNumber(value: Double): String {
    val magnitude = abs(value)
    return when {
        value.isNaN() || value.isInfinite() -> value.toString()
        value == floor(value) && magnitude < GENERAL_SCIENTIFIC_FROM -> value.toLong().toString()
        magnitude >= GENERAL_SCIENTIFIC_FROM || magnitude < GENERAL_SCIENTIFIC_BELOW ->
            DecimalFormat("0.#####E00", DecimalFormatSymbols(Locale.US))
                .format(value)
                .replace("E", "E+")
                .replace("E+-", "E-")
        else ->
            BigDecimal(value)
                .round(MathContext(GENERAL_SIGNIFICANT_DIGITS))
                .stripTrailingZeros()
                .toPlainString()
    }
}

private fun splitSections(code: String): List<String> {
    val sections = mutableListOf<String>()
    val current = StringBuilder()
    var quoted = false
    var i = 0
    while (i < code.length) {
        val ch = code[i]
        when {
            ch == '"' -> {
                quoted = !quoted
                current.append(ch)
            }
            ch == '\\' && i + 1 < code.length -> {
                current.append(ch).append(code[i + 1])
                i++
            }
            ch == ';' && !quoted -> {
                sections.add(current.toString())
                current.clear()
            }
            else -> current.append(ch)
        }
        i++
    }
    sections.add(current.toString())
    return sections
}

private class CleanSection(val text: String, val isConditional: Boolean)

/**
 * A section without what doesn't print: colors ("[Red]"), locales ("[$-409]"), padding ("_)") and
 * fill ("*-"). A currency tag ("[$₹-4009]") keeps its symbol, as quoted literal text.
 */
private fun cleanSection(section: String): CleanSection {
    val out = StringBuilder()
    var conditional = false
    var i = 0
    while (i < section.length) {
        val ch = section[i]
        i =
            when (ch) {
                '[' -> {
                    val end = section.indexOf(']', i).takeIf { it > i } ?: section.length
                    val tag = section.substring(i + 1, end)
                    if (tag.startsWith("<") || tag.startsWith(">") || tag.startsWith("=")) {
                        conditional = true
                    } else {
                        appendTag(tag, out)
                    }
                    end + 1
                }
                '_',
                '*' -> {
                    if (ch == '_') out.append(' ')
                    i + 2
                }
                else -> {
                    out.append(ch)
                    i + 1
                }
            }
    }
    // Not trimmed: a trailing space (or "_)" padding) lines positive numbers up with negative ones
    // in parentheses.
    return CleanSection(out.toString(), conditional)
}

/** What a bracketed tag that isn't a condition prints: a currency symbol or an elapsed time. */
private fun appendTag(tag: String, out: StringBuilder) {
    when {
        tag.startsWith("$") -> {
            val symbol = tag.drop(1).substringBefore('-')
            if (symbol.isNotEmpty()) out.append('"').append(symbol).append('"')
        }
        // Elapsed time ("[h]") is kept for the date formatter.
        tag.all { it in "hHmMsS" } -> out.append('[').append(tag).append(']')
    }
}

private fun isDateFormat(text: String): Boolean {
    var quoted = false
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '"') quoted = !quoted
        else if (ch == '\\') i++ else if (!quoted && ch.lowercaseChar() in "ymdhs") return true
        i++
    }
    return false
}

/**
 * A numeric section: the run of placeholders in the middle ("#,##0.00", "0%", "0.00E+00") is handed
 * to [DecimalFormat], which reads the same notation; literal text before and after is kept.
 */
private fun formatPattern(value: Double, text: String, negativeSign: Boolean): String {
    val parts = PatternParts()
    var i = 0
    while (i < text.length) i = parts.read(text, i)
    val prefix = parts.prefix
    val suffix = parts.suffix
    val pattern = parts.pattern
    if (pattern.isEmpty()) return (prefix.toString() + suffix).ifEmpty { generalNumber(value) }
    val percent = prefix.contains('%') || suffix.contains('%')
    var numberPattern = pattern.toString().trimEnd(',')
    // Trailing commas scale by thousands ("#,##0," shows 12345 as 12).
    val scaleBy = pattern.length - pattern.toString().trimEnd(',').length
    if (numberPattern.startsWith('.')) numberPattern = "#$numberPattern"
    val scaled = (if (percent) value * 100 else value) / Math.pow(1000.0, scaleBy.toDouble())
    val formatted =
        decimalFormat(numberPattern).format(abs(scaled)).let {
            if (numberPattern.contains('E')) it.replace("E", "E+").replace("E+-", "E-") else it
        }
    val sign = if (negativeSign && scaled != 0.0 && formatted.any { it in '1'..'9' }) "-" else ""
    return sign + prefix + formatted + suffix
}

/**
 * A numeric section split into the literal text before the placeholders, them, and the text after.
 */
private class PatternParts {
    val prefix = StringBuilder()
    val pattern = StringBuilder()
    val suffix = StringBuilder()
    private var inPattern = false
    private var pastPattern = false

    /** Reads the token at [i] of [text] and returns where the next one starts. */
    fun read(text: String, i: Int): Int {
        val ch = text[i]
        return when {
            ch == '"' -> {
                val end = text.indexOf('"', i + 1).takeIf { it > i } ?: text.length
                literalTarget().append(text, i + 1, end)
                end + 1
            }
            ch == '\\' && i + 1 < text.length -> {
                literalTarget().append(text[i + 1])
                i + 2
            }
            !pastPattern && (ch in "0#?.," || (inPattern && ch in "Ee")) -> {
                inPattern = true
                pattern.append(if (ch == '?') '#' else if (ch == 'e') 'E' else ch)
                if (ch in "Ee" && i + 1 < text.length && text[i + 1] in "+-") i + 2 else i + 1
            }
            else -> {
                literalTarget().append(ch)
                i + 1
            }
        }
    }

    /** Literal text goes before the placeholders, or after them once they have started. */
    private fun literalTarget(): StringBuilder {
        if (inPattern) {
            pastPattern = true
            inPattern = false
        }
        return if (pastPattern) suffix else prefix
    }
}

/**
 * [DecimalFormat]s by pattern, kept per thread: a workbook formats hundreds of thousands of cells
 * with a handful of patterns, and building a [DecimalFormat] is the slow part.
 */
private val decimalFormats = ThreadLocal.withInitial { HashMap<String, DecimalFormat>() }

private fun decimalFormat(pattern: String): DecimalFormat =
    checkNotNull(decimalFormats.get()).getOrPut(pattern) {
        DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.getDefault())).apply {
            roundingMode = RoundingMode.HALF_UP
        }
    }

/** Two digits, zero-padded, without the cost of [String.format]. */
private fun pad2(n: Int): String = if (n in 0 until FIRST_TWO_DIGIT_NUMBER) "0$n" else n.toString()

/**
 * A date or time from Excel's serial number: days since 1899-12-30 (1904-01-01 in the 1904 system),
 * the fraction being the time of day.
 */
private fun formatDate(serial: Double, text: String, date1904: Boolean): String =
    DateFormatter(serial, text, date1904).format()

private class DateFormatter(
    private val serial: Double,
    private val text: String,
    date1904: Boolean,
) {
    private val totalSeconds = (serial * SECONDS_PER_DAY).roundToLong()
    private val dateTime = (if (date1904) EPOCH_1904 else EPOCH_1900).plusSeconds(totalSeconds)
    private val hasAmPm =
        text.contains("AM/PM", ignoreCase = true) || text.contains("A/P", ignoreCase = true)
    private val out = StringBuilder()
    // "m" means month unless it follows an hour or precedes seconds, when it means minutes.
    private var lastWasHour = false

    fun format(): String {
        var i = 0
        while (i < text.length) i = read(i)
        return out.toString()
    }

    /** Formats the token at [i] and returns where the next one starts. */
    private fun read(i: Int): Int {
        val ch = text[i]
        val lower = ch.lowercaseChar()
        return when {
            ch == '"' -> {
                val end = text.indexOf('"', i + 1).takeIf { it > i } ?: text.length
                out.append(text, i + 1, end)
                end + 1
            }
            ch == '\\' && i + 1 < text.length -> {
                out.append(text[i + 1])
                i + 2
            }
            ch == '[' -> elapsed(i)
            text.startsWith(AM_PM, i, ignoreCase = true) -> {
                out.append(if (dateTime.hour < NOON) "AM" else "PM")
                i + AM_PM.length
            }
            text.startsWith(A_P, i, ignoreCase = true) -> {
                out.append(if (dateTime.hour < NOON) "A" else "P")
                i + A_P.length
            }
            lower in "ydhms" -> field(i, lower)
            ch == '.' && i + 1 < text.length && text[i + 1] == '0' -> fraction(i)
            else -> {
                out.append(ch)
                i + 1
            }
        }
    }

    /** "[h]", "[mm]" or "[ss]": the whole duration in that unit. */
    private fun elapsed(i: Int): Int {
        val end = text.indexOf(']', i).takeIf { it > i } ?: text.length
        when (text.substring(i + 1, end).lowercase().firstOrNull()) {
            'h' -> out.append(totalSeconds / SECONDS_PER_HOUR)
            'm' -> out.append(totalSeconds / SECONDS_PER_MINUTE)
            's' -> out.append(totalSeconds)
        }
        return end + 1
    }

    /** A run of the same date or time letter, [lower], starting at [i]. */
    private fun field(i: Int, lower: Char): Int {
        var n = 0
        while (i + n < text.length && text[i + n].lowercaseChar() == lower) n++
        out.append(
            when (lower) {
                'y' -> year(n)
                'd' -> day(n)
                'h' -> hour(n)
                'm' -> monthOrMinute(i, n)
                else -> if (n >= 2) pad2(dateTime.second) else dateTime.second.toString()
            }
        )
        lastWasHour = lower == 'h'
        return i + n
    }

    private fun year(n: Int): String =
        if (n <= 2) pad2(dateTime.year % YEARS_PER_CENTURY) else dateTime.year.toString()

    private fun day(n: Int): String =
        when (n) {
            1 -> dateTime.dayOfMonth.toString()
            2 -> pad2(dateTime.dayOfMonth)
            SHORT_NAME_LETTERS ->
                dateTime.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            else -> dateTime.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        }

    private fun hour(n: Int): String {
        val hour =
            if (hasAmPm)
                (dateTime.hour % HOURS_PER_HALF_DAY).let { if (it == 0) HOURS_PER_HALF_DAY else it }
            else dateTime.hour
        return if (n >= 2) pad2(hour) else hour.toString()
    }

    private fun monthOrMinute(i: Int, n: Int): String {
        val nextIsSeconds =
            text.substring(i + n).trimStart(':', ' ', '.').firstOrNull()?.lowercaseChar() == 's'
        return if ((lastWasHour || nextIsSeconds) && n <= 2) {
            if (n == 2) pad2(dateTime.minute) else dateTime.minute.toString()
        } else {
            when (n) {
                1 -> dateTime.monthValue.toString()
                2 -> pad2(dateTime.monthValue)
                SHORT_NAME_LETTERS ->
                    dateTime.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                NARROW_NAME_LETTERS ->
                    dateTime.month.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                else -> dateTime.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
            }
        }
    }

    /** ".0", ".00", ...: fractions of a second, to as many digits as there are zeros. */
    private fun fraction(i: Int): Int {
        var n = 0
        while (i + 1 + n < text.length && text[i + 1 + n] == '0') n++
        val fraction = (serial * SECONDS_PER_DAY) - floor(serial * SECONDS_PER_DAY)
        out.append('.')
            .append("%0${n}d".format((fraction * Math.pow(DECIMAL_BASE, n.toDouble())).toLong()))
        return i + 1 + n
    }

    companion object {
        private val EPOCH_1900 = LocalDateTime.of(1899, 12, 30, 0, 0)
        private val EPOCH_1904 = LocalDateTime.of(1904, 1, 1, 0, 0)
    }
}

private const val NEGATIVE_SECTION = 1
private const val ZERO_SECTION = 2

private const val GENERAL_SIGNIFICANT_DIGITS = 11
private const val GENERAL_SCIENTIFIC_FROM = 1e11
private const val GENERAL_SCIENTIFIC_BELOW = 1e-9

private const val FIRST_TWO_DIGIT_NUMBER = 10
private const val SECONDS_PER_DAY = 86_400.0
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60
private const val NOON = 12
private const val HOURS_PER_HALF_DAY = 12
private const val YEARS_PER_CENTURY = 100
private const val SHORT_NAME_LETTERS = 3
private const val NARROW_NAME_LETTERS = 5
private const val DECIMAL_BASE = 10.0
private const val AM_PM = "AM/PM"
private const val A_P = "A/P"
