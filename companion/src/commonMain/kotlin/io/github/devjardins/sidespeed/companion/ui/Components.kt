package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone

private const val CLICK_DEBOUNCE_MS = 300L

/** Tactile 2026 button supporting five hierarchy styles, hover/press/focus states, and selection glow. */
@Composable
fun SsButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    style: SsButtonStyle? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
    maxLines: Int = 1,
    /** Shown in place of [label] when given (e.g. a spinner); [label] is then only the fallback text. */
    content: (@Composable () -> Unit)? = null,
) {
    val effectiveStyle = style ?: if (primary) SsButtonStyle.PRIMARY else SsButtonStyle.SECONDARY
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()

    val baseFill = when {
        effectiveStyle == SsButtonStyle.PRIMARY -> Ss.accent
        effectiveStyle == SsButtonStyle.DANGER -> Ss.dangerBg
        selected -> signalWash(SsSignalTone.GREEN)
        effectiveStyle == SsButtonStyle.SUBTLE -> Ss.surfaceAlt
        effectiveStyle == SsButtonStyle.GHOST -> Color.Transparent
        else -> Ss.button
    }
    val hoverFill = when (effectiveStyle) {
        SsButtonStyle.PRIMARY -> Ss.accentSoft
        SsButtonStyle.DANGER -> Ss.dangerBg.copy(alpha = 0.92f)
        SsButtonStyle.SUBTLE, SsButtonStyle.GHOST -> Ss.raised
        SsButtonStyle.SECONDARY -> Ss.focusButton
    }
    val fill by animateColorAsState(
        when {
            pressed -> hoverFill
            focused || hovered -> hoverFill
            else -> baseFill
        },
        tween(120),
    )

    val restingBorder = when {
        effectiveStyle == SsButtonStyle.PRIMARY -> Color.Transparent
        effectiveStyle == SsButtonStyle.DANGER -> signalBorder(SsSignalTone.RED)
        selected -> signalBorder(SsSignalTone.GREEN)
        effectiveStyle == SsButtonStyle.GHOST -> Color.Transparent
        effectiveStyle == SsButtonStyle.SUBTLE -> Ss.borderSubtle
        else -> Ss.border
    }
    val focusBorder = when (effectiveStyle) {
        SsButtonStyle.DANGER -> Ss.signalRed
        else -> Ss.accent
    }
    val borderColor by animateColorAsState(
        if (focused) focusBorder else restingBorder,
        tween(150),
    )
    val borderWidth = if (focused) 2.dp else 1.dp

    val textColor = when {
        effectiveStyle == SsButtonStyle.PRIMARY -> Ss.accentInk
        effectiveStyle == SsButtonStyle.DANGER -> Ss.dangerText
        selected -> Ss.accent
        effectiveStyle == SsButtonStyle.GHOST && !hovered && !focused -> Ss.textSecondary
        else -> Ss.textPrimary
    }
    val labelStyle = if (effectiveStyle == SsButtonStyle.PRIMARY) {
        Ss.body.copy(color = textColor, fontWeight = FontWeight.SemiBold)
    } else {
        Ss.body.copy(color = textColor, fontWeight = FontWeight.Medium)
    }

    val scale by animateFloatAsState(if (pressed && enabled) 0.97f else 1f, tween(100))
    var lastClick by remember { mutableStateOf(0L) }
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.48f }
            .background(fill, shape)
            .border(borderWidth, borderColor, shape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, enabled = enabled) {
                val now = System.currentTimeMillis()
                if (now - lastClick >= CLICK_DEBOUNCE_MS) {
                    lastClick = now
                    onClick()
                }
            }
            .focusable(enabled, source)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        if (content != null) {
            content()
        } else {
            SsText(
                label,
                if (maxLines > 1) labelStyle.copy(textAlign = TextAlign.Center) else labelStyle,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A readable centered column: full width on phones, capped at [maxWidth] on wide screens.
 * Every per-screen root with a scrolling column uses this so lines stay readable on desktop.
 */
@Composable
fun CenteredWideColumn(
    modifier: Modifier = Modifier,
    padding: Dp = 24.dp,
    spacedBy: Dp = 12.dp,
    maxWidth: Dp = 680.dp,
    centerContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // No BoxWithConstraints: the cap centers the column without reading the viewport,
    // so focus and scroll behave exactly like a plain full-width column.
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth()
                .widthIn(max = maxWidth)
                .then(if (centerContent) Modifier.fillMaxHeight() else Modifier)
                .verticalScroll(rememberScrollState())
                .padding(padding),
            verticalArrangement = if (centerContent) {
                Arrangement.spacedBy(spacedBy, Alignment.CenterVertically)
            } else {
                Arrangement.spacedBy(spacedBy)
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

/** A card container with a uniform perimeter border (hairline when neutral, colored with soft wash on signal). */
@Composable
fun SsCard(
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.NEUTRAL,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val borderWidth = if (tone == SsSignalTone.NEUTRAL) 1.dp else 1.5.dp
    Column(
        modifier
            .fillMaxWidth()
            .background(Ss.surface, shape)
            .then(if (tone != SsSignalTone.NEUTRAL) Modifier.background(signalWash(tone), shape) else Modifier)
            .border(borderWidth, signalBorder(tone), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** Structured semantic card pairing uniform [SsSignalTone] border + wash + icon/badge header. */
@Composable
fun SsSignalCard(
    tone: SsSignalTone,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    badgeLabel: String? = null,
    icon: SsIconKind? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    SsCard(modifier = modifier, tone = tone) {
        if (title != null || icon != null || badgeLabel != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) {
                    SsIcon(icon, tint = signalAccent(tone), size = 20.dp)
                }
                if (title != null) {
                    SsText(
                        title,
                        Ss.heading,
                        Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (badgeLabel != null) {
                    SsSignalBadge(badgeLabel, tone = tone)
                }
            }
        }
        if (subtitle != null) {
            SsText(subtitle, Ss.caption)
        }
        content()
    }
}

/** The glow colour for a TV card, or null for the neutral hairline border. */
fun glowColor(glow: Glow?): Color? = when (glow) {
    Glow.GREEN -> Ss.glowLan
    Glow.BLUE -> Ss.glowTailnet
    Glow.ORANGE -> Ss.glowTrust
    Glow.RED -> Ss.glowUnreachable
    null -> null
}

/** The status-dot colour for [kind]. */
fun statusDotColor(kind: StatusKind): Color = when (kind) {
    StatusKind.GOOD -> Ss.okText
    StatusKind.WAITING -> Ss.warnText
    StatusKind.TRUST -> Ss.glowTrust
    StatusKind.BAD -> Ss.dangerText
    StatusKind.UNKNOWN -> Ss.textSecondary
}

private fun glowToTone(glow: Glow?): SsSignalTone = when (glow) {
    Glow.GREEN -> SsSignalTone.GREEN
    Glow.BLUE -> SsSignalTone.CYAN
    Glow.ORANGE -> SsSignalTone.ORANGE
    Glow.RED -> SsSignalTone.RED
    null -> SsSignalTone.NEUTRAL
}

/**
 * A TV card whose uniform perimeter border and subtle surface wash show how the TV was reached,
 * falling back to the plain [SsCard] border when [glow] is null.
 */
@Composable
fun SsReachCard(glow: Glow?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val color = glowColor(glow)
    if (color == null) {
        SsCard(modifier = modifier, content = content)
        return
    }
    val cardShape = RoundedCornerShape(16.dp)
    val tone = glowToTone(glow)
    Column(
        modifier
            .fillMaxWidth()
            .background(Ss.surface, cardShape)
            .background(signalWash(tone), cardShape)
            .border(1.5.dp, color, cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** Compact pill colored by [SsSignalTone] with an optional leading vector glyph. */
@Composable
fun SsSignalBadge(
    label: String,
    tone: SsSignalTone,
    modifier: Modifier = Modifier,
    icon: SsIconKind? = null,
) {
    val bg = signalBadgeBg(tone)
    val fg = signalBadgeFg(tone)
    val shape = CircleShape
    Row(
        modifier
            .background(bg, shape)
            .border(1.dp, signalBorder(tone), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            SsIcon(icon, tint = fg, size = 13.dp)
        }
        SsText(
            label,
            Ss.caption.copy(color = fg, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Smooth animated bar for storage, health, and launch-time visualization. */
@Composable
fun SsMeterBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.GREEN,
    height: Dp = 8.dp,
) {
    val clamped by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(360),
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Ss.surfaceAlt)
            .border(1.dp, Ss.borderSubtle, CircleShape),
    ) {
        Box(
            Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(signalAccent(tone)),
        )
    }
}

/** Before vs. after launch-time comparison readout with tabular numbers and meter bars. */
@Composable
fun SsSpeedComparison(
    beforeLabel: String,
    beforeValue: String,
    beforeFraction: Float,
    afterLabel: String,
    afterValue: String,
    afterFraction: Float,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.GREEN,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SpeedComparisonRow(beforeLabel, beforeValue, beforeFraction, SsSignalTone.NEUTRAL)
        SpeedComparisonRow(afterLabel, afterValue, afterFraction, tone)
    }
}

@Composable
private fun SpeedComparisonRow(
    label: String,
    value: String,
    fraction: Float,
    tone: SsSignalTone,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SsText(label, Ss.caption, Modifier.weight(1f))
            SsText(
                value,
                Ss.body.tabular().copy(
                    color = if (tone == SsSignalTone.NEUTRAL) Ss.textBody else signalAccent(tone),
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }
        SsMeterBar(fraction = fraction, tone = tone, height = 7.dp)
    }
}

/** Standalone interactive checkbox widget with emerald checked state. */
@Composable
fun SsCheckBox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.GREEN,
) {
    val accent = signalAccent(tone)
    val fill by animateColorAsState(if (checked) accent else Ss.surfaceAlt, tween(140))
    val border by animateColorAsState(if (checked) accent else Ss.borderStrong, tween(140))
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier
            .size(22.dp)
            .clip(shape)
            .background(fill)
            .border(1.5.dp, border, shape)
            .clickable(role = Role.Checkbox) { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            SsIcon(SsIconKind.CHECK, tint = Ss.accentInk, size = 14.dp)
        }
    }
}

/**
 * Responsive modal overlay: bottom-anchored sheet below 600dp width, centered card dialog at 600dp and up.
 */
@Composable
fun SsModalSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String? = null,
    closeLabel: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    val scrimInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.64f))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss),
    ) {
        val wide = maxWidth >= 600.dp
        val shape = if (wide) {
            RoundedCornerShape(18.dp)
        } else {
            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        }
        Column(
            modifier
                .align(if (wide) Alignment.Center else Alignment.BottomCenter)
                .then(if (wide) Modifier.padding(24.dp).widthIn(max = 520.dp) else Modifier.fillMaxWidth())
                .clip(shape)
                .background(Ss.surface)
                .border(1.dp, Ss.borderStrong, shape)
                .clickable(interactionSource = sheetInteraction, indication = null) {}
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!wide) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 4.dp)
                        .background(Ss.borderStrong, CircleShape),
                )
            }
            if (title != null || closeLabel != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (title != null) {
                        SsText(title, Ss.heading, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (closeLabel != null) {
                        SsIconButton(onDismiss, closeLabel) {
                            SsIcon(SsIconKind.CLOSE, tint = Ss.textSecondary, size = 18.dp)
                        }
                    }
                }
            }
            content()
        }
    }
}

