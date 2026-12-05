package io.github.devjardins.sidespeed.ui.tools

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.CheckupResult
import io.github.devjardins.sidespeed.tools.FindingId
import io.github.devjardins.sidespeed.tools.FixAction
import io.github.devjardins.sidespeed.tools.FixOutcome
import io.github.devjardins.sidespeed.tools.Severity
import io.github.devjardins.sidespeed.tools.fixAllOrder
import io.github.devjardins.sidespeed.tools.formatBytes
import io.github.devjardins.sidespeed.tools.reviewCount
import io.github.devjardins.sidespeed.tools.toolsTileStatus
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsSignalCard
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Button label for each check-up fix. */
fun buttonLabel(action: FixAction): UiText = when (action) {
    FixAction.CLEAN_UP -> uiText(R.string.checkup_fix_clean)
    FixAction.OPTIMIZE_NOW -> uiText(R.string.checkup_fix_optimize)
    FixAction.RETRY_FAILED -> uiText(R.string.checkup_fix_retry)
    FixAction.RESTORE_APP -> uiText(R.string.checkup_fix_restore)
    FixAction.OPEN_REBOOT_RECOVERY -> uiText(R.string.checkup_fix_open)
    FixAction.OPEN_MY_APPS -> uiText(R.string.checkup_fix_open_my_apps)
}

/** True while a fix's button is hidden: cleanup while cleaning, compiles while work is queued. */
fun fixHidden(action: FixAction, cleaning: Boolean, queueLength: Int): Boolean = when (action) {
    FixAction.CLEAN_UP -> cleaning
    FixAction.OPTIMIZE_NOW, FixAction.RETRY_FAILED -> queueLength > 0
    else -> false
}

/** Flash text shown on a fix button for 4 s after its fix finishes. */
fun outcomeText(outcome: FixOutcome): UiText = when (outcome) {
    is FixOutcome.Freed -> uiText(R.string.tools_space_freed, formatBytes(outcome.bytes))
    is FixOutcome.Queued -> UiText.Plural(R.plurals.checkup_done_queued, outcome.count, listOf(outcome.count))
    FixOutcome.Restored -> uiText(R.string.checkup_done_restored)
    FixOutcome.Opened, FixOutcome.Busy -> UiText.Raw("")
    FixOutcome.HelperDown -> uiText(R.string.tools_skip_helper_down)
    is FixOutcome.Failed -> outcome.reason
}

/**
 * The Check-up card heading the Tools screen: the summary line, one fix button
 * per finding, and a Fix all button when at least two safe fixes apply.
 * No button takes initial focus; after a fix, focus moves to the next
 * finding's button, or to [backFocus] (the Tools Back button) when none remain.
 */
