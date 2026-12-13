package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.history.OpRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.launch.Pick
import io.github.devjardins.sidespeed.launch.PickReason
import io.github.devjardins.sidespeed.ui.about.rememberQrBitmap
import io.github.devjardins.sidespeed.ui.apps.AppIcon
import io.github.devjardins.sidespeed.apps.IconSource
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.l10n.AppLanguage
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsEqualTileRows
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceUpdate
import io.github.devjardins.sidespeed.updates.AppUpdateProgress
import io.github.devjardins.sidespeed.updates.AppUpdateRequest
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import io.github.devjardins.sidespeed.updates.AvailableUpdate
import io.github.devjardins.sidespeed.updates.UpdateCandidate
import io.github.devjardins.sidespeed.updates.updateCardTitle
import io.github.devjardins.sidespeed.updates.updateSourceLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.devjardins.sidespeed.l10n.latinDigits
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** "Success" / "Failure", plus the reason when the outcome adds one. */
fun resultBanner(outcome: CompileOutcome): UiText = when (outcome) {
    CompileOutcome.Success -> UiText.Res(R.string.compile_result_success)
    CompileOutcome.Failure -> UiText.Res(R.string.compile_result_failure)
    CompileOutcome.ConnectionLost ->
        uiText(R.string.compile_result_failure_detail, UiText.Res(R.string.maint_job_connection_lost))
    is CompileOutcome.Error -> when {
        outcome.detail == null -> uiText(R.string.compile_result_failure_detail, UiText.Res(R.string.maint_job_error))
        outcome.detail.isBlank() -> UiText.Res(R.string.compile_result_failure)
        else -> uiText(R.string.compile_result_failure_detail, UiText.Raw(outcome.detail))
    }
}

/**
 * The line under the compile mode picker saying why [mode] was picked. Null when the person
 * picked the mode themselves, when nothing picked it, or when [mode] is not the picked one.
 */
internal fun autoPickLine(pick: Pick?, mode: CompileMode): UiText? {
    if (pick == null || pick.reason == PickReason.MANUAL || mode != pick.mode) return null
    return when (pick.reason) {
        PickReason.MANUAL -> null
        PickReason.OWN -> UiText.Res(R.string.compile_auto_reason_own, listOf(UiText.Ltr(mode.arg)))
        PickReason.MODEL -> UiText.Plural(
            R.plurals.compile_auto_reason_model,
            pick.tvs,
            listOf(UiText.Ltr(mode.arg), pick.tvs),
        )
        PickReason.GLOBAL -> UiText.Plural(
            R.plurals.compile_auto_reason_global,
            pick.tvs,
            listOf(UiText.Ltr(mode.arg), pick.tvs),
        )
        PickReason.DEFAULT -> UiText.Res(R.string.compile_auto_reason_default)
    }
}

/**
 * The line under the compile mode picker explaining the active mode: either a manual override
 * (Smart Mode won't change it), Smart Mode off (using speed), or why Auto picked [autoPick].
 */
internal fun modeReasonLine(
    manualOverride: CompileMode?,
    autoPick: Pick?,
    smartModeOn: Boolean,
): UiText? = when {
    manualOverride != null ->
        UiText.Res(R.string.compile_mode_override_note, listOf(UiText.Ltr(manualOverride.arg)))
    !smartModeOn -> UiText.Res(R.string.compile_auto_reason_smart_off)
    else -> autoPickLine(autoPick, autoPick?.mode ?: CompileMode.SPEED)
}

/** "MM:SS" in digits 0–9; the colon is a separator, not a decimal point. */
fun formatElapsed(seconds: Long, locale: Locale): String {
    val s = seconds.coerceAtLeast(0)
    val twoDigits = NumberFormat.getIntegerInstance(latinDigits(locale)).apply {
        isGroupingUsed = false
        minimumIntegerDigits = 2
    }
    return "${twoDigits.format(s / 60)}:${twoDigits.format(s % 60)}"
}

