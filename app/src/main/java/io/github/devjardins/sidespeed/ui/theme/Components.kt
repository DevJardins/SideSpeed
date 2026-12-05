package io.github.devjardins.sidespeed.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import kotlin.math.min

val CardShape = RoundedCornerShape(SsDimens.CardRadius)
val ButtonShape = RoundedCornerShape(SsDimens.ButtonRadius)
val PillShape = RoundedCornerShape(50)

/**
 * Lets a scrollable container's clipped content breathe: measures the child with constraints
 * widened by [horizontal]/[vertical] on each side and places it at the negative inset, so the
 * scrollable's clip gains a symmetric margin around the content. Reports the unwidened size so
 * the parent positions this node exactly as before; pair with matching inner padding so resting
 * content keeps exactly its original bounds on every edge.
 */
fun Modifier.bleed(horizontal: Dp = 0.dp, vertical: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val horizontalPx = horizontal.roundToPx()
    val verticalPx = vertical.roundToPx()
    val placeable = measurable.measure(
        Constraints(
            minWidth = constraints.minWidth,
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + horizontalPx * 2 else Constraints.Infinity,
            minHeight = constraints.minHeight,
            maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + verticalPx * 2 else Constraints.Infinity,
        ),
    )
    layout(
        (placeable.width - horizontalPx * 2).coerceAtLeast(0),
        (placeable.height - verticalPx * 2).coerceAtLeast(0),
    ) {
        placeable.place(-horizontalPx, -verticalPx)
    }
}

private val focusRing @Composable get() = Border(BorderStroke(SsDimens.FocusRing, SsColors.Accent), shape = ButtonShape)

/** The screen frame: obsidian background with calm ambient emerald/cyan washes and overscan padding. */
@Composable
fun SsScreen(
    padded: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(SsColors.Background)
            .drawBehind {
                val minDim = min(size.width, size.height)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(SsColors.AmbientEmerald, Color.Transparent),
                        center = Offset(size.width * 0.22f, size.height * 0.16f),
                        radius = minDim * 0.9f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(SsColors.AmbientCyan, Color.Transparent),
                        center = Offset(size.width * 0.84f, size.height * 0.85f),
                        radius = minDim * 0.85f,
                    ),
                )
            }
            .then(
                if (padded) Modifier.padding(horizontal = SsDimens.ScreenH, vertical = SsDimens.ScreenV)
                else Modifier,
            ),
        content = content,
    )
}

/**
 * The app's TV button supporting [SsButtonStyle] hierarchy and a 2dp emerald focus ring.
 * [selected] marks the active tab or filter with an emerald tint and border.
 */
