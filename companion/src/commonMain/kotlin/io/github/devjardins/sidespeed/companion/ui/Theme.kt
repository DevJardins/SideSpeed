package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.plus_jakarta_sans_bold
import io.github.devjardins.sidespeed.companion.resources.plus_jakarta_sans_medium
import io.github.devjardins.sidespeed.companion.resources.plus_jakarta_sans_regular
import io.github.devjardins.sidespeed.companion.resources.plus_jakarta_sans_semibold
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.theme.SsTokens
import org.jetbrains.compose.resources.Font

const val SsTabularNumsFeature = "tnum"

val LocalSsFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.SansSerif }

object Ss {
    val background = Color(SsTokens.BACKGROUND)
    val surface = Color(SsTokens.SURFACE)
    val surfaceAlt = Color(SsTokens.SURFACE_ALT)
    val button = Color(SsTokens.BUTTON)
    val raised = Color(SsTokens.RAISED)
    val focusButton = Color(SsTokens.FOCUS_BUTTON)
    val border = Color(SsTokens.BORDER)
    val borderSubtle = Color(SsTokens.BORDER_SUBTLE)
    val borderStrong = Color(SsTokens.BORDER_STRONG)
    val textPrimary = Color(SsTokens.TEXT_PRIMARY)
    val textBody = Color(SsTokens.TEXT_BODY)
    val textSecondary = Color(SsTokens.TEXT_SECONDARY)
    val textMuted = Color(SsTokens.TEXT_MUTED)
    val accent = Color(SsTokens.ACCENT)
    val accentSoft = Color(SsTokens.ACCENT_SOFT)
    val accentInk = Color(SsTokens.ACCENT_INK)
    val logoTeal = Color(SsTokens.LOGO_TEAL)
    val cyan = Color(SsTokens.CYAN)
    val okBg = Color(SsTokens.OK_PILL_BG)
    val okText = Color(SsTokens.OK_PILL_TEXT)
    val warnBg = Color(SsTokens.WARN_PILL_BG)
    val warnText = Color(SsTokens.WARN_PILL_TEXT)
    val dangerBg = Color(SsTokens.DANGER_CARD_BG)
    val dangerText = Color(SsTokens.DANGER_CARD_TEXT)
    val infoBg = Color(SsTokens.INFO_PILL_BG)
    val infoText = Color(SsTokens.INFO_PILL_TEXT)

    /** TV card glows & signals: emerald (LAN), cyan (Tailnet), orange (Trust), coral (Unreachable). */
    val glowLan = Color(SsTokens.GLOW_LAN)
    val glowTailnet = Color(SsTokens.GLOW_TAILNET)
    val glowTrust = Color(SsTokens.GLOW_TRUST)
    val glowUnreachable = Color(SsTokens.GLOW_UNREACHABLE)

    val signalGreen = Color(SsTokens.SIGNAL_GREEN)
    val signalCyan = Color(SsTokens.SIGNAL_CYAN)
    val signalAmber = Color(SsTokens.SIGNAL_AMBER)
    val signalOrange = Color(SsTokens.SIGNAL_ORANGE)
    val signalRed = Color(SsTokens.SIGNAL_RED)

    val scrim = Color(SsTokens.SCRIM)
    val ambientEmerald = Color(SsTokens.AMBIENT_EMERALD)
    val ambientCyan = Color(SsTokens.AMBIENT_CYAN)

    /** Companion typographic scale (sp). Font family is injected via [LocalSsFontFamily] in [SsText]. */
    val display = TextStyle(
        color = textPrimary,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    )
    val title = TextStyle(
        color = textPrimary,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    )
    val heading = TextStyle(
        color = textPrimary,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val body = TextStyle(
        color = textBody,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
    )
    val caption = TextStyle(
        color = textSecondary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
    )
    val eyebrow = TextStyle(
        color = textSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
    )
}

fun signalAccent(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> Ss.textSecondary
    SsSignalTone.GREEN -> Ss.signalGreen
    SsSignalTone.CYAN -> Ss.signalCyan
    SsSignalTone.AMBER -> Ss.signalAmber
    SsSignalTone.ORANGE -> Ss.signalOrange
    SsSignalTone.RED -> Ss.signalRed
}

fun signalBorder(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> Color(SsTokens.SIGNAL_NEUTRAL_BORDER)
    SsSignalTone.GREEN -> Color(SsTokens.SIGNAL_GREEN_BORDER)
    SsSignalTone.CYAN -> Color(SsTokens.SIGNAL_CYAN_BORDER)
    SsSignalTone.AMBER -> Color(SsTokens.SIGNAL_AMBER_BORDER)
    SsSignalTone.ORANGE -> Color(SsTokens.SIGNAL_ORANGE_BORDER)
    SsSignalTone.RED -> Color(SsTokens.SIGNAL_RED_BORDER)
}

fun signalWash(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> Color.Transparent
    SsSignalTone.GREEN -> Color(SsTokens.SIGNAL_GREEN_WASH)
    SsSignalTone.CYAN -> Color(SsTokens.SIGNAL_CYAN_WASH)
    SsSignalTone.AMBER -> Color(SsTokens.SIGNAL_AMBER_WASH)
    SsSignalTone.ORANGE -> Color(SsTokens.SIGNAL_ORANGE_WASH)
    SsSignalTone.RED -> Color(SsTokens.SIGNAL_RED_WASH)
}

fun signalBadgeBg(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> Ss.surfaceAlt
    SsSignalTone.GREEN -> Ss.okBg
    SsSignalTone.CYAN -> Ss.infoBg
    SsSignalTone.AMBER, SsSignalTone.ORANGE -> Ss.warnBg
    SsSignalTone.RED -> Ss.dangerBg
}

fun signalBadgeFg(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> Ss.textSecondary
    SsSignalTone.GREEN -> Ss.okText
    SsSignalTone.CYAN -> Ss.infoText
    SsSignalTone.AMBER -> Ss.signalAmber
    SsSignalTone.ORANGE -> Ss.signalOrange
    SsSignalTone.RED -> Ss.dangerText
}

fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = SsTabularNumsFeature)

/** Provides the bundled Plus Jakarta Sans font family to all Companion UI primitives. */
@Composable
fun SideSpeedCompanionTheme(content: @Composable () -> Unit) {
    val regular = Font(Res.font.plus_jakarta_sans_regular, FontWeight.Normal)
    val medium = Font(Res.font.plus_jakarta_sans_medium, FontWeight.Medium)
    val semibold = Font(Res.font.plus_jakarta_sans_semibold, FontWeight.SemiBold)
    val bold = Font(Res.font.plus_jakarta_sans_bold, FontWeight.Bold)
    val family = remember(regular, medium, semibold, bold) {
        FontFamily(regular, medium, semibold, bold)
    }
    CompositionLocalProvider(LocalSsFontFamily provides family, content = content)
}

@Composable
fun SsText(
    text: String,
    style: TextStyle = Ss.body,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val resolved = if (style.fontFamily == null) style.copy(fontFamily = LocalSsFontFamily.current) else style
    BasicText(text, modifier, resolved, maxLines = maxLines, overflow = overflow)
}
