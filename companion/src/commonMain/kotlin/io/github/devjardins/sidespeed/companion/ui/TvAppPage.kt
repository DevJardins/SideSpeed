package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.companion.remote.RemoteAppDetail
import io.github.devjardins.sidespeed.companion.remote.TvPageState
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.formatMediumDate
import io.github.devjardins.sidespeed.companion.remote.remoteJobKey
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.tv_app_auto_reason_default
import io.github.devjardins.sidespeed.companion.resources.tv_app_auto_reason_global
import io.github.devjardins.sidespeed.companion.resources.tv_app_auto_reason_model
import io.github.devjardins.sidespeed.companion.resources.tv_app_auto_reason_own
import io.github.devjardins.sidespeed.companion.resources.tv_app_auto_reason_smart_off
import io.github.devjardins.sidespeed.companion.resources.tv_app_compile
import io.github.devjardins.sidespeed.companion.resources.tv_app_mode_auto
import io.github.devjardins.sidespeed.companion.resources.tv_app_mode_label
import io.github.devjardins.sidespeed.companion.resources.tv_app_mode_override_note
import io.github.devjardins.sidespeed.companion.resources.tv_app_mode_speed
import io.github.devjardins.sidespeed.companion.resources.tv_app_mode_speed_profile
import io.github.devjardins.sidespeed.companion.resources.tv_app_reset
import io.github.devjardins.sidespeed.companion.resources.tv_app_reset_confirm
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_loading
import io.github.devjardins.sidespeed.companion.resources.tv_launch_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_launch_measure
import io.github.devjardins.sidespeed.companion.resources.tv_launch_not_launchable
import io.github.devjardins.sidespeed.companion.resources.tv_launch_result_pair
import io.github.devjardins.sidespeed.companion.resources.tv_launch_result_single
import io.github.devjardins.sidespeed.companion.resources.tv_launch_result_stale
import io.github.devjardins.sidespeed.companion.resources.tv_launch_seconds
import io.github.devjardins.sidespeed.companion.resources.tv_launch_timed
import io.github.devjardins.sidespeed.companion.resources.tv_launch_timed_hint
import io.github.devjardins.sidespeed.companion.resources.tv_launch_title
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_faster
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_faster_range
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_same
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_slower
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_slower_range
import io.github.devjardins.sidespeed.companion.resources.tv_launch_verdict_unclear
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_refresh
import io.github.devjardins.sidespeed.companion.resources.tv_share_button
import io.github.devjardins.sidespeed.companion.resources.tv_share_sent
import io.github.devjardins.sidespeed.companion.resources.tv_share_state_after
import io.github.devjardins.sidespeed.companion.resources.tv_share_state_before
import io.github.devjardins.sidespeed.companion.resources.tv_try_body
import io.github.devjardins.sidespeed.companion.resources.tv_try_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_try_hint
import io.github.devjardins.sidespeed.companion.resources.tv_try_kept
import io.github.devjardins.sidespeed.companion.resources.tv_try_reverted
import io.github.devjardins.sidespeed.companion.resources.tv_try_speed
import io.github.devjardins.sidespeed.companion.resources.tv_try_title
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/**
 * One app's page: compile, reset, launch timing, Try speed and share, run through the TV app
 * on the same verified session as the per-TV page.
 */
@Composable
fun TvAppPage(
    tvId: String,
    tvName: String,
    pkg: String,
    controller: TvRemoteController,
    onBack: () -> Unit,
) {
    LaunchedEffect(tvId, pkg) { controller.openApp(pkg) }
    DisposableEffect(tvId, pkg) { onDispose { controller.closeApp() } }
    val state by controller.state.collectAsState()
    val s = state
    val label = s?.apps?.rows?.firstOrNull { it.pkg == pkg }?.label?.takeIf { it.isNotEmpty() } ?: pkg
    CenteredWideColumn {
        Header(label, onBack = onBack) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s?.loading == true) SsSpinner()
                SsButton(stringResource(Res.string.tv_page_refresh), { controller.refreshApps() })
            }
        }
        if (s == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@CenteredWideColumn
        }
        s.error?.let {
            SsText(it.resolve(), Ss.body.copy(color = Ss.dangerText))
        }
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_APPS) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@CenteredWideColumn
        }
        val detail = s.appDetail
        if (detail == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@CenteredWideColumn
        }
        CompileCard(pkg, detail, s, controller)
        ResetCard(pkg, s, controller)
        LaunchCard(pkg, detail, s, controller)
        if (detail.homeSection) {
            TrySpeedCard(pkg, s, controller)
        }
        ShareCard(pkg, detail, s, controller)
    }
}

