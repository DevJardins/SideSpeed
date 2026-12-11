package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.remote.RemoteExtrasRow
import io.github.devjardins.sidespeed.companion.remote.TvPageState
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.remoteJobKey
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.tv_animations_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_down
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_outdated
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_loading
import io.github.devjardins.sidespeed.companion.resources.tv_extras_ambiguous
import io.github.devjardins.sidespeed.companion.resources.tv_extras_confirm_home_off_body
import io.github.devjardins.sidespeed.companion.resources.tv_extras_confirm_home_off_title
import io.github.devjardins.sidespeed.companion.resources.tv_extras_confirm_home_on_body
import io.github.devjardins.sidespeed.companion.resources.tv_extras_confirm_home_on_title
import io.github.devjardins.sidespeed.companion.resources.tv_extras_current_home_fallback
import io.github.devjardins.sidespeed.companion.resources.tv_extras_list_credit
import io.github.devjardins.sidespeed.companion.resources.tv_extras_no_list
import io.github.devjardins.sidespeed.companion.resources.tv_extras_not_my_tv
import io.github.devjardins.sidespeed.companion.resources.tv_extras_pill_not_installed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_pill_off
import io.github.devjardins.sidespeed.companion.resources.tv_extras_pill_on
import io.github.devjardins.sidespeed.companion.resources.tv_extras_pill_protected
import io.github.devjardins.sidespeed.companion.resources.tv_extras_protection_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_restore_everything
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_failed_generic
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_home_blocked
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_home_caption
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_optional_caption
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_refused
import io.github.devjardins.sidespeed.companion.resources.tv_extras_row_safe_caption
import io.github.devjardins.sidespeed.companion.resources.tv_extras_source_note
import io.github.devjardins.sidespeed.companion.resources.tv_extras_empty_turned_off
import io.github.devjardins.sidespeed.companion.resources.tv_extras_filter_all
import io.github.devjardins.sidespeed.companion.resources.tv_extras_filter_turned_off
import io.github.devjardins.sidespeed.companion.resources.tv_extras_suggested_prompt
import io.github.devjardins.sidespeed.companion.resources.tv_extras_title
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turn_off
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turn_off_selected
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turn_on
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turn_on_selected
import io.github.devjardins.sidespeed.companion.resources.tv_extras_use_this_list
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change_google_tv
import io.github.devjardins.sidespeed.companion.resources.tv_home_no_original
import io.github.devjardins.sidespeed.companion.resources.tv_home_refused
import io.github.devjardins.sidespeed.companion.resources.tv_home_stock_disabled_elsewhere
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_refresh
import io.github.devjardins.sidespeed.companion.resources.tv_page_lost_contact
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_tools_helper_down
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import org.jetbrains.compose.resources.stringResource

/** Turn off extras: the TV's list, variant picker, rows and batch actions on the same session. */
@Composable
fun TvExtrasPage(tvId: String, tvName: String, controller: TvRemoteController, onBack: () -> Unit) {
    LaunchedEffect(tvId) { controller.showExtras() }
    val state by controller.state.collectAsState()
    val s = state
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(tvName, onBack = onBack) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s?.extrasLoading == true || extrasBusy(s)) SsSpinner()
                SsButton(stringResource(Res.string.tv_page_refresh), { controller.refreshExtras() })
            }
        }
        if (s == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@Column
        }
        s.error?.let {
            SsText(it.resolve(), Ss.body.copy(color = Ss.dangerText))
        }
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_TOOLS) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@Column
        }
        when (s.extras?.match) {
            null ->
                if (s.extrasLoading) SsCard { SsSpinner() }
                else SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            RemoteWire.STATE_LOADING -> SsCard { SsSpinner() }
            RemoteWire.EXTRAS_MATCH_NO_LIST -> SsCard {
                SsText(stringResource(Res.string.tv_extras_title), Ss.heading)
                SsText(stringResource(Res.string.tv_extras_no_list), Ss.body)
                SsText(stringResource(Res.string.tv_extras_source_note), Ss.caption)
            }
            RemoteWire.EXTRAS_MATCH_AMBIGUOUS -> SsCard {
                SsText(stringResource(Res.string.tv_extras_title), Ss.heading)
                SsText(stringResource(Res.string.tv_extras_ambiguous), Ss.body)
            }
            RemoteWire.EXTRAS_MATCH_SUGGESTED -> ExtrasSuggested(s, controller)
            RemoteWire.EXTRAS_MATCH_MATCHED -> ExtrasMatched(s, controller)
        }
    }
}

/** The Turn off extras list filter: every row, or only turned-off rows. */
enum class TvExtrasFilter { ALL, TURNED_OFF }