@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
fun CompileScreen(
    vm: CompileViewModel,
    app: AppEntry,
    mode: CompileMode,
    icon: IconSource,
    onBack: () -> Unit,
    onCheckHelper: () -> Unit,
    onKeepOptimized: () -> Unit = {},
    onModeChange: (CompileMode) -> Unit = {},
    autoPick: Pick? = null,
    manualOverride: CompileMode? = null,
    smartModeOn: Boolean = true,
    onModeOverrideChange: (CompileMode?) -> Unit = {},
    availableUpdate: AvailableUpdate? = null,
    sourceUpdate: SourceUpdate? = null,
    updateCandidate: UpdateCandidate? = null,
    appUpdate: AppUpdateProgress? = null,
    onUpdateNow: (AppUpdateRequest) -> Unit = {},
    onCancelUpdate: () -> Unit = {},
    history: Flow<List<OpRecord>> = emptyFlow(),
    onClearHistory: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    val allHistory by history.collectAsState(initial = emptyList())
    val appHistory = remember(allHistory, app.packageName) { allHistory.filter { it.pkg == app.packageName } }
    val launch by vm.launch.collectAsState()
    val home by vm.home.collectAsState()
    val share by vm.share.collectAsState()
    // While any sequence (launch or home-compile) is busy the busy indicator owns D-pad focus
    // until it ends, every action below is disabled, and Back is blocked (MainActivity).
    val seqBusy = launch.busy != null || home.busy != null
    val pkg = remember(app) { PackageName.parse(app.packageName) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val result = state.result
    val elapsed = ((now - state.startedAtMs) / 1000).coerceAtLeast(0)
    val startFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val logFocus = remember { FocusRequester() }
    // Shared by the reset button in both views and the confirm view's buttons, so focus can
    // return to whichever Reset button is composed.
    val resetFocus = remember { FocusRequester() }
    val cancelResetFocus = remember { FocusRequester() }
    // Collapsed on success, expanded on failure; the user can toggle it either way.
    var showLog by remember(result) { mutableStateOf(result != null && !result.success) }

    LaunchedEffect(app.packageName) {
        vm.reset()
        vm.loadLaunch(app.packageName)
        vm.loadHome(app.packageName)
        PackageName.parse(app.packageName)?.let(vm::refreshState)
        runCatching { startFocus.requestFocus() }
    }
    LaunchedEffect(pkg) {
        if (pkg != null) vm.observeKept(pkg)
    }
    LaunchedEffect(state.running) {
        if (state.running) {
            runCatching { logFocus.requestFocus() }
            while (true) {
                now = System.currentTimeMillis()
                delay(500)
            }
        }
    }
    // The launch-time card and the pick line load after Start compile takes first focus and push
    // it down, past the bottom edge: scroll it back into view once that content is laid out.
    val startInView = remember { BringIntoViewRequester() }
    var startFocused by remember { mutableStateOf(false) }
    LaunchedEffect(launch.launchable, launch.stored, launch.needsBefore, home.visible, autoPick, manualOverride, smartModeOn) {
        if (!startFocused) return@LaunchedEffect
        withFrameNanos { }
        runCatching { startInView.bringIntoView() }
    }
    // Not while a sequence is busy: the busy indicator owns D-pad focus until it ends.
    // A result that lands mid-sequence (a timed compile) takes focus once the sequence ends,
    // so the result and its buttons scroll into view instead of staying below the screen.
    var focusResultWhenFree by remember { mutableStateOf(false) }
    LaunchedEffect(result) {
        if (result == null) return@LaunchedEffect
        if (!seqBusy) runCatching { backFocus.requestFocus() } else focusResultWhenFree = true
    }
    LaunchedEffect(seqBusy) {
        if (!seqBusy && focusResultWhenFree) {
            focusResultWhenFree = false
            runCatching { backFocus.requestFocus() }
        }
    }
    // A Home run drops its compile result when it ends; the buttons that held focus go with it.
    var hadResult by remember { mutableStateOf(result != null) }
    LaunchedEffect(result) {
        val had = hadResult
        hadResult = result != null
        if (had && result == null && !state.running) runCatching { startFocus.requestFocus() }
    }
    // Move focus when a reset started on this visit opens or settles.
    var prevReset by remember { mutableStateOf(state.reset) }
    var resetArmed by remember { mutableStateOf(false) }
    LaunchedEffect(state.reset) {
        val prev = prevReset
        if (prev == state.reset) return@LaunchedEffect
        prevReset = state.reset
        when {
            state.reset == ResetState.Confirming -> {
                resetArmed = true
                runCatching { cancelResetFocus.requestFocus() }
            }
            prev != ResetState.Idle &&
                (state.reset == ResetState.Idle || state.reset == ResetState.Done || state.reset == ResetState.Failed) ->
                if (resetArmed) runCatching {
                    val target = if (state.reset == ResetState.Done ||
                        !showResetButton(state.reset, state.leftAlone)
                    ) startFocus else resetFocus
                    target.requestFocus()
                }
        }
    }

    SsScreen {
        // The scroll clips to the column bounds, which would cut the first and last
        // focusables' 2dp focus ring and focus scale: bleed the column out
        // symmetrically and pad the scroll content by the same amount, so resting
        // edges stay aligned. Width only: a fixed minimum height would make bleed's
        // reported size smaller than the minimum when the content is short, and the
        // layout would then center the content 8dp lower than before.
        val scrollInset = 8.dp
        val leftScroll = rememberScrollState()
        // Two independently scrolling columns: actions on the left, launch-time
        // evidence and the live log on the right.
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
            // On TV, Compose holds each focused control 30% down the column (its pivot scroll),
            // which keeps the app header above the screen's top edge whenever the update card
            // or Mode buttons have focus. Scroll only as far as needed here instead.
            CompositionLocalProvider(LocalBringIntoViewSpec provides MinimalBringIntoView) {
            Column(
                Modifier
                    .weight(1f)
                    .bleed(horizontal = scrollInset, vertical = scrollInset)
                    .verticalScroll(leftScroll)
                    .padding(scrollInset),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AppIcon(app.packageName, icon, SsDimens.Icon + 12.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = SsType.Headline, color = SsColors.TextPrimary)
                        Text("${app.packageName} · ${mode.arg}", style = SsType.Caption, color = SsColors.TextSecondary)
                    }
                }
                val currentUpdate = appUpdate?.forPackage(app.packageName)
                if (currentUpdate != null || availableUpdate != null || sourceUpdate != null) {
                    UpdateAvailableCard(
                        modifier = Modifier.revealHeaderOnFocus(leftScroll, scrollInset),
                        update = availableUpdate,
                        sourceUpdate = sourceUpdate,
                        app = app,
                        updateCandidate = updateCandidate,
                        currentUpdate = currentUpdate,
                        otherUpdateState = appUpdate?.state?.takeIf { currentUpdate == null },
                        onUpdateNow = onUpdateNow,
                        onCancelUpdate = onCancelUpdate,
                    )
                }
                if (!state.running) {
                    Text(stringResource(R.string.compile_mode_label), style = SsType.Caption, color = SsColors.TextSecondary)
                    val options = listOf<Pair<CompileMode?, String>>(
                        null to stringResource(R.string.compile_mode_auto),
                        CompileMode.SPEED to CompileMode.SPEED.arg,
                        CompileMode.SPEED_PROFILE to CompileMode.SPEED_PROFILE.arg,
                    )
                    SsEqualTileRows(
                        itemCount = options.size,
                        columns = 2,
                        modifier = Modifier.revealHeaderOnFocus(leftScroll, scrollInset),
                    ) { index, tileModifier ->
                        val (choice, label) = options[index]
                        val selected = choice == manualOverride
                        SsButton(
                            onClick = {
                                onModeOverrideChange(choice)
                                if (choice != null) onModeChange(choice)
                            },
                            selected = selected,
                            enabled = !seqBusy,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = tileModifier,
                        ) {
                            Text(
                                if (selected) stringResource(R.string.compile_selected, label) else label,
                                style = SsType.Caption,
                            )
                        }
                    }
                    modeReasonLine(manualOverride, autoPick, smartModeOn)?.let { line ->
                        Text(line.resolve(), style = SsType.Caption, color = SsColors.TextSecondary)
                    }
                }

                when {
                    state.running -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SsSpinner(24.dp)
                            Text(
                                stringResource(R.string.compile_compiling_elapsed, formatElapsed(elapsed, AppLanguage.effectiveLocale(LocalContext.current))),
                                style = SsType.Title,
                                color = SsColors.TextPrimary,
                            )
                        }
                        Text(stringResource(R.string.compile_running_note), style = SsType.Body, color = SsColors.TextSecondary)
                    }
                    result == null -> {
                        Text(stringResource(R.string.compile_note), style = SsType.Body, color = SsColors.TextBody)
                        SsButton(
                            stringResource(R.string.compile_start),
                            style = SsButtonStyle.PRIMARY,
                            onClick = { if (pkg != null) vm.startMaybeTimed(pkg, mode, app.label, pinChoice = manualOverride != null) },
                            enabled = pkg != null && !seqBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(startFocus)
                                .bringIntoViewRequester(startInView)
                                .onFocusChanged { startFocused = it.isFocused },
                        )
                        if (pkg != null) KeepToggle(state.kept, pkg, vm, onKeepOptimized, enabled = !seqBusy)
                        ResetSection(state.reset, state.leftAlone, pkg, vm, seqBusy, resetFocus, cancelResetFocus)
                    }
                    state.leftAlone -> SsCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.compile_result_reset_done_title), style = SsType.Title, color = SsColors.TextPrimary)
                            Text(stringResource(R.string.compile_result_reset_body), style = SsType.Body, color = SsColors.TextBody)
                        }
                    }
                    result.success -> SsCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                successHeadline(mode, state.badge).resolve(),
                                style = SsType.Title,
                                color = if (androidChangedFilter(mode, state.badge)) SsColors.TextPrimary else SsColors.Accent,
                            )
                            Text(
                                successDetail(state.durationSeconds, mode, state.badge).resolve(),
                                style = SsType.Body,
                                color = SsColors.TextBody,
                            )
                        }
                    }
                    else -> SsCard(Modifier.fillMaxWidth(), container = SsColors.DangerCardBg, content = SsColors.DangerCardText) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(resultBanner(result.outcome).resolve(), style = SsType.Title, color = SsColors.DangerCardText)
                            Text(stringResource(R.string.compile_failure_see_log), style = SsType.Body, color = SsColors.DangerCardText)
                        }
                    }
                }

                if (result != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SsButton(
                            stringResource(R.string.compile_back_to_apps),
                            onClick = onBack,
                            enabled = !seqBusy,
                            modifier = Modifier.weight(1f).focusRequester(backFocus),
                        )
                        SsButton(
                            stringResource(R.string.compile_again),
                            onClick = { if (pkg != null) vm.startMaybeTimed(pkg, mode, app.label, pinChoice = manualOverride != null) },
                            enabled = pkg != null && !seqBusy,
                            modifier = Modifier.weight(1f).focusRequester(startFocus),
                        )
                    }
                    if (state.offerKeepOptimized && pkg != null) {
                        SsButton(
                            stringResource(R.string.compile_keep_optimized),
                            onClick = { vm.keepOptimized(pkg, onKeepOptimized) },
                            enabled = !seqBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (result.outcome is CompileOutcome.ConnectionLost) {
                        SsButton(
                            stringResource(R.string.compile_check_helper),
                            onClick = onCheckHelper,
                            enabled = !seqBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val inlineReset = pkg != null && state.reset == ResetState.Idle && showResetButton(state.reset, state.leftAlone)
                    if (inlineReset) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SsButton(
                                stringResource(if (showLog) R.string.compile_hide_log else R.string.compile_show_log),
                                onClick = { showLog = !showLog },
                                enabled = !seqBusy,
                                modifier = Modifier.weight(1f),
                            )
                            SsButton(
                                stringResource(R.string.compile_reset),
                                onClick = vm::askReset,
                                enabled = !seqBusy,
                                modifier = Modifier.weight(1f).focusRequester(resetFocus),
                            )
                        }
                    } else {
                        SsButton(
                            stringResource(if (showLog) R.string.compile_hide_log else R.string.compile_show_log),
                            onClick = { showLog = !showLog },
                            enabled = !seqBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (state.reset != ResetState.Idle) {
                            ResetSection(state.reset, state.leftAlone, pkg, vm, seqBusy, resetFocus, cancelResetFocus)
                        }
                    }
                }
            }
            }
            Column(
                Modifier
                    .weight(1f)
                    .bleed(horizontal = scrollInset, vertical = scrollInset)
                    .verticalScroll(rememberScrollState())
                    .padding(scrollInset),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CompileStateSection(
                    state = state.compileState,
                    readAtMs = state.stateReadAtMs,
                    reading = state.stateReading,
                    debuggable = app.isDebuggable,
                    history = appHistory,
                    enabled = !seqBusy && !state.running,
                    onRefresh = { if (pkg != null) vm.refreshState(pkg) },
                    onClearHistory = onClearHistory,
                )
                if (launch.launchable || launch.stored != null) {
                    LaunchTimeSection(
                        launch = launch,
                        onCheckedChange = vm::setLaunchChecked,
                        onMeasure = { if (pkg != null) vm.measure(pkg, app.label) },
                        share = share,
                        onShare = vm::onShare,
                        onSendShare = vm::onSendShare,
                        onCancelShare = vm::onCancelShare,
                        noGainNote = noGainNote(launch.stored, launch.stale, state.leftAlone, state.badge),
                        focusMeasureAfterBusy = !focusResultWhenFree,
                    )
                }
                if (home.visible) {
                    HomeCompileSection(
                        home = home,
                        onTrySpeed = { if (pkg != null) vm.trySpeed(pkg, app.label) },
                        focusTryAfterBusy = !focusResultWhenFree,
                    )
                }
                if (state.running || (result != null && showLog)) {
                    LogView(state.log, Modifier.height(200.dp).focusRequester(logFocus))
                }
            }
            }
        }
    }
}

