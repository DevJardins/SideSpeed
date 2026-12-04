package io.github.devjardins.sidespeed.companion.remote

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The TV's Check-up stamp ("14:05"), in the device locale like the TV's card. */
actual fun formatClockTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