/** The visible rows for [filter]: everything, or only rows that are turned off. */
fun filterRemoteExtrasRows(rows: List<RemoteExtrasRow>, filter: TvExtrasFilter): List<RemoteExtrasRow> =
    when (filter) {
        TvExtrasFilter.ALL -> rows
        TvExtrasFilter.TURNED_OFF -> rows.filter { it.kind == RemoteWire.EXTRAS_ROW_OFF }
    }

/** The signal tone for a Turn off extras row: red when protected, amber for home or optional rows. */
fun remoteExtrasRowTone(row: RemoteExtrasRow): SsSignalTone = when {
    row.kind == RemoteWire.EXTRAS_ROW_PROTECTED -> SsSignalTone.RED
    row.kind == RemoteWire.EXTRAS_ROW_NOT_INSTALLED -> SsSignalTone.NEUTRAL
    row.homeFlag || row.homeBlocked || row.optional -> SsSignalTone.AMBER
    row.kind == RemoteWire.EXTRAS_ROW_ON || row.kind == RemoteWire.EXTRAS_ROW_OFF -> SsSignalTone.GREEN
    else -> SsSignalTone.NEUTRAL
}

/** The inline icon for a Turn off extras row, matching its tone; null when neutral. */
fun remoteExtrasRowIcon(row: RemoteExtrasRow): SsIconKind? = when (remoteExtrasRowTone(row)) {
    SsSignalTone.RED -> SsIconKind.SHIELD_ALERT
    SsSignalTone.AMBER -> SsIconKind.WARNING
    SsSignalTone.GREEN -> SsIconKind.CHECK_CIRCLE
    else -> null
}

private fun extrasBusy(s: TvPageState?): Boolean {
    if (s == null) return false
    val prefix = remoteJobKey(RemoteWire.TOPIC_EXTRAS, "")
    return s.running.any { it.startsWith(prefix) }
}

private fun extrasNoticeColor(notice: UiText) = when {
    notice == UiText.Res(Res.string.tv_page_failed) ||
        notice == UiText.Res(Res.string.tv_checkup_done_helper_down) ||
        notice == UiText.Res(Res.string.tv_checkup_done_helper_outdated) ||
        notice == UiText.Res(Res.string.tv_checkup_done_refused) ||
        notice == UiText.Res(Res.string.tv_home_couldnt_change) ||
        notice == UiText.Res(Res.string.tv_home_couldnt_change_google_tv) ||
        notice == UiText.Res(Res.string.tv_home_no_original) ||
        notice == UiText.Res(Res.string.tv_home_stock_disabled_elsewhere) ||
        notice == UiText.Res(Res.string.tv_home_refused) ||
        notice == UiText.Res(Res.string.tv_animations_refused) ||
        notice == UiText.Res(Res.string.tv_extras_protection_check_failed) -> Ss.dangerText
    notice == UiText.Res(Res.string.tv_page_restarted) ||
        notice == UiText.Res(Res.string.tv_page_lost_contact) -> Ss.warnText
    else -> Ss.okText
}

@Composable
private fun ExtrasSuggested(s: TvPageState, controller: TvRemoteController) {
    val extras = s.extras ?: return
    val key = remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.METHOD_EXTRAS_SUGGESTION)
    val busy = key in s.running
    SsCard {
        SsText(stringResource(Res.string.tv_extras_title), Ss.heading)
        SsText(
            UiText.Res(Res.string.tv_extras_suggested_prompt, listOf(UiText.Fsi(extras.suggested))).resolve(),
            Ss.body,
        )
        SsEqualTiles(
            tiles = listOf(
                SsEqualTile(
                    label = stringResource(Res.string.tv_extras_use_this_list),
                    onClick = { controller.extrasDecideSuggestion(true, extras.folder) },
                    enabled = !busy,
                ),
                SsEqualTile(
                    label = stringResource(Res.string.tv_extras_not_my_tv),
                    onClick = { controller.extrasDecideSuggestion(false, extras.folder) },
                    enabled = !busy,
                ),
            ),
        )
        s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = extrasNoticeColor(it))) }
    }
}