/** Compose's standard bring-into-view: scroll only as far as needed to show the focused control. */
private val MinimalBringIntoView = object : BringIntoViewSpec {}

/** True when a group ending [groupBottomPx] into the scroll content fits a [viewportPx] viewport. */
internal fun revealsHeader(groupBottomPx: Int, viewportPx: Int): Boolean =
    viewportPx > 0 && groupBottomPx <= viewportPx

/**
 * The app header above the left column has nothing to focus, so once the column scrolls past
 * it, moving focus back up can never bring it back: the top of the screen stays cut off. When
 * focus enters this group, scroll the column back to the top, but only while the whole group
 * still fits on screen there, so the focused control stays visible. [inset] is the column's
 * top padding inside the scroll.
 */
@Composable
private fun Modifier.revealHeaderOnFocus(scroll: ScrollState, inset: androidx.compose.ui.unit.Dp): Modifier {
    val scope = rememberCoroutineScope()
    val insetPx = with(LocalDensity.current) { inset.roundToPx() }
    var bottom by remember { mutableIntStateOf(Int.MAX_VALUE) }
    return this
        .onPlaced { bottom = it.positionInParent().y.roundToInt() + it.size.height + insetPx }
        .onFocusChanged { focus ->
            if (!focus.hasFocus || scroll.value == 0 || !revealsHeader(bottom, scroll.viewportSize)) return@onFocusChanged
            scope.launch {
                // Above the focus system's own bring-into-view, so it can't stop part way.
                runCatching {
                    scroll.scroll(MutatePriority.UserInput) {
                        var moved = 0f
                        val distance = -scroll.value.toFloat()
                        animate(0f, distance) { value, _ -> moved += scrollBy(value - moved) }
                    }
                }
            }
        }
}

