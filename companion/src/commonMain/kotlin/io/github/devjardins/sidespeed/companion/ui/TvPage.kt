package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import io.github.devjardins.sidespeed.companion.remote.RemoteAppRow
import io.github.devjardins.sidespeed.companion.remote.RemoteApps
import io.github.devjardins.sidespeed.companion.remote.RemoteCheckup
import io.github.devjardins.sidespeed.companion.remote.RemoteFinding
import io.github.devjardins.sidespeed.companion.remote.RemoteHealth
import io.github.devjardins.sidespeed.companion.remote.RemoteHistoryItem
import io.github.devjardins.sidespeed.companion.remote.RemoteHome
import io.github.devjardins.sidespeed.companion.remote.RemoteLauncher
import io.github.devjardins.sidespeed.companion.remote.TvPageState
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.formatClockTime
import io.github.devjardins.sidespeed.companion.remote.formatMediumDate
import io.github.devjardins.sidespeed.companion.remote.formatWeekdayClockTime
import io.github.devjardins.sidespeed.companion.remote.remoteBytes
import io.github.devjardins.sidespeed.companion.remote.remoteJobKey
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_gb
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_mb
import io.github.devjardins.sidespeed.companion.resources.home_tv_open
import io.github.devjardins.sidespeed.companion.resources.tv_animations_body
import io.github.devjardins.sidespeed.companion.resources.tv_animations_faster
import io.github.devjardins.sidespeed.companion.resources.tv_animations_fire_tv_note
import io.github.devjardins.sidespeed.companion.resources.tv_animations_normal
import io.github.devjardins.sidespeed.companion.resources.tv_animations_off
import io.github.devjardins.sidespeed.companion.resources.tv_animations_refused
import io.github.devjardins.sidespeed.companion.resources.tv_animations_restore
import io.github.devjardins.sidespeed.companion.resources.tv_animations_restore_note
import io.github.devjardins.sidespeed.companion.resources.tv_animations_title
import io.github.devjardins.sidespeed.companion.resources.tv_animations_unreadable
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
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_recovery_effect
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
import io.github.devjardins.sidespeed.companion.resources.tv_apps_all
import io.github.devjardins.sidespeed.companion.resources.tv_apps_compiled
import io.github.devjardins.sidespeed.companion.resources.tv_apps_empty
import io.github.devjardins.sidespeed.companion.resources.tv_apps_keep
import io.github.devjardins.sidespeed.companion.resources.tv_apps_locked
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_not_compiled
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_optimizing
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_retry
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_speed
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_speed_profile
import io.github.devjardins.sidespeed.companion.resources.tv_apps_pill_waiting
import io.github.devjardins.sidespeed.companion.resources.tv_apps_sideloaded
import io.github.devjardins.sidespeed.companion.resources.tv_apps_title
import io.github.devjardins.sidespeed.companion.resources.tv_auto_all_desc
import io.github.devjardins.sidespeed.companion.resources.tv_auto_all_title
import io.github.devjardins.sidespeed.companion.resources.tv_auto_selected_desc
import io.github.devjardins.sidespeed.companion.resources.tv_auto_selected_title
import io.github.devjardins.sidespeed.companion.resources.tv_auto_sideloaded_desc
import io.github.devjardins.sidespeed.companion.resources.tv_auto_sideloaded_title
import io.github.devjardins.sidespeed.companion.resources.tv_auto_title
import io.github.devjardins.sidespeed.companion.resources.tv_learned_body
import io.github.devjardins.sidespeed.companion.resources.tv_learned_none
import io.github.devjardins.sidespeed.companion.resources.tv_learned_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_open_my_apps
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_title
import io.github.devjardins.sidespeed.companion.resources.tv_extras_card_body
import io.github.devjardins.sidespeed.companion.resources.tv_extras_protection_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_title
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
import io.github.devjardins.sidespeed.companion.resources.tv_history_connection_lost
import io.github.devjardins.sidespeed.companion.resources.tv_history_empty
import io.github.devjardins.sidespeed.companion.resources.tv_history_error
import io.github.devjardins.sidespeed.companion.resources.tv_history_failed
import io.github.devjardins.sidespeed.companion.resources.tv_history_failure
import io.github.devjardins.sidespeed.companion.resources.tv_history_low_storage
import io.github.devjardins.sidespeed.companion.resources.tv_history_not_applied
import io.github.devjardins.sidespeed.companion.resources.tv_history_other
import io.github.devjardins.sidespeed.companion.resources.tv_history_success
import io.github.devjardins.sidespeed.companion.resources.tv_history_success_unchecked
import io.github.devjardins.sidespeed.companion.resources.tv_history_title
import io.github.devjardins.sidespeed.companion.resources.tv_home_back_to_stock
import io.github.devjardins.sidespeed.companion.resources.tv_home_changed
import io.github.devjardins.sidespeed.companion.resources.tv_home_confirm_back
import io.github.devjardins.sidespeed.companion.resources.tv_home_confirm_make
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change_google_tv
import io.github.devjardins.sidespeed.companion.resources.tv_home_current
import io.github.devjardins.sidespeed.companion.resources.tv_home_current_pill
import io.github.devjardins.sidespeed.companion.resources.tv_home_current_unknown
import io.github.devjardins.sidespeed.companion.resources.tv_home_drifted
import io.github.devjardins.sidespeed.companion.resources.tv_home_fire_os
import io.github.devjardins.sidespeed.companion.resources.tv_home_make_home
import io.github.devjardins.sidespeed.companion.resources.tv_home_no_original
import io.github.devjardins.sidespeed.companion.resources.tv_home_no_other
import io.github.devjardins.sidespeed.companion.resources.tv_home_refused
import io.github.devjardins.sidespeed.companion.resources.tv_home_restored
import io.github.devjardins.sidespeed.companion.resources.tv_home_stock_disabled_elsewhere
import io.github.devjardins.sidespeed.companion.resources.tv_home_title
import io.github.devjardins.sidespeed.companion.resources.tv_launch_settings_title
import io.github.devjardins.sidespeed.companion.resources.tv_reading_start
import io.github.devjardins.sidespeed.companion.resources.tv_reading_stop
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_confirm
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_yes
import io.github.devjardins.sidespeed.companion.resources.tv_share_launches_title
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_finish_on_tv
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_refresh
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_page_tools
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_prompt
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_toggle
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_grant_failed
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_location_off
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_need_wifi
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_pair_first
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_pending_revoke
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_switch
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_title
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_turn_on
import io.github.devjardins.sidespeed.companion.resources.tv_space_auto_caption
import io.github.devjardins.sidespeed.companion.resources.tv_space_auto_title
import io.github.devjardins.sidespeed.companion.resources.tv_space_cleaning
import io.github.devjardins.sidespeed.companion.resources.tv_space_free_of
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_cleanup
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_freed
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_never
import io.github.devjardins.sidespeed.companion.resources.tv_space_title
import io.github.devjardins.sidespeed.companion.resources.tv_threshold_off
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * One TV's remote page: its Check-up, Box health and Tools, run through the TV app. The session
 * opens in navigation (shared with Turn off extras) and closes on leaving the TV flow.
 */
