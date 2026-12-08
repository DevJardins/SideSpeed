package io.github.devjardins.sidespeed.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.MaintenanceState
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.apps.AppsViewModel
import io.github.devjardins.sidespeed.ui.apps.Pill
import io.github.devjardins.sidespeed.ui.apps.PillTone
import io.github.devjardins.sidespeed.ui.apps.aboutStatus
import io.github.devjardins.sidespeed.ui.apps.aboutTone
import io.github.devjardins.sidespeed.ui.apps.autoOptimizeStatus
import io.github.devjardins.sidespeed.ui.apps.autoOptimizeTone
import io.github.devjardins.sidespeed.ui.apps.headerCaption
import io.github.devjardins.sidespeed.ui.apps.maintenanceLine
import io.github.devjardins.sidespeed.ui.apps.myAppsStatus
import io.github.devjardins.sidespeed.ui.apps.myAppsTone
import io.github.devjardins.sidespeed.ui.apps.selfOptimizedPill
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSignalBadge
import io.github.devjardins.sidespeed.ui.theme.SsSignalRow
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.ui.theme.tabular
import io.github.devjardins.sidespeed.sources.SourceUpdate
import io.github.devjardins.sidespeed.updates.UpdateEntry
import io.github.devjardins.sidespeed.updates.myAppsUpdatesCount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** The Home tile that keeps focus when coming back from its screen. */
enum class HomeTile { MY_APPS, AUTO_OPTIMIZE, TOOLS, ABOUT }

/** Restores the saved tile; an unknown or missing name falls back to MY_APPS. */
fun homeTileFromSaved(name: String?): HomeTile =
    HomeTile.entries.firstOrNull { it.name == name } ?: HomeTile.MY_APPS

/** Overview tile icon: check when green, warning when amber/red, otherwise the tile's own glyph. */
fun overviewTileIcon(tone: SsSignalTone, idle: SsIconKind): SsIconKind = when (tone) {
    SsSignalTone.GREEN -> SsIconKind.CHECK_CIRCLE
    SsSignalTone.AMBER, SsSignalTone.ORANGE, SsSignalTone.RED -> SsIconKind.WARNING
    else -> idle
}

/**
 * The Home screen: the SideSpeed header and four big buttons (My Apps,
 * Auto-optimize, Tools, About), each with a one-line status. [focusedTile]
 * takes focus: My Apps on first launch, otherwise the tile just come from.
 * Back starts the system Home screen and finishes SideSpeed.
 */
