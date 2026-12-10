package com.avenarius.app.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * Thread-local scratchpad for timestamp formatting and day comparisons.
 *
 * SimpleDateFormat and Calendar are expensive to instantiate (pattern parsing,
 * DateFormatSymbols lookup, TimeZone cloning) and are invoked per visible item
 * during chat and chat-list scrolling. Caching one scratchpad per thread avoids
 * per-row and per-frame allocations while remaining completely thread-safe and
 * picking up runtime Locale / TimeZone changes automatically.
 */
private class TimeScratch {
    private val ruLocale: Locale = Locale.forLanguageTag("ru")
    private var locale: Locale = Locale.getDefault()
    private var zone: TimeZone = TimeZone.getDefault()

    val calA: Calendar = Calendar.getInstance(zone, locale)
    val calB: Calendar = Calendar.getInstance(zone, locale)
    val date: Date = Date()

    var fmtClock: SimpleDateFormat = SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }
    var fmtDate: SimpleDateFormat = SimpleDateFormat("dd.MM.yyyy", locale).apply { timeZone = zone }
    var fmtDayMonth: SimpleDateFormat = SimpleDateFormat("dd.MM", locale).apply { timeZone = zone }
    var fmtDayMonthYear: SimpleDateFormat = SimpleDateFormat("dd.MM.yy", locale).apply { timeZone = zone }
    var fmtRuDay: SimpleDateFormat = SimpleDateFormat("d MMMM", ruLocale).apply { timeZone = zone }
    var fmtRuDayYear: SimpleDateFormat = SimpleDateFormat("d MMMM yyyy", ruLocale).apply { timeZone = zone }

    fun prepare(): TimeScratch {
        val curLocale = Locale.getDefault()
        val curZone = TimeZone.getDefault()
        if (curLocale != locale || curZone != zone) {
            locale = curLocale
            zone = curZone
            calA.timeZone = curZone
            calB.timeZone = curZone
            fmtClock = SimpleDateFormat("HH:mm", curLocale).apply { timeZone = curZone }
            fmtDate = SimpleDateFormat("dd.MM.yyyy", curLocale).apply { timeZone = curZone }
            fmtDayMonth = SimpleDateFormat("dd.MM", curLocale).apply { timeZone = curZone }
            fmtDayMonthYear = SimpleDateFormat("dd.MM.yy", curLocale).apply { timeZone = curZone }
            fmtRuDay = SimpleDateFormat("d MMMM", ruLocale).apply { timeZone = curZone }
            fmtRuDayYear = SimpleDateFormat("d MMMM yyyy", ruLocale).apply { timeZone = curZone }
        }
        return this
    }

    fun formatWith(
        fmt: SimpleDateFormat,
        epochMillis: Long,
    ): String {
        date.time = epochMillis
        return fmt.format(date)
    }
}

private val scratchLocal = ThreadLocal.withInitial { TimeScratch() }

private fun currentTimeScratch(): TimeScratch {
    val existing = scratchLocal.get()
    val scratch = existing ?: TimeScratch().also(scratchLocal::set)
    return scratch.prepare()
}

internal fun formatClockJvm(epochMillis: Long): String {
    val s = currentTimeScratch()
    return s.formatWith(s.fmtClock, epochMillis)
}

internal fun formatDateJvm(epochMillis: Long): String {
    val s = currentTimeScratch()
    return s.formatWith(s.fmtDate, epochMillis)
}

internal fun sameCalendarDay(
    a: Long,
    b: Long,
): Boolean {
    if (a == b) return true
    val s = currentTimeScratch()
    s.calA.timeInMillis = a
    s.calB.timeInMillis = b
    return sameCalendarDay(s.calA, s.calB)
}

private fun sameCalendarDay(
    a: Calendar,
    b: Calendar,
): Boolean = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

/** Shared JVM impl of the chat-list timestamp (see the `expect` for the rules). */
internal fun formatListTimeLabel(epochMillis: Long): String {
    val s = currentTimeScratch()
    val nowMs = System.currentTimeMillis()
    s.calA.timeInMillis = epochMillis
    s.calB.timeInMillis = nowMs
    if (sameCalendarDay(s.calA, s.calB)) {
        return s.formatWith(s.fmtClock, epochMillis)
    }
    val nowYear = s.calB.get(Calendar.YEAR)
    s.calB.add(Calendar.DAY_OF_YEAR, -1)
    return when {
        sameCalendarDay(s.calA, s.calB) -> "Вчера"
        s.calA.get(Calendar.YEAR) == nowYear -> s.formatWith(s.fmtDayMonth, epochMillis)
        else -> s.formatWith(s.fmtDayMonthYear, epochMillis)
    }
}

/** Shared JVM impl for the floating date chip (Today/Yesterday/localized day). */
internal fun formatDayLabel(epochMillis: Long): String {
    val s = currentTimeScratch()
    val nowMs = System.currentTimeMillis()
    s.calA.timeInMillis = epochMillis
    s.calB.timeInMillis = nowMs
    if (sameCalendarDay(s.calA, s.calB)) {
        return "Сегодня"
    }
    val nowYear = s.calB.get(Calendar.YEAR)
    s.calB.add(Calendar.DAY_OF_YEAR, -1)
    return when {
        sameCalendarDay(s.calA, s.calB) -> "Вчера"
        s.calA.get(Calendar.YEAR) == nowYear -> s.formatWith(s.fmtRuDay, epochMillis)
        else -> s.formatWith(s.fmtRuDayYear, epochMillis)
    }
}

actual fun nowMillis(): Long = System.currentTimeMillis()

actual fun formatClock(epochMillis: Long): String = formatClockJvm(epochMillis)

actual fun formatDate(epochMillis: Long): String = formatDateJvm(epochMillis)

actual fun formatDay(epochMillis: Long): String = formatDayLabel(epochMillis)

actual fun formatListTime(epochMillis: Long): String = formatListTimeLabel(epochMillis)

actual fun sameDay(
    a: Long,
    b: Long,
): Boolean = sameCalendarDay(a, b)