/**
 * One TV's remote page: its Check-up, Box health and Tools, then its Apps and launch settings,
 * all run through the TV app. The session opens in navigation (shared with Turn off extras and
 * the app pages) and closes on leaving the TV flow.
 */
@Composable
fun TvPage(
    tvId: String,
    tvName: String,
    controller: TvRemoteController,
    onBack: () -> Unit,
    onOpenExtras: () -> Unit,
    onOpenApp: (String) -> Unit,
) {
    val state by controller.state.collectAsState()
    val s = state
    val recoveryBring = remember { BringIntoViewRequester() }
    val appsBring = remember { BringIntoViewRequester() }
    val bringScope = rememberCoroutineScope()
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
        CheckupCard(
            s, controller,
            onOpenRecovery = { bringScope.launch { recoveryBring.bringIntoView() } },
            onOpenApps = { bringScope.launch { appsBring.bringIntoView() } },
        )
        s.health?.let { HealthCard(it) }
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_TOOLS) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@Column
        }
        RecoveryCard(s, controller, recoveryBring)
        SpaceCard(s, controller)
        AnimationsCard(s, controller)
        SsCard {
            SsText(stringResource(Res.string.tv_extras_title), Ss.heading)
            SsText(stringResource(Res.string.tv_extras_card_body), Ss.body)
            SsButton(stringResource(Res.string.home_tv_open), onOpenExtras)
        }
        HomeCard(s, controller)
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_APPS) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@Column
        }
        AppsSection(s, controller, appsBring, onOpenApp)
        SettingsSection(s, controller)
    }
}

