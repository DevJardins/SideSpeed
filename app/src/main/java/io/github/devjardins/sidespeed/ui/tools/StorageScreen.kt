package io.github.devjardins.sidespeed.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.storage.AppSizeSource
import io.github.devjardins.sidespeed.storage.CleanCall
import io.github.devjardins.sidespeed.storage.STORAGE_STATS_MIN_SDK
import io.github.devjardins.sidespeed.storage.SizeTier
import io.github.devjardins.sidespeed.storage.StorageFilter
import io.github.devjardins.sidespeed.storage.StorageLoad
import io.github.devjardins.sidespeed.storage.StorageResumeLoads
import io.github.devjardins.sidespeed.storage.StorageRow
import io.github.devjardins.sidespeed.storage.cleanCallFailure
import io.github.devjardins.sidespeed.storage.cleanCallResult
import io.github.devjardins.sidespeed.storage.sizeTier
import io.github.devjardins.sidespeed.storage.storageLoadOutcome
import io.github.devjardins.sidespeed.storage.storageRows
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.tools.Cleanup
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.StorageInfo
import io.github.devjardins.sidespeed.tools.formatBytes
import io.github.devjardins.sidespeed.tools.skipText
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsEqualTileRows
import io.github.devjardins.sidespeed.ui.theme.SsMeterBar
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun StorageFilter.label(): Int = when (this) {
    StorageFilter.ALL -> R.string.apps_filter_all
    StorageFilter.SIDELOADED -> R.string.apps_filter_sideloaded
    StorageFilter.KEPT -> R.string.storage_filter_kept
}

/** What the Clean up now area shows. */
private sealed interface CleanStep {
    data object Idle : CleanStep
    data object Confirming : CleanStep
    data object Running : CleanStep
    data class Done(val line: UiText) : CleanStep
}

/**
 * Storage insights: free space, then every app's size, largest first. Sizes come from Android
 * with no helper: data and cache need usage access, which the person grants in the TV's
 * settings ([AppSizeSource.usageAccessPageExists]); without it only APK sizes show and the
 * other columns read "—". Clean up now is Tools' own [Cleanup], behind a confirm step.
 */
