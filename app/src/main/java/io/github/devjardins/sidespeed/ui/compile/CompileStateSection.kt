package io.github.devjardins.sidespeed.ui.compile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.l10n.AppLanguage
import io.github.devjardins.sidespeed.l10n.latinDigits
import io.github.devjardins.sidespeed.history.OpResult
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.tabular
import java.text.DateFormat
import java.util.Date

/** How many History lines the Compile screen shows (the store keeps up to 10 per app). */
private const val SHOWN_HISTORY = 5

/**
 * Android's compile state for this app, with the time it was read and Refresh, then this app's
 * History of compiles and resets with Clear history. Everything here comes from re-reading
 * Android's records or from measured free space; nothing is assumed from a command's output.
 */
@Composable
fun CompileStateSection(
    state: CompileState?,
    readAtMs: Long,
    reading: Boolean,
    debuggable: Boolean,
    history: List<OpRecord>,
    enabled: Boolean,
    onRefresh: () -> Unit,
    onClearHistory: () -> Unit,
) {
    // The language the screen is showing, with Western digits, same as other dates in the app.
    val locale = latinDigits(AppLanguage.effectiveLocale(LocalContext.current))
    val now = System.currentTimeMillis()
    val timeFormat = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    val dateTimeFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    val refreshFocus = remember { FocusRequester() }
    SsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.compile_state_title), style = SsType.Title, color = SsColors.TextPrimary)
            Text(
                when {
                    reading -> stringResource(R.string.compile_state_reading)
                    state == null -> stringResource(R.string.compile_state_not_read)
                    else -> stringResource(
                        R.string.compile_state_line,
                        stringResource(stateLabel(state)),
                        (if (readIsToday(readAtMs, now)) timeFormat else dateTimeFormat).format(Date(readAtMs)),
                    )
                },
                style = SsType.Body.tabular(),
                color = SsColors.TextBody,
            )
            state?.let { s -> stateCaveat(s, debuggable)?.let { Note(stringResource(it)) } }
            Note(stringResource(R.string.compile_state_can_change))
            // Stays enabled while a read is in flight: a disabled button drops D-pad focus.
            // The screen ignores the press until the read finishes.
            SsButton(
                stringResource(R.string.compile_state_refresh),
                onClick = onRefresh,
                enabled = enabled,
                modifier = Modifier.focusRequester(refreshFocus),
            )

            Text(stringResource(R.string.compile_history_title), style = SsType.Body, color = SsColors.TextPrimary)
            val shown = history.take(SHOWN_HISTORY)
            if (shown.isEmpty()) {
                Note(stringResource(R.string.compile_history_empty))
            } else {
                shown.forEach { r ->
                    Text(
                        opLine(r, dateTimeFormat.format(Date(r.atMs))).resolve(),
                        style = SsType.Caption.tabular(),
                        color = if (r.result == OpResult.OK) SsColors.TextBody else SsColors.TextSecondary,
                    )
                }
                if (shown.any { it.result == OpResult.UNCERTAIN }) Note(stringResource(R.string.compile_history_uncertain_hint))
                Note(stringResource(R.string.compile_history_approx_note))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(R.string.compile_history_clear),
                        onClick = {
                            onClearHistory()
                            // Clear history leaves the list, so the D-pad needs a button that stays.
                            runCatching { refreshFocus.requestFocus() }
                        },
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = SsType.Caption, color = SsColors.TextSecondary)
}
