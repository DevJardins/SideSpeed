package io.github.devjardins.sidespeed.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.InstallOffer
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.updates.AppUpdateProgress
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import io.github.devjardins.sidespeed.updates.InstallFacts
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsType

/** The install section of a source detail view, mapped from the offer and updater progress. */
internal sealed interface InstallSection {
    data object NoOffer : InstallSection          // offer == null
    data object PickFile : InstallSection         // offer.needsFilter
    data class Ready(val versionName: String) : InstallSection
    data object Busy : InstallSection             // another request (different sourceId, or an update) is running
    data class Downloading(val percent: Int) : InstallSection
    data object Checking : InstallSection
    data class Confirm(val facts: InstallFacts) : InstallSection
    data object Installing : InstallSection
    data object AwaitingConfirmation : InstallSection
    data class Done(val versionName: String) : InstallSection
    data class Failed(val reason: UiText) : InstallSection
}

/** True while [state] owns the attempt. */
private fun running(state: AppUpdateUiState): Boolean = when (state) {
    is AppUpdateUiState.Downloading, AppUpdateUiState.Checking,
    AppUpdateUiState.Installing, AppUpdateUiState.AwaitingConfirmation,
    is AppUpdateUiState.ReadyToConfirm -> true
    else -> false
}

/**
 * The section shown above Check now. Once the app is installed only the "Installed" line of the
 * install that just finished stays; everything else about installing goes away.
 */
internal fun detailInstallSection(
    sourceId: String,
    installedNow: Boolean,
    offer: InstallOffer?,
    progress: AppUpdateProgress?,
): InstallSection? {
    val section = installSection(sourceId, offer, progress)
    return if (installedNow && section !is InstallSection.Done) null else section
}

/** The section [sourceId]'s detail view shows for its offer and the updater's current progress. */
internal fun installSection(sourceId: String, offer: InstallOffer?, progress: AppUpdateProgress?): InstallSection {
    val request = progress?.request
    if (request != null && request.install && request.sourceId == sourceId) {
        when (val state = progress.state) {
            // A settled attempt of this source falls through to the offer rules.
            AppUpdateUiState.Idle -> Unit
            is AppUpdateUiState.Downloading -> return InstallSection.Downloading(state.percent)
            AppUpdateUiState.Checking -> return InstallSection.Checking
            is AppUpdateUiState.ReadyToConfirm -> return InstallSection.Confirm(state.facts)
            AppUpdateUiState.Installing -> return InstallSection.Installing
            AppUpdateUiState.AwaitingConfirmation -> return InstallSection.AwaitingConfirmation
            is AppUpdateUiState.Done -> return InstallSection.Done(state.versionName)
            is AppUpdateUiState.Failed -> return InstallSection.Failed(state.reason)
        }
    }
    if (progress != null && running(progress.state)) return InstallSection.Busy
    return when {
        offer == null -> InstallSection.NoOffer
        offer.needsFilter -> InstallSection.PickFile
        else -> InstallSection.Ready(offer.versionName)
    }
}

/** The first 16 hex chars of a signer SHA-256, lowercase, in groups of four. */
internal fun shortSigner(sha256Hex: String): String =
    sha256Hex.take(16).lowercase().chunked(4).joinToString(" ")

/** The host and path of [source]'s URL without scheme, trailing slash, query or fragment, at most 48 chars. */
internal fun sourceTitle(source: AppSource): String {
    val afterScheme = source.url.substringAfter("://", "")
    if (afterScheme.isEmpty()) return truncated(source.url)
    val hostPath = afterScheme.substringBefore('#').substringBefore('?').trimEnd('/')
    return truncated(hostPath.ifEmpty { source.url })
}

private fun truncated(text: String): String =
    if (text.length <= 48) text else text.take(47) + "…"

/** The section's first button, or null when it has none. */
internal fun firstInstallButton(
    section: InstallSection?,
    installFocus: FocusRequester,
    cancelInstallFocus: FocusRequester,
    retryInstallFocus: FocusRequester,
): FocusRequester? = when (section) {
    is InstallSection.Ready -> installFocus
    is InstallSection.Downloading, is InstallSection.Checking, InstallSection.AwaitingConfirmation -> cancelInstallFocus
    is InstallSection.Confirm -> installFocus
    is InstallSection.Failed -> retryInstallFocus
    else -> null
}

/** Every button [section] shows; focus sitting on one that disappears must move. */
internal fun installButtons(
    section: InstallSection?,
    installFocus: FocusRequester,
    cancelInstallFocus: FocusRequester,
    retryInstallFocus: FocusRequester,
): Set<FocusRequester> = buildSet {
    if (section is InstallSection.Ready || section is InstallSection.Confirm) add(installFocus)
    if (section is InstallSection.Downloading || section is InstallSection.Checking ||
        section is InstallSection.AwaitingConfirmation || section is InstallSection.Confirm
    ) add(cancelInstallFocus)
    if (section is InstallSection.Failed) add(retryInstallFocus)
}

