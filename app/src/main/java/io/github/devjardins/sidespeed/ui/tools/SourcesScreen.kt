package io.github.devjardins.sidespeed.ui.tools

import android.Manifest
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource as InstalledAppSource
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.InstallOffer
import io.github.devjardins.sidespeed.sources.PhoneRelay
import io.github.devjardins.sidespeed.sources.RelayCodeRun
import io.github.devjardins.sidespeed.sources.RelayPoll
import io.github.devjardins.sidespeed.sources.RelaySlot
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceActions
import io.github.devjardins.sidespeed.sources.SourceAddOutcome
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.sources.SourceStore
import io.github.devjardins.sidespeed.sources.UpdateNotifier
import io.github.devjardins.sidespeed.sources.addOutcomeMessage
import io.github.devjardins.sidespeed.sources.assetFilterMessage
import io.github.devjardins.sidespeed.sources.eligibleApps
import io.github.devjardins.sidespeed.sources.installOfferFor
import io.github.devjardins.sidespeed.sources.sourceHostPath
import io.github.devjardins.sidespeed.sources.sourceRowPill
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.about.rememberQrBitmap
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSignalBadge
import io.github.devjardins.sidespeed.ui.theme.SsSwitchRow
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.ui.theme.tabular
import io.github.devjardins.sidespeed.updates.AppUpdater
import io.github.devjardins.sidespeed.updates.AppUpdateProgress
import io.github.devjardins.sidespeed.updates.AppUpdateRequest
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import io.github.devjardins.sidespeed.sources.checkResultNotice
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** Example release address shown inside the empty address field: an address, so left-to-right and untranslated. */
internal const val SOURCES_URL_EXAMPLE = "https://github.com/owner/app"

/** Which step of the Add flow is showing, or null for the source list. */
internal sealed interface AddStep {
    data object PickApp : AddStep
    /** [pkg] is null for a source of an app that isn't installed yet. */
    data class EnterUrl(val pkg: String?) : AddStep
}

/** Where Back goes from the current view. */
internal sealed interface SourcesBack {
    /** Leave the Sources screen for Tools. */
    data object Leave : SourcesBack
    /** Back to the source list, focusing [focusId]'s row, or Add when null. */
    data class ToList(val focusId: String?) : SourcesBack
    /** Back from the address step to the app picker. */
    data object ToPicker : SourcesBack
}

internal fun sourcesBack(detailId: String?, addStep: AddStep?): SourcesBack = when {
    detailId != null -> SourcesBack.ToList(detailId)
    addStep is AddStep.EnterUrl -> SourcesBack.ToPicker
    addStep is AddStep.PickApp -> SourcesBack.ToList(null)
    else -> SourcesBack.Leave
}

/**
 * Which row the app picker focuses: 0 is the "an app the TV doesn't have yet"
 * row, then one per app in list order. Back from the address step lands on the
 * picked app's row; anything unknown lands on the first row, as on first open.
 */
internal fun pickerFocusRow(apps: List<AppEntry>?, pickedPkg: String?): Int {
    if (pickedPkg == null) return 0
    val index = apps?.indexOfFirst { it.packageName == pickedPkg } ?: -1
    return if (index < 0) 0 else index + 1
}

/**
 * The file-filter field's next text: an outside change (a Companion `source_set`
 * or an import) replaces the draft while the person is not typing; typing wins.
 */
internal fun nextFilterDraft(current: String, external: String, focused: Boolean): String =
    if (focused) current else external

/**
 * Whether the detail view shows the Auto-update switch: only for an installed app
 * from a versioned source, never for a direct file link.
 */
internal fun showAutoUpdateSwitch(installedNow: Boolean, kind: SourceKind): Boolean =
    installedNow && kind != SourceKind.DIRECT_URL

