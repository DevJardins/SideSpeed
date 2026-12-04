package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.remote.RemoteCheckup
import io.github.devjardins.sidespeed.companion.remote.RemoteFinding
import io.github.devjardins.sidespeed.companion.remote.RemoteHealth
import io.github.devjardins.sidespeed.companion.remote.TvPageState
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.formatClockTime
import io.github.devjardins.sidespeed.companion.remote.remoteBytes
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_all_good
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_apps_more
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_checked_at
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_down
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_outdated
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_failed_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_failed_effect
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_failed_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_all
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_clean
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_optimize
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_restore
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_retry
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_incomplete
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_loading
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_lost_effect
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_lost_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_recovery_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_recovery_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_restore_effect
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_restore_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_restore_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_storage_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_storage_effect
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_storage_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_storage_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_title
import io.github.devjardins.sidespeed.companion.resources.tv_health_android
import io.github.devjardins.sidespeed.companion.resources.tv_health_daily_refresh_failed
import io.github.devjardins.sidespeed.companion.resources.tv_health_device_line
import io.github.devjardins.sidespeed.companion.resources.tv_health_helper_checking
import io.github.devjardins.sidespeed.companion.resources.tv_health_helper_not_running
import io.github.devjardins.sidespeed.companion.resources.tv_health_helper_running
import io.github.devjardins.sidespeed.companion.resources.tv_health_last_restart_failed
import io.github.devjardins.sidespeed.companion.resources.tv_health_last_restart_location_off
import io.github.devjardins.sidespeed.companion.resources.tv_health_last_restart_new_network
import io.github.devjardins.sidespeed.companion.resources.tv_health_last_restart_prompted
import io.github.devjardins.sidespeed.companion.resources.tv_health_last_restart_started
import io.github.devjardins.sidespeed.companion.resources.tv_health_ram
import io.github.devjardins.sidespeed.companion.resources.tv_health_storage
import io.github.devjardins.sidespeed.companion.resources.tv_health_title
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_finish_on_tv
import io.github.devjardins.sidespeed.companion.resources.tv_page_refresh
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_page_tools
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import org.jetbrains.compose.resources.stringResource

/**
 * One TV's remote page: its Check-up and Box health, run through the TV app. The controller holds
 * one verified session while this shows and closes it on leave; the Apps section comes in phase 3.
 */
@Composable
fun TvPage(tvId: String, tvName: String, controller: TvRemoteController, onBack: () -> Unit) {
    DisposableEffect(tvId) {
        controller.show(tvId, tvName)
        onDispose { controller.hide() }
    }
    val state by controller.state.collectAsState()
    val s = state
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(tvName, onBack = onBack) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s?.loading == true) SsSpinner()
                SsButton(stringResource(Res.string.tv_page_refresh), { controller.refresh() })
            }
        }
        if (s == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@Column
        }
        s.error?.let {
            SsText(it.resolve(), Ss.body.copy(color = Ss.dangerText))
        }
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_CHECKUP) return@Column
        SsText(stringResource(Res.string.tv_page_tools), Ss.heading)
        CheckupCard(s, controller)
        s.health?.let { HealthCard(it) }
    }
}

/** The failure notices that read as errors; restart notices stay calmer. */
private fun noticeIsFailure(notice: UiText): Boolean = notice == UiText.Res(Res.string.tv_page_failed) ||
    notice == UiText.Res(Res.string.tv_checkup_done_helper_down) ||
    notice == UiText.Res(Res.string.tv_checkup_done_helper_outdated) ||
    notice == UiText.Res(Res.string.tv_checkup_done_refused)

private fun noticeColor(notice: UiText) = when {
    noticeIsFailure(notice) -> Ss.dangerText
    notice == UiText.Res(Res.string.tv_page_restarted) -> Ss.warnText
    else -> Ss.okText
}