/**
 * Line under the compile mode picker on an app page: manual override notice, Smart Mode off, or
 * why Auto picked the active setting. Null on older TVs without mode columns.
 */
internal fun appModeReasonLine(detail: RemoteAppDetail): UiText? {
    val override = detail.modeOverride ?: return null
    if (override == RemoteWire.APP_MODE_SPEED || override == RemoteWire.APP_MODE_SPEED_PROFILE) {
        return UiText.Res(
            Res.string.tv_app_mode_override_note,
            listOf(UiText.Ltr(RemoteWire.appModeDisplayName(override))),
        )
    }
    val autoMode = detail.autoMode ?: return null
    val modeLabel = UiText.Ltr(RemoteWire.appModeDisplayName(autoMode))
    val tvs = detail.autoTvs ?: 0
    return when (detail.autoReason) {
        RemoteWire.AUTO_REASON_SMART_OFF -> UiText.Res(Res.string.tv_app_auto_reason_smart_off)
        RemoteWire.AUTO_REASON_OWN -> UiText.Res(Res.string.tv_app_auto_reason_own, listOf(modeLabel))
        RemoteWire.AUTO_REASON_MODEL -> UiText.Plural(
            Res.plurals.tv_app_auto_reason_model,
            tvs,
            listOf(modeLabel, tvs),
        )
        RemoteWire.AUTO_REASON_GLOBAL -> UiText.Plural(
            Res.plurals.tv_app_auto_reason_global,
            tvs,
            listOf(modeLabel, tvs),
        )
        RemoteWire.AUTO_REASON_DEFAULT -> UiText.Res(Res.string.tv_app_auto_reason_default)
        else -> null
    }
}

@Composable
private fun CompileCard(pkg: String, detail: RemoteAppDetail, s: TvPageState, controller: TvRemoteController) {
    val modeKey = remoteJobKey(RemoteWire.TOPIC_APP, RemoteWire.METHOD_APP_MODE)
    val compileKey = remoteJobKey(RemoteWire.TOPIC_APP, TvRemoteController.ACTION_COMPILE)
    val busy = modeKey in s.running || compileKey in s.running
    SsCard {
        if (detail.modeOverride != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SsText(stringResource(Res.string.tv_app_mode_label), Ss.heading, Modifier.weight(1f))
                if (modeKey in s.running) SsSpinner()
            }
            SsEqualTiles(
                tiles = listOf(
                    SsEqualTile(
                        label = stringResource(Res.string.tv_app_mode_auto),
                        onClick = { controller.setAppMode(pkg, RemoteWire.APP_MODE_AUTO) },
                        enabled = !busy,
                        selected = detail.modeOverride == RemoteWire.APP_MODE_AUTO,
                    ),
                    SsEqualTile(
                        label = stringResource(Res.string.tv_app_mode_speed),
                        onClick = { controller.setAppMode(pkg, RemoteWire.APP_MODE_SPEED) },
                        enabled = !busy,
                        selected = detail.modeOverride == RemoteWire.APP_MODE_SPEED,
                    ),
                    SsEqualTile(
                        label = stringResource(Res.string.tv_app_mode_speed_profile),
                        onClick = { controller.setAppMode(pkg, RemoteWire.APP_MODE_SPEED_PROFILE) },
                        enabled = !busy,
                        selected = detail.modeOverride == RemoteWire.APP_MODE_SPEED_PROFILE,
                    ),
                ),
            )
            appModeReasonLine(detail)?.let { SsText(it.resolve(), Ss.caption) }
            s.notices[modeKey]?.let { AppNotice(it) }
        }
        SsButton(
            stringResource(Res.string.tv_app_compile),
            { controller.compileApp(pkg) },
            enabled = !busy,
            style = SsButtonStyle.PRIMARY,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        s.notices[compileKey]?.let { AppNotice(it) }
    }
}

/** An action notice: failures read as a uniform red signal card, other outcomes as plain text. */
@Composable
private fun AppNotice(notice: UiText) {
    if (noticeColor(notice) == Ss.dangerText) {
        SsSignalCard(tone = SsSignalTone.RED, icon = SsIconKind.SHIELD_ALERT) {
            SsText(notice.resolve(), Ss.body)
        }
    } else {
        SsText(notice.resolve(), Ss.body.copy(color = noticeColor(notice)))
    }
}

