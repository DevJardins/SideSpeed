package io.github.devjardins.sidespeed.ui.nav

import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsIcon
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsLogoMark
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.signalAccent

/** The four persistent destinations of the TV left rail. */
enum class TvSection {
    OVERVIEW,
    APPS,
    TOOLS,
    SETTINGS,
    ;

    companion object {
        /** Restores the saved section; an unknown or missing name falls back to OVERVIEW. */
        fun fromSaved(name: String?): TvSection =
            entries.firstOrNull { it.name == name } ?: OVERVIEW
    }
}

/** The nine tools shown in the Tools Master-Detail workspace. */
enum class ToolCategory {
    CHECKUP,
    AUTO_OPTIMIZE,
    HEALTH,
    REBOOT_RECOVERY,
    SPACE,
    ANIMATIONS,
    EXTRAS,
    HOME,
    SOURCES,
    ;

    companion object {
        /** Restores the saved category; an unknown or missing name falls back to CHECKUP. */
        fun fromSaved(name: String?): ToolCategory =
            entries.firstOrNull { it.name == name } ?: CHECKUP
    }
}

/** Every TV screen: setup, the share question, the four rail sections, and full-focus sub-screens. */
sealed interface TvRoute {
    data object Setup : TvRoute
    data object LaunchShare : TvRoute
    data class Section(val section: TvSection) : TvRoute
    data class Compile(val pkg: String) : TvRoute
    data object Extras : TvRoute
    data object Sources : TvRoute
    data object Storage : TvRoute
    data object Language : TvRoute
    data object RebootConfirm : TvRoute
    data object RebootPairing : TvRoute
}

/**
 * Where Back goes from [this]: the originating section for sub-screens,
 * null for top-level routes (the caller decides: exit on Overview, section on the rest).
 */
fun TvRoute.backTarget(lastSection: TvSection): TvRoute? = when (this) {
    is TvRoute.Setup -> null
    is TvRoute.LaunchShare -> null
    is TvRoute.Section -> null
    is TvRoute.Compile -> TvRoute.Section(lastSection)
    is TvRoute.Extras -> TvRoute.Section(TvSection.TOOLS)
    is TvRoute.Sources -> TvRoute.Section(TvSection.TOOLS)
    is TvRoute.Storage -> TvRoute.Section(TvSection.TOOLS)
    is TvRoute.Language -> TvRoute.Section(TvSection.SETTINGS)
    is TvRoute.RebootConfirm -> TvRoute.Section(TvSection.TOOLS)
    is TvRoute.RebootPairing -> TvRoute.Section(TvSection.TOOLS)
}

/** Where My Apps was opened from, so Back from My Apps returns there. */
enum class AppsOrigin {
    OVERVIEW,
    TOOLS_CHECKUP,
    ;

    companion object {
        /** Restores the saved origin; an unknown or missing name falls back to OVERVIEW. */
        fun fromSaved(name: String?): AppsOrigin =
            entries.firstOrNull { it.name == name } ?: OVERVIEW
    }
}

/** Which saved return-focus flags a fresh rail visit clears, so the section opens at its own starting point. */
data class RailVisitResets(
    val appsOrigin: AppsOrigin? = null,
    val clearLastAppsPkg: Boolean = false,
    val clearToolsFocusTarget: Boolean = false,
    val clearFocusLanguageRow: Boolean = false,
)

/**
 * The restore flags a rail tap on [chosen] clears. My Apps starts a fresh visit
 * (Back goes to Overview, the opened row is forgotten so the filter takes focus);
 * Tools and Settings drop their sub-screen return target (the opener's inner
 * control, the Language row) so focus lands on the active category or the
 * Check-for-updates button instead of a stale control. Overview keeps its tile.
 */