@Composable
fun StorageScreen(
    apps: suspend () -> List<AppEntry>,
    ticked: Flow<Set<String>>,
    sizes: AppSizeSource,
    deviceInfo: DeviceInfo,
    cleanup: Cleanup,
    cleanScope: CoroutineScope,
    sdk: Int,
    openUsageAccess: () -> Boolean,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val tickedSet by ticked.collectAsState(initial = emptySet())
    var filter by remember { mutableStateOf(StorageFilter.ALL) }
    var storage by remember { mutableStateOf<StorageInfo?>(null) }
    var tier by remember { mutableStateOf<SizeTier?>(null) }
    var pageExists by remember { mutableStateOf(true) }
    var openFailed by remember { mutableStateOf(false) }
    var rowsLoad by remember { mutableStateOf<StorageLoad>(StorageLoad.Loading) }
    var clean by remember { mutableStateOf<CleanStep>(CleanStep.Idle) }
    // True while this screen's own cleanup job is still publishing its result.
    var reportingClean by remember { mutableStateOf(false) }
    var sawCleanupRunning by remember { mutableStateOf(false) }
    val cleaning by cleanup.running.collectAsState()
    // Bumped on a later resume (back from the usage access page) and after a cleanup.
    var reload by remember { mutableIntStateOf(0) }
    // Plain holder so a load can see a newer reload after it resumes. Compose state
    // captured by LaunchedEffect would stay at the value from when that load started.
    val latestReload = remember { intArrayOf(0) }
    latestReload[0] = reload
    val resumes = remember { StorageResumeLoads() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            // Adding the observer delivers the current ON_RESUME. That one is the open.
            if (event == Lifecycle.Event.ON_RESUME && resumes.onResume()) reload++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(reload) {
        val generation = reload
        try {
            val storageInfo = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage() }.getOrNull() }
            val granted = withContext(Dispatchers.IO) { runCatching { sizes.usageAccessGranted() }.getOrDefault(false) }
            val page = withContext(Dispatchers.IO) { runCatching { sizes.usageAccessPageExists() }.getOrDefault(false) }
            val t = sizeTier(sdk, granted)
            val list = withContext(Dispatchers.IO) { apps() }
            val read = withContext(Dispatchers.IO) { sizes.sizes(list.map { it.packageName }, t) }
            val outcome = storageLoadOutcome(generation, latestReload[0], failed = false, apps = list, sizes = read)
                ?: return@LaunchedEffect
            storage = storageInfo
            tier = t
            pageExists = page
            rowsLoad = outcome
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            val outcome = storageLoadOutcome(generation, latestReload[0], failed = true) ?: return@LaunchedEffect
            rowsLoad = outcome
        }
    }
    LaunchedEffect(cleaning) {
        if (cleaning) {
            sawCleanupRunning = true
            if (clean == CleanStep.Idle) clean = CleanStep.Running
        } else if (sawCleanupRunning && !reportingClean && clean == CleanStep.Running) {
            // Opened while a cleanup was already running, and it has finished.
            sawCleanupRunning = false
            clean = CleanStep.Idle
            reload++
        }
    }
    val filterFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val cleanFocus = remember { FocusRequester() }
    val enableFocus = remember { EnableFocusLatch() }
    val showEnable = tier == SizeTier.APK_ONLY && sdk >= STORAGE_STATS_MIN_SDK && pageExists
    enableFocus.shown = showEnable
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { filterFocus.requestFocus() }
    }
    // The first Idle is the open: the selected filter takes focus. Later steps
    // put focus back on the control that is now on screen.
    var cleanStepSeen by remember { mutableStateOf(false) }
    LaunchedEffect(clean) {
        if (!cleanStepSeen) {
            cleanStepSeen = true
            return@LaunchedEffect
        }
        when (clean) {
            CleanStep.Confirming -> runCatching { cancelFocus.requestFocus() }
            CleanStep.Idle, CleanStep.Running, is CleanStep.Done -> runCatching { cleanFocus.requestFocus() }
        }
    }
    LaunchedEffect(showEnable) {
        if (!showEnable && enableFocus.focused) {
            enableFocus.focused = false
            runCatching { filterFocus.requestFocus() }
        }
    }

    SsScreen {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.storage_title), style = SsType.Headline, color = SsColors.TextPrimary)
            Text(
                storage?.let { uiText(R.string.tools_space_free_of, formatBytes(it.freeBytes), formatBytes(it.totalBytes)).resolve() }
                    ?: stringResource(R.string.tools_space_loading),
                style = SsType.Body.tabular(),
                color = SsColors.TextSecondary,
            )
            storage?.let { SsMeterBar(fraction = freeFraction(it.freeBytes, it.totalBytes), tone = storageFreeTone(it.freeBytes, it.totalBytes)) }
            when (tier) {
                null -> Unit
                SizeTier.FULL -> {
                    Caption(stringResource(R.string.storage_source_full))
                    Caption(stringResource(R.string.storage_usage_access_off))
                }
                SizeTier.APK_ONLY -> when {
                    sdk < STORAGE_STATS_MIN_SDK -> {
                        Caption(stringResource(R.string.storage_source_old))
                        Caption(stringResource(R.string.storage_source_apk_builtin))
                    }
                    !pageExists -> {
                        Caption(stringResource(R.string.storage_no_access_page))
                        Caption(stringResource(R.string.storage_source_apk_builtin))
                    }
                    else -> {
                        Caption(stringResource(R.string.storage_source_apk))
                        Caption(stringResource(R.string.storage_source_apk_builtin))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            SsButton(
                                stringResource(R.string.storage_enable),
                                onClick = { openFailed = !openUsageAccess() },
                                modifier = Modifier.onFocusChanged { enableFocus.onFocusChanged(it.isFocused) },
                            )
                            Caption(
                                stringResource(if (openFailed) R.string.storage_enable_failed else R.string.storage_enable_hint),
                                Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            CleanArea(
                step = clean,
                cleanFocus = cleanFocus,
                cancelFocus = cancelFocus,
                onAsk = { if (clean !is CleanStep.Running) clean = CleanStep.Confirming },
                onCancel = { clean = CleanStep.Idle },
                onConfirm = {
                    reportingClean = true
                    clean = CleanStep.Running
                    cleanScope.launch {
                        try {
                            val before = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage().freeBytes }.getOrNull() }
                            val call = try {
                                cleanCallResult(cleanup.tryCleanNow())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                cleanCallFailure(e)
                            }
                            val after = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage().freeBytes }.getOrNull() }
                            clean = CleanStep.Done(cleanLine(call, before, after))
                            reload++
                        } finally {
                            reportingClean = false
                        }
                    }
                },
            )
            val filters = StorageFilter.entries
            SsEqualTileRows(itemCount = filters.size, columns = 3, horizontalSpacing = 8.dp) { index, tileModifier ->
                val f = filters[index]
                SsButton(
                    onClick = { filter = f },
                    selected = f == filter,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = tileModifier.then(if (f == filter) Modifier.focusRequester(filterFocus) else Modifier),
                ) {
                    Text(stringResource(f.label()), style = SsType.Body)
                }
            }
            val rows = remember(rowsLoad, filter, tickedSet) {
                val load = rowsLoad
                if (load is StorageLoad.Loaded) storageRows(load.apps, load.sizes, filter, tickedSet) else null
            }
            when {
                rowsLoad is StorageLoad.Failed -> Caption(stringResource(R.string.storage_load_failed))
                rows == null -> Caption(stringResource(R.string.storage_loading))
                rows.isEmpty() -> Caption(stringResource(R.string.storage_empty))
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
                ) {
                    items(rows, key = { it.app.packageName }) { row -> SizeRow(row) }
                }
            }
        }
    }
}