/**
 * The Update sources sub-screen: the person's source list, a two-step Add flow
 * (pick an app, then type its release address), and one detail view per source
 * for pre-releases, the file filter, checking, and removing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcesScreen(
    store: SourceStore,
    actions: SourceActions,
    installedApps: InstalledAppSource,
    ownPackage: String,
    appUpdater: AppUpdater,
    phoneRelay: PhoneRelay,
    /** Outlives the screen, so a relay slot is deleted even when leaving mid-panel. */
    appScope: CoroutineScope,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sources by store.sources.collectAsState(initial = emptyList())
    val states by store.states.collectAsState(initial = emptyMap())
    // Null until the installed-app list has loaded, so the picker never
    // flashes its empty message.
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) {
        apps = runCatching { withContext(Dispatchers.IO) { installedApps.list() } }.getOrDefault(emptyList())
    }
    val labels = remember(apps) { apps.orEmpty().associate { it.packageName to it.label } }
    // The updater's current attempt; a detail view shows it as an install section.
    val updateProgress by appUpdater.progress.collectAsState()
    // A finished source install adds an app: reload so titles and the picker pick it up.
    LaunchedEffect(updateProgress?.state is AppUpdateUiState.Done) {
        if (updateProgress?.state is AppUpdateUiState.Done) {
            apps = runCatching { withContext(Dispatchers.IO) { installedApps.list() } }.getOrDefault(emptyList())
        }
    }

    var addStep by remember { mutableStateOf<AddStep?>(null) }
    // The app picked in the add flow, kept so Back from the address step lands on its row.
    var addPickedPkg by remember { mutableStateOf<String?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    // The send-from-phone panel showing in the address step.
    var phonePanel by remember { mutableStateOf(false) }
    var urlText by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<UiText?>(null) }
    var checkingId by remember { mutableStateOf<String?>(null) }
    // What the last Check now said, for the source it ran on, when it stored nothing.
    var checkNotice by remember { mutableStateOf<Pair<String, UiText>?>(null) }
    // Shown when a store write failed (a disk error); the screen stays open.
    var saveError by remember { mutableStateOf<UiText?>(null) }
    // The row to land on when the detail view or the Add flow closes.
    var pendingFocusId by remember { mutableStateOf<String?>(null) }
    val addFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val urlFieldFocus = remember { FocusRequester() }
    var urlFieldFocused by remember { mutableStateOf(false) }
    val detailPreFocus = remember { FocusRequester() }
    val autoFocus = remember { FocusRequester() }
    val filterFieldFocus = remember { FocusRequester() }
    var filterFieldFocused by remember { mutableStateOf(false) }
    val checkNowFocus = remember { FocusRequester() }
    // The install section's buttons in the detail view.
    val installFocus = remember { FocusRequester() }
    val cancelInstallFocus = remember { FocusRequester() }
    val retryInstallFocus = remember { FocusRequester() }
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    fun rowFocuser(id: String): FocusRequester = rowFocus.getOrPut(id) { FocusRequester() }
    val imeVisible = WindowInsets.isImeVisible

    // The Add button takes focus on the list and on the address step (the text
    // field never takes first focus); the app picker focuses its first row; a
    // detail view focuses its first control, the pre-release switch. While the
    // phone panel shows in the address step it focuses its own Cancel button.
    LaunchedEffect(addStep, detailId, phonePanel) {
        // Coming back to the list onto a row is the effect below's job.
        if (detailId == null && addStep == null && pendingFocusId != null) return@LaunchedEffect
        // The screen just left releases D-pad focus a frame after it goes;
        // wait that out so this request wins, as in ToolsScreen.
        withFrameNanos { }
        withFrameNanos { }
        when {
            detailId != null -> runCatching { detailPreFocus.requestFocus() }
            phonePanel -> Unit
            addStep !is AddStep.PickApp -> runCatching { addFocus.requestFocus() }
        }
    }
    // Back from a detail view or the Add flow lands on the row it came from.
    LaunchedEffect(detailId, addStep, pendingFocusId) {
        val id = pendingFocusId
        if (detailId == null && addStep == null && id != null) {
            pendingFocusId = null
            if (!runCatching { rowFocuser(id).requestFocus() }.getOrDefault(false)) {
                runCatching { addFocus.requestFocus() }
            }
        }
    }

    fun closeToList(focusId: String?) {
        detailId = null
        addStep = null
        phonePanel = false
        addPickedPkg = null
        urlText = ""
        addError = null
        saveError = null
        pendingFocusId = focusId
    }

    fun goBack() {
        when (val target = sourcesBack(detailId, addStep)) {
            SourcesBack.Leave -> onBack()
            is SourcesBack.ToList -> closeToList(target.focusId)
            SourcesBack.ToPicker -> {
                // The phone panel closes itself (and deletes its slot) first.
                if (phonePanel) {
                    phonePanel = false
                    return
                }
                addStep = AddStep.PickApp
                urlText = ""
                addError = null
            }
        }
    }

    // Runs one store change; a disk error shows a line instead of crashing.
    fun launchSaving(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saveError = UiText.Res(R.string.sources_save_failed)
            }
        }
    }

    // Starts (or restarts after a failure) the install of [source]'s offer, if it has one.
    fun startDetailInstall(source: AppSource, offer: InstallOffer?) {
        val candidate = offer?.candidate ?: return
        appUpdater.start(
            AppUpdateRequest(
                pkg = source.packageName.orEmpty(),
                candidate = candidate,
                versionName = offer.versionName,
                install = true,
                sourceId = source.id,
            ),
        )
    }

    BackHandler { goBack() }

    val detail = detailId?.let { id -> sources.find { it.id == id } }
    // The open source's app is installed when its package is in the loaded list.
    val detailInstalledNow = detail?.packageName?.let { labels.containsKey(it) } ?: false
    // The Auto-update switch shows only for an installed app from a versioned source.
    val detailShowAuto = detail?.let { showAutoUpdateSwitch(detailInstalledNow, it.kind) } ?: false
    val detailOffer = detail?.let { installOfferFor(it, states[it.id], Build.SUPPORTED_ABIS.toList()) }
    // The section the detail view shows above Check now (only the Installed line once installed).
    val detailSection = detail?.let { detailInstallSection(it.id, detailInstalledNow, detailOffer, updateProgress) }
    // The open source was removed elsewhere (from the Companion): back to the list.
    if (detailId != null && detail == null) {
        LaunchedEffect(detailId) { closeToList(null) }
    }

    SsScreen {
        val scrollInset = 8.dp
        Column(
            Modifier
                .fillMaxSize()
                .bleed(horizontal = scrollInset, vertical = scrollInset)
                .verticalScroll(rememberScrollState())
                .padding(scrollInset)
                // The text field keeps D-pad up/down for itself, so this parent
                // step moves focus out of it explicitly and consumes the press:
                // handling key-up instead would move twice (default navigation
                // already moved on key-down). The arrows stay with the keyboard
                // while it is open.
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (imeVisible) return@onPreviewKeyEvent false
                    when {
                        addStep is AddStep.EnterUrl && urlFieldFocused -> when (it.key) {
                            Key.DirectionUp -> runCatching { backFocus.requestFocus() }.getOrDefault(false)
                            Key.DirectionDown -> runCatching { addFocus.requestFocus() }.getOrDefault(false)
                            else -> false
                        }
                        detailId != null && filterFieldFocused -> when (it.key) {
                            // The auto switch sits between the pre-release switch and the field when shown.
                            Key.DirectionUp -> runCatching {
                                (if (detailShowAuto) autoFocus else detailPreFocus).requestFocus()
                            }.getOrDefault(false)
                            // The install section sits between the field and Check now.
                            Key.DirectionDown -> runCatching {
                                (firstInstallButton(detailSection, installFocus, cancelInstallFocus, retryInstallFocus) ?: checkNowFocus).requestFocus()
                            }.getOrDefault(false)
                            else -> false
                        }
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SsButton(
                    stringResource(R.string.common_back),
                    onClick = { goBack() },
                    // Default search skips the text field, so Back names its way
                    // down explicitly while the address step is showing. The phone
                    // panel replaces the field, so default search finds it instead.
                    modifier = Modifier.focusRequester(backFocus).focusProperties {
                        down = if (addStep is AddStep.EnterUrl && !phonePanel) urlFieldFocus else FocusRequester.Default
                    },
                )
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.sources_title), style = SsType.Headline, color = SsColors.TextPrimary)
            }
            saveError?.let {
                Text(it.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
            }
            when {
                detail != null -> SourceDetail(
                    source = detail,
                    // An app that isn't installed has no label: show its address instead.
                    label = labels[detail.packageName] ?: UiText.Ltr(sourceTitle(detail)).resolve(),
                    state = states[detail.id],
                    checking = checkingId == detail.id,
                    checkNotice = checkNotice?.takeIf { it.first == detail.id }?.second,
                    prereleasesFocus = detailPreFocus,
                    autoFocus = autoFocus,
                    filterFieldFocus = filterFieldFocus,
                    onFilterFocused = { filterFieldFocused = it },
                    filterFieldFocused = filterFieldFocused,
                    checkNowFocus = checkNowFocus,
                    installedNow = detailInstalledNow,
                    offer = detailOffer,
                    progress = updateProgress,
                    installFocus = installFocus,
                    cancelInstallFocus = cancelInstallFocus,
                    retryInstallFocus = retryInstallFocus,
                    onCheck = {
                        val id = detail.id
                        checkingId = id
                        checkNotice = null
                        // checkNow returns once the check has finished (or was fresh or skipped).
                        launchSaving {
                            try {
                                val notice = checkResultNotice(actions.checkNow(id))
                                checkNotice = notice?.let { id to it }
                            } finally {
                                if (checkingId == id) checkingId = null
                            }
                        }
                    },
                    onPrereleases = { on -> launchSaving { actions.setIncludePrereleases(detail.id, on) } },
                    onAuto = { on -> launchSaving { actions.setAutoUpdate(detail.id, on) } },
                    onFilter = { filter -> launchSaving { actions.setAssetFilter(detail.id, filter) } },
                    onRemove = {
                        val id = detail.id
                        launchSaving {
                            if (actions.remove(id)) {
                                closeToList(null)
                            } else {
                                saveError = UiText.Res(R.string.sources_save_failed)
                            }
                        }
                    },
                    onInstall = { startDetailInstall(detail, detailOffer) },
                    onConfirm = { appUpdater.confirmInstall() },
                    // Leaving the screen does not cancel: like Compile, the attempt keeps running.
                    onCancelInstall = { appUpdater.reset() },
                    onRetry = { startDetailInstall(detail, detailOffer) },
                )
                addStep != null -> AddFlow(
                    step = addStep!!,
                    apps = apps?.let { eligibleApps(it, ownPackage) },
                    pickedPkg = addPickedPkg,
                    urlText = urlText,
                    // A new address makes the last add's problem line stale.
                    onUrlText = {
                        urlText = it
                        addError = null
                    },
                    urlFieldFocus = urlFieldFocus,
                    onUrlFieldFocused = { urlFieldFocused = it },
                    error = addError,
                    phoneRelay = phoneRelay,
                    appScope = appScope,
                    phonePanelOpen = phonePanel,
                    onPhonePanelChange = { open -> phonePanel = open },
                    onPick = { pkg ->
                        addStep = AddStep.EnterUrl(pkg)
                        addPickedPkg = pkg
                        urlText = ""
                        addError = null
                    },
                    onAdd = { pkg ->
                        launchSaving {
                            // A null package follows an app that isn't installed yet.
                            val outcome = if (pkg == null) actions.addNew(urlText) else actions.add(urlText, pkg)
                            when (outcome) {
                                is SourceAddOutcome.Added -> closeToList(outcome.source.id)
                                else -> {
                                    addError = addOutcomeMessage(outcome)
                                    runCatching { addFocus.requestFocus() }
                                }
                            }
                        }
                    },
                    onCancel = { closeToList(null) },
                    addFocus = addFocus,
                )
                else -> SourceList(
                    sources = sources,
                    labels = labels,
                    states = states,
                    checkingId = checkingId,
                    addFocus = addFocus,
                    rowFocuser = ::rowFocuser,
                    onOpen = {
                        saveError = null
                        detailId = it
                    },
                    onAdd = {
                        addStep = AddStep.PickApp
                        urlText = ""
                        addError = null
                    },
                )
            }
        }
    }
}

