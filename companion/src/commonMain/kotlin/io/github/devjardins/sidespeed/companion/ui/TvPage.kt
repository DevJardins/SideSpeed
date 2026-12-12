package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_autostart_helper_title
import io.github.devjardins.sidespeed.companion.resources.tv_autostart_helper_body
import io.github.devjardins.sidespeed.companion.resources.tv_autostart_helper_title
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
import io.github.devjardins.sidespeed.companion.resources.tv_smart_mode_title
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_fix_open_my_apps
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_evidence
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_updates_title
import io.github.devjardins.sidespeed.companion.resources.tv_extras_card_body
import io.github.devjardins.sidespeed.companion.resources.tv_extras_protection_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_title
import io.github.devjardins.sidespeed.companion.resources.tv_floor_body
import io.github.devjardins.sidespeed.companion.resources.tv_floor_title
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
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_confirm
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_yes
import io.github.devjardins.sidespeed.companion.resources.tv_share_launches_title
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_finish_on_tv
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_refresh
import io.github.devjardins.sidespeed.companion.resources.tv_page_lost_contact
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_page_tools
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_prompt
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_toggle
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_grant_failed
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_location_off
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_need_wifi
import io.github.devjardins.sidespeed.companion.resources.tv_sources_add_refused
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_pair_first
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_pending_revoke
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_switch
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_turn_on
import io.github.devjardins.sidespeed.companion.resources.tv_space_auto_caption
import io.github.devjardins.sidespeed.companion.resources.tv_tab_apps
import io.github.devjardins.sidespeed.companion.resources.tv_tab_overview
import io.github.devjardins.sidespeed.companion.resources.tv_tab_tools
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.companion.resources.tv_space_auto_title
import io.github.devjardins.sidespeed.companion.resources.tv_space_cleaning
import io.github.devjardins.sidespeed.companion.resources.tv_storage_open
import io.github.devjardins.sidespeed.companion.resources.tv_space_free_of
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_cleanup
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_freed
import io.github.devjardins.sidespeed.companion.resources.tv_space_last_never
import io.github.devjardins.sidespeed.companion.resources.tv_sources_card_body
import io.github.devjardins.sidespeed.companion.resources.tv_sources_card_open
import io.github.devjardins.sidespeed.companion.resources.tv_sources_title
import io.github.devjardins.sidespeed.companion.resources.tv_space_title
import io.github.devjardins.sidespeed.companion.resources.tv_threshold_off
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Tabs on the per-TV page: status first, then apps, then tools. */
enum class TvTab { OVERVIEW, APPS, TOOLS }

/**
 * One TV's remote page: its Check-up, Box health and Tools, then its Apps and launch settings,
 * all run through the TV app. The session opens in navigation (shared with Turn off extras,
 * Update sources and the app pages) and closes on leaving the TV flow.
 */
