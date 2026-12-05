package com.avenarius.app.ui

import platform.Foundation.NSCalendar
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970

private const val DAY_MS = 86_400_000L

private fun dateOf(epochMillis: Long): NSDate = NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0)

private fun fmt(
    epochMillis: Long,
    pattern: String,
): String {
    val f = NSDateFormatter()
    f.locale = NSLocale(localeIdentifier = "ru_RU")
    f.dateFormat = pattern
    return f.stringFromDate(dateOf(epochMillis))
}

actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

actual fun formatClock(epochMillis: Long): String = fmt(epochMillis, "HH:mm")

actual fun formatDate(epochMillis: Long): String = fmt(epochMillis, "dd.MM.yyyy")

actual fun sameDay(
    a: Long,
    b: Long,
): Boolean = NSCalendar.currentCalendar.isDate(dateOf(a), inSameDayAsDate = dateOf(b))

private fun sameYear(
    a: Long,
    b: Long,
): Boolean = fmt(a, "yyyy") == fmt(b, "yyyy")

actual fun formatDay(epochMillis: Long): String {
    val now = nowMillis()
    return when {
        sameDay(epochMillis, now) -> "Сегодня"
        sameDay(epochMillis, now - DAY_MS) -> "Вчера"
        sameYear(epochMillis, now) -> fmt(epochMillis, "d MMMM")
        else -> fmt(epochMillis, "d MMMM yyyy")
    }
}

actual fun formatListTime(epochMillis: Long): String {
    val now = nowMillis()
    return when {
        sameDay(epochMillis, now) -> fmt(epochMillis, "HH:mm")
        sameDay(epochMillis, now - DAY_MS) -> "Вчера"
        sameYear(epochMillis, now) -> fmt(epochMillis, "dd.MM")
        else -> fmt(epochMillis, "dd.MM.yy")
    }
}
