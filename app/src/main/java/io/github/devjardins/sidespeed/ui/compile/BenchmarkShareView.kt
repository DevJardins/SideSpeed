package io.github.devjardins.sidespeed.ui.compile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.tools.BenchmarkField
import io.github.devjardins.sidespeed.tools.BenchmarkSubmission
import io.github.devjardins.sidespeed.tools.shownFields
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsType

private fun fieldLabel(field: BenchmarkField): Int = when (field) {
    BenchmarkField.TV_MODEL -> R.string.compile_share_field_tv
    BenchmarkField.ANDROID -> R.string.compile_share_field_android
    BenchmarkField.SOC_MODEL -> R.string.compile_share_field_soc
    BenchmarkField.RAM_GB -> R.string.compile_share_field_ram
    BenchmarkField.APP -> R.string.compile_share_field_app
    BenchmarkField.APP_VERSION -> R.string.compile_share_field_app_version
    BenchmarkField.MODE -> R.string.compile_share_field_mode
    BenchmarkField.BEFORE_FILTER -> R.string.compile_share_field_before_filter
    BenchmarkField.AFTER_FILTER -> R.string.compile_share_field_after_filter
    BenchmarkField.BEFORE -> R.string.compile_share_field_before
    BenchmarkField.AFTER -> R.string.compile_share_field_after
    BenchmarkField.BEFORE_RUNS -> R.string.compile_share_field_before_runs
    BenchmarkField.AFTER_RUNS -> R.string.compile_share_field_after_runs
    BenchmarkField.WARMUPS -> R.string.compile_share_field_warmups
    BenchmarkField.COMPILE_TIME -> R.string.compile_share_field_compile_time
    BenchmarkField.THERMAL -> R.string.compile_share_field_thermal
    BenchmarkField.LOW_MEMORY -> R.string.compile_share_field_low_memory
    BenchmarkField.METHOD_VERSION -> R.string.compile_share_field_method
    BenchmarkField.SIDESPEED_VERSION -> R.string.compile_share_field_sidespeed
    BenchmarkField.REMOVAL_ID -> R.string.compile_share_field_id
}