@Composable
private fun ColumnScope.ExtrasMatched(s: TvPageState, controller: TvRemoteController) {
    val extras = s.extras ?: return
    var filter by remember { mutableStateOf(TvExtrasFilter.ALL) }
    var checked by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var pendingConfirm by remember { mutableStateOf<RemoteExtrasRow?>(null) }
    val activeVariant = s.selectedExtrasVariant ?: extras.variant
    val busy = extrasBusy(s)
    LaunchedEffect(extras.variant, busy) {
        checked = emptyMap()
        pendingConfirm = null
    }
    SsSegmented(
        options = listOf(
            stringResource(Res.string.tv_extras_filter_all),
            stringResource(Res.string.tv_extras_filter_turned_off),
        ),
        selectedIndex = if (filter == TvExtrasFilter.ALL) 0 else 1,
        onSelect = {
            val next = if (it == 1) TvExtrasFilter.TURNED_OFF else TvExtrasFilter.ALL
            if (next != filter) {
                checked = emptyMap()
                filter = next
            }
        },
    )
    val visibleRows = filterRemoteExtrasRows(extras.rows, filter)
    if (extras.variants.size > 1) {
        SsEqualTiles(
            tiles = extras.variants.map { variant ->
                SsEqualTile(
                    label = variant,
                    onClick = { controller.showExtras(variant) },
                    enabled = !busy && !s.extrasLoading,
                    selected = variant == activeVariant,
                )
            },
        )
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SsCard {
            if (extras.header.isNotEmpty()) {
                SsText(UiText.Fsi(extras.header).resolve(), Ss.heading)
            }
            SsText(
                UiText.Res(Res.string.tv_extras_list_credit, listOf(UiText.Ltr(extras.commit))).resolve(),
                Ss.caption,
            )
        }
        when (extras.helperBlock) {
            RemoteWire.CODE_HELPER_DOWN ->
                SsSignalCard(tone = SsSignalTone.RED, icon = SsIconKind.SHIELD_ALERT) {
                    SsText(stringResource(Res.string.tv_tools_helper_down), Ss.body)
                }
            RemoteWire.CODE_HELPER_OUTDATED ->
                SsSignalCard(tone = SsSignalTone.RED, icon = SsIconKind.SHIELD_ALERT) {
                    SsText(stringResource(Res.string.tv_checkup_done_helper_outdated), Ss.body)
                }
        }
        if (extras.protectionFailed) {
            SsSignalCard(tone = SsSignalTone.RED, icon = SsIconKind.SHIELD_ALERT) {
                SsText(stringResource(Res.string.tv_extras_protection_check_failed), Ss.body)
            }
        }
        if (visibleRows.isEmpty()) {
            SsCard {
                SsText(stringResource(Res.string.tv_extras_empty_turned_off), Ss.body)
            }
        } else {
            for (row in visibleRows) {
                ExtrasRowCard(
                    row = row,
                    isChecked = checked[row.pkg] == true,
                    onToggle = { on ->
                        if (on && row.homeFlag) {
                            pendingConfirm = row
                        } else {
                            checked = if (on) checked + (row.pkg to true) else checked - row.pkg
                        }
                    },
                )
            }
        }
    }
    val tickedOn = visibleRows.filter { it.kind == RemoteWire.EXTRAS_ROW_ON && checked[it.pkg] == true }
    val tickedOff = visibleRows.filter { it.kind == RemoteWire.EXTRAS_ROW_OFF && checked[it.pkg] == true }
    val blocked = busy || s.extrasLoading || extras.protectionFailed ||
        extras.helperBlock in RemoteWire.EXTRAS_HELPER_BLOCKS
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SsEqualTiles(
            primary = SsEqualTile(
                label = stringResource(Res.string.tv_extras_turn_off_selected),
                onClick = { controller.extrasTurnOff(tickedOn.map { it.pkg }, activeVariant) },
                enabled = !blocked && tickedOn.isNotEmpty() && tickedOn.size <= RemoteWire.MAX_EXTRAS_PACKAGES,
                primary = true,
                busy = busy,
            ),
            tiles = listOf(
                SsEqualTile(
                    label = stringResource(Res.string.tv_extras_turn_on_selected),
                    onClick = { controller.extrasTurnOn(tickedOff.map { it.pkg }, activeVariant) },
                    enabled = !blocked && tickedOff.isNotEmpty() && tickedOff.size <= RemoteWire.MAX_EXTRAS_PACKAGES,
                ),
                SsEqualTile(
                    label = stringResource(Res.string.tv_extras_restore_everything),
                    onClick = { controller.extrasRestoreAll() },
                    enabled = !blocked && extras.recorded > 0,
                    style = SsButtonStyle.SUBTLE,
                ),
            ),
        )
        val noticeKeys = listOf(
            remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.ACTION_EXTRAS_OFF),
            remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.ACTION_EXTRAS_ON),
            remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.ACTION_EXTRAS_RESTORE_ALL),
            remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.METHOD_EXTRAS_SUGGESTION),
        )
        for (key in noticeKeys) {
            s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = extrasNoticeColor(it))) }
        }
    }
    val confirmRow = pendingConfirm
    SsModalSheet(
        visible = confirmRow != null,
        onDismiss = { pendingConfirm = null },
        title = confirmRow?.let {
            stringResource(
                if (it.kind == RemoteWire.EXTRAS_ROW_ON) {
                    Res.string.tv_extras_confirm_home_off_title
                } else {
                    Res.string.tv_extras_confirm_home_on_title
                },
            )
        },
        closeLabel = stringResource(Res.string.common_cancel),
    ) {
        confirmRow?.let { row ->
            val turningOff = row.kind == RemoteWire.EXTRAS_ROW_ON
            val label: UiText = if (row.label.isNotEmpty()) UiText.Fsi(row.label) else UiText.Ltr(row.pkg)
            SsText(
                if (turningOff) {
                    val homeArg: UiText = extras.currentHomeLabel.takeIf { it.isNotEmpty() }?.let { UiText.Fsi(it) }
                        ?: UiText.Res(Res.string.tv_extras_current_home_fallback)
                    UiText.Res(Res.string.tv_extras_confirm_home_off_body, listOf(homeArg)).resolve()
                } else {
                    UiText.Res(Res.string.tv_extras_confirm_home_on_body, listOf(label)).resolve()
                },
                Ss.caption,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(
                        if (turningOff) Res.string.tv_extras_turn_off else Res.string.tv_extras_turn_on,
                    ),
                    { checked = checked + (row.pkg to true); pendingConfirm = null },
                    style = SsButtonStyle.PRIMARY,
                )
                SsButton(stringResource(Res.string.common_cancel), { pendingConfirm = null })
            }
        }
    }
}

