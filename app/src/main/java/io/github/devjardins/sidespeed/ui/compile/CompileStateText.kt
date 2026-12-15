package io.github.devjardins.sidespeed.ui.compile

import androidx.annotation.StringRes
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.history.OpResult
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.tools.formatBytes
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

@StringRes
fun stateLabel(state: CompileState): Int = when (state) {
    CompileState.FULL -> R.string.compile_state_full
    CompileState.PROFILE_GUIDED -> R.string.compile_state_profile
    CompileState.VERIFIED_ONLY -> R.string.compile_state_verified
    CompileState.MIXED -> R.string.compile_state_mixed
    CompileState.NOT_COMPILED -> R.string.compile_state_not_compiled
    CompileState.INTERPRETED -> R.string.compile_state_interpreted
    CompileState.UNKNOWN -> R.string.compile_state_unknown
}

/**
 * The caveat shown under a state, or null. Unknown never claims the app is unoptimized; a debug
 * build at Verified only is explained, with no "try again" offer, since Android can keep it there.
 */
@StringRes
fun stateCaveat(state: CompileState, debuggable: Boolean): Int? = when {
    state == CompileState.UNKNOWN -> R.string.compile_state_unknown_note
    state == CompileState.VERIFIED_ONLY && debuggable -> R.string.compile_state_debug_note
    state == CompileState.MIXED -> R.string.compile_state_mixed_parts_note
    else -> null
}

/** A free-space change, approximate, signed in words; "unavailable" when it wasn't measured. */
fun freeDeltaText(delta: Long?): UiText = when {
    delta == null -> UiText.Res(R.string.history_free_unavailable)
    delta < 0 -> uiText(R.string.history_free_less, formatBytes(abs(delta)))
    else -> uiText(R.string.history_free_more, formatBytes(delta))
}

/** "Compile, speed" or "Reset". */
fun opKindText(r: OpRecord): UiText = when (r.kind) {
    OpKind.COMPILE -> uiText(R.string.history_kind_compile, UiText.Ltr(r.mode.orEmpty()))
    OpKind.RESET -> UiText.Res(R.string.history_kind_reset)
}

fun opResultText(r: OpRecord): UiText = when (r.result) {
    OpResult.OK -> if (r.elapsedMs < 1_000) {
        UiText.Res(R.string.history_result_ok_under_second)
    } else {
        uiText(R.string.history_result_ok, UiText.Integer(r.elapsedMs / 1000))
    }
    OpResult.FAILED -> UiText.Res(R.string.history_result_failed)
    OpResult.UNCERTAIN -> UiText.Res(R.string.history_result_uncertain)
    OpResult.NOT_APPLIED -> UiText.Res(R.string.history_result_not_applied)
}

/** True when [readAtMs] and [nowMs] fall on the same calendar day in [zone]. */
fun readIsToday(readAtMs: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
    val read = Calendar.getInstance(zone)
    val now = Calendar.getInstance(zone)
    read.timeInMillis = readAtMs
    now.timeInMillis = nowMs
    return read.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
        read.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
}

private fun stateOrUnread(s: CompileState?): UiText = s?.let { UiText.Res(stateLabel(it)) } ?: UiText.Res(R.string.history_state_unread)

/** One History line after the time: what ran, how it ended, the states, the free-space change. */
fun opLine(r: OpRecord, time: String): UiText = uiText(
    R.string.history_line,
    UiText.Ltr(time),
    opKindText(r),
    opResultText(r),
    uiText(R.string.history_states, stateOrUnread(r.before), stateOrUnread(r.after)),
    freeDeltaText(r.freeDelta),
)

/** The My Apps row's cost part for one measured compile. */
fun compileCostText(mode: String, delta: Long): UiText =
    uiText(R.string.apps_row_cost, UiText.Ltr(mode), freeDeltaText(delta))

/** The My Apps row's cost part for the last successful compile; null when free space wasn't measured. */
fun compileCostText(last: OpRecord?): UiText? {
    val delta = last?.freeDelta ?: return null
    return compileCostText(last.mode.orEmpty(), delta)
}
