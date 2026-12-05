package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.brand_sidespeed
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Resolution-independent vector icons shared by Phone and Desktop Companion. */
enum class SsIconKind {
    OVERVIEW,
    APPS,
    TOOLS,
    SETTINGS,
    INSTALL,
    BACK,
    CHEVRON_RIGHT,
    CLOSE,
    PLUS,
    SEARCH,
    CHECK,
    CHECK_CIRCLE,
    WARNING,
    SHIELD_ALERT,
    WIFI,
    TAILNET,
    LOCK,
    BOLT,
    REFRESH,
    INFO,
    TRASH,
    TV,
    TIMER,
    STORAGE,
    HOME,
    POWER,
    SHARE,
    COFFEE,
}

/** Obsidian-and-emerald SideSpeed lightning bolt vector mark. */
@Composable
fun SsLogoMark(
    size: Dp,
    modifier: Modifier = Modifier,
    showContainer: Boolean = true,
) {
    val brandLabel = stringResource(Res.string.brand_sidespeed)
    Canvas(modifier.size(size).semantics { contentDescription = brandLabel }) {
        val w = this.size.width
        val h = this.size.height
        val pad = if (showContainer) w * 0.19f else w * 0.04f
        val usable = w - pad * 2f

        if (showContainer) {
            val radius = CornerRadius(w * 0.24f, w * 0.24f)
            drawRoundRect(color = Ss.background, cornerRadius = radius)
            drawRoundRect(
                brush = Brush.radialGradient(
                    colors = listOf(Ss.accent.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(w * 0.36f, h * 0.28f),
                    radius = w * 0.85f,
                ),
                cornerRadius = radius,
            )
            drawRoundRect(
                color = Ss.accent.copy(alpha = 0.38f),
                cornerRadius = radius,
                style = Stroke(width = (w * 0.032f).coerceAtLeast(1.dp.toPx())),
            )
        }

        val bolt = Path().apply {
            fun pt(x: Float, y: Float) = Offset(pad + (x / 24f) * usable, pad + (y / 24f) * usable)
            val p0 = pt(13.6f, 2.4f)
            moveTo(p0.x, p0.y)
            listOf(
                pt(4.6f, 13.4f),
                pt(11.1f, 13.4f),
                pt(10.4f, 21.6f),
                pt(19.4f, 10.6f),
                pt(12.9f, 10.6f),
            ).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(
            path = bolt,
            brush = Brush.linearGradient(
                colors = listOf(Ss.accentSoft, Ss.accent, Color(0xFF14B8A6)),
                start = Offset(pad, pad),
                end = Offset(w - pad, h - pad),
            ),
        )
    }
}

/** Draws a crisp [SsIconKind] in a 24x24 viewport, automatically mirroring directional arrows in RTL. */
@Composable
fun SsIcon(
    kind: SsIconKind,
    tint: Color = Ss.textPrimary,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val mirror = LocalLayoutDirection.current == LayoutDirection.Rtl &&
        (kind == SsIconKind.BACK || kind == SsIconKind.CHEVRON_RIGHT)
    Canvas(modifier.size(size)) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f
        val strokePx = 1.9f
        withTransform({
            scale(scaleX = if (mirror) -sx else sx, scaleY = sy, pivot = Offset.Zero)
            if (mirror) translate(left = -24f, top = 0f)
        }) {
            drawSsIcon(kind, tint, strokePx)
        }
    }
}

private fun DrawScope.drawSsIcon(kind: SsIconKind, tint: Color, sw: Float) {
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (kind) {
        SsIconKind.OVERVIEW -> {
            drawRoundRect(tint, Offset(3.5f, 3.5f), Size(6.8f, 17f), CornerRadius(1.8f, 1.8f), style = stroke)
            drawRoundRect(tint, Offset(13.7f, 3.5f), Size(6.8f, 6.8f), CornerRadius(1.8f, 1.8f), style = stroke)
            drawRoundRect(tint, Offset(13.7f, 13.7f), Size(6.8f, 6.8f), CornerRadius(1.8f, 1.8f), style = stroke)
        }
        SsIconKind.APPS -> {
            val r = CornerRadius(1.8f, 1.8f)
            drawRoundRect(tint, Offset(3.5f, 3.5f), Size(6.8f, 6.8f), r, style = stroke)
            drawRoundRect(tint, Offset(13.7f, 3.5f), Size(6.8f, 6.8f), r, style = stroke)
            drawRoundRect(tint, Offset(3.5f, 13.7f), Size(6.8f, 6.8f), r, style = stroke)
            drawRoundRect(tint, Offset(13.7f, 13.7f), Size(6.8f, 6.8f), r, style = stroke)
        }
        SsIconKind.TOOLS -> {
            drawSliderRow(6f, 9f, tint, sw)
            drawSliderRow(12f, 15.5f, tint, sw)
            drawSliderRow(18f, 10.5f, tint, sw)
        }
        SsIconKind.SETTINGS -> {
            drawCircle(tint, radius = 3.1f, center = Offset(12f, 12f), style = stroke)
            drawCircle(tint, radius = 7.4f, center = Offset(12f, 12f), style = stroke)
            for (i in 0 until 8) {
                val rad = (i * 45.0) * (PI / 180.0)
                val x1 = 12f + (cos(rad) * 7.4).toFloat()
                val y1 = 12f + (sin(rad) * 7.4).toFloat()
                val x2 = 12f + (cos(rad) * 9.8).toFloat()
                val y2 = 12f + (sin(rad) * 9.8).toFloat()
                drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
        SsIconKind.INSTALL -> {
            drawLine(tint, Offset(12f, 3.5f), Offset(12f, 14.5f), sw, StrokeCap.Round)
            val head = Path().apply {
                moveTo(7.5f, 10f)
                lineTo(12f, 14.8f)
                lineTo(16.5f, 10f)
            }
            drawPath(head, tint, style = stroke)
            val tray = Path().apply {
                moveTo(4f, 15.5f)
                lineTo(4f, 19.5f)
                lineTo(20f, 19.5f)
                lineTo(20f, 15.5f)
            }
            drawPath(tray, tint, style = stroke)
        }
        SsIconKind.BACK -> {
            val p = Path().apply {
                moveTo(15f, 5.5f)
                lineTo(8.5f, 12f)
                lineTo(15f, 18.5f)
            }
            drawPath(p, tint, style = stroke)
        }
        SsIconKind.CHEVRON_RIGHT -> {
            val p = Path().apply {
                moveTo(9f, 5.5f)
                lineTo(15.5f, 12f)
                lineTo(9f, 18.5f)
            }
            drawPath(p, tint, style = stroke)
        }
        SsIconKind.CLOSE -> {
            drawLine(tint, Offset(6f, 6f), Offset(18f, 18f), sw, StrokeCap.Round)
            drawLine(tint, Offset(18f, 6f), Offset(6f, 18f), sw, StrokeCap.Round)
        }
        SsIconKind.PLUS -> {
            drawLine(tint, Offset(12f, 5f), Offset(12f, 19f), sw, StrokeCap.Round)
            drawLine(tint, Offset(5f, 12f), Offset(19f, 12f), sw, StrokeCap.Round)
        }
        SsIconKind.SEARCH -> {
            drawCircle(tint, radius = 6.2f, center = Offset(10.5f, 10.5f), style = stroke)
            drawLine(tint, Offset(15.1f, 15.1f), Offset(20f, 20f), sw, StrokeCap.Round)
        }
        SsIconKind.CHECK -> {
            val p = Path().apply {
                moveTo(5f, 12.6f)
                lineTo(9.8f, 17.3f)
                lineTo(19f, 7.2f)
            }
            drawPath(p, tint, style = stroke)
        }
        SsIconKind.CHECK_CIRCLE -> {
            drawCircle(tint, radius = 9f, center = Offset(12f, 12f), style = stroke)
            val p = Path().apply {
                moveTo(8.2f, 12.2f)
                lineTo(11f, 15f)
                lineTo(16.2f, 9.4f)
            }
            drawPath(p, tint, style = stroke)
        }
        SsIconKind.WARNING -> {
            val tri = Path().apply {
                moveTo(12f, 3.6f)
                lineTo(20.8f, 19.2f)
                lineTo(3.2f, 19.2f)
                close()
            }
            drawPath(tri, tint, style = stroke)
            drawLine(tint, Offset(12f, 9.4f), Offset(12f, 13.6f), sw, StrokeCap.Round)
            drawCircle(tint, radius = 1.05f, center = Offset(12f, 16.5f))
        }
        SsIconKind.SHIELD_ALERT -> {
            val shield = Path().apply {
                moveTo(12f, 3f)
                lineTo(19.5f, 6.2f)
                lineTo(19.5f, 12f)
                lineTo(12f, 21f)
                lineTo(4.5f, 12f)
                lineTo(4.5f, 6.2f)
                close()
            }
            drawPath(shield, tint, style = stroke)
            drawLine(tint, Offset(12f, 8.2f), Offset(12f, 13f), sw, StrokeCap.Round)
            drawCircle(tint, radius = 1.05f, center = Offset(12f, 16.1f))
        }
        SsIconKind.WIFI -> {
            drawCircle(tint, radius = 1.3f, center = Offset(12f, 18.2f))
            for (r in listOf(4.6f, 8.6f, 12.6f)) {
                drawArc(
                    color = tint,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(12f - r, 18.2f - r),
                    size = Size(r * 2f, r * 2f),
                    style = stroke,
                )
            }
        }
        SsIconKind.TAILNET -> {
            val top = Offset(12f, 5.2f)
            val left = Offset(5.8f, 17.5f)
            val right = Offset(18.2f, 17.5f)
            drawLine(tint, top, left, sw * 0.85f, StrokeCap.Round)
            drawLine(tint, top, right, sw * 0.85f, StrokeCap.Round)
            drawLine(tint, left, right, sw * 0.85f, StrokeCap.Round)
            drawCircle(tint, radius = 2.2f, center = top)
            drawCircle(tint, radius = 2.2f, center = left)
            drawCircle(tint, radius = 2.2f, center = right)
        }
        SsIconKind.LOCK -> {
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(8f, 3.8f),
                size = Size(8f, 7f),
                style = stroke,
            )
            drawRoundRect(tint, Offset(5.2f, 10.6f), Size(13.6f, 9.6f), CornerRadius(2.4f, 2.4f), style = stroke)
            drawCircle(tint, radius = 1.15f, center = Offset(12f, 15.4f))
        }
        SsIconKind.BOLT -> {
            val bolt = Path().apply {
                moveTo(13.6f, 2.6f)
                lineTo(4.8f, 13.4f)
                lineTo(11.1f, 13.4f)
                lineTo(10.4f, 21.4f)
                lineTo(19.2f, 10.6f)
                lineTo(12.9f, 10.6f)
                close()
            }
            drawPath(bolt, tint)
        }
        SsIconKind.REFRESH -> {
            drawArc(
                color = tint,
                startAngle = -50f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(4.4f, 4.4f),
                size = Size(15.2f, 15.2f),
                style = stroke,
            )
            val head = Path().apply {
                moveTo(16.2f, 4.2f)
                lineTo(19.5f, 7.6f)
                lineTo(15.2f, 8.6f)
            }
            drawPath(head, tint, style = stroke)
        }
        SsIconKind.INFO -> {
            drawCircle(tint, radius = 9f, center = Offset(12f, 12f), style = stroke)
            drawLine(tint, Offset(12f, 11.2f), Offset(12f, 16.2f), sw, StrokeCap.Round)
            drawCircle(tint, radius = 1.05f, center = Offset(12f, 8.2f))
        }
        SsIconKind.TRASH -> {
            drawLine(tint, Offset(4.8f, 6.5f), Offset(19.2f, 6.5f), sw, StrokeCap.Round)
            drawLine(tint, Offset(9.5f, 4f), Offset(14.5f, 4f), sw, StrokeCap.Round)
            val bin = Path().apply {
                moveTo(6.8f, 6.5f)
                lineTo(7.8f, 19.6f)
                lineTo(16.2f, 19.6f)
                lineTo(17.2f, 6.5f)
            }
            drawPath(bin, tint, style = stroke)
        }
        SsIconKind.TV -> {
            drawRoundRect(tint, Offset(3f, 4.8f), Size(18f, 11.6f), CornerRadius(2f, 2f), style = stroke)
            drawLine(tint, Offset(12f, 16.4f), Offset(12f, 19.5f), sw, StrokeCap.Round)
            drawLine(tint, Offset(8.2f, 19.5f), Offset(15.8f, 19.5f), sw, StrokeCap.Round)
        }
        SsIconKind.TIMER -> {
            drawLine(tint, Offset(9.8f, 3.2f), Offset(14.2f, 3.2f), sw, StrokeCap.Round)
            drawCircle(tint, radius = 7.4f, center = Offset(12f, 13.2f), style = stroke)
            drawLine(tint, Offset(12f, 13.2f), Offset(15.6f, 9.8f), sw, StrokeCap.Round)
        }
        SsIconKind.STORAGE -> {
            drawRoundRect(tint, Offset(3.5f, 5f), Size(17f, 14f), CornerRadius(2.2f, 2.2f), style = stroke)
            drawLine(tint, Offset(3.5f, 12f), Offset(20.5f, 12f), sw, StrokeCap.Round)
            drawCircle(tint, radius = 1f, center = Offset(7.2f, 8.5f))
            drawCircle(tint, radius = 1f, center = Offset(7.2f, 15.5f))
        }
        SsIconKind.HOME -> {
            val roof = Path().apply {
                moveTo(3.5f, 11f)
                lineTo(12f, 3.8f)
                lineTo(20.5f, 11f)
            }
            drawPath(roof, tint, style = stroke)
            val walls = Path().apply {
                moveTo(6.2f, 9.4f)
                lineTo(6.2f, 19.8f)
                lineTo(17.8f, 19.8f)
                lineTo(17.8f, 9.4f)
            }
            drawPath(walls, tint, style = stroke)
        }
        SsIconKind.POWER -> {
            drawLine(tint, Offset(12f, 3.6f), Offset(12f, 11.2f), sw, StrokeCap.Round)
            drawArc(
                color = tint,
                startAngle = -52f,
                sweepAngle = 284f,
                useCenter = false,
                topLeft = Offset(4.4f, 5.2f),
                size = Size(15.2f, 15.2f),
                style = stroke,
            )
        }
        SsIconKind.SHARE -> {
            val p1 = Offset(17.5f, 5.5f)
            val p2 = Offset(6.5f, 12f)
            val p3 = Offset(17.5f, 18.5f)
            drawLine(tint, p2, p1, sw, StrokeCap.Round)
            drawLine(tint, p2, p3, sw, StrokeCap.Round)
            drawCircle(tint, radius = 2.4f, center = p1)
            drawCircle(tint, radius = 2.4f, center = p2)
            drawCircle(tint, radius = 2.4f, center = p3)
        }
        SsIconKind.COFFEE -> {
            val cup = Path().apply {
                moveTo(4.5f, 9f)
                lineTo(4.5f, 15.2f)
                quadraticTo(4.5f, 18.8f, 8.2f, 18.8f)
                lineTo(11.8f, 18.8f)
                quadraticTo(15.5f, 18.8f, 15.5f, 15.2f)
                lineTo(15.5f, 9f)
                close()
            }
            drawPath(cup, tint, style = stroke)
            val handle = Path().apply {
                moveTo(15.5f, 10.6f)
                lineTo(18f, 10.6f)
                quadraticTo(20f, 10.6f, 20f, 12.6f)
                lineTo(20f, 13.4f)
                quadraticTo(20f, 15.4f, 18f, 15.4f)
                lineTo(15.5f, 15.4f)
            }
            drawPath(handle, tint, style = stroke)
            drawLine(tint, Offset(3.5f, 20.6f), Offset(16.5f, 20.6f), sw, StrokeCap.Round)
            drawLine(tint, Offset(8f, 6.2f), Offset(8f, 3.8f), sw, StrokeCap.Round)
            drawLine(tint, Offset(12f, 6.2f), Offset(12f, 3.8f), sw, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawSliderRow(y: Float, knobX: Float, tint: Color, sw: Float) {
    val gap = 2.4f
    if (knobX - gap > 3.8f) {
        drawLine(tint, Offset(3.8f, y), Offset(knobX - gap, y), sw, StrokeCap.Round)
    }
    if (knobX + gap < 20.2f) {
        drawLine(tint, Offset(knobX + gap, y), Offset(20.2f, y), sw, StrokeCap.Round)
    }
    drawCircle(tint, radius = 2.1f, center = Offset(knobX, y), style = Stroke(sw))
}