internal fun fieldValue(field: BenchmarkField, sub: BenchmarkSubmission): UiText = when (field) {
    BenchmarkField.TV_MODEL -> UiText.Ltr(sub.tvModel)
    BenchmarkField.ANDROID -> UiText.Integer(sub.api.toLong())
    BenchmarkField.SOC_MODEL -> sub.socModel?.let(UiText::Ltr) ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.RAM_GB -> sub.ramGb?.let { uiText(R.string.compile_share_value_ram_gb, UiText.Integer(it.toLong())) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.APP -> UiText.Ltr(sub.pkg)
    BenchmarkField.APP_VERSION -> UiText.Integer(sub.versionCode)
    BenchmarkField.MODE -> UiText.Ltr(sub.mode.arg)
    BenchmarkField.BEFORE_FILTER -> UiText.Ltr(sub.beforeFilter)
    BenchmarkField.AFTER_FILTER -> UiText.Ltr(sub.afterFilter)
    BenchmarkField.BEFORE -> formatLaunchMs(sub.beforeMs, digits = 3)
    BenchmarkField.AFTER -> formatLaunchMs(sub.afterMs, digits = 3)
    BenchmarkField.BEFORE_RUNS -> sub.beforeRunsMs?.let { UiText.Ltr(it.joinToString(", ")) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.AFTER_RUNS -> sub.afterRunsMs?.let { UiText.Ltr(it.joinToString(", ")) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.WARMUPS -> sub.warmups?.let { UiText.Integer(it.toLong()) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.COMPILE_TIME -> sub.compileMs?.let { formatLaunchMs(it, digits = 1) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.THERMAL -> sub.thermalStatus?.let { UiText.Integer(it.toLong()) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.LOW_MEMORY -> when (sub.lowMemory) {
        true -> UiText.Res(R.string.compile_share_value_yes)
        false -> UiText.Res(R.string.compile_share_value_no)
        null -> UiText.Res(R.string.compile_share_value_none)
    }
    BenchmarkField.METHOD_VERSION -> sub.methodV?.let { UiText.Integer(it.toLong()) }
        ?: UiText.Res(R.string.compile_share_value_none)
    BenchmarkField.SIDESPEED_VERSION -> UiText.Ltr(sub.appVersion)
    BenchmarkField.REMOVAL_ID -> UiText.Ltr(sub.removalId)
}

/**
 * The sharing confirm view: every field that will be sent, with its literal
 * value. Cancel takes initial focus; Send stays available after a failure.
 */
@Composable
fun BenchmarkShareConfirm(
    sub: BenchmarkSubmission,
    failed: Boolean,
    sending: Boolean,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(sub, failed, sending) {
        if (!sending) runCatching { cancelFocus.requestFocus() }
    }
    SsCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.compile_share_title), style = SsType.Title, color = SsColors.TextPrimary)
            sub.shownFields().forEach { field ->
                Column {
                    Text(
                        stringResource(fieldLabel(field)),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                    Text(
                        fieldValue(field, sub).resolve(),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                    if (field == BenchmarkField.REMOVAL_ID) {
                        Text(
                            stringResource(R.string.compile_share_field_id_note),
                            style = SsType.Caption,
                            color = SsColors.TextSecondary,
                        )
                    }
                }
            }
            Text(
                uiText(R.string.compile_share_where, UiText.Ltr("sidespeed.app")).resolve(),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            if (failed) {
                Text(
                    stringResource(R.string.compile_share_failed),
                    style = SsType.Body,
                    color = SsColors.DangerCardText,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(R.string.compile_share_send),
                    onClick = onSend,
                    enabled = !sending,
                )
                SsButton(
                    stringResource(R.string.compile_share_cancel),
                    onClick = onCancel,
                    enabled = !sending,
                    modifier = Modifier.focusRequester(cancelFocus),
                )
            }
        }
    }
}

/**
 * The Share row under the launch times: the button, the confirm view, or the
 * shared line. Focus returns here when the confirm view closes.
 */
@Composable
fun BenchmarkShareRow(
    share: ShareState,
    launchBusy: Boolean,
    onShare: () -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shareFocus = remember { FocusRequester() }
    var prevShare by remember { mutableStateOf<ShareState>(ShareState.Hidden) }
    var lastSub by remember { mutableStateOf<BenchmarkSubmission?>(null) }
    LaunchedEffect(share) {
        val prev = prevShare
        prevShare = share
        if ((share == ShareState.Ready || share == ShareState.Sent) &&
            (prev is ShareState.Confirming || prev is ShareState.Sending || prev is ShareState.Failed)
        ) {
            runCatching { shareFocus.requestFocus() }
        }
    }
    when (share) {
        ShareState.Hidden -> Unit
        ShareState.Ready -> SsButton(
            stringResource(R.string.compile_share_button),
            onClick = onShare,
            enabled = !launchBusy,
            modifier = modifier.focusRequester(shareFocus),
        )
        is ShareState.Confirming -> {
            lastSub = share.sub
            BenchmarkShareConfirm(
                sub = share.sub,
                failed = false,
                sending = false,
                onSend = onSend,
                onCancel = onCancel,
                modifier = modifier,
            )
        }
        ShareState.Sending -> lastSub?.let {
            BenchmarkShareConfirm(
                sub = it,
                failed = false,
                sending = true,
                onSend = onSend,
                onCancel = onCancel,
                modifier = modifier,
            )
        }
        ShareState.Sent -> SharedLine(modifier.focusRequester(shareFocus))
        is ShareState.Failed -> {
            lastSub = share.sub
            BenchmarkShareConfirm(
                sub = share.sub,
                failed = true,
                sending = false,
                onSend = onSend,
                onCancel = onCancel,
                modifier = modifier,
            )
        }
    }
}

/**
 * "Shared": the send went through, so the button is disabled. The wrapper
 * keeps D-pad focus with the sage ring, like the QR frame on the About screen.
 */
@Composable
private fun SharedLine(modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .onFocusChanged { focused = it.hasFocus }
            .focusable()
            .background(if (focused) SsColors.Raised else Color.Transparent, CardShape)
            .border(BorderStroke(SsDimens.FocusRing, if (focused) SsColors.Accent else Color.Transparent), CardShape)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.compile_share_sent),
            style = SsType.Body,
            color = SsColors.TextSecondary,
        )
    }
}