/** "12 MB", "12.5 MB": the update download size in whole or one-decimal megabytes. */
fun formatUpdateSize(size: Long): UiText {
    val tenths = ((size / 1_048_576.0) * 10).roundToInt()
    val number = if (tenths % 10 == 0) UiText.Integer((tenths / 10).toLong()) else UiText.Decimal(tenths / 10.0, 1)
    return uiText(R.string.tools_bytes_mb, number)
}

/** The host of an update URL ("f-droid.org"), or the URL itself when it has none. */
fun updateHost(url: String): String =
    runCatching { java.net.URI(url).host?.takeIf { it.isNotBlank() } }.getOrNull()
        ?: url.substringAfter("https://").substringBefore('/')

/** Update summary line with LTR-isolated size number and host name. */
fun updateSummaryText(size: Long, url: String): UiText =
    uiText(R.string.compile_update_summary, formatUpdateSize(size), UiText.Ltr(updateHost(url)))

/** Update completion line with LTR-isolated version name, or version-free for a file link (""). */
fun updateDoneText(versionName: String): UiText =
    if (versionName.isBlank()) UiText.Res(R.string.update_done_file)
    else uiText(R.string.compile_update_done, UiText.Ltr(versionName))

/** Card heading: a direct file link has no version, so it gets its own heading. */
fun updateCardHeading(fileLink: Boolean): UiText =
    if (fileLink) UiText.Res(R.string.update_heading_file)
    else UiText.Res(R.string.compile_update_available)