@Composable
fun SsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    style: SsButtonStyle = SsButtonStyle.SECONDARY,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val container = when {
        style == SsButtonStyle.PRIMARY -> SsColors.Accent
        style == SsButtonStyle.DANGER -> SsColors.DangerCardBg
        selected -> signalWash(SsSignalTone.GREEN)
        style == SsButtonStyle.SUBTLE -> SsColors.SurfaceAlt
        style == SsButtonStyle.GHOST -> Color.Transparent
        else -> SsColors.Button
    }
    val focusedContainer = when (style) {
        SsButtonStyle.PRIMARY -> SsColors.AccentSoft
        SsButtonStyle.DANGER -> SsColors.DangerCardBg.copy(alpha = 0.95f)
        SsButtonStyle.SUBTLE, SsButtonStyle.GHOST -> SsColors.Raised
        SsButtonStyle.SECONDARY -> SsColors.FocusButton
    }
    val restingContent = when {
        style == SsButtonStyle.PRIMARY -> SsColors.AccentInk
        style == SsButtonStyle.DANGER -> SsColors.DangerCardText
        selected -> SsColors.Accent
        style == SsButtonStyle.GHOST -> SsColors.TextSecondary
        else -> SsColors.TextBody
    }
    val focusedContent = when {
        style == SsButtonStyle.PRIMARY -> SsColors.AccentInk
        style == SsButtonStyle.DANGER -> SsColors.DangerCardText
        selected -> SsColors.AccentSoft
        else -> SsColors.TextPrimary
    }
    val restingBorder = when {
        style == SsButtonStyle.PRIMARY -> Border.None
        style == SsButtonStyle.DANGER -> Border(BorderStroke(1.dp, signalBorder(SsSignalTone.RED)), shape = ButtonShape)
        selected -> Border(BorderStroke(1.dp, signalBorder(SsSignalTone.GREEN)), shape = ButtonShape)
        style == SsButtonStyle.GHOST -> Border.None
        style == SsButtonStyle.SUBTLE -> Border(BorderStroke(1.dp, SsColors.BorderSubtle), shape = ButtonShape)
        else -> Border(BorderStroke(1.dp, SsColors.Border), shape = ButtonShape)
    }
    val activeFocusRing = when (style) {
        SsButtonStyle.DANGER -> Border(BorderStroke(SsDimens.FocusRing, SsColors.SignalRed), shape = ButtonShape)
        SsButtonStyle.PRIMARY -> Border(
            BorderStroke(SsDimens.FocusRing, SsColors.Accent),
            inset = 3.dp,
            shape = RoundedCornerShape(SsDimens.ButtonRadius + 3.dp),
        )
        else -> focusRing
    }

    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ButtonDefaults.shape(shape = ButtonShape),
        scale = ButtonDefaults.scale(focusedScale = 1.03f),
        colors = ButtonDefaults.colors(
            containerColor = container,
            contentColor = restingContent,
            focusedContainerColor = focusedContainer,
            focusedContentColor = focusedContent,
            pressedContainerColor = focusedContainer,
            pressedContentColor = focusedContent,
            disabledContainerColor = container.copy(alpha = 0.45f),
            disabledContentColor = SsColors.TextSecondary,
        ),
        border = ButtonDefaults.border(
            border = restingBorder,
            focusedBorder = activeFocusRing,
            pressedBorder = activeFocusRing,
        ),
        glow = ButtonDefaults.glow(),
        contentPadding = contentPadding,
        interactionSource = remember { ReplayingInteractionSource() },
        content = content,
    )
}

@Composable
fun SsButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    style: SsButtonStyle = SsButtonStyle.SECONDARY,
) {
    SsButton(onClick = onClick, modifier = modifier, enabled = enabled, selected = selected, style = style) {
        Text(
            label,
            style = if (style == SsButtonStyle.PRIMARY) SsType.Body.copy(fontWeight = FontWeight.SemiBold) else SsType.Body,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A clickable focusable row with uniform perimeter signal border and wash. */
@Composable
fun SsRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.NEUTRAL,
    content: @Composable BoxScope.() -> Unit,
) {
    val restingBorderWidth = if (tone == SsSignalTone.NEUTRAL) 1.dp else 1.5.dp
    val restingBorderColor = signalBorder(tone)
    val focusBorderColor = if (tone == SsSignalTone.NEUTRAL) SsColors.Accent else signalAccent(tone)

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = CardShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.012f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SsColors.Surface,
            contentColor = SsColors.TextBody,
            focusedContainerColor = SsColors.Raised,
            focusedContentColor = SsColors.TextPrimary,
            pressedContainerColor = SsColors.Raised,
            pressedContentColor = SsColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(restingBorderWidth, restingBorderColor), shape = CardShape),
            focusedBorder = Border(BorderStroke(SsDimens.FocusRing, focusBorderColor), shape = CardShape),
            pressedBorder = Border(BorderStroke(SsDimens.FocusRing, focusBorderColor), shape = CardShape),
        ),
        interactionSource = remember { ReplayingInteractionSource() },
    ) {
        Box(
            Modifier
                .clip(CardShape)
                .then(if (tone != SsSignalTone.NEUTRAL) Modifier.background(signalWash(tone)) else Modifier),
            propagateMinConstraints = true,
            content = content,
        )
    }
}