@Composable
fun TvPage(
    tvId: String,
    tvName: String,
    controller: TvRemoteController,
    onBack: () -> Unit,
    onOpenExtras: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenStorage: () -> Unit = {},
    initialTab: TvTab = TvTab.OVERVIEW,
    selectedTab: TvTab? = null,
    onTabChange: ((TvTab) -> Unit)? = null,
) {
    val state by controller.state.collectAsState()
    val s = state
    var localTab by remember(tvId) { mutableStateOf(initialTab) }
    val tab = selectedTab ?: localTab
    val setTab: (TvTab) -> Unit = { next ->
        localTab = next
        onTabChange?.invoke(next)
    }
    val recoveryBring = remember { BringIntoViewRequester() }
    val appsBring = remember { BringIntoViewRequester() }
    val scroll = rememberScrollState()
    LaunchedEffect(tab) { scroll.scrollTo(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            SsSegmented(
                options = listOf(
                    stringResource(Res.string.tv_tab_overview),
                    stringResource(Res.string.tv_tab_apps),
                    stringResource(Res.string.tv_tab_tools),
                ),
                selectedIndex = tab.ordinal,
                onSelect = { setTab(TvTab.entries[it]) },
            )
            when (tab) {
                TvTab.OVERVIEW -> {
                    CheckupCard(
                        s, controller,
                        onOpenRecovery = { setTab(TvTab.TOOLS) },
                        onOpenApps = { setTab(TvTab.APPS) },
                    )
                    s.health?.let { HealthCard(it) }
                }
                TvTab.APPS -> {
                    if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_APPS) {
                        SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
                    } else {
                        AppsSection(s, controller, appsBring, onOpenApp)
                    }
                }
                TvTab.TOOLS -> {
                    if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_TOOLS) {
                        SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
                    } else if (wide) {
                        val cards: List<@Composable () -> Unit> = buildList {
                            add { RecoveryCard(s, controller, recoveryBring) }
                            add { SpaceCard(s, controller, onOpenStorage) }
                            add { AnimationsCard(s, controller) }
                            add { ExtrasEntryCard(onOpenExtras) }
                            if ((s.api ?: 0) >= RemoteWire.API_LEVEL_SOURCES) {
                                add { SourcesEntryCard(onOpenSources) }
                            }
                        }
                        for (pair in cards.chunked(2)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (card in pair) Box(Modifier.weight(1f).fillMaxHeight()) { card() }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                        HomeCard(s, controller)
                        SettingsSection(s, controller)
                    } else {
                        RecoveryCard(s, controller, recoveryBring)
                        SpaceCard(s, controller, onOpenStorage)
                        AnimationsCard(s, controller)
                        ExtrasEntryCard(onOpenExtras)
                        if ((s.api ?: 0) >= RemoteWire.API_LEVEL_SOURCES) SourcesEntryCard(onOpenSources)
                        HomeCard(s, controller)
                        SettingsSection(s, controller)
                    }
                }
            }
        }
    }
}

/** The Update sources entry card on the Tools tab, under Turn off extras. */
@Composable
private fun SourcesEntryCard(onOpenSources: () -> Unit) {
    SsCard {
        SsText(stringResource(Res.string.tv_sources_title), Ss.heading)
        SsText(stringResource(Res.string.tv_sources_card_body), Ss.body)
        SsButton(
            stringResource(Res.string.tv_sources_card_open),
            onOpenSources,
            primary = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
    }
}

/** The Turn off extras entry card on the Tools tab. */
@Composable
private fun ExtrasEntryCard(onOpenExtras: () -> Unit) {
    SsCard {
        SsText(stringResource(Res.string.tv_extras_title), Ss.heading)
        SsText(stringResource(Res.string.tv_extras_card_body), Ss.body)
        SsButton(
            stringResource(Res.string.home_tv_open),
            onOpenExtras,
            primary = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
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
    notice == UiText.Res(Res.string.tv_reboot_need_wifi) ||
    notice == UiText.Res(Res.string.tv_sources_add_refused)

internal fun noticeColor(notice: UiText) = when {
    noticeIsFailure(notice) -> Ss.dangerText
    notice == UiText.Res(Res.string.tv_page_restarted) ||
        notice == UiText.Res(Res.string.tv_page_lost_contact) -> Ss.warnText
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
            RemoteCheckup.AllGood -> SsSignalCard(
                tone = SsSignalTone.GREEN,
                title = stringResource(Res.string.tv_checkup_all_good),
                icon = SsIconKind.CHECK_CIRCLE,
            )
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
                        primary = true,
                    )
                }
                if (checkup.incomplete) SsText(stringResource(Res.string.tv_checkup_incomplete), Ss.caption)
                SsText(
                    UiText.Res(
                        Res.string.tv_checkup_checked_at,
                        listOf(UiText.Ltr(formatClockTime(checkup.checkedMs))),
                    ).resolve(),
                    Ss.caption.tabular(),
                )
            }
        }
    }
}

