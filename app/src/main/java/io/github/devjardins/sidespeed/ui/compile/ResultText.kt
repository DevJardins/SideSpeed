package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.ui.apps.pillFor
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText

/** "51 s" under a minute, otherwise "2 min 58 s". */
fun formatDuration(seconds: Long): UiText {
    val s = seconds.coerceAtLeast(0)
    if (s < 60) {
        val count = s.toInt()
        return UiText.Plural(R.plurals.compile_duration_seconds, count, listOf(s))
    }
    val min = s / 60
    val rem = s % 60
    val secPart = UiText.Plural(R.plurals.compile_duration_seconds, rem.toInt(), listOf(rem))
    return UiText.Plural(R.plurals.compile_duration_minutes, min.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), listOf(min, secPart))
}

fun successTitle(mode: CompileMode): UiText =
    uiText(R.string.compile_success_title, UiText.Ltr(mode.arg))

/** The badge that matches a successful compile in [mode]. */
internal fun expectedBadge(mode: CompileMode): StatusBadge = when (mode) {
    CompileMode.SPEED -> StatusBadge.SPEED_OK
    CompileMode.SPEED_PROFILE -> StatusBadge.SPEED_PROFILE
}

/** True when a usable post-compile badge exists and it differs from the badge [mode] should produce. */
fun androidChangedFilter(mode: CompileMode, badge: StatusBadge?): Boolean =
    pillFor(false, badge) != null && badge != expectedBadge(mode)

/**
 * The result card headline. "✓ Compiled to speed" when the status matches or is unknown;
 * "Android used speed-profile instead" when Android kept another filter;
 * "Android didn't apply this compile" when the status shows the app is not compiled.
 */
fun successHeadline(mode: CompileMode, badge: StatusBadge?): UiText = when {
    !androidChangedFilter(mode, badge) -> uiText(R.string.compile_success_title_checked, successTitle(mode))
    badge == StatusBadge.NEEDS_RECOMPILE -> uiText(R.string.compile_result_not_applied)
    else -> uiText(
        R.string.compile_result_android_used,
        UiText.Ltr(if (badge == StatusBadge.SPEED_OK) CompileMode.SPEED.arg else CompileMode.SPEED_PROFILE.arg),
    )
}

/**
 * "Took 2 min 58 s · status confirmed speed ✓". When the status check disagrees with the mode it says
 * "status shows …" instead of "confirmed"; with no usable badge only the duration is shown.
 */
fun successDetail(seconds: Long, mode: CompileMode, badge: StatusBadge?): UiText {
    val duration = formatDuration(seconds)
    val label = pillFor(false, badge)?.label ?: return uiText(R.string.compile_success_took, duration)
    val res = if (badge == expectedBadge(mode)) {
        R.string.compile_success_took_confirmed
    } else {
        R.string.compile_success_took_shows
    }
    return uiText(res, duration, UiText.Res(label))
}