fun railVisitResets(chosen: TvSection): RailVisitResets = when (chosen) {
    TvSection.APPS -> RailVisitResets(appsOrigin = AppsOrigin.OVERVIEW, clearLastAppsPkg = true)
    TvSection.TOOLS -> RailVisitResets(clearToolsFocusTarget = true)
    TvSection.SETTINGS -> RailVisitResets(clearFocusLanguageRow = true)
    TvSection.OVERVIEW -> RailVisitResets()
}

/** Where Back goes from My Apps: the section, plus the Tools category when returning to Tools. */
data class AppsBackDestination(val section: TvSection, val toolCategory: ToolCategory?)

/** The Back destination from My Apps for [origin]. */
fun appsBackDestination(origin: AppsOrigin): AppsBackDestination = when (origin) {
    AppsOrigin.OVERVIEW -> AppsBackDestination(TvSection.OVERVIEW, null)
    AppsOrigin.TOOLS_CHECKUP -> AppsBackDestination(TvSection.TOOLS, ToolCategory.CHECKUP)
}

private data class RailItem(
    val section: TvSection,
    val labelRes: Int,
    val icon: SsIconKind,
)

private val railItems = listOf(
    RailItem(TvSection.OVERVIEW, R.string.nav_overview, SsIconKind.OVERVIEW),
    RailItem(TvSection.APPS, R.string.apps_title, SsIconKind.APPS),
    RailItem(TvSection.TOOLS, R.string.tools_title, SsIconKind.TOOLS),
    RailItem(TvSection.SETTINGS, R.string.nav_settings, SsIconKind.SETTINGS),
)

/**
 * The persistent left rail wrapping every top-level section: the SideSpeed mark on top,
 * four focusable destinations with an emerald wash and border on the active one,
 * and the section content filling the rest.
 */
@Composable
fun TvRailShell(
    selected: TvSection,
    onSelect: (TvSection) -> Unit,
    railFocusers: Map<TvSection, FocusRequester>,
    content: @Composable BoxScope.() -> Unit,
) {
    val currentSelected by rememberUpdatedState(selected)
    val itemFocusers = railItems.associate { item ->
        item.section to (railFocusers[item.section] ?: remember(item.section) { FocusRequester() })
    }
    SsScreen(padded = false) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = SsDimens.ScreenH, vertical = SsDimens.ScreenV),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                Modifier
                    .width(SsDimens.RailWidth)
                    .fillMaxHeight()
                    // Returning to the rail from content lands on the active destination instead of
                    // whichever item sits horizontally adjacent.
                    .focusProperties {
                        onEnter = {
                            if (requestedFocusDirection != FocusDirection.Enter) {
                                runCatching { itemFocusers.getValue(currentSelected).requestFocus() }
                            }
                        }
                    }
                    .focusGroup()
                    .border(1.dp, SsColors.Border, CardShape)
                    .padding(horizontal = 14.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 6.dp),
                ) {
                    SsLogoMark(32.dp)
                    Text(
                        stringResource(R.string.app_name),
                        style = SsType.Title,
                        color = SsColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                railItems.forEach { item ->
                    val active = item.section == selected
                    RailDestination(
                        label = stringResource(item.labelRes),
                        icon = item.icon,
                        active = active,
                        onClick = { onSelect(item.section) },
                        modifier = Modifier.focusRequester(itemFocusers.getValue(item.section)),
                    )
                }
            }
            androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxHeight(), content = content)
        }
    }
}

@Composable
private fun RailDestination(
    label: String,
    icon: SsIconKind,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // SsRow draws the 2dp emerald focus ring through ReplayingInteractionSource, and the
    // selected stop gets the emerald wash with a uniform 1.5dp signal border.
    val tone = if (active) SsSignalTone.GREEN else SsSignalTone.NEUTRAL
    SsRow(onClick = onClick, modifier = modifier, tone = tone) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SsIcon(icon, tint = if (active) signalAccent(tone) else SsColors.TextSecondary, size = 20.dp)
            Text(
                label,
                style = SsType.Body.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                color = if (active) SsColors.TextPrimary else SsColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