@Composable
private fun CheckupCard(s: TvPageState, controller: TvRemoteController) {
    SsCard {
        SsText(stringResource(Res.string.tv_checkup_title), Ss.heading)
        when (val checkup = s.checkup) {
            null ->
                if (s.loading) SsText(stringResource(Res.string.tv_checkup_loading), Ss.body)
            RemoteCheckup.Loading -> SsText(stringResource(Res.string.tv_checkup_loading), Ss.body)
            RemoteCheckup.AllGood -> SsText(stringResource(Res.string.tv_checkup_all_good), Ss.body)
            is RemoteCheckup.Findings -> {
                for (finding in checkup.items) {
                    FindingBlock(finding, s, controller)
                }
                if (checkup.items.count { it.safeForAll } >= 2) {
                    ActionBlock(
                        label = stringResource(Res.string.tv_checkup_fix_all),
                        action = RemoteWire.ACTION_FIX_ALL,
                        state = s,
                        onRun = controller::fixAll,
                    )
                }
                if (checkup.incomplete) SsText(stringResource(Res.string.tv_checkup_incomplete), Ss.caption)
                SsText(
                    UiText.Res(
                        Res.string.tv_checkup_checked_at,
                        listOf(UiText.Ltr(formatClockTime(checkup.checkedMs))),
                    ).resolve(),
                    Ss.caption,
                )
            }
        }
    }
}

@Composable
private fun FindingBlock(finding: RemoteFinding, s: TvPageState, controller: TvRemoteController) {
    findingTitle(finding)?.let { SsText(it.resolve(), Ss.body) }
    findingEvidence(finding)?.let { SsText(it.resolve(), Ss.caption) }
    findingEffect(finding)?.let { SsText(it.resolve(), Ss.caption) }
    findingCaveat(finding)?.let { SsText(it.resolve(), Ss.caption) }
    val action = runnableFix(finding.fix)
    if (action == null) {
        SsText(stringResource(Res.string.tv_page_finish_on_tv), Ss.caption)
    } else {
        ActionBlock(
            label = fixLabel(action),
            action = action,
            state = s,
            onRun = { controller.fix(action) },
        )
    }
}

@Composable
private fun ActionBlock(label: String, action: String, state: TvPageState, onRun: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SsButton(label, onRun, enabled = action !in state.running)
        if (action in state.running) SsSpinner()
    }
    state.notices[action]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
}

/** The fix token the TV's button runs, or null when the step happens on the TV itself. */
private fun runnableFix(fix: String): String? = when (fix) {
    RemoteWire.FIX_CLEAN_UP -> RemoteWire.FIX_CLEAN_UP
    RemoteWire.FIX_OPTIMIZE_NOW -> RemoteWire.FIX_OPTIMIZE_NOW
    RemoteWire.FIX_RETRY_FAILED -> RemoteWire.FIX_RETRY_FAILED
    RemoteWire.FIX_RESTORE_APP -> RemoteWire.FIX_RESTORE_APP
    else -> null
}

@Composable
private fun fixLabel(action: String): String = stringResource(
    when (action) {
        RemoteWire.FIX_CLEAN_UP -> Res.string.tv_checkup_fix_clean
        RemoteWire.FIX_OPTIMIZE_NOW -> Res.string.tv_checkup_fix_optimize
        RemoteWire.FIX_RETRY_FAILED -> Res.string.tv_checkup_fix_retry
        else -> Res.string.tv_checkup_fix_restore
    },
)

private fun findingTitle(finding: RemoteFinding): UiText? = when (finding.id) {
    "storage_low" -> UiText.Res(Res.string.tv_checkup_storage_title)
    "optimize_lost" -> UiText.Plural(Res.plurals.tv_checkup_lost_title, finding.count ?: 0, listOf(finding.count ?: 0))
    "optimize_failed" -> UiText.Plural(Res.plurals.tv_checkup_failed_title, finding.count ?: 0, listOf(finding.count ?: 0))
    "restore_pending" -> UiText.Res(Res.string.tv_checkup_restore_title)
    "restart_recovery" -> UiText.Res(Res.string.tv_checkup_recovery_title)
    "updates" -> UiText.Plural(Res.plurals.tv_checkup_updates_title, finding.count ?: 0, listOf(finding.count ?: 0))
    else -> null
}

