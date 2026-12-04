package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.remote.RemoteExtras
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
import io.github.devjardins.sidespeed.companion.resources.tv_extras_suggested_prompt
import io.github.devjardins.sidespeed.companion.resources.tv_extras_title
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
    notice == UiText.Res(Res.string.tv_page_restarted) -> Ss.warnText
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
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(Res.string.tv_extras_use_this_list),
                { controller.extrasDecideSuggestion(true, extras.folder) },
                enabled = !busy,
            )
            SsButton(
                stringResource(Res.string.tv_extras_not_my_tv),
                { controller.extrasDecideSuggestion(false, extras.folder) },
                enabled = !busy,
            )
        }
        s.notices[key]?.let { SsText(it.resolve(), Ss.body.copy(color = extrasNoticeColor(it))) }
    }
}

@Composable
private fun ExtrasMatched(s: TvPageState, controller: TvRemoteController) {
    val extras = s.extras ?: return
    var checked by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var pendingConfirm by remember { mutableStateOf<RemoteExtrasRow?>(null) }
    val activeVariant = s.selectedExtrasVariant ?: extras.variant
    val busy = extrasBusy(s)
    LaunchedEffect(extras.variant, busy) {
        checked = emptyMap()
        pendingConfirm = null
    }
    SsCard {
        if (extras.header.isNotEmpty()) {
            SsText(UiText.Fsi(extras.header).resolve(), Ss.heading)
        }
        SsText(
            UiText.Res(Res.string.tv_extras_list_credit, listOf(UiText.Ltr(extras.commit))).resolve(),
            Ss.caption,
        )
        if (extras.variants.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (variant in extras.variants) {
                    SsButton(
                        variant,
                        { controller.showExtras(variant) },
                        enabled = !busy && !s.extrasLoading,
                        selected = variant == activeVariant,
                    )
                }
            }
        }
        when (extras.helperBlock) {
            RemoteWire.CODE_HELPER_DOWN ->
                SsText(stringResource(Res.string.tv_tools_helper_down), Ss.body.copy(color = Ss.dangerText))
            RemoteWire.CODE_HELPER_OUTDATED ->
                SsText(stringResource(Res.string.tv_checkup_done_helper_outdated), Ss.body.copy(color = Ss.dangerText))
        }
        if (extras.protectionFailed) {
            SsText(stringResource(Res.string.tv_extras_protection_check_failed), Ss.body.copy(color = Ss.dangerText))
        }
        for (row in extras.rows) {
            ExtrasRow(
                row = row,
                isChecked = checked[row.pkg] == true,
                extras = extras,
                pendingConfirm = pendingConfirm,
                onToggle = { on ->
                    if (on && row.homeFlag) {
                        pendingConfirm = row
                    } else {
                        checked = if (on) checked + (row.pkg to true) else checked - row.pkg
                    }
                },
                onConfirm = { pendingConfirm = null },
                onTickConfirmed = { checked = checked + (row.pkg to true); pendingConfirm = null },
            )
        }
        val tickedOn = extras.rows.filter { it.kind == RemoteWire.EXTRAS_ROW_ON && checked[it.pkg] == true }
        val tickedOff = extras.rows.filter { it.kind == RemoteWire.EXTRAS_ROW_OFF && checked[it.pkg] == true }
        val blocked = busy || s.extrasLoading || extras.protectionFailed ||
            extras.helperBlock in RemoteWire.EXTRAS_HELPER_BLOCKS
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(Res.string.tv_extras_turn_off_selected),
                { controller.extrasTurnOff(tickedOn.map { it.pkg }, activeVariant) },
                enabled = !blocked && tickedOn.isNotEmpty() && tickedOn.size <= RemoteWire.MAX_EXTRAS_PACKAGES,
            )
            SsButton(
                stringResource(Res.string.tv_extras_turn_on_selected),
                { controller.extrasTurnOn(tickedOff.map { it.pkg }, activeVariant) },
                enabled = !blocked && tickedOff.isNotEmpty() && tickedOff.size <= RemoteWire.MAX_EXTRAS_PACKAGES,
            )
        }
        SsButton(
            stringResource(Res.string.tv_extras_restore_everything),
            { controller.extrasRestoreAll() },
            enabled = !blocked && extras.recorded > 0,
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
}

@Composable
private fun ExtrasRow(
    row: RemoteExtrasRow,
    isChecked: Boolean,
    extras: RemoteExtras,
    pendingConfirm: RemoteExtrasRow?,
    onToggle: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onTickConfirmed: () -> Unit,
) {
    val label: UiText = if (row.label.isNotEmpty()) UiText.Fsi(row.label) else UiText.Ltr(row.pkg)
    if (row.selectable && !row.homeBlocked) {
        SsCheckRow(label.resolve(), isChecked, onToggle)
    } else {
        SsText(label.resolve(), Ss.body)
    }
    SsPill(
        stringResource(
            when (row.kind) {
                RemoteWire.EXTRAS_ROW_ON -> Res.string.tv_extras_pill_on
                RemoteWire.EXTRAS_ROW_OFF -> Res.string.tv_extras_pill_off
                RemoteWire.EXTRAS_ROW_NOT_INSTALLED -> Res.string.tv_extras_pill_not_installed
                else -> Res.string.tv_extras_pill_protected
            },
        ),
        when (row.kind) {
            RemoteWire.EXTRAS_ROW_ON -> Ss.okBg
            RemoteWire.EXTRAS_ROW_PROTECTED -> Ss.warnBg
            else -> Ss.button
        },
        when (row.kind) {
            RemoteWire.EXTRAS_ROW_ON -> Ss.okText
            RemoteWire.EXTRAS_ROW_PROTECTED -> Ss.warnText
            else -> Ss.textSecondary
        },
    )
    rowCaption(row)?.let { SsText(it.resolve(), Ss.caption) }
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
    if (pendingConfirm?.pkg == row.pkg) {
        val turningOff = row.kind == RemoteWire.EXTRAS_ROW_ON
        SsText(
            stringResource(
                if (turningOff) {
                    Res.string.tv_extras_confirm_home_off_title
                } else {
                    Res.string.tv_extras_confirm_home_on_title
                },
            ),
            Ss.body,
        )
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
                onTickConfirmed,
            )
            SsButton(stringResource(Res.string.common_cancel), onConfirm)
        }
    }
}

private fun rowCaption(row: RemoteExtrasRow): UiText? = when {
    row.homeBlocked -> UiText.Res(Res.string.tv_extras_row_home_blocked)
    row.homeFlag -> UiText.Res(Res.string.tv_extras_row_home_caption)
    row.optional -> UiText.Res(Res.string.tv_extras_row_optional_caption)
    else -> UiText.Res(Res.string.tv_extras_row_safe_caption)
}