internal enum class UpdateFocus { BUTTON, PROGRESS, RETRY, DONE }

/** True while an update owns the attempt: downloading, checking, installing or awaiting the prompt. */
internal fun updateRunning(state: AppUpdateUiState): Boolean = when (state) {
    is AppUpdateUiState.Downloading, AppUpdateUiState.Checking,
    AppUpdateUiState.Installing, AppUpdateUiState.AwaitingConfirmation,
    is AppUpdateUiState.ReadyToConfirm -> true
    else -> false
}

/** Cancel is offered only while downloading or waiting for the TV's install prompt. */
internal fun updateCancellable(state: AppUpdateUiState): Boolean = when (state) {
    is AppUpdateUiState.Downloading, AppUpdateUiState.AwaitingConfirmation -> true
    else -> false
}

/**
 * Where focus goes for [state]. Idle focuses the Update now button only when an update was
 * running just before ([wasRunning]), so opening the screen still focuses Start compile first.
 */
internal fun updateFocusTarget(wasRunning: Boolean, state: AppUpdateUiState): UpdateFocus? = when (state) {
    AppUpdateUiState.Idle -> if (wasRunning) UpdateFocus.BUTTON else null
    is AppUpdateUiState.Failed -> UpdateFocus.RETRY
    is AppUpdateUiState.Done -> UpdateFocus.DONE
    else -> UpdateFocus.PROGRESS
}