@Composable
private fun ResetCard(pkg: String, s: TvPageState, controller: TvRemoteController) {
    var confirm by remember { mutableStateOf(false) }
    val key = remoteJobKey(RemoteWire.TOPIC_APP, TvRemoteController.ACTION_RESET)
    SsCard {
        SsButton(
            stringResource(Res.string.tv_app_reset), { confirm = true },
            style = SsButtonStyle.DANGER,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        s.notices[key]?.let { AppNotice(it) }
    }
    SsModalSheet(
        visible = confirm,
        onDismiss = { confirm = false },
        title = stringResource(Res.string.tv_app_reset),
        closeLabel = stringResource(Res.string.common_cancel),
    ) {
        SsText(stringResource(Res.string.tv_app_reset_confirm), Ss.caption)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(Res.string.tv_app_reset),
                { confirm = false; controller.resetApp(pkg) },
                style = SsButtonStyle.DANGER,
            )
            SsButton(stringResource(Res.string.common_cancel), { confirm = false })
        }
    }
}

@Composable
private fun LaunchCard(pkg: String, detail: RemoteAppDetail, s: TvPageState, controller: TvRemoteController) {
    var speedProfile by remember { mutableStateOf(false) }
    val measureKey = remoteJobKey(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_LAUNCH_MEASURE)
    val timedKey = remoteJobKey(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_LAUNCH_TIMED)
    val busy = measureKey in s.running || timedKey in s.running
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_launch_title), Ss.heading, Modifier.weight(1f))
            if (busy) SsSpinner()
        }
        if (!detail.launchable) {
            SsText(stringResource(Res.string.tv_launch_not_launchable), Ss.body)
            return@SsCard
        }
        launchResult(detail)?.let { SsText(it.resolve(), Ss.body.tabular()) }
        val beforeMs = detail.beforeMs
        val afterMs = detail.afterMs
        val beforeFilter = detail.beforeFilter
        val afterFilter = detail.afterFilter
        if (beforeMs != null && afterMs != null && beforeFilter != null && afterFilter != null) {
            val peak = maxOf(beforeMs, afterMs).toFloat().coerceAtLeast(1f)
            SsSpeedComparison(
                beforeLabel = beforeFilter,
                beforeValue = launchSeconds(beforeMs).resolve(),
                beforeFraction = beforeMs / peak,
                afterLabel = afterFilter,
                afterValue = launchSeconds(afterMs).resolve(),
                afterFraction = afterMs / peak,
                tone = SsSignalTone.GREEN,
            )
        }
        SsButton(
            stringResource(Res.string.tv_launch_measure),
            { controller.measureLaunch(pkg) },
            enabled = !busy,
            style = SsButtonStyle.SUBTLE,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        s.notices[measureKey]?.let { AppNotice(it) }
        SsSegmented(
            options = listOf(
                stringResource(Res.string.tv_app_mode_speed),
                stringResource(Res.string.tv_app_mode_speed_profile),
            ),
            selectedIndex = if (speedProfile) 1 else 0,
            onSelect = { speedProfile = it == 1 },
            enabled = !busy,
        )
        SsButton(
            stringResource(Res.string.tv_launch_timed),
            {
                controller.timedCompile(
                    pkg,
                    if (speedProfile) RemoteWire.TIMED_MODE_SPEED_PROFILE else RemoteWire.TIMED_MODE_SPEED,
                )
            },
            enabled = !busy,
            style = SsButtonStyle.SUBTLE,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        SsText(stringResource(Res.string.tv_launch_timed_hint), Ss.caption)
        SsText(
            UiText.Res(Res.string.tv_launch_caveat, listOf(detail.runs ?: 7)).resolve(),
            Ss.caption,
        )
        s.notices[timedKey]?.let { AppNotice(it) }
    }
}

/**
 * The stored launch result as one line, like the TV's screen: after only, or before and after
 * with the verdict ("x–y% faster", "about the same", "no faster", "no clear difference"),
 * plus the older-version suffix when the app updated since.
 */
private fun launchResult(detail: RemoteAppDetail): UiText? {
    val after = detail.afterMs ?: return null
    val base = if (detail.beforeMs == null) {
        UiText.Res(Res.string.tv_launch_result_single, listOf(launchSeconds(after)))
    } else {
        UiText.Res(
            Res.string.tv_launch_result_pair,
            listOf(launchSeconds(detail.beforeMs), launchSeconds(after), verdictText(detail)),
        )
    }
    return if (detail.stale) {
        UiText.Res(Res.string.tv_launch_result_stale, listOf(base))
    } else {
        base
    }
}