/** The pill tone for an extras row's status pill. */
private fun extrasPillTone(row: RemoteExtrasRow): SsSignalTone = when (row.kind) {
    RemoteWire.EXTRAS_ROW_ON -> SsSignalTone.GREEN
    RemoteWire.EXTRAS_ROW_PROTECTED -> SsSignalTone.RED
    else -> SsSignalTone.NEUTRAL
}

@Composable
private fun ExtrasRowCard(
    row: RemoteExtrasRow,
    isChecked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val tone = remoteExtrasRowTone(row)
    SsCard(tone = tone) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            remoteExtrasRowIcon(row)?.let { SsIcon(it, tint = signalAccent(tone), size = 20.dp) }
            val label: UiText = if (row.label.isNotEmpty()) UiText.Fsi(row.label) else UiText.Ltr(row.pkg)
            SsText(
                label.resolve(), Ss.body, Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            SsSignalBadge(
                stringResource(
                    when (row.kind) {
                        RemoteWire.EXTRAS_ROW_ON -> Res.string.tv_extras_pill_on
                        RemoteWire.EXTRAS_ROW_OFF -> Res.string.tv_extras_pill_off
                        RemoteWire.EXTRAS_ROW_NOT_INSTALLED -> Res.string.tv_extras_pill_not_installed
                        else -> Res.string.tv_extras_pill_protected
                    },
                ),
                tone = extrasPillTone(row),
                icon = null,
            )
        }
        if (row.selectable && !row.homeBlocked) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.clickable(
                    role = Role.Checkbox,
                    onClick = { onToggle(!isChecked) },
                ),
            ) {
                SsCheckBox(checked = isChecked, onCheckedChange = onToggle, tone = SsSignalTone.GREEN)
                SsText(
                    stringResource(
                        if (row.kind == RemoteWire.EXTRAS_ROW_ON) {
                            Res.string.tv_extras_turn_off
                        } else {
                            Res.string.tv_extras_turn_on
                        },
                    ),
                    Ss.body, Modifier.weight(1f),
                )
            }
        }
        remoteExtrasRowCaption(row)?.let { SsText(it.resolve(), Ss.caption) }
        if (row.failed.isNotEmpty()) {
            SsText(
                UiText.Res(
                    Res.string.tv_extras_row_failed,
                    listOf(
                        if (row.failed == RemoteWire.CODE_REFUSED) {
                            UiText.Res(Res.string.tv_extras_row_refused)
                        } else {
                            UiText.Res(Res.string.tv_extras_row_failed_generic)
                        },
                    ),
                ).resolve(),
                Ss.caption,
            )
        }
    }
}

internal fun remoteExtrasRowCaption(row: RemoteExtrasRow): UiText? = when {
    row.kind == RemoteWire.EXTRAS_ROW_PROTECTED || row.kind == RemoteWire.EXTRAS_ROW_NOT_INSTALLED -> null
    row.homeBlocked -> UiText.Res(Res.string.tv_extras_row_home_blocked)
    row.homeFlag -> UiText.Res(Res.string.tv_extras_row_home_caption)
    row.optional -> UiText.Res(Res.string.tv_extras_row_optional_caption)
    else -> UiText.Res(Res.string.tv_extras_row_safe_caption)
}