@Composable
fun CheckupCard(
    result: CheckupResult?,
    checkedAtMs: Long?,
    queueLength: Int,
    waitingForPlayback: Boolean,
    cleaning: Boolean,
    busy: FixAction?,
    fixAllBusy: Boolean,
    fix: suspend (FixAction) -> FixOutcome?,
    fixAll: suspend () -> List<Pair<FixAction, FixOutcome>>?,
    onOpenMyApps: () -> Unit,
    onOpenRebootRecovery: () -> Unit,
    myAppsButtonFocus: FocusRequester,
    backFocus: FocusRequester,
) {
    val scope = rememberCoroutineScope()
    var flashes by remember { mutableStateOf<Map<FixAction, UiText>>(emptyMap()) }
    var focusAfterFix by remember { mutableStateOf(false) }
    val focusers = remember { mutableMapOf<FindingId, FocusRequester>() }
    fun focuser(id: FindingId): FocusRequester = focusers.getOrPut(id) { FocusRequester() }
    val fixAllFocus = remember { FocusRequester() }

    val items = (result as? CheckupResult.Findings)?.items.orEmpty()
    val incomplete = (result as? CheckupResult.Findings)?.incomplete == true

    LaunchedEffect(result, focusAfterFix, busy, fixAllBusy) {
        if (!focusAfterFix || busy != null || fixAllBusy) return@LaunchedEffect
        focusAfterFix = false
        // The first finding whose button is on screen; a hidden or missing button would leave
        // nothing focused once the pressed one is gone, so fall back to Back.
        val target = (result as? CheckupResult.Findings)?.items.orEmpty()
            .firstOrNull { !fixHidden(it.fix, cleaning, queueLength) }
            ?.let { if (it.fix == FixAction.OPEN_MY_APPS) myAppsButtonFocus else focuser(it.id) }
        if (target == null || runCatching { target.requestFocus() }.isFailure) {
            runCatching { backFocus.requestFocus() }
        }
    }

    fun startFix(action: FixAction) {
        if (busy != null || fixAllBusy) return
        scope.launch {
            val outcome = runCatching { fix(action) }.getOrNull() ?: return@launch
            if (outcome == FixOutcome.Busy) return@launch
            if (outcome != FixOutcome.Opened) {
                flashes = flashes + (action to outcomeText(outcome))
                launch {
                    delay(4_000)
                    flashes = flashes - action
                }
            }
            focusAfterFix = true
        }
    }

    fun startFixAll() {
        if (busy != null || fixAllBusy) return
        scope.launch {
            runCatching { fixAll() }.getOrNull() ?: return@launch
            focusAfterFix = true
        }
    }

    val tone = checkupTone(result)
    SsSignalCard(
        tone = tone,
        title = stringResource(R.string.checkup_title),
        icon = if (tone == SsSignalTone.GREEN) SsIconKind.CHECK_CIRCLE else SsIconKind.WARNING,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy != null || fixAllBusy) {
                SsSpinner()
            }
            if (fixAllOrder(items).size >= 2) {
                SsButton(
                    stringResource(R.string.checkup_fix_all),
                    style = SsButtonStyle.PRIMARY,
                    onClick = { startFixAll() },
                    modifier = Modifier.focusRequester(fixAllFocus),
                )
            }
        }
            Text(
                toolsTileStatus(result).resolve(),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            if (waitingForPlayback && queueLength > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SsSpinner()
                    Text(
                        stringResource(R.string.home_maint_waiting_playback),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            } else if (queueLength > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SsSpinner()
                    Text(
                        UiText.Plural(R.plurals.checkup_progress_optimizing, queueLength, listOf(queueLength)).resolve(),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            }
            if (cleaning) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SsSpinner()
                    Text(
                        stringResource(R.string.tools_space_cleaning),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            }
            if (incomplete) {
                Text(
                    stringResource(R.string.checkup_incomplete),
                    style = SsType.Caption,
                    color = SsColors.TextSecondary,
                )
            }
            if (result != null && items.isEmpty()) {
                Text(
                    stringResource(R.string.checkup_all_good),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
                checkedAtMs?.let { atMs ->
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(atMs))
                    Text(
                        uiText(R.string.checkup_checked_at, UiText.Ltr(time)).resolve(),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
            }
            items.forEach { finding ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(finding.title.resolve(), style = SsType.Body, color = SsColors.TextPrimary)
                    Text(finding.evidence.resolve(), style = SsType.Body, color = SsColors.TextBody)
                    Text(finding.effect.resolve(), style = SsType.Body, color = SsColors.TextBody)
                    finding.caveat?.let { caveat ->
                        Text(caveat.resolve(), style = SsType.Caption, color = SsColors.TextSecondary)
                    }
                    if (!fixHidden(finding.fix, cleaning, queueLength)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            SsButton(
                                flashes[finding.fix]?.resolve() ?: buttonLabel(finding.fix).resolve(),
                                onClick = {
                                    when (finding.fix) {
                                        FixAction.OPEN_MY_APPS -> onOpenMyApps()
                                        FixAction.OPEN_REBOOT_RECOVERY -> onOpenRebootRecovery()
                                        else -> startFix(finding.fix)
                                    }
                                },
                                modifier = Modifier.focusRequester(
                                    if (finding.fix == FixAction.OPEN_MY_APPS) myAppsButtonFocus
                                    else focuser(finding.id),
                                ),
                            )
                        }
                    }
                }
            }
        }
}

/** The uniform perimeter signal tone of the Check-up card: calm when clear, urgent when not. */
fun checkupTone(result: CheckupResult?): SsSignalTone = when {
    result == null -> SsSignalTone.NEUTRAL
    result is CheckupResult.AllGood -> SsSignalTone.GREEN
    result is CheckupResult.Findings && result.items.any { it.severity == Severity.NEEDS_ACTION } ->
        SsSignalTone.RED
    result is CheckupResult.Findings && reviewCount(result) > 0 -> SsSignalTone.AMBER
    else -> SsSignalTone.GREEN
}