/** A round icon-sized hit target with press, hover and focus feedback. */
@Composable
fun SsIconButton(onClick: () -> Unit, contentDescription: String, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val fill by animateColorAsState(if (pressed) Ss.raised else if (focused || hovered) Ss.focusButton else Color.Transparent, tween(120))
    val ring by animateColorAsState(if (focused) Ss.accent else Color.Transparent, tween(150))
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, tween(100))
    var lastClick by remember { mutableStateOf(0L) }
    Box(
        Modifier.size(40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(fill, CircleShape).border(2.dp, ring, CircleShape)
            .hoverable(source)
            // The glyph has no text, so the button carries its name for screen readers.
            .semantics { this.contentDescription = contentDescription }
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                val now = System.currentTimeMillis()
                if (now - lastClick >= CLICK_DEBOUNCE_MS) { lastClick = now; onClick() }
            }
            .focusable(true, source),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Label on the left, a checkbox on the right. Focus and a press both toggle it. */
@Composable
fun SsCheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val ring by animateColorAsState(if (focused) Ss.accent else Color.Transparent, tween(150))
    val rowShape = RoundedCornerShape(12.dp)
    val boxShape = RoundedCornerShape(6.dp)
    Row(
        Modifier.fillMaxWidth()
            .background(if (hovered) Ss.focusButton.copy(alpha = 0.5f) else Color.Transparent, rowShape)
            .border(2.dp, ring, rowShape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null) { onChange(!checked) }
            .focusable(true, source)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SsText(label, Ss.body.copy(color = Ss.textPrimary), Modifier.weight(1f))
        Box(
            Modifier.size(22.dp)
                .clip(boxShape)
                .background(if (checked) Ss.accent else Ss.surfaceAlt)
                .border(1.5.dp, if (checked) Ss.accent else Ss.borderStrong, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) SsIcon(SsIconKind.CHECK, tint = Ss.accentInk, size = 14.dp)
        }
    }
}