/** The failure notices that read as errors; restart notices stay calmer. */
internal fun noticeIsFailure(notice: UiText): Boolean = notice == UiText.Res(Res.string.tv_page_failed) ||
    notice == UiText.Res(Res.string.tv_checkup_done_helper_down) ||
    notice == UiText.Res(Res.string.tv_checkup_done_helper_outdated) ||
    notice == UiText.Res(Res.string.tv_checkup_done_refused) ||
    notice == UiText.Res(Res.string.tv_home_couldnt_change) ||
    notice == UiText.Res(Res.string.tv_home_couldnt_change_google_tv) ||
    notice == UiText.Res(Res.string.tv_home_fire_os) ||
    notice == UiText.Res(Res.string.tv_home_no_original) ||
    notice == UiText.Res(Res.string.tv_home_stock_disabled_elsewhere) ||
    notice == UiText.Res(Res.string.tv_home_refused) ||
    notice == UiText.Res(Res.string.tv_animations_refused) ||
    notice == UiText.Res(Res.string.tv_extras_protection_check_failed) ||
    notice == UiText.Res(Res.string.tv_reboot_grant_failed) ||
    notice == UiText.Res(Res.string.tv_reboot_need_wifi)

internal fun noticeColor(notice: UiText) = when {
    noticeIsFailure(notice) -> Ss.dangerText
    notice == UiText.Res(Res.string.tv_page_restarted) -> Ss.warnText
    else -> Ss.okText
}

/** True when the recovery notice is a finish-on-the-TV reason the card spells out. */
private fun isFinishOnTvReason(notice: UiText): Boolean = notice == UiText.Res(Res.string.tv_reboot_pair_first) ||
    notice == UiText.Res(Res.string.tv_reboot_location_off) ||
    notice == UiText.Res(Res.string.tv_reboot_always_allow_prompt) ||
    notice == UiText.Res(Res.string.tv_reboot_always_allow_toggle)