@Composable
private fun SourceList(
    sources: List<AppSource>,
    labels: Map<String, String>,
    states: Map<String, SourceState>,
    checkingId: String?,
    addFocus: FocusRequester,
    rowFocuser: (String) -> FocusRequester,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
) {
    // The only place SideSpeed asks for notification permission: a line above
    // the list, only while there is something to be told about. The grant is
    // re-read on resume, so the line goes away once the person allows it.
    val context = LocalContext.current
    var notifyGranted by remember { mutableStateOf(UpdateNotifier.canNotify(context)) }
    val notifyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifyGranted = granted || UpdateNotifier.canNotify(context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifyGranted = UpdateNotifier.canNotify(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SsButton(
        stringResource(R.string.sources_add),
        style = SsButtonStyle.PRIMARY,
        onClick = onAdd,
        modifier = Modifier.focusRequester(addFocus),
    )
    Text(
        stringResource(R.string.sources_caveat_sites),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    if (Build.VERSION.SDK_INT >= 33 && !notifyGranted && sources.isNotEmpty()) {
        Text(
            stringResource(R.string.sources_notify_off),
            style = SsType.Body,
            color = SsColors.TextSecondary,
        )
        SsButton(
            stringResource(R.string.sources_notify_turn_on),
            onClick = { notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        )
    }
    if (sources.isEmpty()) {
        Text(stringResource(R.string.sources_empty), style = SsType.Body, color = SsColors.TextSecondary)
    } else {
        sources.forEach { source ->
            val state = states[source.id]
            // The app is installed when its package is in the loaded list.
            val installed = source.packageName?.let { labels.containsKey(it) } ?: false
            val pill = if (checkingId == source.id) {
                UiText.Res(R.string.sources_checking)
            } else {
                sourceRowPill(source, state)
            }
            SsRow(onClick = { onOpen(source.id) }, modifier = Modifier.fillMaxWidth().focusRequester(rowFocuser(source.id))) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // An app that isn't installed has no label: show its address instead.
                        Text(
                            labels[source.packageName] ?: UiText.Ltr(sourceTitle(source)).resolve(),
                            style = SsType.Body,
                            color = SsColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            UiText.Ltr(sourceHostPath(source.url)).resolve(),
                            style = SsType.Caption,
                            color = SsColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!installed) {
                            SsSignalBadge(stringResource(R.string.sources_pill_not_installed), tone = SsSignalTone.NEUTRAL)
                        }
                        SsSignalBadge(pill.resolve(), tone = pillTone(state, checkingId == source.id))
                    }
                }
            }
        }
    }
}

private fun pillTone(state: SourceState?, checking: Boolean): SsSignalTone {
    if (checking) return SsSignalTone.NEUTRAL
    if (state == null || (state.lastCheckMs == 0L && state.lastError == null && state.releases.isEmpty())) {
        return SsSignalTone.NEUTRAL
    }
    if (state.lastError != null) {
        return if (state.lastError == ResolveError.RATE_LIMITED) SsSignalTone.AMBER else SsSignalTone.RED
    }
    return SsSignalTone.GREEN
}

@Composable
private fun AddFlow(
    step: AddStep,
    /** The eligible apps, or null while the installed-app list loads. */
    apps: List<AppEntry>?,
    /** The app picked before the address step, so Back lands on its row. */
    pickedPkg: String?,
    urlText: String,
    onUrlText: (String) -> Unit,
    urlFieldFocus: FocusRequester,
    onUrlFieldFocused: (Boolean) -> Unit,
    error: UiText?,
    phoneRelay: PhoneRelay,
    /** Outlives the screen, so a relay slot is deleted even when leaving mid-panel. */
    appScope: CoroutineScope,
    phonePanelOpen: Boolean,
    onPhonePanelChange: (Boolean) -> Unit,
    /** Null for a source of an app that isn't installed yet. */
    onPick: (String?) -> Unit,
    /** Null for a source of an app that isn't installed yet. */
    onAdd: (String?) -> Unit,
    onCancel: () -> Unit,
    addFocus: FocusRequester,
) {
    when (step) {
        is AddStep.PickApp -> {
            val firstRowFocus = remember { FocusRequester() }
            val cancelFocus = remember { FocusRequester() }
            val appRowFocus = remember { mutableMapOf<String, FocusRequester>() }
            fun appFocuser(pkg: String): FocusRequester = appRowFocus.getOrPut(pkg) { FocusRequester() }
            // First open lands on the first row; Back from the address step
            // lands on the picked app's row. The screen just left releases
            // D-pad focus a frame after it goes, so wait that out, as above.
            LaunchedEffect(pickedPkg) {
                withFrameNanos { }
                withFrameNanos { }
                val row = pickerFocusRow(apps, pickedPkg)
                val target = apps?.getOrNull(row - 1)?.let { appFocuser(it.packageName) }
                    ?: firstRowFocus
                runCatching { target.requestFocus() }
            }
            Text(stringResource(R.string.sources_choose_app), style = SsType.Title, color = SsColors.TextPrimary)
            SsRow(onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth().focusRequester(firstRowFocus)) {
                Text(
                    stringResource(R.string.sources_pick_new),
                    style = SsType.Body,
                    color = SsColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            if (apps == null) {
                // Still loading: show nothing rather than a false "no apps".
            } else if (apps.isEmpty()) {
                Text(stringResource(R.string.sources_no_own_apps), style = SsType.Body, color = SsColors.TextSecondary)
            } else {
                apps.forEach { app ->
                    SsRow(
                        onClick = { onPick(app.packageName) },
                        modifier = Modifier.fillMaxWidth().focusRequester(appFocuser(app.packageName)),
                    ) {
                        Text(
                            app.label,
                            style = SsType.Body,
                            color = SsColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        )
                    }
                }
            }
            SsButton(
                stringResource(R.string.tools_cancel),
                onClick = onCancel,
                modifier = Modifier.focusRequester(cancelFocus),
            )
        }
        is AddStep.EnterUrl -> {
            if (phonePanelOpen) {
                PhonePanel(
                    relay = phoneRelay,
                    appScope = appScope,
                    onUrl = { url ->
                        // The screen's focus rule lands on Add once the field shows again.
                        onPhonePanelChange(false)
                        onUrlText(url)
                    },
                    onLeave = { onPhonePanelChange(false) },
                )
            } else {
                Text(stringResource(R.string.sources_type_address), style = SsType.Title, color = SsColors.TextPrimary)
                SsTextField(
                    value = urlText,
                    onValueChange = onUrlText,
                    hint = UiText.Ltr(SOURCES_URL_EXAMPLE).resolve(),
                    focus = urlFieldFocus,
                    onFocusedChange = onUrlFieldFocused,
                    onDone = { onAdd(step.pkg) },
                )
                Text(
                    stringResource(R.string.sources_supported_kinds),
                    style = SsType.Caption,
                    color = SsColors.TextSecondary,
                )
                if (step.pkg == null) {
                    Text(
                        stringResource(R.string.sources_new_hint),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
                error?.let {
                    Text(it.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(R.string.sources_add),
                        style = SsButtonStyle.PRIMARY,
                        onClick = { onAdd(step.pkg) },
                        modifier = Modifier.focusRequester(addFocus).focusProperties { up = urlFieldFocus },
                    )
                    SsButton(
                        stringResource(R.string.tools_cancel),
                        onClick = onCancel,
                        modifier = Modifier.focusProperties { up = urlFieldFocus },
                    )
                    SsButton(
                        stringResource(R.string.sources_phone_button),
                        onClick = { onPhonePanelChange(true) },
                        modifier = Modifier.focusProperties { up = urlFieldFocus },
                    )
                }
            }
        }
    }
}

/** The phone panel's status line: waiting for the phone, code expired, or open failed. */
private enum class PhoneStatus { Waiting, Expired, Error }

/**
 * The send-from-phone step of Add: shows a fresh relay slot's QR link and code and polls
 * until the phone sends an address ([onUrl]) or the code expires. Leaving by any path —
 * Cancel, Back, or the screen going away — deletes the slot in [appScope], which outlives
 * this screen. A read address is only ever a validated https one; nothing is added here.
 */
@Composable
private fun PhonePanel(
    relay: PhoneRelay,
    appScope: CoroutineScope,
    onUrl: (String) -> Unit,
    onLeave: () -> Unit,
) {
    var attempt by remember { mutableStateOf(0) }
    // One run per code: it owns the slot's life and closes it exactly once.
    val run = remember(attempt) { RelayCodeRun(relay, appScope, SystemClock::elapsedRealtime) }
    // So a leave captured by an older composition still closes the current run.
    val currentRun by rememberUpdatedState(run)
    var slot by remember { mutableStateOf<RelaySlot?>(null) }
    // Null while a code is being opened.
    var status by remember { mutableStateOf<PhoneStatus?>(null) }
    val cancelFocus = remember { FocusRequester() }
    val newCodeFocus = remember { FocusRequester() }
    // The QR plate is focusable so the D-pad can scroll it into view, like About's.
    val qrInteraction = remember { MutableInteractionSource() }
    val qrFocused by qrInteraction.collectIsFocusedAsState()

    // Ends the current code where it survives this screen leaving, then leaves.
    // The guard keeps a button press and disposal from leaving twice.
    val closed = remember { AtomicBoolean(false) }
    fun leave() {
        if (!closed.compareAndSet(false, true)) return
        currentRun.close()
        onLeave()
    }

    // Opens a code on first show and again after "New code".
    LaunchedEffect(attempt) {
        closed.set(false)
        slot = null
        status = null
        slot = run.open()
        status = if (slot != null) PhoneStatus.Waiting else PhoneStatus.Error
    }

    // A new attempt disposes the previous run, closing its slot if one survived.
    DisposableEffect(attempt) { onDispose { run.close() } }

    // Cancel takes first focus; the address step's Add button is not showing.
    LaunchedEffect(Unit) {
        runCatching { cancelFocus.requestFocus() }
    }

    // An expired or failed code hides the QR, so focus moves to New code.
    LaunchedEffect(status) {
        if (status == PhoneStatus.Expired || status == PhoneStatus.Error) {
            runCatching { newCodeFocus.requestFocus() }
        }
    }

    // Polls every 3 s while waiting; stops on a read address, an expired code, or leaving.
    LaunchedEffect(slot) {
        if (slot == null) return@LaunchedEffect
        while (true) {
            delay(3_000)
            // The run bounds each poll by the code's remaining life and drops late answers.
            val poll = run.poll()
            when (poll) {
                RelayPoll.Empty -> Unit
                is RelayPoll.Url -> {
                    onUrl(poll.url)
                    return@LaunchedEffect
                }
                RelayPoll.Gone -> {
                    status = PhoneStatus.Expired
                    // An expired code is closed now, not only when the panel leaves.
                    run.close()
                    break
                }
                RelayPoll.Failed -> Unit
            }
        }
    }

    // D-pad Back closes the panel, not the add step.
    BackHandler { leave() }
    DisposableEffect(Unit) { onDispose { leave() } }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.sources_phone_title), style = SsType.Title, color = SsColors.TextPrimary)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // An expired code is never shown, so nobody scans one that can no longer work.
            slot?.takeIf { status == PhoneStatus.Waiting }?.let { s ->
                Box(
                    Modifier
                        .focusable(interactionSource = qrInteraction)
                        .border(
                            BorderStroke(SsDimens.FocusRing, if (qrFocused) SsColors.Accent else Color.Transparent),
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
                            rememberQrBitmap(PhoneRelay.phoneLink(s.code)),
                            contentDescription = null,
                            modifier = Modifier.size(240.dp),
                        )
                    }
                }
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                slot?.takeIf { status == PhoneStatus.Waiting }?.let { s ->
                    Text(
                        UiText.Ltr("${s.code.take(4)} ${s.code.takeLast(4)}").resolve(),
                        style = SsType.Display.tabular(),
                        color = SsColors.TextPrimary,
                    )
                }
                Text(
                    uiText(R.string.sources_phone_body, UiText.Ltr("sidespeed.app/add")).resolve(),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
                Text(stringResource(R.string.sources_phone_caveat), style = SsType.Caption, color = SsColors.TextSecondary)
                val statusText = when (status) {
                    PhoneStatus.Expired -> stringResource(R.string.sources_phone_expired)
                    PhoneStatus.Error -> stringResource(R.string.sources_phone_error)
                    else -> stringResource(R.string.sources_phone_waiting)
                }
                Text(
                    statusText,
                    style = SsType.Body,
                    color = if (status == PhoneStatus.Error) SsColors.DangerCardText else SsColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(R.string.tools_cancel),
                        onClick = { leave() },
                        modifier = Modifier.focusRequester(cancelFocus),
                    )
                    if (status == PhoneStatus.Expired || status == PhoneStatus.Error) {
                        SsButton(
                            stringResource(R.string.sources_phone_new_code),
                            onClick = {
                                run.close()
                                attempt++
                            },
                            modifier = Modifier.focusRequester(newCodeFocus),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceDetail(
    source: AppSource,
    label: String,
    state: SourceState?,
    checking: Boolean,
    checkNotice: UiText?,
    prereleasesFocus: FocusRequester,
    autoFocus: FocusRequester,
    filterFieldFocus: FocusRequester,
    onFilterFocused: (Boolean) -> Unit,
    /** True while the person is typing in the file-filter field. */
    filterFieldFocused: Boolean,
    checkNowFocus: FocusRequester,
    /** True when the source's app is installed; then no install section shows. */
    installedNow: Boolean,
    offer: InstallOffer?,
    progress: AppUpdateProgress?,
    installFocus: FocusRequester,
    cancelInstallFocus: FocusRequester,
    retryInstallFocus: FocusRequester,
    onCheck: () -> Unit,
    onPrereleases: (Boolean) -> Unit,
    onAuto: (Boolean) -> Unit,
    onFilter: (String?) -> Unit,
    onRemove: () -> Unit,
    onInstall: () -> Unit,
    onConfirm: () -> Unit,
    onCancelInstall: () -> Unit,
    onRetry: () -> Unit,
) {
    var confirmRemove by remember(source.id) { mutableStateOf(false) }
    var filterDraft by remember(source.id) { mutableStateOf(source.assetFilter.orEmpty()) }
    // An outside change (a Companion edit, an import) replaces the draft while
    // the field is not focused; while the person types, their text wins.
    val externalFilter = source.assetFilter.orEmpty()
    LaunchedEffect(externalFilter, filterFieldFocused) {
        filterDraft = nextFilterDraft(filterDraft, externalFilter, filterFieldFocused)
    }
    val confirmFocus = remember(source.id) { FocusRequester() }
    val removeFocus = remember(source.id) { FocusRequester() }
    // False until the person first asks to remove, so opening the view
    // doesn't pull focus to Remove.
    var removeAsked by remember(source.id) { mutableStateOf(false) }
    LaunchedEffect(confirmRemove) {
        when {
            confirmRemove -> runCatching { confirmFocus.requestFocus() }
            // Cancel went away: land back on the Remove button it replaced.
            removeAsked -> runCatching { removeFocus.requestFocus() }
        }
    }
    // The install section shows above Check now while the app isn't installed, then its Installed line.
    val section = detailInstallSection(source.id, installedNow, offer, progress)
    var lastSection by remember(source.id) { mutableStateOf<InstallSection?>(null) }
    var focusedInstallButton by remember(source.id) { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(section) {
        val previous = lastSection
        lastSection = section
        // The first composition is the screen's own rule (the pre-release switch).
        if (section == null || previous == null) return@LaunchedEffect
        when {
            // Confirm appears: Cancel takes focus, never Install.
            section is InstallSection.Confirm -> {
                runCatching { cancelInstallFocus.requestFocus() }
                focusedInstallButton = cancelInstallFocus
            }
            // The person is typing in the filter; don't pull focus out of it.
            filterFieldFocused -> focusedInstallButton = null
            else -> {
                val current = focusedInstallButton
                if (current != null && current !in installButtons(section, installFocus, cancelInstallFocus, retryInstallFocus)) {
                    // The button under focus went away: land on the section's first
                    // button, or Check now when it has none.
                    val target = firstInstallButton(section, installFocus, cancelInstallFocus, retryInstallFocus) ?: checkNowFocus
                    runCatching { target.requestFocus() }
                    focusedInstallButton = firstInstallButton(section, installFocus, cancelInstallFocus, retryInstallFocus)
                }
            }
        }
    }
    Text(label, style = SsType.Title, color = SsColors.TextPrimary)
    Text(
        UiText.Ltr(source.url).resolve(),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    // The Auto-update switch shows only for an installed app from a versioned source.
    val showAuto = showAutoUpdateSwitch(installedNow, source.kind)
    SsSwitchRow(
        label = stringResource(R.string.sources_detail_prereleases),
        checked = source.includePrereleases,
        onChange = onPrereleases,
        onLabel = stringResource(R.string.tools_reboot_state_on),
        offLabel = stringResource(R.string.tools_reboot_state_off),
        // Default search skips the text field, so the switch names its way down.
        modifier = Modifier.fillMaxWidth().focusRequester(prereleasesFocus).focusProperties {
            down = if (showAuto) autoFocus else filterFieldFocus
        },
    )
    Text(
        stringResource(R.string.sources_prereleases_caveat),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    // Auto-update only applies to an installed app, never to a direct file
    // link; either one without has nothing to update.
    if (showAuto) {
        SsSwitchRow(
            label = stringResource(R.string.sources_detail_auto),
            checked = source.autoUpdate,
            onChange = onAuto,
            onLabel = stringResource(R.string.tools_reboot_state_on),
            offLabel = stringResource(R.string.tools_reboot_state_off),
            modifier = Modifier.fillMaxWidth().focusRequester(autoFocus).focusProperties {
                up = prereleasesFocus
                down = filterFieldFocus
            },
        )
        Text(
            stringResource(R.string.sources_auto_caveat),
            style = SsType.Caption,
            color = SsColors.TextSecondary,
        )
    }
    Text(stringResource(R.string.sources_filter_label), style = SsType.Body, color = SsColors.TextBody)
    val filterError = assetFilterMessage(filterDraft)
    SsTextField(
        value = filterDraft,
        onValueChange = { next ->
            filterDraft = next
            if (next.isEmpty()) onFilter(null) else if (assetFilterMessage(next) == null) onFilter(next)
        },
        hint = stringResource(R.string.sources_filter_none),
        focus = filterFieldFocus,
        onFocusedChange = onFilterFocused,
    )
    filterError?.let {
        Text(it.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
    }
    if (section != null) {
        InstallSectionView(
            section = section,
            installFocus = installFocus,
            cancelInstallFocus = cancelInstallFocus,
            retryInstallFocus = retryInstallFocus,
            filterFieldFocus = filterFieldFocus,
            onInstall = onInstall,
            onConfirm = onConfirm,
            onCancelInstall = onCancelInstall,
            onRetry = onRetry,
        )
    }
    SsButton(
        if (checking) stringResource(R.string.sources_checking) else stringResource(R.string.sources_check_now),
        enabled = !checking,
        onClick = onCheck,
        modifier = Modifier.focusRequester(checkNowFocus).focusProperties { up = filterFieldFocus },
    )
    checkNotice?.let {
        Text(it.resolve(), style = SsType.Body, color = SsColors.TextSecondary)
    }
    state?.let { SsSignalBadge(sourceRowPill(source, it).resolve(), tone = pillTone(it, checking)) }
    if (confirmRemove) {
        Text(stringResource(R.string.sources_remove_confirm), style = SsType.Title, color = SsColors.TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(R.string.sources_remove),
                style = SsButtonStyle.DANGER,
                onClick = onRemove,
                modifier = Modifier.focusRequester(confirmFocus),
            )
            SsButton(
                stringResource(R.string.tools_cancel),
                onClick = {
                    removeAsked = true
                    confirmRemove = false
                },
            )
        }
    } else {
        SsButton(
            stringResource(R.string.sources_remove),
            style = SsButtonStyle.DANGER,
            onClick = { confirmRemove = true },
            modifier = Modifier.focusRequester(removeFocus),
        )
    }
}

/**
 * A TV text field: a focusable bordered box that opens the system IME on OK.
 * It stays read-only until OK, so passing through it with the D-pad never pops
 * the keyboard; closing the keyboard (Done or Back) makes it read-only again.
 * Like the setup port field, it never takes first focus: callers focus their
 * primary button instead. The field keeps D-pad up/down for itself and stays
 * out of focus search, so the hosting screen moves focus out of it from a
 * parent key step (watching [onFocusedChange]) and never puts key steps on
 * the field itself, which would hide it from search.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    focus: FocusRequester = remember { FocusRequester() },
    onFocusedChange: (Boolean) -> Unit = {},
    onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) { if (!imeVisible) editing = false }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            readOnly = !editing,
            modifier = modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    focused = it.isFocused
                    if (!it.isFocused) editing = false
                    onFocusedChange(it.isFocused)
                }
                .onPreviewKeyEvent {
                    val ok = it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter
                    if (editing || !ok) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyUp) {
                        editing = true
                        keyboard?.show()
                    }
                    true
                }
                .border(
                    width = if (focused) SsDimens.FocusRing else 1.dp,
                    color = if (focused) SsColors.Accent else SsColors.Border,
                    shape = CardShape,
                )
                .background(SsColors.Surface, CardShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            textStyle = SsType.Body.copy(color = SsColors.TextPrimary, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(SsColors.Accent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(hint, style = SsType.Body, color = SsColors.TextSecondary, maxLines = 1)
                }
                inner()
            },
        )
    }
}