/** A small status pill: tinted fill, short label, no interaction. */
@Composable
fun SsPill(text: String, bg: Color, fg: Color) {
    Box(
        Modifier
            .background(bg, CircleShape)
            .border(1.dp, fg.copy(alpha = 0.25f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        SsText(text, Ss.caption.copy(color = fg, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

/** Label on the left, an animated pill switch on the right. */
@Composable
fun SsSwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val track by animateColorAsState(if (checked) Ss.accent else Ss.surfaceAlt, tween(160))
    val thumbColor by animateColorAsState(if (checked) Ss.accentInk else Ss.textPrimary, tween(160))
    val knob by animateDpAsState(if (checked) 22.dp else 3.dp, tween(160))
    val ring by animateColorAsState(if (focused) Ss.accent else Color.Transparent, tween(150))
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .background(if (hovered) Ss.focusButton.copy(alpha = 0.5f) else Color.Transparent, rowShape)
            .border(2.dp, ring, rowShape)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, enabled = enabled) { onChange(!checked) }
            .focusable(enabled, source)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SsText(label, Ss.body.copy(color = Ss.textPrimary), Modifier.weight(1f))
        Box(
            Modifier
                .size(width = 46.dp, height = 26.dp)
                .background(track, CircleShape)
                .border(1.dp, if (checked) Ss.accent else Ss.borderStrong, CircleShape),
        ) {
            Box(Modifier.offset(x = knob, y = 3.dp).size(20.dp).background(thumbColor, CircleShape))
        }
    }
}

/** One cell in [SsEqualTiles]: label, click, and optional selected / busy / style. */
data class SsEqualTile(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val primary: Boolean = false,
    val style: SsButtonStyle? = null,
    val busy: Boolean = false,
)

/**
 * Equal-width action / mode tiles in rows of [columns], matching the Home TV-card grid.
 * Optional [primary] spans the full width above the grid.
 */
@Composable
fun SsEqualTiles(
    tiles: List<SsEqualTile>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    minHeight: Dp = 52.dp,
    gap: Dp = 10.dp,
    primary: SsEqualTile? = null,
) {
    require(columns >= 1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        if (primary != null) {
            SsEqualTileButton(primary, Modifier.fillMaxWidth().heightIn(min = minHeight))
        }
        for (pair in tiles.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (tile in pair) {
                    SsEqualTileButton(tile, Modifier.weight(1f).heightIn(min = minHeight))
                }
                repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SsEqualTileButton(tile: SsEqualTile, modifier: Modifier) {
    val isPrimary = tile.style == SsButtonStyle.PRIMARY || (tile.style == null && tile.primary)
    SsButton(
        label = tile.label,
        onClick = tile.onClick,
        primary = tile.primary,
        selected = tile.selected,
        enabled = tile.enabled,
        style = tile.style,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        maxLines = 2,
        modifier = modifier,
        content = if (tile.busy) {
            {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SsSpinner()
                    SsText(
                        tile.label,
                        Ss.body.copy(
                            color = if (isPrimary) Ss.accentInk else Ss.textPrimary,
                            fontWeight = if (isPrimary) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            null
        },
    )
}

/** A row of options with one selected; the choice is shown by an accent-tinted pill. */
@Composable
fun SsSegmented(options: List<String>, selectedIndex: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val containerShape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .background(Ss.surfaceAlt, containerShape)
            .border(1.dp, Ss.border, containerShape)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            val hovered by source.collectIsHoveredAsState()
            val on = i == selectedIndex
            val fill by animateColorAsState(
                if (on) signalWash(SsSignalTone.GREEN) else if (hovered || focused) Ss.focusButton else Color.Transparent,
                tween(150),
            )
            val ring by animateColorAsState(
                if (focused) Ss.accent else if (on) signalBorder(SsSignalTone.GREEN) else Color.Transparent,
                tween(150),
            )
            val shape = RoundedCornerShape(9.dp)
            Box(
                Modifier
                    .weight(1f)
                    .background(fill, shape)
                    .border(if (focused) 2.dp else 1.dp, ring, shape)
                    .hoverable(source)
                    .clickable(interactionSource = source, indication = null, enabled = enabled) { onSelect(i) }
                    .focusable(enabled, source)
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                SsText(
                    label,
                    Ss.body.copy(
                        color = if (on) Ss.accent else Ss.textSecondary,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A small status dot; it pulses while [pulsing]. */
@Composable
fun SsStatusDot(kind: StatusKind, pulsing: Boolean = false) {
    val colour = statusDotColor(kind)
    // The infinite transition only exists while pulsing, so idle dots never keep the frame clock running.
    val alpha = if (pulsing) {
        val pulse = rememberInfiniteTransition(label = "dot")
        val a by pulse.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha")
        a
    } else 1f
    Box(Modifier.size(10.dp).alpha(alpha).background(colour, CircleShape))
}

/** A small rotating arc for work in progress. */
@Composable
fun SsSpinner(size: Dp = 16.dp, stroke: Dp? = null) {
    val t = rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    val colour = Ss.accent
    Canvas(Modifier.size(size).rotate(angle)) {
        val w = stroke?.toPx() ?: this.size.minDimension * 0.14f
        drawArc(colour, 0f, 270f, false, topLeft = Offset(w / 2, w / 2), size = Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** Delegates legacy header glyphs to the crisp 2026 vector icon set. */
@Composable
fun SsGlyph(kind: Glyph) {
    SsIcon(
        kind = when (kind) {
            Glyph.SETTINGS -> SsIconKind.SETTINGS
            Glyph.BACK -> SsIconKind.BACK
        },
        tint = Ss.textPrimary,
        size = 20.dp,
    )
}

enum class Glyph { SETTINGS, BACK }