@Composable
private fun CheckupCard(
    s: TvPageState,
    controller: TvRemoteController,
    onOpenRecovery: () -> Unit,
    onOpenApps: () -> Unit,
) {
    SsCard {
        SsText(stringResource(Res.string.tv_checkup_title), Ss.heading)
        when (val checkup = s.checkup) {
            null ->
                if (s.loading) SsText(stringResource(Res.string.tv_checkup_loading), Ss.body)
            RemoteCheckup.Loading -> SsText(stringResource(Res.string.tv_checkup_loading), Ss.body)
            RemoteCheckup.AllGood -> SsText(stringResource(Res.string.tv_checkup_all_good), Ss.body)
            is RemoteCheckup.Findings -> {
                for (finding in checkup.items) {
                    FindingBlock(finding, s, controller, onOpenRecovery, onOpenApps)
                }
                if (checkup.items.count { it.safeForAll } >= 2) {
                    ActionBlock(
                        label = stringResource(Res.string.tv_checkup_fix_all),
                        topic = RemoteWire.TOPIC_CHECKUP,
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
private fun FindingBlock(
    finding: RemoteFinding,
    s: TvPageState,
    controller: TvRemoteController,
    onOpenRecovery: () -> Unit,
    onOpenApps: () -> Unit,
) {
    findingTitle(finding)?.let { SsText(it.resolve(), Ss.body) }
    findingEvidence(finding)?.let { SsText(it.resolve(), Ss.caption) }
    findingEffect(finding)?.let { SsText(it.resolve(), Ss.caption) }
    findingCaveat(finding)?.let { SsText(it.resolve(), Ss.caption) }
    val action = runnableFix(finding.fix)
    if (action == null) {
        if (finding.fix == RemoteWire.FIX_OPEN_REBOOT_RECOVERY &&
            (s.api ?: 0) >= RemoteWire.API_LEVEL_TOOLS && s.recovery?.fireOs != true
        ) {
            SsText(stringResource(Res.string.tv_checkup_recovery_effect), Ss.caption)
            SsButton(stringResource(Res.string.home_tv_open), onOpenRecovery)
        } else if (finding.fix == RemoteWire.FIX_OPEN_MY_APPS &&
            (s.api ?: 0) >= RemoteWire.API_LEVEL_APPS
        ) {
            SsButton(stringResource(Res.string.tv_checkup_fix_open_my_apps), onOpenApps)
        } else {
            SsText(stringResource(Res.string.tv_page_finish_on_tv), Ss.caption)
        }
    } else {
        ActionBlock(
            label = fixLabel(action),
            topic = RemoteWire.TOPIC_CHECKUP,
            action = action,
            state = s,
            onRun = { controller.fix(action) },
        )
    }
}

@Composable
private fun ActionBlock(label: String, topic: String, action: String, state: TvPageState, onRun: () -> Unit) {
    val key = remoteJobKey(topic, action)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SsButton(label, onRun, enabled = key !in state.running)
        if (key in state.running) SsSpinner()
    }
    state.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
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

@Composable
private fun RecoveryCard(s: TvPageState, controller: TvRemoteController, bring: BringIntoViewRequester) {
    val recovery = s.recovery ?: return
    if (recovery.fireOs) return
    val onKey = remoteJobKey(RemoteWire.TOPIC_RECOVERY, RemoteWire.ACTION_RECOVERY_ON)
    val offKey = remoteJobKey(RemoteWire.TOPIC_RECOVERY, RemoteWire.ACTION_RECOVERY_OFF)
    val running = onKey in s.running || offKey in s.running
    var confirmOn by remember { mutableStateOf(false) }
    SsCard(Modifier.bringIntoViewRequester(bring)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_reboot_title), Ss.heading, Modifier.weight(1f))
            if (running) SsSpinner()
        }
        SsSwitchRow(
            label = stringResource(Res.string.tv_reboot_switch),
            checked = recovery.enabled,
            onChange = { on -> if (on) confirmOn = true else controller.recoveryOff() },
            enabled = !running && (recovery.enabled || recovery.canEnable),
        )
        SsText(stringResource(Res.string.tv_reboot_caveat), Ss.caption)
        if (!recovery.enabled && !recovery.canEnable) {
            SsText(stringResource(Res.string.tv_reboot_need_wifi), Ss.caption)
        }
        if (!recovery.enabled && recovery.pendingRevoke) {
            SsText(stringResource(Res.string.tv_reboot_pending_revoke), Ss.body.copy(color = Ss.warnText))
        }
        when (recovery.notice) {
            RemoteWire.CODE_NEEDS_LOCATION_SETTING ->
                SsText(stringResource(Res.string.tv_reboot_location_off), Ss.body.copy(color = Ss.warnText))
            RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_TOGGLE ->
                SsText(stringResource(Res.string.tv_reboot_always_allow_toggle), Ss.body.copy(color = Ss.warnText))
        }
        if (confirmOn) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(stringResource(Res.string.common_cancel), { confirmOn = false }, enabled = !running)
                SsButton(
                    stringResource(Res.string.tv_reboot_turn_on),
                    { confirmOn = false; controller.recoveryOn() },
                    enabled = !running,
                )
            }
        }
        for (key in listOf(onKey, offKey)) {
            s.notices[key]?.let { notice ->
                if (isFinishOnTvReason(notice)) {
                    SsText(stringResource(Res.string.tv_page_finish_on_tv), Ss.caption)
                    SsText(notice.resolve(), Ss.body.copy(color = Ss.warnText))
                } else {
                    SsText(notice.resolve(), Ss.body.copy(color = noticeColor(notice)))
                }
            }
        }
    }
}

@Composable
private fun SpaceCard(s: TvPageState, controller: TvRemoteController) {
    val space = s.space ?: return
    val cleanupKey = remoteJobKey(RemoteWire.TOPIC_SPACE, RemoteWire.ACTION_CLEANUP_NOW)
    val prefix = remoteJobKey(RemoteWire.TOPIC_SPACE, "")
    val busy = s.running.any { it.startsWith(prefix) }
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_space_title), Ss.heading, Modifier.weight(1f))
            if (busy) SsSpinner()
        }
        s.health?.let { health ->
            SsText(
                UiText.Res(
                    Res.string.tv_space_free_of,
                    listOf(remoteBytes(health.freeBytes), remoteBytes(health.totalBytes)),
                ).resolve(),
                Ss.body,
            )
        }
        SsButton(
            label = if (cleanupKey in s.running) {
                stringResource(Res.string.tv_space_cleaning)
            } else {
                stringResource(Res.string.tv_checkup_fix_clean)
            },
            onClick = { controller.cleanupNow() },
            enabled = cleanupKey !in s.running,
        )
        s.notices[cleanupKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        SsText(stringResource(Res.string.tv_space_auto_title), Ss.heading)
        SsSegmented(
            options = listOf(
                stringResource(Res.string.tv_threshold_off),
                UiText.Res(Res.string.tv_bytes_mb, listOf(500)).resolve(),
                UiText.Res(Res.string.tv_bytes_gb, listOf(1)).resolve(),
                UiText.Res(Res.string.tv_bytes_gb, listOf(2)).resolve(),
            ),
            selectedIndex = when (space.threshold) {
                RemoteWire.THRESHOLD_OFF -> 0
                RemoteWire.THRESHOLD_MB_500 -> 1
                RemoteWire.THRESHOLD_GB_1 -> 2
                RemoteWire.THRESHOLD_GB_2 -> 3
                else -> 0
            },
            onSelect = { index ->
                controller.setCleanupThreshold(
                    when (index) {
                        1 -> RemoteWire.THRESHOLD_MB_500
                        2 -> RemoteWire.THRESHOLD_GB_1
                        3 -> RemoteWire.THRESHOLD_GB_2
                        else -> RemoteWire.THRESHOLD_OFF
                    },
                )
            },
        )
        SsText(stringResource(Res.string.tv_space_auto_caption), Ss.caption)
        val lastAt = space.lastAtMs
        val lastDetail: UiText? = when {
            lastAt == null -> null
            space.lastFreedBytes != null ->
                UiText.Res(Res.string.tv_space_last_freed, listOf(remoteBytes(space.lastFreedBytes)))
            space.lastSkipped != null -> skipNote(space.lastSkipped)
            else -> null
        }
        if (lastAt == null || lastDetail == null) {
            SsText(stringResource(Res.string.tv_space_last_never), Ss.caption)
        } else {
            SsText(
                UiText.Res(
                    Res.string.tv_space_last_cleanup,
                    listOf(UiText.Raw(formatWeekdayClockTime(lastAt)), lastDetail),
                ).resolve(),
                Ss.caption,
            )
        }
        for (key in s.running + s.notices.keys) {
            if (key == cleanupKey || !key.startsWith(prefix)) continue
            s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        }
    }
}

