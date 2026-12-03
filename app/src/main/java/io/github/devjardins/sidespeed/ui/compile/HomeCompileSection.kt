package io.github.devjardins.sidespeed.ui.compile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType

/**
 * Measured speed-compile for the current Home holder on the Compile screen. Android 14+ keeps
 * the HOME role holder at speed-profile, so this switches the default Home aside while it runs
 * and puts it back last. While a sequence is busy every action is disabled and the busy row
 * takes D-pad focus; with no other home screen app installed only the requirement line shows.
 */
@Composable
fun HomeCompileSection(
    home: HomeUiState,
    onTrySpeed: () -> Unit,
    modifier: Modifier = Modifier,
    /** False when the screen moves focus itself once the sequence ends (a timed compile's result). */
    focusTryAfterBusy: Boolean = true,
) {
    val busyFocus = remember { FocusRequester() }
    val tryFocus = remember { FocusRequester() }
    var busyFocused by remember { mutableStateOf(false) }
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(home.busy) {
        if (home.busy != null) {
            wasBusy = true
            // One frame later: the just-disabled buttons release D-pad focus first.
            kotlinx.coroutines.delay(200)
            runCatching { busyFocus.requestFocus() }
        } else if (wasBusy) {
            wasBusy = false
            if (focusTryAfterBusy) runCatching { tryFocus.requestFocus() }
        }
    }
    SsCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.compile_home_title), style = SsType.Title, color = SsColors.TextPrimary)
            Text(stringResource(R.string.compile_home_body), style = SsType.Body, color = SsColors.TextBody)
            val stored = home.stored
            if (stored != null) {
                Text(
                    formatLaunchResult(
                        stored.beforeMs,
                        stored.afterMs,
                        home.stale,
                        stored.verdict,
                        stored.gainLowPct,
                        stored.gainHighPct,
                    ).resolve(),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
                stored.launchesEach?.let { n ->
                    Text(
                        UiText.Plural(R.plurals.compile_launch_basis, n, listOf(n)).resolve(),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
                if (home.kept) {
                    Text(stringResource(R.string.compile_home_kept), style = SsType.Body, color = SsColors.TextBody)
                } else if (home.reverted) {
                    Text(stringResource(R.string.compile_home_reverted), style = SsType.Body, color = SsColors.TextBody)
                }
            }
            home.note?.let { note ->
                Text(note.resolve(), style = SsType.Body, color = SsColors.TextBody)
            }
            if (home.hasOtherLauncher) {
                SsButton(
                    stringResource(R.string.compile_home_try_speed),
                    onClick = onTrySpeed,
                    enabled = home.busy == null,
                    modifier = Modifier.focusRequester(tryFocus),
                )
                Text(stringResource(R.string.compile_home_hint), style = SsType.Caption, color = SsColors.TextSecondary)
            } else {
                Text(stringResource(R.string.tools_home_no_other), style = SsType.Body, color = SsColors.TextBody)
            }
            val busyText = home.busy
            if (busyText != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { busyFocused = it.hasFocus }
                        .background(if (busyFocused) SsColors.Raised else SsColors.Surface, CardShape)
                        .border(SsDimens.FocusRing, if (busyFocused) SsColors.Accent else SsColors.Surface, CardShape)
                        .focusRequester(busyFocus)
                        .focusable()
                        .padding(12.dp),
                ) {
                    SsSpinner(24.dp)
                    Text(busyText.resolve(), style = SsType.Body, color = SsColors.TextBody)
                }
            }
            val errorText = home.error
            if (errorText != null) {
                Text(errorText.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
            }
        }
    }
}
