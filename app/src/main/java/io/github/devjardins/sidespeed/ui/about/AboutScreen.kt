package io.github.devjardins.sidespeed.ui.about

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.ManualCheckResult
import io.github.devjardins.sidespeed.tools.displayVersion
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.PillShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsSwitchRow
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsIcon
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.ui.theme.signalBadgeBg
import io.github.devjardins.sidespeed.ui.theme.signalBorder
import io.github.devjardins.sidespeed.ui.theme.tabular
import io.github.devjardins.sidespeed.update.SelfUpdater
import io.github.devjardins.sidespeed.update.UpdateUiState
import kotlinx.coroutines.flow.Flow

/** The About screen: version, a manual update check, credits, and the Ko-fi QR. */
@Composable
fun AboutScreen(
    versionName: String,
    viewModel: AboutViewModel,
    selfUpdater: SelfUpdater,
    busy: Flow<Boolean>,
    onBack: () -> Unit,
    onOpenLanguage: () -> Unit,
    languageRowFocus: FocusRequester,
    focusLanguageRow: Boolean,
    launchReadingOn: Flow<Boolean>,
    onToggleLaunchReading: () -> Unit,
    shareLaunchesOn: Flow<Boolean>,
    onToggleShareLaunches: () -> Unit,
    autoRevertOn: Flow<Boolean>,
    onToggleAutoRevert: () -> Unit,
    embedded: Boolean = false,
) {
    val ui by viewModel.state.collectAsState()
    val readingOn by launchReadingOn.collectAsState(initial = true)
    val sharingOn by shareLaunchesOn.collectAsState(initial = false)
    val autoRevert by autoRevertOn.collectAsState(initial = false)
    val promptTag = ui.promptTag
    // Back closes the prompt first; only with no prompt does it leave the screen.
    BackHandler(enabled = promptTag == null && !ui.confirmingRemoval, onBack = onBack)
    BackHandler(enabled = promptTag != null) { viewModel.dismissPrompt() }
    BackHandler(enabled = promptTag == null && ui.confirmingRemoval) { viewModel.onCancelRemove() }
    // Give the D-pad a starting point: the Back button takes focus when full-screen,
    // or Check for updates when embedded in Settings, unless returning from the Language screen.
    val backFocus = remember { FocusRequester() }
    val checkUpdatesFocus = remember { FocusRequester() }
    val removeCancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!focusLanguageRow) {
            runCatching { (if (embedded) checkUpdatesFocus else backFocus).requestFocus() }
        }
    }
    LaunchedEffect(ui.confirmingRemoval) {
        if (ui.confirmingRemoval) runCatching { removeCancelFocus.requestFocus() }
    }
    LaunchedEffect(focusLanguageRow) {
        if (focusLanguageRow) {
            // Wait out the Language screen releasing focus, as LanguageScreen does.
            withFrameNanos { }
            withFrameNanos { }
            runCatching { languageRowFocus.requestFocus() }
        }
    }
    // Focus state via the interaction source (the same channel tv-material buttons
    // use), driving the QR frame's ring below.
    val qrInteraction = remember { MutableInteractionSource() }
    val qrFocused by qrInteraction.collectIsFocusedAsState()
    val shareNoteInteraction = remember { MutableInteractionSource() }
    val shareNoteFocused by shareNoteInteraction.collectIsFocusedAsState()
    // Encoded once, not per recomposition.
    val qr = rememberQrBitmap(KOFI_URL, branded = true)
    val content: @Composable BoxScope.() -> Unit = {
        val scrollInset = 8.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!embedded) {
                    SsButton(stringResource(R.string.common_back), onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                    Spacer(Modifier.width(16.dp))
                }
                Text(stringResource(R.string.about_title), style = SsType.Headline, color = SsColors.TextPrimary)
            }
            // Same scroll treatment as ToolsScreen: bleed the column so the focus ring
            // is never clipped at the edges.
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .bleed(horizontal = scrollInset, vertical = scrollInset)
                    .verticalScroll(rememberScrollState())
                    .padding(scrollInset),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SsCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(stringResource(R.string.app_name), style = SsType.Title, color = SsColors.TextPrimary)
                                Text(
                                    uiText(R.string.about_version, UiText.Ltr(versionName)).resolve(),
                                    style = SsType.Body,
                                    color = SsColors.TextBody,
                                )
                                SsButton(
                                    stringResource(R.string.about_check_for_updates),
                                    onClick = { viewModel.checkNow() },
                                    enabled = !ui.checking,
                                    modifier = Modifier.focusRequester(checkUpdatesFocus),
                                )
                                SsButton(
                                    stringResource(R.string.about_language),
                                    onClick = onOpenLanguage,
                                    modifier = Modifier.focusRequester(languageRowFocus),
                                )
                                SsButton(
                                    stringResource(
                                        if (readingOn) R.string.launch_read_stop else R.string.launch_read_start,
                                    ),
                                    onClick = onToggleLaunchReading,
                                )
                                // A newer release opens the prompt below instead of a line here;
                                // UpToDate/Failed keep their inline text.
                                val line = when {
                                    ui.checking -> stringResource(R.string.about_checking)
                                    ui.result is ManualCheckResult.UpToDate -> stringResource(R.string.about_up_to_date)
                                    ui.result is ManualCheckResult.Failed -> stringResource(R.string.about_check_failed)
                                    else -> null
                                }
                                line?.let {
                                    Text(it, style = SsType.Body, color = SsColors.TextBody)
                                }
                            }
                        }
                        SsCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SsSwitchRow(
                                    label = stringResource(R.string.compile_auto_reset_title),
                                    checked = autoRevert,
                                    onChange = { onToggleAutoRevert() },
                                    onLabel = stringResource(R.string.tools_reboot_state_on),
                                    offLabel = stringResource(R.string.tools_reboot_state_off),
                                )
                                Text(
                                    stringResource(R.string.compile_auto_reset_note),
                                    style = SsType.Caption,
                                    color = SsColors.TextBody,
                                )
                                SsSwitchRow(
                                    label = stringResource(R.string.launch_share_title),
                                    checked = sharingOn,
                                    onChange = { onToggleShareLaunches() },
                                    onLabel = stringResource(R.string.tools_reboot_state_on),
                                    offLabel = stringResource(R.string.tools_reboot_state_off),
                                )
                                // Focusable so D-pad navigation reaches and scrolls the full disclosure cleanly.
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .focusable(interactionSource = shareNoteInteraction)
                                        .border(
                                            BorderStroke(
                                                SsDimens.FocusRing,
                                                if (shareNoteFocused) SsColors.Accent else Color.Transparent,
                                            ),
                                            RoundedCornerShape(8.dp),
                                        )
                                        .padding(6.dp),
                                ) {
                                    LaunchShareDisclosure(style = SsType.Caption)
                                }
                            }
                        }
                        if (ui.removalId != null || ui.removalDone) {
                            SsCard(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    when {
                                        ui.confirmingRemoval -> {
                                            Text(
                                                stringResource(R.string.about_remove_shared_confirm),
                                                style = SsType.Body,
                                                color = SsColors.TextBody,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                SsButton(
                                                    stringResource(R.string.about_remove_shared_yes),
                                                    onClick = { viewModel.onConfirmRemove() },
                                                )
                                                SsButton(
                                                    stringResource(R.string.update_banner_cancel),
                                                    onClick = { viewModel.onCancelRemove() },
                                                    modifier = Modifier.focusRequester(removeCancelFocus),
                                                )
                                            }
                                        }
                                        ui.removalDone -> Text(
                                            stringResource(R.string.about_remove_shared_done),
                                            style = SsType.Body,
                                            color = SsColors.TextBody,
                                        )
                                        else -> {
                                            SsButton(
                                                stringResource(R.string.about_remove_shared),
                                                onClick = { viewModel.onRemoveShared() },
                                            )
                                            if (ui.removalFailed) {
                                                Text(
                                                    stringResource(R.string.about_remove_shared_failed),
                                                    style = SsType.Body,
                                                    color = SsColors.DangerCardText,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SsCard(Modifier.fillMaxWidth(), tone = SsSignalTone.GREEN) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(signalBadgeBg(SsSignalTone.GREEN))
                                            .border(1.dp, signalBorder(SsSignalTone.GREEN), RoundedCornerShape(9.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        SsIcon(SsIconKind.COFFEE, tint = SsColors.Accent, size = 18.dp)
                                    }
                                    Text(
                                        stringResource(R.string.about_support_kofi),
                                        style = SsType.Title,
                                        color = SsColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(
                                    stringResource(R.string.about_support_pitch),
                                    style = SsType.Caption,
                                    color = SsColors.TextBody,
                                )
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    // Focusable with no action: this lets the D-pad scroll the QR
                                    // into view, like any other focused content on this screen.
                                    // The Box sizes itself around the fixed image, so the focus
                                    // ring draws cleanly around the plate instead of over modules.
                                    Box(
                                        Modifier
                                            .focusable(interactionSource = qrInteraction)
                                            .border(
                                                BorderStroke(
                                                    SsDimens.FocusRing,
                                                    if (qrFocused) SsColors.Accent else Color.Transparent,
                                                ),
                                                RoundedCornerShape(18.dp),
                                            )
                                            .padding(4.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(SsColors.TextPrimary)
                                                .border(
                                                    1.5.dp,
                                                    if (qrFocused) SsColors.Accent else SsColors.Accent.copy(alpha = 0.35f),
                                                    RoundedCornerShape(14.dp),
                                                )
                                                .padding(6.dp),
                                        ) {
                                            Image(
                                                qr,
                                                contentDescription = uiText(R.string.about_kofi_qr_cd, UiText.Ltr("ko-fi.com/devjardins")).resolve(),
                                                modifier = Modifier.size(164.dp),
                                            )
                                        }
                                    }
                                }
                                Column(
                                    Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.about_scan_phone),
                                        style = SsType.Body.copy(fontWeight = FontWeight.SemiBold),
                                        color = SsColors.TextPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                    Box(
                                        Modifier
                                            .background(SsColors.SurfaceAlt, PillShape)
                                            .border(1.dp, SsColors.Border, PillShape)
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            UiText.Ltr("ko-fi.com/devjardins").resolve(),
                                            style = SsType.Caption.tabular(),
                                            color = SsColors.AccentSoft,
                                        )
                                    }
                                }
                            }
                        }
                        SsCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    stringResource(R.string.about_made_by).replace("♥", "♥\uFE0E"),
                                    style = SsType.Body,
                                    color = SsColors.TextPrimary,
                                )
                                Text(
                                    UiText.Ltr("devjardins.com").resolve(),
                                    style = SsType.Caption,
                                    color = SsColors.TextSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (promptTag != null) {
            UpdatePromptDialog(
                tag = promptTag,
                selfUpdater = selfUpdater,
                busy = busy,
                onUpdateNow = { viewModel.onUpdateNow() },
                onLater = { viewModel.dismissPrompt() },
            )
        }
    }
    if (embedded) {
        Box(Modifier.fillMaxSize(), content = content)
    } else {
        SsScreen(content = content)
    }
}

/**
 * "SideSpeed X is available" prompt: Update now (focused first) runs the shared
 * [SelfUpdater] flow, so Downloading/Installing/Failed and the busy gate match the
 * Apps banner exactly. Later/Back only closes the prompt.
 */
@Composable
private fun UpdatePromptDialog(
    tag: String,
    selfUpdater: SelfUpdater,
    busy: Flow<Boolean>,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit,
) {
    val updateState by selfUpdater.state.collectAsState()
    val isBusy by busy.collectAsState(initial = false)
    val primaryFocus = remember { FocusRequester() }
    // Land on the primary action whenever the prompt (or its action) appears.
    LaunchedEffect(tag, updateState) {
        runCatching { primaryFocus.requestFocus() }
    }
    // True modal: Dialog is a separate window, so D-pad focus cannot reach
    // the background About controls while the prompt is shown. Back is left
    // to AboutScreen's BackHandler (dismissOnBackPress = false); Later and
    // that handler both dismiss. The card is a focus group and the primary
    // action is requested first, keeping its visible focus ring.
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(SsColors.Scrim),
            contentAlignment = Alignment.Center,
        ) {
            SsCard(Modifier.fillMaxWidth(0.6f).focusGroup()) {
                Column(
                    Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                Text(
                    when (updateState) {
                        is UpdateUiState.Downloading -> stringResource(
                            R.string.update_banner_downloading,
                            (updateState as UpdateUiState.Downloading).percent,
                        )
                        is UpdateUiState.Installing -> stringResource(R.string.update_banner_installing)
                        else -> uiText(R.string.about_update_available, UiText.Ltr(displayVersion(tag))).resolve()
                    },
                    style = SsType.Title,
                    color = SsColors.TextPrimary,
                )
                if (updateState is UpdateUiState.Failed) {
                    Text(
                        (updateState as UpdateUiState.Failed).reason.resolve(),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
                val showBusyCaption = updateState == UpdateUiState.Busy ||
                    (updateState == UpdateUiState.Available && isBusy)
                if (showBusyCaption) {
                    Text(
                        stringResource(R.string.update_banner_busy),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (updateState) {
                        is UpdateUiState.Downloading -> {
                            SsButton(
                                stringResource(R.string.update_banner_cancel),
                                onClick = { selfUpdater.cancel() },
                                modifier = Modifier.focusRequester(primaryFocus),
                            )
                        }
                        is UpdateUiState.Installing -> {
                            // Nothing to press: the app closes and reopens on its own.
                        }
                        is UpdateUiState.Failed -> {
                            SsButton(
                                stringResource(R.string.update_banner_retry),
                                onClick = onUpdateNow,
                                modifier = Modifier.focusRequester(primaryFocus),
                            )
                            SsButton(stringResource(R.string.about_update_later), onClick = onLater)
                        }
                        else -> {
                            SsButton(
                                stringResource(R.string.update_banner_update_now),
                                onClick = onUpdateNow,
                                enabled = updateState == UpdateUiState.Available && !isBusy,
                                modifier = Modifier.focusRequester(primaryFocus),
                            )
                            SsButton(stringResource(R.string.about_update_later), onClick = onLater)
                        }
                    }
                }
                }
            }
        }
    }
}