private fun skipNote(code: String): UiText = when (code) {
    RemoteWire.CODE_HELPER_DOWN -> UiText.Res(Res.string.tv_checkup_done_helper_down)
    RemoteWire.CODE_HELPER_OUTDATED -> UiText.Res(Res.string.tv_checkup_done_helper_outdated)
    RemoteWire.CODE_REFUSED -> UiText.Res(Res.string.tv_checkup_done_refused)
    else -> UiText.Res(Res.string.tv_page_failed)
}

@Composable
private fun AnimationsCard(s: TvPageState, controller: TvRemoteController) {
    val animations = s.animations ?: return
    val setKey = remoteJobKey(RemoteWire.TOPIC_ANIMATIONS, RemoteWire.ACTION_ANIMATIONS_SET)
    val restoreKey = remoteJobKey(RemoteWire.TOPIC_ANIMATIONS, RemoteWire.ACTION_ANIMATIONS_RESTORE)
    val loading = animations.level == RemoteWire.ANIM_LOADING
    val busy = setKey in s.running || restoreKey in s.running
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_animations_title), Ss.heading, Modifier.weight(1f))
            if (busy || loading) SsSpinner()
        }
        SsText(stringResource(Res.string.tv_animations_body), Ss.body)
        if (animations.level == RemoteWire.ANIM_UNREADABLE) {
            SsText(stringResource(Res.string.tv_animations_unreadable), Ss.caption)
        }
        SsSegmented(
            options = listOf(
                stringResource(Res.string.tv_animations_normal),
                stringResource(Res.string.tv_animations_faster),
                stringResource(Res.string.tv_animations_off),
            ),
            selectedIndex = when (animations.level) {
                RemoteWire.ANIM_NORMAL -> 0
                RemoteWire.ANIM_FASTER -> 1
                RemoteWire.ANIM_OFF -> 2
                else -> -1
            },
            onSelect = { index ->
                controller.setAnimations(
                    when (index) {
                        1 -> RemoteWire.ANIM_FASTER
                        2 -> RemoteWire.ANIM_OFF
                        else -> RemoteWire.ANIM_NORMAL
                    },
                )
            },
            enabled = !busy && !loading,
        )
        if (animations.fireOs) {
            SsText(stringResource(Res.string.tv_animations_fire_tv_note), Ss.caption)
        }
        if (animations.hasOriginals) {
            SsText(stringResource(Res.string.tv_animations_restore_note), Ss.caption)
            SsButton(
                stringResource(Res.string.tv_animations_restore),
                { controller.restoreAnimations() },
                enabled = !busy && !loading,
            )
        }
        for (key in listOf(setKey, restoreKey)) {
            s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        }
    }
}