@Composable
fun HomeScreen(
    vm: AppsViewModel,
    maintenance: StateFlow<MaintenanceState>,
    autoOptimizeMode: Flow<AutoOptimizeMode>,
    onOpenMyApps: () -> Unit,
    onOpenAutoOptimize: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenAbout: () -> Unit,
    onBack: () -> Unit,
    banner: @Composable () -> Unit = {},
    tvAddress: UiText? = null,
    selfCompile: Flow<SelfCompile?>,
    selfVersionCode: Long,
    selfLastUpdateTime: Long,
    selfDebuggable: Boolean,
    versionName: String,
    focusedTile: HomeTile = HomeTile.MY_APPS,
    appUpdates: Flow<Map<String, UpdateEntry>> = emptyFlow(),
    sourceUpdates: Flow<Map<String, SourceUpdate>> = emptyFlow(),
    toolsStatus: UiText,
    onVisible: () -> Unit = {},
    embedded: Boolean = false,
    toolsTone: SsSignalTone = SsSignalTone.NEUTRAL,
    maintained: Flow<Set<String>> = emptyFlow(),
) {
    val state by vm.state.collectAsState()
    val maintenanceState by maintenance.collectAsState()
    val optimizeMode: AutoOptimizeMode? by autoOptimizeMode.collectAsState(initial = null)
    val ticked by maintained.collectAsState(initial = emptySet())
    val selfRecord by selfCompile.collectAsState(initial = null)
    val catalog by appUpdates.collectAsState(initial = emptyMap())
    val sourced by sourceUpdates.collectAsState(initial = emptyMap())
    val updateCount = remember(state.apps, catalog, sourced) { myAppsUpdatesCount(state.apps, catalog, sourced) }
    BackHandler(onBack = onBack)
    // The My Apps tile counts the apps, so keep the list filled while Home shows.
    LaunchedEffect(Unit) {
        vm.load()
        onVisible()
    }
    // Give the D-pad a starting point: the tile just come from, or My Apps first.
    val myAppsFocus = remember { FocusRequester() }
    val autoOptimizeFocus = remember { FocusRequester() }
    val toolsFocus = remember { FocusRequester() }
    val aboutFocus = remember { FocusRequester() }
    LaunchedEffect(focusedTile) {
        // The screen just come from releases D-pad focus a frame after it leaves;
        // wait that out so this request wins instead of being reset to My Apps.
        withFrameNanos { }
        withFrameNanos { }
        runCatching {
            when (focusedTile) {
                HomeTile.MY_APPS -> myAppsFocus
                HomeTile.AUTO_OPTIMIZE -> autoOptimizeFocus
                HomeTile.TOOLS -> toolsFocus
                HomeTile.ABOUT -> aboutFocus
            }.requestFocus()
        }
    }
    val pane: @Composable BoxScope.() -> Unit = {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.nav_overview),
                    style = SsType.Headline,
                    color = SsColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                selfOptimizedPill(selfRecord, selfVersionCode, selfLastUpdateTime, selfDebuggable)?.let {
                    OverviewPill(it)
                    Spacer(Modifier.width(8.dp))
                }
                SsSignalBadge(
                    stringResource(R.string.home_helper_running),
                    tone = SsSignalTone.GREEN,
                )
            }
            headerCaption(tvAddress, maintenanceLine(maintenanceState))?.let {
                Text(
                    it.resolve(),
                    style = SsType.Caption.tabular(),
                    color = SsColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val scrollInset = 8.dp
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .bleed(horizontal = scrollInset, vertical = scrollInset)
                    .verticalScroll(rememberScrollState())
                    .padding(scrollInset),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                banner()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val appsStatus = myAppsStatus(state.apps, state.loading, updateCount).resolve()
                    val appsTone = myAppsTone(state.loading, updateCount)
                    SsSignalRow(
                        title = stringResource(R.string.home_tile_my_apps),
                        subtitle = appsStatus,
                        icon = overviewTileIcon(appsTone, SsIconKind.APPS),
                        badgeLabel = if (updateCount > 0) {
                            UiText.Plural(R.plurals.home_updates_count, updateCount, listOf(updateCount)).resolve()
                        } else {
                            UiText.Plural(R.plurals.home_apps_count, state.apps.size, listOf(state.apps.size)).resolve()
                        },
                        badgeIcon = if (appsTone == SsSignalTone.AMBER || appsTone == SsSignalTone.RED) {
                            SsIconKind.WARNING
                        } else {
                            null
                        },
                        tone = appsTone,
                        onClick = onOpenMyApps,
                        modifier = Modifier.weight(1f).focusRequester(myAppsFocus),
                    )
                    val mode = optimizeMode
                    val optimizeTone = autoOptimizeTone(mode, maintenanceState, ticked)
                    SsSignalRow(
                        title = stringResource(R.string.home_tile_auto_optimize),
                        subtitle = autoOptimizeStatus(mode, maintenanceState).resolve(),
                        icon = overviewTileIcon(optimizeTone, SsIconKind.BOLT),
                        tone = optimizeTone,
                        onClick = onOpenAutoOptimize,
                        modifier = Modifier.weight(1f).focusRequester(autoOptimizeFocus),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SsSignalRow(
                        title = stringResource(R.string.home_tile_tools),
                        subtitle = toolsStatus.resolve(),
                        icon = overviewTileIcon(toolsTone, SsIconKind.TOOLS),
                        tone = toolsTone,
                        onClick = onOpenTools,
                        modifier = Modifier.weight(1f).focusRequester(toolsFocus),
                    )
                    val aboutTileTone = aboutTone()
                    SsSignalRow(
                        title = stringResource(R.string.home_tile_about),
                        subtitle = aboutStatus(versionName).resolve(),
                        icon = overviewTileIcon(aboutTileTone, SsIconKind.INFO),
                        badgeLabel = versionName,
                        tone = aboutTileTone,
                        onClick = onOpenAbout,
                        modifier = Modifier.weight(1f).focusRequester(aboutFocus),
                    )
                }
            }
        }
    }
    if (embedded) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), content = pane)
    } else {
        SsScreen(content = pane)
    }
}

@Composable
private fun OverviewPill(pill: Pill) {
    val tone = when (pill.tone) {
        PillTone.OK -> SsSignalTone.GREEN
        PillTone.WARN -> SsSignalTone.AMBER
        PillTone.NEUTRAL -> SsSignalTone.NEUTRAL
    }
    SsSignalBadge(
        pill.label.resolve(),
        tone = tone,
        icon = if (tone == SsSignalTone.GREEN) SsIconKind.CHECK_CIRCLE else null,
    )
}

@Composable
private fun HomeTile(title: String, status: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    SsRow(onClick = onClick, modifier = modifier.heightIn(min = 120.dp)) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = SsType.Title, color = SsColors.TextPrimary)
            Text(
                status,
                style = SsType.Caption,
                color = SsColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
