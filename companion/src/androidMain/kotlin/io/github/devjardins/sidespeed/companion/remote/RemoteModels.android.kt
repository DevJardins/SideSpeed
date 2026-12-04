package io.github.devjardins.sidespeed.companion.remote

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The TV's Check-up stamp ("14:05"), always in digits 0-9. */
actual fun formatClockTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(epochMs))