@Composable
private fun HomeCard(s: TvPageState, controller: TvRemoteController) {
    val home = s.home ?: return
    if (home.state == RemoteWire.HOME_STATE_FIRE_OS) {
        SsCard {
            SsText(stringResource(Res.string.tv_home_title), Ss.heading)
            SsText(stringResource(Res.string.tv_home_fire_os), Ss.body)
        }
        return
    }
    SsCard {
        SsText(stringResource(Res.string.tv_home_title), Ss.heading)
        if (home.state == RemoteWire.STATE_LOADING) {
            SsSpinner()
            return@SsCard
        }
        SsText(currentHomeText(home).resolve(), Ss.body)
        if (home.state == RemoteWire.HOME_STATE_NO_OTHER) {
            SsText(stringResource(Res.string.tv_home_no_other), Ss.body)
            return@SsCard
        }
        if (home.drifted) {
            SsText(stringResource(Res.string.tv_home_drifted), Ss.caption)
        }
        val makeKey = remoteJobKey(RemoteWire.TOPIC_HOME, RemoteWire.ACTION_HOME_MAKE)
        val backKey = remoteJobKey(RemoteWire.TOPIC_HOME, RemoteWire.ACTION_HOME_BACK)
        val busy = makeKey in s.running || backKey in s.running
        var confirmMake by remember { mutableStateOf<String?>(null) }
        var confirmBack by remember { mutableStateOf(false) }
        for (launcher in home.launchers) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SsText(launcherText(launcher).resolve(), Ss.body, Modifier.weight(1f))
                if (launcher.component == home.current) {
                    SsPill(stringResource(Res.string.tv_home_current_pill), Ss.okBg, Ss.okText)
                } else {
                    SsButton(
                        stringResource(Res.string.tv_home_make_home),
                        { confirmMake = launcher.component },
                        enabled = !busy,
                    )
                }
            }
        }
        val pending = confirmMake
        if (pending != null) {
            val target = home.launchers.firstOrNull { it.component == pending }
            val labelArg: UiText = target?.label?.takeIf { it.isNotEmpty() }?.let { UiText.Fsi(it) }
                ?: UiText.Ltr(pending.substringBefore('/'))
            SsText(UiText.Res(Res.string.tv_home_confirm_make, listOf(labelArg)).resolve(), Ss.caption)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(Res.string.tv_home_make_home),
                    { confirmMake = null; controller.makeHome(pending) },
                    enabled = !busy,
                )
                SsButton(stringResource(Res.string.common_cancel), { confirmMake = null }, enabled = !busy)
            }
        }
        if (home.original != null) {
            if (!confirmBack) {
                SsButton(stringResource(Res.string.tv_home_back_to_stock), { confirmBack = true }, enabled = !busy)
            } else {
                SsText(stringResource(Res.string.tv_home_confirm_back), Ss.caption)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(Res.string.tv_home_back_to_stock),
                        { confirmBack = false; controller.backToStockHome() },
                        enabled = !busy,
                    )
                    SsButton(stringResource(Res.string.common_cancel), { confirmBack = false }, enabled = !busy)
                }
            }
        }
        for (key in listOf(makeKey, backKey)) {
            s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        }
    }
}

private fun currentHomeText(home: RemoteHome): UiText {
    val current = home.current ?: return UiText.Res(Res.string.tv_home_current_unknown)
    val label = home.launchers.firstOrNull { it.component == current }?.label?.takeIf { it.isNotEmpty() }
    val arg: UiText = if (label != null) UiText.Fsi(label) else UiText.Ltr(current.substringBefore('/'))
    return UiText.Res(Res.string.tv_home_current, listOf(arg))
}

private fun launcherText(launcher: RemoteLauncher): UiText =
    if (launcher.label.isNotEmpty()) UiText.Fsi(launcher.label) else UiText.Ltr(launcher.component)

@Composable
private fun AppsSection(
    s: TvPageState,
    controller: TvRemoteController,
    appsBring: BringIntoViewRequester,
    onOpenApp: (String) -> Unit,
) {
    val apps = s.apps
    if (apps == null) {
        SsCard(Modifier.bringIntoViewRequester(appsBring)) {
            SsText(stringResource(Res.string.tv_checkup_loading), Ss.body)
        }
        return
    }
    SsCard(Modifier.bringIntoViewRequester(appsBring)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_apps_title), Ss.heading, Modifier.weight(1f))
            if (s.running.any { it.startsWith(RemoteWire.TOPIC_APPS + ":") }) SsSpinner()
        }
        AutoOptimizeBlock(s, controller)
        AppsList(apps, s, controller, onOpenApp)
        HistoryBlock(s)
    }
}

