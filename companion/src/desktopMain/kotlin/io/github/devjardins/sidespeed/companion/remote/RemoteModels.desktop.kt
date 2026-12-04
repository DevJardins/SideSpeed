package io.github.devjardins.sidespeed.companion.remote

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The compiled date ("12 May 2026"): the device locale's medium date, like the TV's card. */
actual fun formatMediumDate(epochMs: Long): String =
    java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(Date(epochMs))

/** The TV's Check-up stamp ("14:05"), always in digits 0-9. */
actual fun formatClockTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(epochMs))

/** The last-cleanup stamp ("Tue 14:05"): a localized weekday, then ASCII digits 0-9. */
actual fun formatWeekdayClockTime(epochMs: Long): String {
    val date = Date(epochMs)
    return SimpleDateFormat("EEE", Locale.getDefault()).format(date) +
        " " + SimpleDateFormat("HH:mm", Locale.ROOT).format(date)
}