/** A non-focusable card with a uniform perimeter hairline or semantic [tone] border and wash. */
@Composable
fun SsCard(
    modifier: Modifier = Modifier,
    container: Color = SsColors.Surface,
    content: Color = SsColors.TextBody,
    tone: SsSignalTone = SsSignalTone.NEUTRAL,
    body: @Composable BoxScope.() -> Unit,
) {
    val useCustomWash = tone != SsSignalTone.NEUTRAL && container == SsColors.Surface
    val borderWidth = if (tone == SsSignalTone.NEUTRAL && container != SsColors.DangerCardBg) 1.dp else 1.5.dp
    val borderColor = if (container == SsColors.DangerCardBg && tone == SsSignalTone.NEUTRAL) {
        signalBorder(SsSignalTone.RED)
    } else {
        signalBorder(tone)
    }
    Surface(
        modifier = modifier,
        shape = CardShape,
        colors = SurfaceDefaults.colors(containerColor = container, contentColor = content),
    ) {
        Box(
            Modifier
                .clip(CardShape)
                .then(if (useCustomWash) Modifier.background(signalWash(tone)) else Modifier)
                .border(borderWidth, borderColor, CardShape),
            propagateMinConstraints = true,
            content = body,
        )
    }
}

/** Structured semantic card pairing uniform [SsSignalTone] border + wash + status icon/badge header. */
@Composable
fun SsSignalCard(
    tone: SsSignalTone,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    badgeLabel: String? = null,
    icon: SsIconKind? = null,
    body: @Composable ColumnScope.() -> Unit = {},
) {
    SsCard(modifier = modifier, tone = tone) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                        Text(
                            title,
                            style = SsType.Title,
                            color = SsColors.TextPrimary,
                            modifier = Modifier.weight(1f),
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
                Text(subtitle, style = SsType.Body, color = SsColors.TextSecondary)
            }
            body()
        }
    }
}

/** Clickable focusable signal row pairing semantic border/wash, optional warning/status icon, and badge. */
@Composable
fun SsSignalRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.NEUTRAL,
    subtitle: String? = null,
    icon: SsIconKind? = null,
    badgeLabel: String? = null,
    badgeIcon: SsIconKind? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    SsRow(onClick = onClick, modifier = modifier, tone = tone) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) {
                SsIcon(icon, tint = signalAccent(tone), size = 20.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = SsType.Body.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (badgeLabel != null) {
                SsSignalBadge(badgeLabel, tone = tone, icon = badgeIcon)
            }
            trailing()
        }
    }
}

/** Compact rounded pill colored by [SsSignalTone] with an optional leading glyph. */
@Composable
fun SsSignalBadge(
    label: String,
    tone: SsSignalTone,
    modifier: Modifier = Modifier,
    icon: SsIconKind? = null,
) {
    val bg = signalBadgeBg(tone)
    val fg = signalBadgeFg(tone)
    Row(
        modifier
            .background(bg, PillShape)
            .border(1.dp, signalBorder(tone), PillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            SsIcon(icon, tint = fg, size = 13.dp)
        }
        Text(
            label,
            style = SsType.Caption.copy(fontWeight = FontWeight.Medium),
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Smooth animated meter bar for storage, health, and capacity bars. */
@Composable
fun SsMeterBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    tone: SsSignalTone = SsSignalTone.GREEN,
    height: Dp = 8.dp,
    trackColor: Color = SsColors.SurfaceAlt,
) {
    val clamped by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 360),
        label = "meter",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(PillShape)
            .background(trackColor)
            .border(1.dp, SsColors.BorderSubtle, PillShape),
    ) {
        Box(
            Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(PillShape)
                .background(signalAccent(tone)),
        )
    }
}