@Composable
private fun AutoOptimizeBlock(s: TvPageState, controller: TvRemoteController) {
    val apps = s.apps ?: return
    val modeKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_AUTO_MODE)
    SsText(stringResource(Res.string.tv_auto_title), Ss.heading)
    SsSegmented(
        options = listOf(
            stringResource(Res.string.tv_auto_selected_title),
            stringResource(Res.string.tv_auto_sideloaded_title),
            stringResource(Res.string.tv_auto_all_title),
        ),
        selectedIndex = when (apps.mode) {
            RemoteWire.APPS_MODE_SIDELOADED -> 1
            RemoteWire.APPS_MODE_ALL -> 2
            else -> 0
        },
        onSelect = { index ->
            controller.setAutoMode(
                when (index) {
                    1 -> RemoteWire.APPS_MODE_SIDELOADED
                    2 -> RemoteWire.APPS_MODE_ALL
                    else -> RemoteWire.APPS_MODE_SELECTED
                },
            )
        },
        enabled = modeKey !in s.running,
    )
    SsText(
        stringResource(
            when (apps.mode) {
                RemoteWire.APPS_MODE_SIDELOADED -> Res.string.tv_auto_sideloaded_desc
                RemoteWire.APPS_MODE_ALL -> Res.string.tv_auto_all_desc
                else -> Res.string.tv_auto_selected_desc
            },
        ),
        Ss.caption,
    )
    s.notices[modeKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    val learned = apps.learned
    val learnedAvailable = apps.learnedAvailable
    if (learned != null && learnedAvailable != null) {
        val learnedKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_AUTO_LEARNED)
        SsSwitchRow(
            label = stringResource(Res.string.tv_learned_title),
            checked = learned,
            enabled = learnedAvailable && learnedKey !in s.running,
            onChange = { controller.setAutoLearned(it) },
        )
        SsText(
            stringResource(
                if (learnedAvailable) Res.string.tv_learned_body else Res.string.tv_learned_none,
            ),
            Ss.caption,
        )
        s.notices[learnedKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}

@Composable
private fun AppsList(
    apps: RemoteApps,
    s: TvPageState,
    controller: TvRemoteController,
    onOpenApp: (String) -> Unit,
) {
    var sideloadedOnly by remember { mutableStateOf(false) }
    SsSegmented(
        options = listOf(
            stringResource(Res.string.tv_apps_all),
            stringResource(Res.string.tv_apps_sideloaded),
        ),
        selectedIndex = if (sideloadedOnly) 1 else 0,
        onSelect = { sideloadedOnly = it == 1 },
    )
    val rows = if (sideloadedOnly) apps.rows.filter { it.sideloaded } else apps.rows
    if (rows.isEmpty()) {
        SsText(stringResource(Res.string.tv_apps_empty), Ss.body)
    }
    for (row in rows) {
        AppRow(row, apps.mode, s, controller, onOpenApp)
    }
}

@Composable
private fun AppRow(
    row: RemoteAppRow,
    mode: String,
    s: TvPageState,
    controller: TvRemoteController,
    onOpenApp: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SsText(appName(row).resolve(), Ss.body, Modifier.weight(1f))
        appPill(row)?.let { (text, bg, fg) -> SsPill(text.resolve(), bg, fg) }
    }
    row.lastMs?.let { ms ->
        SsText(
            UiText.Res(Res.string.tv_apps_compiled, listOf(UiText.Ltr(formatMediumDate(ms)))).resolve(),
            Ss.caption,
        )
    }
    val keepKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_KEEP_SET)
    val locked = mode == RemoteWire.APPS_MODE_SIDELOADED && row.sideloaded && !row.kept
    SsSwitchRow(
        label = stringResource(Res.string.tv_apps_keep),
        checked = row.kept,
        enabled = !locked && keepKey !in s.running,
        onChange = { on -> controller.keepToggle(row.pkg, on) },
    )
    if (locked) {
        SsText(
            UiText.Res(
                Res.string.tv_apps_locked,
                listOf(modeTitle(mode)),
            ).resolve(),
            Ss.caption,
        )
    }
    SsButton(stringResource(Res.string.home_tv_open), { onOpenApp(row.pkg) })
    s.notices[keepKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
}

private fun appName(row: RemoteAppRow): UiText =
    if (row.label.isNotEmpty()) UiText.Fsi(row.label) else UiText.Ltr(row.pkg)

