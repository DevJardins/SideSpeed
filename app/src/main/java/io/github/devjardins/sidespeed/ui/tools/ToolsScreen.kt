package io.github.devjardins.sidespeed.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.nav.ToolCategory
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsIcon
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.ui.theme.signalAccent

/** Where Tools focus lands when the workspace opens: the card that opened a sub-screen. */
enum class ToolsFocusTarget { NONE, EXTRAS, SOURCES, REBOOT_RECOVERY, CHECKUP, STORAGE }

private data class ToolItem(val category: ToolCategory, val labelRes: Int, val icon: SsIconKind)

private val toolItems = listOf(
    ToolItem(ToolCategory.CHECKUP, R.string.checkup_title, SsIconKind.CHECK_CIRCLE),
    ToolItem(ToolCategory.AUTO_OPTIMIZE, R.string.maint_auto_optimize_title, SsIconKind.BOLT),
    ToolItem(ToolCategory.HEALTH, R.string.tools_health_title, SsIconKind.TV),
    ToolItem(ToolCategory.REBOOT_RECOVERY, R.string.tools_autostart_helper_title, SsIconKind.POWER),
    ToolItem(ToolCategory.SPACE, R.string.tools_space_title, SsIconKind.STORAGE),
    ToolItem(ToolCategory.ANIMATIONS, R.string.tools_animations_title, SsIconKind.TIMER),
    ToolItem(ToolCategory.EXTRAS, R.string.extras_title, SsIconKind.TRASH),
    ToolItem(ToolCategory.HOME, R.string.tools_home_title, SsIconKind.HOME),
    ToolItem(ToolCategory.SOURCES, R.string.sources_title, SsIconKind.REFRESH),
)

/**
 * The Tools Master-Detail workspace: the category list on the left, the active
 * tool card scrolling on the right. [initialFocus] names the sub-screen being
 * returned from: D-pad focus lands on the inner control that opened it (from
 * [innerFocusRequesters]) so focus is restored where you were, falling back to
 * its category row when that control is not on screen. Otherwise the active
 * category takes focus.
 */
@Composable
fun ToolsScreen(
    checkup: @Composable () -> Unit = {},
    health: @Composable () -> Unit,
    rebootRecovery: @Composable () -> Unit = {},
    space: @Composable () -> Unit,
    animations: @Composable () -> Unit,
    extras: @Composable () -> Unit,
    home: @Composable () -> Unit,
    sources: @Composable () -> Unit = {},
    onBack: () -> Unit,
    autoOptimize: @Composable () -> Unit = {},
    categoryName: String = ToolCategory.CHECKUP.name,
    onCategoryChange: (String) -> Unit = {},
    initialFocus: ToolsFocusTarget = ToolsFocusTarget.NONE,
    innerFocusRequesters: Map<ToolsFocusTarget, FocusRequester> = emptyMap(),
    embedded: Boolean = false,
) {
    BackHandler(onBack = onBack)
    val active = ToolCategory.fromSaved(categoryName)
    val panes: Map<ToolCategory, @Composable () -> Unit> = mapOf(
        ToolCategory.CHECKUP to checkup,
        ToolCategory.AUTO_OPTIMIZE to autoOptimize,
        ToolCategory.HEALTH to health,
        ToolCategory.REBOOT_RECOVERY to rebootRecovery,
        ToolCategory.SPACE to space,
        ToolCategory.ANIMATIONS to animations,
        ToolCategory.EXTRAS to extras,
        ToolCategory.HOME to home,
        ToolCategory.SOURCES to sources,
    )
    val categoryFocus = remember { ToolCategory.entries.associateWith { FocusRequester() } }
    // Returning from a sub-screen lands on its category; moving between
    // categories focuses the new one. The target resets as soon as a category
    // is picked, so browsing never yanks focus back.
    LaunchedEffect(initialFocus) {
        val target = when (initialFocus) {
            ToolsFocusTarget.EXTRAS -> ToolCategory.EXTRAS
            ToolsFocusTarget.SOURCES -> ToolCategory.SOURCES
            ToolsFocusTarget.REBOOT_RECOVERY -> ToolCategory.REBOOT_RECOVERY
            ToolsFocusTarget.CHECKUP -> ToolCategory.CHECKUP
            ToolsFocusTarget.STORAGE -> ToolCategory.SPACE
            ToolsFocusTarget.NONE -> null
        }
        if (target != null) {
            // The screen just left releases D-pad focus a frame after it goes;
            // wait that out so this request wins instead of being reset away.
            withFrameNanos { }
            withFrameNanos { }
            val inner = innerFocusRequesters[initialFocus]
            val innerFocused = inner != null && runCatching { inner.requestFocus() }.getOrDefault(false)
            if (!innerFocused) runCatching { categoryFocus.getValue(target).requestFocus() }
        }
    }
    LaunchedEffect(active) {
        if (initialFocus == ToolsFocusTarget.NONE) {
            runCatching { categoryFocus.getValue(active).requestFocus() }
        }
    }

    val currentActive by rememberUpdatedState(active)
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(
                Modifier
                    .width(250.dp)
                    .fillMaxHeight()
                    // Returning from a right-hand card (or entering from the left rail) lands on
                    // the active selector instead of whichever row sits horizontally adjacent.
                    .focusProperties {
                        onEnter = {
                            if (requestedFocusDirection != FocusDirection.Enter) {
                                runCatching { categoryFocus.getValue(currentActive).requestFocus() }
                            }
                        }
                    }
                    .focusGroup()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                toolItems.forEach { item ->
                    val selected = item.category == active
                    val tone = if (selected) SsSignalTone.GREEN else SsSignalTone.NEUTRAL
                    SsRow(
                        onClick = { onCategoryChange(item.category.name) },
                        tone = tone,
                        modifier = Modifier
                            .focusRequester(categoryFocus.getValue(item.category))
                            // D-pad over a Tools row shows its card on the right.
                            .onFocusChanged { if (it.isFocused) onCategoryChange(item.category.name) },
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SsIcon(
                                item.icon,
                                tint = if (selected) signalAccent(tone) else SsColors.TextSecondary,
                                size = 20.dp,
                            )
                            Text(
                                stringResource(item.labelRes),
                                style = SsType.Body.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) SsColors.TextPrimary else SsColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            val scrollInset = 8.dp
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .bleed(horizontal = scrollInset, vertical = scrollInset)
                    .verticalScroll(rememberScrollState())
                    .padding(scrollInset),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                panes.getValue(active)()
            }
        }
    }

    if (embedded) {
        body()
    } else {
        SsScreen { body() }
    }
}

/** Placeholder card until a wave-1 worker fills the slot. */
@Composable
fun ToolsPlaceholder(title: String) {
    SsCard(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.tools_placeholder, title),
            style = SsType.Body,
            color = SsColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
        )
    }
}
