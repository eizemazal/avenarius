package com.avenarius.app.util

/**
 * Shared phone, duration, and byte-size formatting/normalization helpers used across
 * protocol payload parsers, spreadsheet indexing, ViewModel actions, and Compose screens.
 */

internal fun isPhonePunctuationOrDigit(ch: Char): Boolean =
    ch.isDigit() ||
        ch == '+' ||
        ch == '-' ||
        ch == '(' ||
        ch == ')' ||
        ch == '.' ||
        ch.isWhitespace() ||
        ch == '\u00A0'

internal fun containsOnlyPhoneChars(text: String): Boolean = text.isNotBlank() && text.all(::isPhonePunctuationOrDigit)

/**
 * Normalizes Russian domestic 10/11-digit phone digit strings (`8XXXXXXXXXX`,
 * `7XXXXXXXXXX`, or `9XXXXXXXXX`) to `7XXXXXXXXXX` when applicable; returns
 * `null` if [digits] does not match a Russian domestic pattern.
 */
internal fun normalizeRussianPhoneDigits(
    digits: String,
    allowLeadingEight: Boolean = true,
): String? =
    when {
        digits.length == 11 && (digits[0] == '7' || (allowLeadingEight && digits[0] == '8')) ->
            "7${digits.substring(1)}"
        digits.length == 10 && digits[0] == '9' ->
            "7$digits"
        else -> null
    }

/**
 * Normalizes a user-entered or address-book phone number to E.164 (`+<digits>`),
 * converting Russian domestic `8XXXXXXXXXX` (11 digits) and `9XXXXXXXXX` (10 digits)
 * when no explicit `+` country code prefix was typed.
 */
internal fun normalizeE164Phone(raw: String): String {
    val trimmed = raw.trim()
    val digits = trimmed.filter(Char::isDigit)
    if (digits.isEmpty()) return ""
    val hasPlus = trimmed.startsWith('+')
    val normalizedDigits =
        if (!hasPlus) {
            normalizeRussianPhoneDigits(digits, allowLeadingEight = true) ?: digits
        } else {
            digits
        }
    return "+$normalizedDigits"
}

/**
 * Formats [totalSeconds] as `"m:ss"` (or `"0m:ss"` when [zeroPadMinutes] is `true`,
 * and `"h:mm:ss"` when [includeHours] is `true` and `totalSeconds >= 3600`).
 */
internal fun formatElapsedDuration(
    totalSeconds: Long,
    includeHours: Boolean = false,
    zeroPadMinutes: Boolean = false,
): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    if (includeHours && safe >= 3600L) {
        val h = safe / 3600L
        val m = (safe % 3600L) / 60L
        val s = safe % 60L
        return "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    }
    val m = safe / 60L
    val s = safe % 60L
    val mm = if (zeroPadMinutes) m.toString().padStart(2, '0') else m.toString()
    return "$mm:${s.toString().padStart(2, '0')}"
}

/**
 * Formats a byte count using Russian units (`"Б"`, `"КБ"`, `"МБ"`).
 * Uses decimal SI (`1_000`) units by default or binary (`1_024`) units when [binaryUnits] is `true`.
 */
internal fun formatByteCount(
    bytes: Long,
    binaryUnits: Boolean = false,
    decimalComma: Boolean = false,
): String {
    val safe = bytes.coerceAtLeast(0L)
    val kilo = if (binaryUnits) 1024L else 1_000L
    val mega = kilo * kilo
    return when {
        safe >= mega -> {
            val whole = safe / mega
            val tenths = ((safe % mega) * 10L) / mega
            val sep = if (decimalComma) ',' else '.'
            "$whole$sep$tenths МБ"
        }
        safe >= kilo -> "${safe / kilo} КБ"
        else -> "$safe Б"
    }
}

/**
 * Strips surrounding double quotes, path separators, and ASCII control characters
 * from an untrusted file name, falling back to `"file"` if nothing printable remains.
 */
internal fun sanitizeFileName(fileName: String): String =
    fileName
        .trim()
        .removeSurrounding("\"")
        .replace('/', '_')
        .replace('\\', '_')
        .filter { it.code >= 0x20 }
        .trim()
        .ifBlank { "file" }