/** The row pill: the maintenance state while Auto-optimize owns the app, else its compile badge. */
private fun appPill(row: RemoteAppRow): Triple<UiText, Color, Color>? = when (row.phase) {
    RemoteWire.APPS_PHASE_RUNNING ->
        Triple(UiText.Res(Res.string.tv_apps_pill_optimizing), Ss.button, Ss.textSecondary)
    RemoteWire.APPS_PHASE_WAITING ->
        Triple(UiText.Res(Res.string.tv_apps_pill_waiting), Ss.button, Ss.textSecondary)
    RemoteWire.APPS_PHASE_RETRY ->
        Triple(UiText.Res(Res.string.tv_apps_pill_retry), Ss.warnBg, Ss.warnText)
    else -> when (row.badge) {
        RemoteWire.BADGE_SPEED_OK -> Triple(UiText.Res(Res.string.tv_apps_pill_speed), Ss.okBg, Ss.okText)
        RemoteWire.BADGE_SPEED_PROFILE ->
            Triple(UiText.Res(Res.string.tv_apps_pill_speed_profile), Ss.warnBg, Ss.warnText)
        RemoteWire.BADGE_NEEDS_RECOMPILE ->
            Triple(UiText.Res(Res.string.tv_apps_pill_not_compiled), Ss.warnBg, Ss.warnText)
        else -> null
    }
}

private fun modeTitle(mode: String): UiText = UiText.Res(
    when (mode) {
        RemoteWire.APPS_MODE_SIDELOADED -> Res.string.tv_auto_sideloaded_title
        RemoteWire.APPS_MODE_ALL -> Res.string.tv_auto_all_title
        else -> Res.string.tv_auto_selected_title
    },
)

@Composable
private fun HistoryBlock(s: TvPageState) {
    SsText(stringResource(Res.string.tv_history_title), Ss.heading)
    if (s.history.isEmpty()) {
        SsText(stringResource(Res.string.tv_history_empty), Ss.body)
        return
    }
    for (item in s.history) {
        val label: UiText = if (item.label.isNotEmpty()) UiText.Fsi(item.label) else UiText.Ltr(item.pkg)
        SsText(label.resolve(), Ss.body)
        SsText(historyLine(item).resolve(), Ss.caption)
        SsText(
            UiText.Ltr(formatWeekdayClockTime(item.ms)).resolve(),
            Ss.caption,
        )
    }
}

private fun historyLine(item: RemoteHistoryItem): UiText {
    val reason = when (item.code) {
        "success" -> UiText.Res(Res.string.tv_history_success)
        "failure" -> UiText.Res(Res.string.tv_history_failure)
        "connection_lost" -> UiText.Res(Res.string.tv_history_connection_lost)
        "error" -> UiText.Res(Res.string.tv_history_error)
        "success_unchecked" -> UiText.Res(Res.string.tv_history_success_unchecked)
        "not_applied" -> UiText.Res(Res.string.tv_history_not_applied)
        "low_storage" -> UiText.Res(Res.string.tv_history_low_storage)
        else -> UiText.Res(Res.string.tv_history_other)
    }
    return if (item.ok) {
        reason
    } else {
        UiText.Res(Res.string.tv_history_failed, listOf(reason))
    }
}

@Composable
private fun SettingsSection(s: TvPageState, controller: TvRemoteController) {
    val about = s.about ?: return
    var confirmRemove by remember { mutableStateOf(false) }
    val readingKey = remoteJobKey(RemoteWire.TOPIC_ABOUT, RemoteWire.METHOD_LAUNCH_READING)
    val sharingKey = remoteJobKey(RemoteWire.TOPIC_ABOUT, RemoteWire.METHOD_SHARE_LAUNCHES)
    val removeKey = remoteJobKey(RemoteWire.JOB_TOPIC_SHARE, RemoteWire.ACTION_SHARE_REMOVE)
    val busy = readingKey in s.running || sharingKey in s.running || removeKey in s.running
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(stringResource(Res.string.tv_launch_settings_title), Ss.heading, Modifier.weight(1f))
            if (busy) SsSpinner()
        }
        SsButton(
            stringResource(
                if (about.readingOff) Res.string.tv_reading_start else Res.string.tv_reading_stop,
            ),
            { controller.setLaunchReading(about.readingOff) },
            enabled = readingKey !in s.running,
        )
        s.notices[readingKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        SsSwitchRow(
            label = stringResource(Res.string.tv_share_launches_title),
            checked = about.shareLaunches,
            enabled = sharingKey !in s.running,
            onChange = { on -> controller.setShareLaunches(on) },
        )
        s.notices[sharingKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        if (!confirmRemove) {
            SsButton(
                stringResource(Res.string.tv_remove_shared),
                { confirmRemove = true },
                enabled = removeKey !in s.running,
            )
        } else {
            SsText(stringResource(Res.string.tv_remove_shared_confirm), Ss.caption)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(Res.string.tv_remove_shared_yes),
                    { confirmRemove = false; controller.removeShared() },
                    enabled = removeKey !in s.running,
                )
                SsButton(stringResource(Res.string.common_cancel), { confirmRemove = false }, enabled = removeKey !in s.running)
            }
        }
        s.notices[removeKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}