/**
 * The install section of a source detail view, shown above Check now while the app isn't installed.
 * It renders one state at a time; [SourcesScreen] moves focus when the section changes and routes
 * D-pad up from its top control to the filter field (default search skips text fields).
 */
@Composable
internal fun InstallSectionView(
    section: InstallSection,
    installFocus: FocusRequester,
    cancelInstallFocus: FocusRequester,
    retryInstallFocus: FocusRequester,
    filterFieldFocus: FocusRequester,
    onInstall: () -> Unit,
    onConfirm: () -> Unit,
    onCancelInstall: () -> Unit,
    onRetry: () -> Unit,
) {
    when (section) {
        InstallSection.NoOffer -> Text(
            stringResource(R.string.sources_install_none),
            style = SsType.Caption,
            color = SsColors.TextSecondary,
        )
        InstallSection.PickFile -> Text(
            stringResource(R.string.sources_install_pick_file),
            style = SsType.Caption,
            color = SsColors.TextSecondary,
        )
        is InstallSection.Ready -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                uiText(R.string.sources_install_ready, UiText.Ltr(section.versionName)).resolve(),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Text(
                stringResource(R.string.sources_install_caveat),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            SsButton(
                stringResource(R.string.sources_install),
                style = SsButtonStyle.PRIMARY,
                onClick = onInstall,
                modifier = Modifier.focusRequester(installFocus).focusProperties { up = filterFieldFocus },
            )
        }
        InstallSection.Busy -> Text(
            stringResource(R.string.compile_update_elsewhere_running),
            style = SsType.Caption,
            color = SsColors.TextSecondary,
        )
        is InstallSection.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // A plain Int: the string's %1$d slot takes a number, and UiText.Integer
            // would resolve to a String first (CompileScreen does it this way too).
            Text(
                stringResource(R.string.compile_update_downloading, section.percent),
                style = SsType.Title,
                color = SsColors.TextPrimary,
            )
            SsButton(
                stringResource(R.string.compile_update_cancel),
                onClick = onCancelInstall,
                modifier = Modifier.focusRequester(cancelInstallFocus).focusProperties { up = filterFieldFocus },
            )
        }
        InstallSection.Checking -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.compile_update_checking),
                style = SsType.Title,
                color = SsColors.TextPrimary,
            )
            SsButton(
                stringResource(R.string.compile_update_cancel),
                onClick = onCancelInstall,
                modifier = Modifier.focusRequester(cancelInstallFocus).focusProperties { up = filterFieldFocus },
            )
        }
        is InstallSection.Confirm -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.sources_install_confirm_title),
                style = SsType.Title,
                color = SsColors.TextPrimary,
            )
            Text(
                uiText(R.string.sources_install_package, UiText.Ltr(section.facts.packageName)).resolve(),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Text(
                uiText(
                    R.string.sources_install_version,
                    UiText.Ltr(section.facts.versionName),
                    UiText.Integer(section.facts.versionCode),
                ).resolve(),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Text(
                uiText(
                    R.string.sources_install_signer,
                    UiText.Ltr(section.facts.signerSha256.joinToString(", ") { shortSigner(it) }),
                ).resolve(),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Text(
                stringResource(R.string.sources_install_caveat),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(R.string.sources_install),
                    style = SsButtonStyle.PRIMARY,
                    onClick = onConfirm,
                    modifier = Modifier.focusRequester(installFocus).focusProperties { up = filterFieldFocus },
                )
                SsButton(
                    stringResource(R.string.compile_update_cancel),
                    onClick = onCancelInstall,
                    modifier = Modifier.focusRequester(cancelInstallFocus).focusProperties { up = filterFieldFocus },
                )
            }
        }
        InstallSection.Installing -> Text(
            stringResource(R.string.compile_update_installing),
            style = SsType.Title,
            color = SsColors.TextPrimary,
        )
        InstallSection.AwaitingConfirmation -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.compile_update_confirm),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Text(
                stringResource(R.string.compile_update_cancel_note),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            SsButton(
                stringResource(R.string.compile_update_cancel),
                onClick = onCancelInstall,
                modifier = Modifier.focusRequester(cancelInstallFocus).focusProperties { up = filterFieldFocus },
            )
        }
        is InstallSection.Done -> Text(
            uiText(R.string.sources_install_done, UiText.Ltr(section.versionName)).resolve(),
            style = SsType.Title,
            color = SsColors.Accent,
        )
        is InstallSection.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(section.reason.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
            SsButton(
                stringResource(R.string.compile_update_try_again),
                onClick = onRetry,
                modifier = Modifier.focusRequester(retryInstallFocus).focusProperties { up = filterFieldFocus },
            )
        }
    }
}
