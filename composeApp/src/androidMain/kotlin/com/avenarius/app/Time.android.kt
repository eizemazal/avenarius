package com.avenarius.app.ui

actual fun nowMillis(): Long = System.currentTimeMillis()

actual fun formatClock(epochMillis: Long): String = formatClockJvm(epochMillis)

actual fun formatDate(epochMillis: Long): String = formatDateJvm(epochMillis)

actual fun formatDay(epochMillis: Long): String = formatDayLabel(epochMillis)

actual fun formatListTime(epochMillis: Long): String = formatListTimeLabel(epochMillis)

actual fun sameDay(
    a: Long,
    b: Long,
): Boolean = sameCalendarDay(a, b)
