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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import io.github.devjardins.sidespeed.storage.STORAGE_STATS_MIN_SDK
import io.github.devjardins.sidespeed.storage.SizeTier
import io.github.devjardins.sidespeed.storage.StorageFilter
import io.github.devjardins.sidespeed.storage.StorageRow
import io.github.devjardins.sidespeed.storage.sizeTier
import io.github.devjardins.sidespeed.storage.storageRows
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.tools.Cleanup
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun StorageFilter.label(): Int = when (this) {
    StorageFilter.ALL -> R.string.apps_filter_all
    StorageFilter.SIDELOADED -> R.string.apps_filter_sideloaded
    StorageFilter.SELECTED -> R.string.storage_filter_selected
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
    sdk: Int,
    openUsageAccess: () -> Boolean,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val tickedSet by ticked.collectAsState(initial = emptySet())
    var filter by remember { mutableStateOf(StorageFilter.ALL) }
    var storage by remember { mutableStateOf<StorageInfo?>(null) }
    var tier by remember { mutableStateOf<SizeTier?>(null) }
    var pageExists by remember { mutableStateOf(true) }
    var openFailed by remember { mutableStateOf(false) }
    var rowsSource by remember { mutableStateOf<Pair<List<AppEntry>, Map<String, io.github.devjardins.sidespeed.storage.AppSize>>?>(null) }
    var clean by remember { mutableStateOf<CleanStep>(CleanStep.Idle) }
    // Bumped on resume (back from the usage access page) and after a cleanup: read everything again.
    var reload by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) reload++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(reload) {
        withContext(Dispatchers.IO) {
            storage = runCatching { deviceInfo.storage() }.getOrNull()
            val t = sizeTier(sdk, runCatching { sizes.usageAccessGranted() }.getOrDefault(false))
            pageExists = runCatching { sizes.usageAccessPageExists() }.getOrDefault(false)
            val list = runCatching { apps() }.getOrDefault(emptyList())
            val read = runCatching { sizes.sizes(list.map { it.packageName }, t) }.getOrDefault(emptyMap())
            tier = t
            rowsSource = list to read
        }
    }
    val filterFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val cleanFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { filterFocus.requestFocus() }
    }
    LaunchedEffect(clean) {
        when (clean) {
            CleanStep.Confirming -> runCatching { cancelFocus.requestFocus() }
            is CleanStep.Done -> runCatching { cleanFocus.requestFocus() }
            else -> Unit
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
                SizeTier.FULL -> Caption(stringResource(R.string.storage_source_full))
                SizeTier.APK_ONLY -> when {
                    sdk < STORAGE_STATS_MIN_SDK -> Caption(stringResource(R.string.storage_source_old))
                    !pageExists -> Caption(stringResource(R.string.storage_no_access_page))
                    else -> {
                        Caption(stringResource(R.string.storage_source_apk))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            SsButton(
                                stringResource(R.string.storage_enable),
                                onClick = { openFailed = !openUsageAccess() },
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
                    clean = CleanStep.Running
                    scope.launch {
                        val before = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage().freeBytes }.getOrNull() }
                        val record = runCatching { cleanup.tryCleanNow() }.getOrNull()
                        val after = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage().freeBytes }.getOrNull() }
                        val line = when {
                            record == null -> UiText.Res(R.string.storage_clean_busy)
                            record.skipText() != null -> record.skipText()!!
                            before != null && after != null ->
                                uiText(R.string.storage_clean_result, formatBytes(before), formatBytes(after))
                            else -> UiText.Res(R.string.storage_clean_unmeasured)
                        }
                        clean = CleanStep.Done(line)
                        reload++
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
            val source = rowsSource
            val rows = remember(source, filter, tickedSet) {
                source?.let { (list, read) -> storageRows(list, read, filter, tickedSet) }
            }
            when {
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