/** The signal tone for a Check-up finding: red when it needs action, amber otherwise. */
private fun findingTone(finding: RemoteFinding): SsSignalTone =
    if (finding.severity == "needs_action") SsSignalTone.RED else SsSignalTone.AMBER

/** The inline icon for a Check-up finding, matching its tone. */
private fun findingIcon(finding: RemoteFinding): SsIconKind =
    if (finding.severity == "needs_action") SsIconKind.SHIELD_ALERT else SsIconKind.WARNING

@Composable
private fun FindingBlock(
    finding: RemoteFinding,
    s: TvPageState,
    controller: TvRemoteController,
    onOpenRecovery: () -> Unit,
    onOpenApps: () -> Unit,
) {
    SsSignalCard(tone = findingTone(finding), icon = findingIcon(finding)) {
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
                SsButton(
                    stringResource(Res.string.home_tv_open),
                    onOpenRecovery,
                    primary = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                )
            } else if (finding.fix == RemoteWire.FIX_OPEN_MY_APPS &&
                (s.api ?: 0) >= RemoteWire.API_LEVEL_APPS
            ) {
                SsButton(
                    stringResource(Res.string.tv_checkup_fix_open_my_apps),
                    onOpenApps,
                    primary = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                )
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
}

@Composable
private fun ActionBlock(
    label: String,
    topic: String,
    action: String,
    state: TvPageState,
    onRun: () -> Unit,
    primary: Boolean = false,
) {
    val key = remoteJobKey(topic, action)
    val running = key in state.running
    SsButton(
        label = label,
        onClick = onRun,
        enabled = !running,
        primary = primary,
        style = if (primary) SsButtonStyle.PRIMARY else null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        content = if (running) {
            {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SsSpinner()
                    SsText(
                        label,
                        Ss.body.copy(
                            color = if (primary) Ss.accentInk else Ss.textPrimary,
                            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            null
        },
    )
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
    "restart_recovery" -> UiText.Res(Res.string.tv_checkup_autostart_helper_title)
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
        val ramFree = companionFreeFraction(health.availMem, health.totalMem)
        val ramTone = companionRamTone(health.availMem, health.totalMem)
        val storageFree = companionFreeFraction(health.freeBytes, health.totalBytes)
        val storageTone = companionStorageTone(health.freeBytes, health.totalBytes)
        SsText(
            UiText.Res(Res.string.tv_health_ram, listOf(remoteBytes(health.availMem), remoteBytes(health.totalMem))).resolve(),
            Ss.body.tabular(),
        )
        SsMeterBar(fraction = ramFree, tone = ramTone)
        SsText(
            UiText.Res(Res.string.tv_health_storage, listOf(remoteBytes(health.freeBytes), remoteBytes(health.totalBytes))).resolve(),
            Ss.body.tabular(),
        )
        SsMeterBar(fraction = storageFree, tone = storageTone)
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
            SsText(stringResource(Res.string.tv_autostart_helper_title), Ss.heading, Modifier.weight(1f))
            if (running) SsSpinner()
        }
        SsText(stringResource(Res.string.tv_autostart_helper_body), Ss.body)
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
private fun SpaceCard(s: TvPageState, controller: TvRemoteController, onOpenStorage: () -> Unit) {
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
            val free = companionFreeFraction(health.freeBytes, health.totalBytes)
            val tone = companionStorageTone(health.freeBytes, health.totalBytes)
            SsText(
                UiText.Res(
                    Res.string.tv_space_free_of,
                    listOf(remoteBytes(health.freeBytes), remoteBytes(health.totalBytes)),
                ).resolve(),
                Ss.body.tabular(),
            )
            SsMeterBar(fraction = free, tone = tone)
        }
        if ((s.api ?: 0) >= RemoteWire.API_LEVEL_STORAGE) {
            SsButton(
                stringResource(Res.string.tv_storage_open),
                onOpenStorage,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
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
            primary = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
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

internal fun animationsSelectedIndex(level: String): Int = when (level) {
    RemoteWire.ANIM_NORMAL -> 0
    RemoteWire.ANIM_FASTER -> 1
    RemoteWire.ANIM_OFF -> 2
    else -> -1
}

internal fun animationsSegmentEnabled(level: String, busy: Boolean): Boolean =
    !busy && level in RemoteWire.SET_ANIMATION_LEVELS

internal fun companionFreeFraction(freeBytes: Long, totalBytes: Long): Float =
    if (totalBytes > 0L) (freeBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

internal fun companionRamTone(availMem: Long, totalMem: Long): SsSignalTone {
    if (totalMem <= 0L) return SsSignalTone.GREEN
    val fraction = companionFreeFraction(availMem, totalMem)
    return when {
        fraction < 0.15f -> SsSignalTone.RED
        fraction < 0.25f -> SsSignalTone.AMBER
        else -> SsSignalTone.GREEN
    }
}

internal fun companionStorageTone(freeBytes: Long, totalBytes: Long): SsSignalTone {
    if (totalBytes <= 0L) return SsSignalTone.GREEN
    val fraction = companionFreeFraction(freeBytes, totalBytes)
    return when {
        fraction < 0.15f || freeBytes < 500_000_000L -> SsSignalTone.RED
        fraction < 0.25f || freeBytes < 1_500_000_000L -> SsSignalTone.AMBER
        else -> SsSignalTone.GREEN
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
            selectedIndex = animationsSelectedIndex(animations.level),
            onSelect = { index ->
                controller.setAnimations(
                    when (index) {
                        1 -> RemoteWire.ANIM_FASTER
                        2 -> RemoteWire.ANIM_OFF
                        else -> RemoteWire.ANIM_NORMAL
                    },
                )
            },
            enabled = animationsSegmentEnabled(animations.level, busy),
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
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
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
            val isCurrent = launcher.component == home.current
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SsText(launcherText(launcher).resolve(), Ss.body, Modifier.weight(1f))
                if (isCurrent) {
                    SsPill(stringResource(Res.string.tv_home_current_pill), Ss.okBg, Ss.okText)
                }
            }
            if (!isCurrent) {
                if (confirmMake != launcher.component) {
                    SsButton(
                        stringResource(Res.string.tv_home_make_home),
                        { confirmMake = launcher.component; confirmBack = false },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val labelArg: UiText = launcher.label.takeIf { it.isNotEmpty() }?.let { UiText.Fsi(it) }
                        ?: UiText.Ltr(launcher.component.substringBefore('/'))
                    SsText(UiText.Res(Res.string.tv_home_confirm_make, listOf(labelArg)).resolve(), Ss.caption)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SsButton(
                            stringResource(Res.string.tv_home_make_home),
                            { confirmMake = null; controller.makeHome(launcher.component) },
                            style = SsButtonStyle.PRIMARY,
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                        SsButton(
                            stringResource(Res.string.common_cancel),
                            { confirmMake = null },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        if (home.original != null) {
            if (!confirmBack) {
                SsButton(
                    stringResource(Res.string.tv_home_back_to_stock),
                    { confirmBack = true; confirmMake = null },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                SsText(stringResource(Res.string.tv_home_confirm_back), Ss.caption)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(Res.string.tv_home_back_to_stock),
                        { confirmBack = false; controller.backToStockHome() },
                        style = SsButtonStyle.PRIMARY,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    SsButton(
                        stringResource(Res.string.common_cancel),
                        { confirmBack = false },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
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
    }
    AppsList(apps, s, controller, onOpenApp)
    HistoryCard(s)
}

@Composable
private fun AutoOptimizeBlock(s: TvPageState, controller: TvRemoteController) {
    val apps = s.apps ?: return
    val modeKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_AUTO_MODE)
    SsText(stringResource(Res.string.tv_auto_title), Ss.heading)
    val learned = apps.learned
    val learnedAvailable = apps.learnedAvailable
    if (learned != null) {
        val learnedKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_AUTO_LEARNED)
        SsText(stringResource(Res.string.tv_learned_body), Ss.caption)
        if (learnedAvailable == false) {
            SsText(stringResource(Res.string.tv_learned_none), Ss.caption)
        }
        SsSwitchRow(
            label = stringResource(Res.string.tv_smart_mode_title),
            checked = learned,
            enabled = learnedKey !in s.running,
            onChange = { controller.setAutoLearned(it) },
        )
        s.notices[learnedKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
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
    val modeEnabled = modeKey !in s.running
    SsEqualTiles(
        tiles = listOf(
            SsEqualTile(
                label = stringResource(Res.string.tv_auto_selected_title),
                onClick = { controller.setAutoMode(RemoteWire.APPS_MODE_SELECTED) },
                enabled = modeEnabled,
                selected = apps.mode != RemoteWire.APPS_MODE_SIDELOADED && apps.mode != RemoteWire.APPS_MODE_ALL,
            ),
            SsEqualTile(
                label = stringResource(Res.string.tv_auto_sideloaded_title),
                onClick = { controller.setAutoMode(RemoteWire.APPS_MODE_SIDELOADED) },
                enabled = modeEnabled,
                selected = apps.mode == RemoteWire.APPS_MODE_SIDELOADED,
            ),
            SsEqualTile(
                label = stringResource(Res.string.tv_auto_all_title),
                onClick = { controller.setAutoMode(RemoteWire.APPS_MODE_ALL) },
                enabled = modeEnabled,
                selected = apps.mode == RemoteWire.APPS_MODE_ALL,
            ),
        ),
    )
    s.notices[modeKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    FloorBlock(s, controller)
}

@Composable
private fun FloorBlock(s: TvPageState, controller: TvRemoteController) {
    val apps = s.apps ?: return
    val floor = apps.floor ?: return
    val floorKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_COMPILE_FLOOR)
    SsText(stringResource(Res.string.tv_floor_title), Ss.heading)
    SsText(stringResource(Res.string.tv_floor_body), Ss.caption)
    val floorEnabled = floorKey !in s.running
    val options = listOf(
        RemoteWire.FLOOR_MB_500 to UiText.Res(Res.string.tv_bytes_mb, listOf(500)).resolve(),
        RemoteWire.FLOOR_GB_1 to UiText.Res(Res.string.tv_bytes_gb, listOf(1)).resolve(),
        RemoteWire.FLOOR_GB_2 to UiText.Res(Res.string.tv_bytes_gb, listOf(2)).resolve(),
    )
    SsEqualTiles(
        tiles = options.map { (token, label) ->
            SsEqualTile(
                label = label,
                onClick = { controller.setCompileFloor(token) },
                enabled = floorEnabled,
                selected = floor == token,
            )
        },
        columns = 3,
    )
    s.notices[floorKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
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
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SsText(
                appName(row).resolve(), Ss.body, Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            appBadge(row)?.let { (text, tone, icon) -> SsSignalBadge(text.resolve(), tone = tone, icon = icon) }
        }
        row.lastMs?.let { ms ->
            SsText(
                UiText.Res(Res.string.tv_apps_compiled, listOf(UiText.Ltr(formatMediumDate(ms)))).resolve(),
                Ss.caption.tabular(),
            )
        }
        val keepKey = remoteJobKey(RemoteWire.TOPIC_APPS, RemoteWire.METHOD_KEEP_SET)
        val locked = mode == RemoteWire.APPS_MODE_SIDELOADED && row.sideloaded && !row.kept
        val keepEnabled = !locked && keepKey !in s.running
        Row(
            modifier = Modifier.alpha(if (keepEnabled) 1f else 0.5f).clickable(
                role = Role.Checkbox,
                enabled = keepEnabled,
                onClick = { controller.keepToggle(row.pkg, !row.kept) },
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SsCheckBox(
                checked = row.kept,
                onCheckedChange = { on -> if (keepEnabled) controller.keepToggle(row.pkg, on) },
                tone = SsSignalTone.GREEN,
            )
            SsText(stringResource(Res.string.tv_apps_keep), Ss.body, Modifier.weight(1f))
        }
        if (locked) {
            SsText(
                UiText.Res(
                    Res.string.tv_apps_locked,
                    listOf(modeTitle(mode)),
                ).resolve(),
                Ss.caption,
            )
        }
        SsButton(
            stringResource(Res.string.home_tv_open), { onOpenApp(row.pkg) },
            style = SsButtonStyle.SUBTLE,
        )
        s.notices[keepKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}

private fun appName(row: RemoteAppRow): UiText =
    if (row.label.isNotEmpty()) UiText.Fsi(row.label) else UiText.Ltr(row.pkg)

/** The row badge: the maintenance state while Auto-optimize owns the app, else its compile badge. */
private fun appBadge(row: RemoteAppRow): Triple<UiText, SsSignalTone, SsIconKind?>? = when (row.phase) {
    RemoteWire.APPS_PHASE_RUNNING ->
        Triple(UiText.Res(Res.string.tv_apps_pill_optimizing), SsSignalTone.CYAN, SsIconKind.TIMER)
    RemoteWire.APPS_PHASE_WAITING ->
        Triple(UiText.Res(Res.string.tv_apps_pill_waiting), SsSignalTone.CYAN, null)
    RemoteWire.APPS_PHASE_RETRY ->
        Triple(UiText.Res(Res.string.tv_apps_pill_retry), SsSignalTone.AMBER, SsIconKind.WARNING)
    else -> when (row.badge) {
        RemoteWire.BADGE_SPEED_OK ->
            Triple(UiText.Res(Res.string.tv_apps_pill_speed), SsSignalTone.GREEN, null)
        RemoteWire.BADGE_SPEED_PROFILE ->
            Triple(UiText.Res(Res.string.tv_apps_pill_speed_profile), SsSignalTone.AMBER, null)
        RemoteWire.BADGE_NEEDS_RECOMPILE ->
            Triple(UiText.Res(Res.string.tv_apps_pill_not_compiled), SsSignalTone.AMBER, SsIconKind.WARNING)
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
private fun HistoryCard(s: TvPageState) {
    SsCard {
        SsText(stringResource(Res.string.tv_history_title), Ss.heading)
        if (s.history.isEmpty()) {
            SsText(stringResource(Res.string.tv_history_empty), Ss.body)
            return@SsCard
        }
        for (item in s.history) {
            val label: UiText = if (item.label.isNotEmpty()) UiText.Fsi(item.label) else UiText.Ltr(item.pkg)
            SsText(label.resolve(), Ss.body)
            SsText(historyLine(item).resolve(), Ss.caption)
            SsText(
                UiText.Ltr(formatWeekdayClockTime(item.ms)).resolve(),
                Ss.caption.tabular(),
            )
        }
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
        SsSwitchRow(
            label = stringResource(Res.string.tv_reading_start),
            checked = !about.readingOff,
            enabled = readingKey !in s.running,
            onChange = { on -> controller.setLaunchReading(on) },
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
                style = SsButtonStyle.DANGER,
            )
        } else {
            SsText(stringResource(Res.string.tv_remove_shared_confirm), Ss.caption)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(Res.string.tv_remove_shared_yes),
                    { confirmRemove = false; controller.removeShared() },
                    enabled = removeKey !in s.running,
                    style = SsButtonStyle.DANGER,
                )
                SsButton(stringResource(Res.string.common_cancel), { confirmRemove = false }, enabled = removeKey !in s.running)
            }
        }
        s.notices[removeKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}
