package io.github.devjardins.sidespeed.ui.apps

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.IconSource
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.history.costFor
import io.github.devjardins.sidespeed.ui.compile.compileCostText
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.MaintenanceState
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsEqualTileRows
import io.github.devjardins.sidespeed.ui.theme.SsIcon
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSignalBadge
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.signalAccent
import io.github.devjardins.sidespeed.ui.theme.tabular
import io.github.devjardins.sidespeed.sources.SourceUpdate
import io.github.devjardins.sidespeed.sources.badgeWorthy
import io.github.devjardins.sidespeed.updates.UpdateEntry
import io.github.devjardins.sidespeed.updates.updateFor
import io.github.devjardins.sidespeed.updates.updatePillLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import java.text.DateFormat
import java.util.Date

/** One width for every keep box, so the app rows line up whatever the box shows. */
private val KeepBoxWidth = 88.dp

@Composable
fun AppsScreen(
    vm: AppsViewModel,
    lastCompilesFlow: Flow<Map<String, LastCompile>>,
    icon: IconSource,
    maintenance: StateFlow<MaintenanceState>,
    autoOptimizeMode: Flow<AutoOptimizeMode>,
    maintained: Flow<Set<String>>,
    onToggleKeep: (String, Boolean) -> Unit,
    onSelect: (AppEntry, CompileMode) -> Unit,
    onBack: () -> Unit,
    filterName: String = AppsFilter.ALL.name,
    onFilterChange: (String) -> Unit = {},
    // The package opened from this screen: on return from Compile the list scrolls
    // to it and its row takes focus. Null on the first open, so the filter does.
    returnToPackage: String? = null,
    appUpdates: Flow<Map<String, UpdateEntry>> = emptyFlow(),
    sourceUpdates: Flow<Map<String, SourceUpdate>> = emptyFlow(),
    onOpenAutoOptimize: () -> Unit = {},
    embedded: Boolean = false,
    compileRecords: Flow<List<OpRecord>> = emptyFlow(),
) {
    val records by compileRecords.collectAsState(initial = emptyList())
    val state by vm.state.collectAsState()
    // One DataStore collection for every row, instead of one Flow per row.
    val lastCompiles by lastCompilesFlow.collectAsState(initial = emptyMap())
    val catalog by appUpdates.collectAsState(initial = emptyMap())
    val sourced by sourceUpdates.collectAsState(initial = emptyMap())
    val maintenanceState by maintenance.collectAsState()
    val optimizeMode: AutoOptimizeMode? by autoOptimizeMode.collectAsState(initial = null)
    val ticked by maintained.collectAsState(initial = emptySet())
    LaunchedEffect(Unit) { vm.load() }
    // The filter lives in MainActivity (saved by name) so it survives the Compile
    // screen; fall back to ALL for a name this build no longer has (e.g. a state
    // bundle written by 0.6 with "HISTORY"), so a stale restore can never crash
    // on a removed entry.
    val filter = filterFromSaved(filterName)
    // A short note under the filter row, e.g. when a locked box is pressed.
    var lockedNote by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(lockedNote) {
        if (lockedNote != null) {
            delay(4000)
            lockedNote = null
        }
    }
    // Give the D-pad a starting point: the row opened last takes focus when coming
    // back from Compile, otherwise the active filter does (first open included).
    val filterFocus = remember { FocusRequester() }
    val rowFocusers = remember { mutableMapOf<String, FocusRequester>() }
    // Consumed once per return: later list changes (e.g. switching the filter)
    // must not yank focus back to the old row.
    var restoreDone by remember(returnToPackage) { mutableStateOf(false) }

    BackHandler(onBack = onBack)
    val content: @Composable BoxScope.() -> Unit = {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.apps_title),
                    style = SsType.Headline,
                    color = SsColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                optimizeMode?.let { mode ->
                    SsButton(
                        autoOptimizeButtonLabel(mode).resolve(),
                        onClick = onOpenAutoOptimize,
                    )
                }
            }
            val filters = AppsFilter.entries
            SsEqualTileRows(itemCount = filters.size, columns = 2, horizontalSpacing = 8.dp) { index, tileModifier ->
                val f = filters[index]
                SsButton(
                    onClick = { onFilterChange(f.name) },
                    selected = f == filter,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = tileModifier.then(
                        if (f == filter) Modifier.focusRequester(filterFocus) else Modifier,
                    ),
                ) {
                    Text(stringResource(f.label), style = SsType.Body)
                }
            }
            lockedNote?.let {
                Text(it.resolve(), style = SsType.Caption, color = SsColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val apps = remember(state.apps, filter) {
                if (filter == AppsFilter.SIDELOADED) state.apps.filter { it.isSideloaded } else state.apps
            }
            val listState = rememberLazyListState()
            // Back from Compile: scroll to the opened row and focus it. When it is not
            // in the current list (or this is the first open), the filter keeps focus.
            LaunchedEffect(apps, returnToPackage) {
                if (restoreDone) return@LaunchedEffect
                // The Compile screen releases D-pad focus a frame after it leaves;
                // wait that out so this request wins instead of being reset away.
                withFrameNanos { }
                withFrameNanos { }
                val target = returnToPackage
                if (target == null || state.loading || apps.isEmpty()) {
                    if (!state.loading && target == null) {
                        runCatching { filterFocus.requestFocus() }
                        restoreDone = true
                    }
                    return@LaunchedEffect
                }
                val index = apps.indexOfFirst { it.packageName == target }
                if (index < 0) {
                    runCatching { filterFocus.requestFocus() }
                } else {
                    listState.scrollToItem(index)
                    runCatching {
                        rowFocusers.getOrPut(target) { FocusRequester() }.requestFocus()
                    }
                }
                restoreDone = true
            }
            when {
                state.loading -> Text(stringResource(R.string.apps_loading), style = SsType.Body, color = SsColors.TextSecondary)
                apps.isEmpty() -> Text(stringResource(R.string.apps_empty), style = SsType.Body, color = SsColors.TextSecondary)
                else -> LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
                ) {
                    items(apps, key = { it.packageName }) { app ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val available = updateFor(app, app.versionName, catalog[app.packageName])
                            val sourcedUpdate = sourced[app.packageName]?.takeIf { it.badgeWorthy }
                            val last = lastCompiles[app.packageName]
                            val costDelta = last?.let {
                                costFor(records, app.packageName, it.epochMs, it.mode.arg)
                            }
                            AppRow(
                                app,
                                last,
                                costDelta,
                                // An available update wins: a kept app always has a maintenance pill.
                                available?.let {
                                    Pill(updatePillLabel(it.versionName), PillTone.WARN, icon = SsIconKind.WARNING)
                                }
                                    ?: sourcedUpdate?.let {
                                        Pill(updatePillLabel(it.versionName), PillTone.WARN, icon = SsIconKind.WARNING)
                                    }
                                    ?: maintenancePill(app.packageName, maintenanceState, state.statuses[app.packageName], lastCompiles[app.packageName]?.mode ?: CompileMode.SPEED)
                                    ?: pillFor(state.statusLoading, state.statuses[app.packageName])?.let {
                                        Pill(UiText.Res(it.label), it.tone, icon = it.icon)
                                    },
                                icon,
                                Modifier.weight(1f)
                                    .focusRequester(rowFocusers.getOrPut(app.packageName) { FocusRequester() }),
                                onClick = { onSelect(app, initialCompileMode(lastCompiles[app.packageName])) },
                            )
                            // While the mode is still loading there is nothing to compare against: no box.
                            val current = optimizeMode
                            if (current != null) {
                                when (val box = boxFor(app, current, ticked)) {
                                    KeepBox.OFF, KeepBox.ON -> KeepBoxButton(box) {
                                        onToggleKeep(app.packageName, box == KeepBox.OFF)
                                    }
                                    KeepBox.LOCKED -> KeepBoxButton(box) {
                                        lockedNote = lockedMessage(current)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (embedded) {
        Box(Modifier.fillMaxSize(), content = content)
    } else {
        SsScreen(content = content)
    }
}

@Composable
fun AppIcon(pkg: String, icon: IconSource, size: androidx.compose.ui.unit.Dp = SsDimens.Icon) {
    // Seeded from the cache so a known icon shows on the first frame, with no placeholder flash.
    val bitmap by produceState(icon.cached(pkg), pkg) { value = icon.cached(pkg) ?: icon.load(pkg) }
    val b = bitmap
    if (b != null) {
        Image(b, contentDescription = null, modifier = Modifier.size(size))
    } else {
        Box(Modifier.size(size).background(SsColors.Button, RoundedCornerShape(8.dp)))
    }
}

/** A keep box with its glyph centered, at the fixed row width. No FocusRequester: first focus stays on the filter or the row. */
@Composable
private fun KeepBoxButton(box: KeepBox, onClick: () -> Unit) {
    SsButton(
        onClick = onClick,
        modifier = Modifier.width(KeepBoxWidth),
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val filled = box == KeepBox.ON
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (filled) signalAccent(SsSignalTone.GREEN) else SsColors.SurfaceAlt)
                    .border(
                        1.5.dp,
                        if (filled) signalAccent(SsSignalTone.GREEN) else SsColors.BorderStrong,
                        RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when (box) {
                    KeepBox.ON -> SsIcon(SsIconKind.CHECK, tint = SsColors.AccentInk, size = 14.dp)
                    KeepBox.LOCKED -> SsIcon(SsIconKind.LOCK, tint = SsColors.TextSecondary, size = 14.dp)
                    KeepBox.OFF -> Unit
                }
            }
        }
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    last: LastCompile?,
    costDelta: Long?,
    pill: Pill?,
    icon: IconSource,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val formattedDate = remember(last) { last?.let { dateFormat.format(Date(it.epochMs)) } }
    val compiled = formattedDate?.let { stringResource(R.string.apps_row_compiled, it) }
    val costText = if (last != null && costDelta != null) {
        compileCostText(last.mode.arg, costDelta).resolve()
    } else {
        null
    }
    val secondary = when {
        compiled != null && costText != null -> stringResource(R.string.apps_row_compiled_cost, compiled, costText)
        compiled != null -> compiled
        else -> app.packageName
    }
    val tone = when (pill?.tone) {
        PillTone.OK -> SsSignalTone.GREEN
        PillTone.WARN -> SsSignalTone.AMBER
        else -> SsSignalTone.NEUTRAL
    }
    SsRow(onClick = onClick, modifier = modifier, tone = tone) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppIcon(app.packageName, icon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(app.label, style = SsType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(secondary, style = SsType.Caption.tabular(), color = SsColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            pill?.let { StatusPill(it) }
        }
    }
}

@Composable
fun StatusPill(pill: Pill) {
    val label = pill.label.resolve()
    when (pill.tone) {
        PillTone.OK -> SsSignalBadge(
            label,
            SsSignalTone.GREEN,
            icon = pill.icon ?: if ('✓' in label) null else SsIconKind.CHECK_CIRCLE,
        )
        // Amber mode badges (speed-profile) pass icon = null; real warnings set WARNING.
        PillTone.WARN -> SsSignalBadge(label, SsSignalTone.AMBER, icon = pill.icon)
        PillTone.NEUTRAL -> SsSignalBadge(label, SsSignalTone.NEUTRAL, icon = pill.icon)
    }
}