/**
 * Focus on the Enable storage insights button. [shown] is updated during composition,
 * before a removed button reports that it lost focus, so that disposal does not
 * clear [focused].
 */
private class EnableFocusLatch {
    var shown: Boolean = false
    var focused: Boolean = false

    fun onFocusChanged(isFocused: Boolean) {
        if (isFocused || shown) focused = isFocused
    }
}

private fun cleanLine(call: CleanCall<CleanupRecord>, before: Long?, after: Long?): UiText = when (call) {
    CleanCall.Busy -> UiText.Res(R.string.storage_clean_busy)
    CleanCall.Failed -> UiText.Res(R.string.storage_clean_failed)
    is CleanCall.Finished -> {
        val record = call.value
        when {
            record.skipText() != null -> record.skipText()!!
            before != null && after != null ->
                uiText(R.string.storage_clean_result, formatBytes(before), formatBytes(after))
            else -> UiText.Res(R.string.storage_clean_unmeasured)
        }
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text, style = SsType.Caption, color = SsColors.TextSecondary, modifier = modifier)
}

@Composable
private fun CleanArea(
    step: CleanStep,
    cleanFocus: FocusRequester,
    cancelFocus: FocusRequester,
    onAsk: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    when (step) {
        CleanStep.Confirming -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.storage_clean_confirm_title), style = SsType.Body, color = SsColors.TextPrimary)
            Caption(stringResource(R.string.storage_clean_confirm_body))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(R.string.storage_clean_confirm_yes),
                    style = SsButtonStyle.PRIMARY,
                    onClick = onConfirm,
                )
                SsButton(
                    stringResource(R.string.tools_cancel),
                    onClick = onCancel,
                    modifier = Modifier.focusRequester(cancelFocus),
                )
            }
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // Never disabled while running: extra presses are ignored and focus stays on the button.
            SsButton(
                stringResource(if (step == CleanStep.Running) R.string.tools_space_cleaning else R.string.tools_space_clean_now),
                onClick = onAsk,
                modifier = Modifier.focusRequester(cleanFocus),
            )
            when (step) {
                CleanStep.Running -> Caption(stringResource(R.string.storage_clean_running), Modifier.weight(1f))
                is CleanStep.Done -> Text(
                    step.line.resolve(),
                    style = SsType.Caption.tabular(),
                    color = SsColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun SizeRow(row: StorageRow) {
    val unknown = stringResource(R.string.storage_unknown)
    val app = row.size.appBytes?.let { formatBytes(it).resolve() } ?: unknown
    val data = row.size.dataBytes?.let { formatBytes(it).resolve() } ?: unknown
    val cache = row.size.cacheBytes?.let { formatBytes(it).resolve() } ?: unknown
    // Focusable so the D-pad can scroll the list; it has no action of its own.
    SsRow(onClick = {}, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.app.label, style = SsType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(row.app.packageName, style = SsType.Caption, color = SsColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SizeCell(stringResource(R.string.storage_col_app, app))
            SizeCell(stringResource(R.string.storage_col_data, data))
            SizeCell(stringResource(R.string.storage_col_cache, cache))
        }
    }
}

@Composable
private fun SizeCell(text: String) {
    Text(text, style = SsType.Caption.tabular(), color = SsColors.TextBody, maxLines = 1, modifier = Modifier.width(130.dp))
}