/**
 * Update notice above the launch-time card: what is out, what is installed,
 * where to get it (phone QR plus a link to type on this TV). When a variant
 * fits this TV, one Update now button downloads, checks and installs it;
 * otherwise the card stays QR-only and nothing is downloaded. A source update
 * takes the card instead of the curated one: versioned sources show the same
 * title, a file link shows its own title and button, and a release with more
 * than one file asks for a file filter instead of offering a button.
 */
@Composable
private fun UpdateAvailableCard(
    modifier: Modifier,
    update: AvailableUpdate?,
    sourceUpdate: SourceUpdate?,
    app: AppEntry,
    updateCandidate: UpdateCandidate?,
    currentUpdate: AppUpdateProgress?,
    otherUpdateState: AppUpdateUiState?,
    onUpdateNow: (AppUpdateRequest) -> Unit,
    onCancelUpdate: () -> Unit,
) {
    val installedVersion = app.versionName ?: stringResource(R.string.compile_update_version_unknown)
    val currentRequest = currentUpdate?.request
    val fileLink = currentRequest?.fileLink ?: (sourceUpdate?.kind == SourceKind.DIRECT_URL)
    val sourceLabel = if (currentRequest != null) {
        currentRequest.sourceLabel
    } else {
        sourceUpdate?.let { uiText(R.string.update_source_host, UiText.Ltr(it.host)) }
            ?: updateSourceLine(update?.source)
    }
    val versionName = currentRequest?.versionName ?: update?.versionName ?: sourceUpdate?.versionName.orEmpty()
    val link = if (currentRequest != null) currentRequest.pageLink else update?.link
    val request = currentRequest ?: updateCandidate?.let {
        AppUpdateRequest(
            pkg = app.packageName,
            candidate = it,
            versionName = if (fileLink) "" else versionName.ifBlank { installedVersion },
            sourceLabel = sourceLabel,
            fileLink = fileLink,
            pageLink = link,
            sourceId = sourceUpdate?.sourceId,
        )
    }
    val elsewhereRunning = when (otherUpdateState) {
        is AppUpdateUiState.Downloading, AppUpdateUiState.Checking,
        AppUpdateUiState.Installing, AppUpdateUiState.AwaitingConfirmation,
        is AppUpdateUiState.ReadyToConfirm -> true
        else -> false
    }
    SsCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Once the update is in, "is out. You have <old>" is no longer true; the done line says what happened.
            val updated = currentUpdate?.state is AppUpdateUiState.Done
            if (!updated) {
                Text(updateCardHeading(fileLink).resolve(), style = SsType.Title, color = SsColors.TextPrimary)
                if (fileLink || (currentRequest == null && sourceUpdate != null && versionName.isBlank())) {
                    Text(
                        stringResource(R.string.update_card_title_file),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                } else {
                    Text(
                        updateCardTitle(
                            (if (currentRequest == null) update?.name else null) ?: app.label,
                            versionName,
                            installedVersion,
                        ).resolve(),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            }
            sourceLabel?.let { Text(it.resolve(), style = SsType.Body, color = SsColors.TextBody) }
            if (elsewhereRunning) {
                Text(
                    stringResource(R.string.compile_update_elsewhere_running),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
            } else if (currentRequest == null && sourceUpdate?.needsFilter == true) {
                Text(
                    stringResource(R.string.update_needs_filter),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
            } else if (request != null) {
                val label = if (fileLink) {
                    stringResource(R.string.update_check_and_update)
                } else {
                    stringResource(R.string.compile_update_now)
                }
                UpdateNowSection(
                    request.candidate,
                    currentUpdate?.state ?: AppUpdateUiState.Idle,
                    { onUpdateNow(request) },
                    label,
                    onCancelUpdate,
                )
            }
            if (!link.isNullOrBlank()) {
                Image(
                    rememberQrBitmap(link),
                    contentDescription = stringResource(R.string.compile_update_qr_cd, link),
                    modifier = Modifier.size(160.dp),
                )
                Text(link, style = SsType.Body, color = SsColors.TextBody)
                Text(
                    stringResource(R.string.compile_update_scan_or_type),
                    style = SsType.Caption,
                    color = SsColors.TextSecondary,
                )
            }
        }
    }
}

/**
 * The one-press update: a caveat plus the update button above the QR, then progress
 * while it runs. Cancel shows while downloading or waiting for the TV's install prompt,
 * and Update now takes focus again when an update returns to Idle; opening the screen
 * still focuses Start compile first, since no update has run yet on this visit. Every
 * control stays reachable by D-pad like the rest. Pressing it removes the focused button,
 * so the progress line is focusable and takes focus instead; Try again takes focus on
 * failure, the done line on success.
 */
@Composable
private fun UpdateNowSection(
    candidate: UpdateCandidate,
    updateState: AppUpdateUiState,
    onUpdateNow: () -> Unit,
    buttonLabel: String,
    onCancelUpdate: () -> Unit,
) {
    val progressFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val doneFocus = remember { FocusRequester() }
    val buttonFocus = remember { FocusRequester() }
    var wasRunning by remember { mutableStateOf(false) }
    val running = updateRunning(updateState)
    val cancellable = updateCancellable(updateState)
    val target = updateFocusTarget(wasRunning, updateState)
    LaunchedEffect(target, cancellable) {
        val requester = when (target) {
            UpdateFocus.BUTTON -> buttonFocus
            UpdateFocus.PROGRESS -> progressFocus
            UpdateFocus.RETRY -> retryFocus
            UpdateFocus.DONE -> doneFocus
            null -> null
        }
        if (requester != null) runCatching { requester.requestFocus() }
    }
    LaunchedEffect(running) { wasRunning = running }
    when (updateState) {
        is AppUpdateUiState.Idle -> {
            candidate.size?.let {
                Text(
                    updateSummaryText(it, candidate.url).resolve(),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
            }
            SsButton(buttonLabel, onClick = onUpdateNow, modifier = Modifier.focusRequester(buttonFocus))
        }
        is AppUpdateUiState.Downloading, AppUpdateUiState.Checking,
        AppUpdateUiState.Installing, AppUpdateUiState.AwaitingConfirmation,
        is AppUpdateUiState.ReadyToConfirm -> {
            UpdateLine(progressFocus) {
                when (updateState) {
                    is AppUpdateUiState.ReadyToConfirm -> Unit // Confirm screen is a later task.
                    is AppUpdateUiState.Downloading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SsSpinner(24.dp)
                        Text(
                            stringResource(R.string.compile_update_downloading, updateState.percent),
                            style = SsType.Title,
                            color = SsColors.TextPrimary,
                        )
                    }
                    AppUpdateUiState.Checking -> Text(
                        stringResource(R.string.compile_update_checking),
                        style = SsType.Title,
                        color = SsColors.TextPrimary,
                    )
                    AppUpdateUiState.Installing -> Text(
                        stringResource(R.string.compile_update_installing),
                        style = SsType.Title,
                        color = SsColors.TextPrimary,
                    )
                    AppUpdateUiState.AwaitingConfirmation -> Text(
                        stringResource(R.string.compile_update_confirm),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            }
            if (cancellable) {
                if (updateState is AppUpdateUiState.AwaitingConfirmation) {
                    Text(
                        stringResource(R.string.compile_update_cancel_note),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
                SsButton(stringResource(R.string.compile_update_cancel), onClick = onCancelUpdate)
            }
        }
        is AppUpdateUiState.Done -> {
            UpdateLine(doneFocus) {
                Text(
                    updateDoneText(updateState.versionName).resolve(),
                    style = SsType.Title,
                    color = SsColors.Accent,
                )
            }
        }
        is AppUpdateUiState.Failed -> {
            Text(updateState.reason.resolve(), style = SsType.Body, color = SsColors.TextBody)
            SsButton(
                stringResource(R.string.compile_update_try_again),
                onClick = onUpdateNow,
                modifier = Modifier.focusRequester(retryFocus),
            )
        }
    }
}

/** A focusable progress or result line in the update card, padded like the other rows. */
@Composable
private fun UpdateLine(focus: FocusRequester, content: @Composable () -> Unit) {
    SsRow(onClick = {}, modifier = Modifier.fillMaxWidth().focusRequester(focus)) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) { content() }
    }
}

@Composable
private fun KeepToggle(kept: Boolean, pkg: PackageName, vm: CompileViewModel, onKept: () -> Unit, enabled: Boolean = true) {
    if (kept) {
        SsButton(
            stringResource(R.string.compile_kept_optimized),
            onClick = { vm.stopKeeping(pkg) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        SsButton(
            stringResource(R.string.compile_keep_optimized),
            onClick = { vm.keepOptimized(pkg, onKept) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Shows Reset for an eligible app or to retry a failed reset. */
internal fun showResetButton(reset: ResetState, leftAlone: Boolean): Boolean = when (reset) {
    ResetState.Idle -> !leftAlone
    ResetState.Failed -> true
    ResetState.Done, ResetState.Confirming, ResetState.Running -> false
}

/**
 * The reset control: one button at rest, a confirm view while asking or settling.
 * Focus moves are driven by the screen's LaunchedEffect on state.reset through the two
 * requesters passed in; this composable only attaches them to whichever buttons it draws.
 */
@Composable
private fun ResetSection(
    reset: ResetState,
    leftAlone: Boolean,
    pkg: PackageName?,
    vm: CompileViewModel,
    seqBusy: Boolean,
    resetFocus: FocusRequester,
    cancelResetFocus: FocusRequester,
) {
    if (pkg == null) return
    if (reset == ResetState.Idle) {
        if (!showResetButton(reset, leftAlone)) return
        SsButton(
            stringResource(R.string.compile_reset),
            onClick = vm::askReset,
            enabled = !seqBusy,
            modifier = Modifier.fillMaxWidth().focusRequester(resetFocus),
        )
        return
    }
    // Keep the outcome visible and offer a retry if the reset failed.
    if (reset == ResetState.Done || reset == ResetState.Failed) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (reset == ResetState.Done) {
                Text(stringResource(R.string.compile_reset_done), style = SsType.Body, color = SsColors.TextBody)
            } else {
                Text(stringResource(R.string.compile_reset_failed), style = SsType.Body, color = SsColors.DangerCardText)
            }
            if (showResetButton(reset, leftAlone)) {
                SsButton(
                    stringResource(R.string.compile_reset),
                    onClick = vm::askReset,
                    enabled = !seqBusy,
                    modifier = Modifier.fillMaxWidth().focusRequester(resetFocus),
                )
            }
        }
        return
    }
    val running = reset == ResetState.Running
    SsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.compile_reset_confirm), style = SsType.Title, color = SsColors.TextPrimary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(R.string.compile_reset),
                    style = SsButtonStyle.DANGER,
                    onClick = { vm.confirmReset(pkg) },
                    enabled = !running && !seqBusy,
                    modifier = Modifier.weight(1f).focusRequester(resetFocus),
                )
                SsButton(
                    stringResource(R.string.compile_reset_cancel),
                    onClick = vm::cancelReset,
                    enabled = !running && !seqBusy,
                    modifier = Modifier.weight(1f).focusRequester(cancelResetFocus),
                )
            }
        }
    }
}

@Composable
private fun LogView(log: List<String>, modifier: Modifier) {
    val listState = rememberLazyListState()
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.hasFocus }
            .background(if (focused) SsColors.Raised else SsColors.Surface, CardShape)
            .border(BorderStroke(SsDimens.FocusRing, if (focused) SsColors.Accent else SsColors.Surface), CardShape)
            .focusable()
            .padding(16.dp),
    ) {
        itemsIndexed(log) { _, line ->
            Text(line, style = SsType.Caption.copy(fontFamily = FontFamily.Monospace), color = SsColors.TextBody)
        }
    }
}