private fun findingEvidence(finding: RemoteFinding): UiText? = when (finding.id) {
    "storage_low" -> UiText.Res(
        Res.string.tv_checkup_storage_evidence,
        listOf(remoteBytes(finding.freeBytes ?: 0L), remoteBytes(finding.totalBytes ?: 0L)),
    )
    "optimize_lost", "optimize_failed" -> appNames(finding.labels, finding.more)
    "restore_pending" -> finding.labels.firstOrNull()?.let {
        UiText.Res(Res.string.tv_checkup_restore_evidence, listOf(UiText.Fsi(it)))
    }
    "restart_recovery" -> UiText.Res(Res.string.tv_checkup_recovery_evidence)
    "updates" -> UiText.Res(Res.string.tv_checkup_updates_evidence)
    else -> null
}

private fun findingEffect(finding: RemoteFinding): UiText? = when (finding.id) {
    "storage_low" -> UiText.Res(Res.string.tv_checkup_storage_effect)
    "optimize_lost" -> UiText.Res(Res.string.tv_checkup_lost_effect)
    "optimize_failed" -> UiText.Res(Res.string.tv_checkup_failed_effect)
    "restore_pending" -> UiText.Res(Res.string.tv_checkup_restore_effect)
    else -> null
}

private fun findingCaveat(finding: RemoteFinding): UiText? = when (finding.id) {
    "storage_low" -> UiText.Res(Res.string.tv_checkup_storage_caveat)
    "optimize_failed" -> UiText.Res(Res.string.tv_checkup_failed_caveat)
    else -> null
}

private fun appNames(labels: List<String>, more: Int): UiText? {
    if (labels.isEmpty()) return null
    val joined = UiText.Fsi(labels.joinToString(", "))
    return if (more > 0) UiText.Res(Res.string.tv_checkup_apps_more, listOf(joined, more)) else joined
}

@Composable
private fun HealthCard(health: RemoteHealth) {
    SsCard {
        SsText(stringResource(Res.string.tv_health_title), Ss.heading)
        val device = health.name.ifEmpty { listOf(health.manufacturer, health.model).filter { it.isNotEmpty() }.joinToString(" ") }
        SsText(
            UiText.Res(
                Res.string.tv_health_device_line,
                listOf(
                    UiText.Fsi(device),
                    UiText.Res(
                        Res.string.tv_health_android,
                        listOf(UiText.Ltr(health.android.ifEmpty { health.sdk.toString() })),
                    ),
                ),
            ).resolve(),
            Ss.body,
        )
        SsText(
            UiText.Res(Res.string.tv_health_ram, listOf(remoteBytes(health.availMem), remoteBytes(health.totalMem))).resolve(),
            Ss.body,
        )
        SsText(
            UiText.Res(Res.string.tv_health_storage, listOf(remoteBytes(health.freeBytes), remoteBytes(health.totalBytes))).resolve(),
            Ss.body,
        )
        SsText(
            stringResource(
                when (health.helper) {
                    RemoteWire.HELPER_UP -> Res.string.tv_health_helper_running
                    RemoteWire.HELPER_DOWN -> Res.string.tv_health_helper_not_running
                    else -> Res.string.tv_health_helper_checking
                },
            ),
            Ss.body,
        )
        if (health.recoveryOn) {
            recoveryLine(health.recoveryLast)?.let { SsText(it.resolve(), Ss.caption) }
            if (health.recoveryRefreshFailed) SsText(stringResource(Res.string.tv_health_daily_refresh_failed), Ss.caption)
        }
    }
}

private fun recoveryLine(token: String): UiText? = when (token) {
    "" -> null
    RemoteWire.RECOVERY_STARTED_AGAIN -> UiText.Res(Res.string.tv_health_last_restart_started)
    RemoteWire.RECOVERY_NEW_NETWORK -> UiText.Res(Res.string.tv_health_last_restart_new_network)
    RemoteWire.RECOVERY_LOCATION_OFF -> UiText.Res(Res.string.tv_health_last_restart_location_off)
    RemoteWire.RECOVERY_PROMPTED -> UiText.Res(Res.string.tv_health_last_restart_prompted)
    else -> UiText.Res(Res.string.tv_health_last_restart_failed)
}