/** Side-by-side before vs. after speed comparison bar with tabular timing readouts. */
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
            Text(label, style = SsType.Caption, color = SsColors.TextSecondary, modifier = Modifier.weight(1f))
            Text(
                value,
                style = SsType.Body.tabular().copy(fontWeight = FontWeight.SemiBold),
                color = if (tone == SsSignalTone.NEUTRAL) SsColors.TextBody else signalAccent(tone),
            )
        }
        SsMeterBar(fraction = fraction, tone = tone, height = 7.dp)
    }
}

/** D-pad focusable segmented selector with equal-width segments. */
@Composable
fun SsSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(SsColors.Surface, ButtonShape)
            .border(1.dp, SsColors.Border, ButtonShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            SsButton(
                label = option,
                onClick = { onSelect(index) },
                enabled = enabled,
                selected = selected,
                style = if (selected) SsButtonStyle.SECONDARY else SsButtonStyle.GHOST,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Equal-width tiles in rows of [columns]. Pads a short last row so columns stay aligned
 * for D-pad. Prefer this over content-sized wrapping buttons for modes and filters.
 */
@Composable
fun SsEqualTileRows(
    itemCount: Int,
    columns: Int = 2,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 12.dp,
    verticalSpacing: Dp = 10.dp,
    item: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    require(columns >= 1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(verticalSpacing)) {
        var index = 0
        while (index < itemCount) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                repeat(columns) { col ->
                    val i = index + col
                    if (i < itemCount) {
                        item(i, Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            index += columns
        }
    }
}

/**
 * D-pad focusable checkbox control without its own initial FocusRequester,
 * keeping first focus on list rows and filters per project focus rules.
 */
@Composable
fun SsCheckBox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    tone: SsSignalTone = SsSignalTone.GREEN,
) {
    val activeAccent = signalAccent(tone)
    val boxBg by animateColorAsState(
        targetValue = if (checked) activeAccent else SsColors.SurfaceAlt,
        animationSpec = tween(160),
        label = "check",
    )
    SsRow(
        onClick = { onCheckedChange(!checked) },
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(boxBg)
                    .border(
                        1.5.dp,
                        if (checked) activeAccent else SsColors.BorderStrong,
                        RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    SsIcon(SsIconKind.CHECK, tint = SsColors.AccentInk, size = 14.dp)
                }
            }
            if (label != null) {
                Text(label, style = SsType.Body, color = SsColors.TextPrimary)
            }
        }
    }
}

/**
 * A focusable settings switch: [SsColors.Surface] at rest, [SsColors.Raised] with the emerald
 * ring when focused (from [SsRow]), with an On/Off pill on the right. D-pad OK toggles it.
 */
@Composable
fun SsSwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onLabel: String,
    offLabel: String,
) {
    SsRow(onClick = { onChange(!checked) }, modifier = modifier, tone = if (checked) SsSignalTone.GREEN else SsSignalTone.NEUTRAL) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, style = SsType.Body, color = SsColors.TextPrimary, modifier = Modifier.weight(1f))
            SsPill(
                label = if (checked) onLabel else offLabel,
                background = if (checked) SsColors.OkPillBg else SsColors.SurfaceAlt,
                text = if (checked) SsColors.OkPillText else SsColors.TextSecondary,
            )
        }
    }
}

@Composable
fun SsPill(label: String, background: Color, text: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(background, PillShape)
            .border(1.dp, text.copy(alpha = 0.25f), PillShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(label, style = SsType.Caption, color = text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** A small emerald spinner (tv-material has no progress indicator). */
@Composable
fun SsSpinner(size: Dp = 20.dp, color: Color = SsColors.Accent) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )
    Canvas(Modifier.size(size)) {
        val stroke = 2.5.dp.toPx()
        drawArc(
            color = color.copy(alpha = 0.25f), startAngle = 0f, sweepAngle = 360f, useCenter = false,
            style = Stroke(stroke),
        )
        drawArc(
            color = color, startAngle = angle, sweepAngle = 100f, useCenter = false,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}