private fun verdictText(detail: RemoteAppDetail): UiText {
    val before = detail.beforeMs ?: return UiText.Res(Res.string.tv_launch_verdict_unclear)
    val after = detail.afterMs ?: return UiText.Res(Res.string.tv_launch_verdict_unclear)
    return when (detail.verdict) {
        RemoteWire.VERDICT_FASTER -> UiText.Res(
            Res.string.tv_launch_verdict_faster_range,
            listOf(detail.gainLow ?: 0, detail.gainHigh ?: 0),
        )
        RemoteWire.VERDICT_SLOWER -> UiText.Res(
            Res.string.tv_launch_verdict_slower_range,
            listOf(detail.gainLow ?: 0, detail.gainHigh ?: 0),
        )
        RemoteWire.VERDICT_UNCLEAR -> UiText.Res(Res.string.tv_launch_verdict_unclear)
        else -> {
            val pct = if (before > 0) (before - after) * 100.0 / before else 0.0
            when {
                (before / 100.0).roundToInt() == (after / 100.0).roundToInt() ->
                    UiText.Res(Res.string.tv_launch_verdict_same)
                pct >= 5.0 -> UiText.Res(Res.string.tv_launch_verdict_faster, listOf(pct.roundToInt()))
                pct <= -5.0 -> UiText.Res(Res.string.tv_launch_verdict_slower)
                else -> UiText.Res(Res.string.tv_launch_verdict_same)
            }
        }
    }
}

private fun launchSeconds(ms: Long): UiText =
    UiText.Res(Res.string.tv_launch_seconds, listOf(UiText.Decimal(ms / 1000.0, 1)))

@Composable
private fun TrySpeedCard(pkg: String, s: TvPageState, controller: TvRemoteController) {
    val key = remoteJobKey(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_TRY_SPEED)
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_try_title), Ss.heading, Modifier.weight(1f))
            if (key in s.running) SsSpinner()
        }
        SsText(stringResource(Res.string.tv_try_body), Ss.body)
        SsText(stringResource(Res.string.tv_try_hint), Ss.caption)
        SsButton(
            stringResource(Res.string.tv_try_speed),
            { controller.trySpeed(pkg) },
            enabled = key !in s.running,
            style = SsButtonStyle.PRIMARY,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        SsText(stringResource(Res.string.tv_try_caveat), Ss.caption)
        s.notices[key]?.let { AppNotice(it) }
    }
}

@Composable
private fun ShareCard(pkg: String, detail: RemoteAppDetail, s: TvPageState, controller: TvRemoteController) {
    if (detail.share == RemoteWire.SHARE_NONE) return
    var confirm by remember { mutableStateOf(false) }
    val key = remoteJobKey(RemoteWire.JOB_TOPIC_SHARE, RemoteWire.ACTION_SHARE_SEND)
    val sent = detail.share == RemoteWire.SHARE_SENT
    SsCard {
        if (sent) {
            SsText(stringResource(Res.string.tv_share_sent), Ss.body)
            return@SsCard
        }
        if (!confirm) {
            SsButton(
                stringResource(Res.string.tv_share_button),
                { confirm = true },
                enabled = key !in s.running,
                primary = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                content = if (key in s.running) {
                    {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SsSpinner()
                            SsText(stringResource(Res.string.tv_share_button), Ss.body)
                        }
                    }
                } else {
                    null
                },
            )
        } else {
            // The same state rows the TV's confirm view shows: what will be sent.
            detail.beforeFilter?.let {
                SsText(
                    UiText.Res(Res.string.tv_share_state_before, listOf(UiText.Ltr(it))).resolve(),
                    Ss.body,
                )
            }
            detail.afterFilter?.let {
                SsText(
                    UiText.Res(Res.string.tv_share_state_after, listOf(UiText.Ltr(it))).resolve(),
                    Ss.body,
                )
            }
            SsEqualTiles(
                tiles = listOf(
                    SsEqualTile(
                        label = stringResource(Res.string.tv_share_button),
                        onClick = { confirm = false; controller.shareLaunch(pkg) },
                        enabled = key !in s.running,
                        primary = true,
                    ),
                    SsEqualTile(
                        label = stringResource(Res.string.common_cancel),
                        onClick = { confirm = false },
                        enabled = key !in s.running,
                    ),
                ),
            )
        }
        s.notices[key]?.let { AppNotice(it) }
    }
}
