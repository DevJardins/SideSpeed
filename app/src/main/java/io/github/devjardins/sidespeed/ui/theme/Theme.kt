package io.github.devjardins.sidespeed.ui.theme

import android.text.TextUtils
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.l10n.AppLanguage
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.theme.SsTokens

/** Obsidian & Emerald-Cyan 2026 palette (Revision 5), backed by [SsTokens]. Never pure white; no lime. */
object SsColors {
    val Background = Color(SsTokens.BACKGROUND)
    val Surface = Color(SsTokens.SURFACE)
    val SurfaceAlt = Color(SsTokens.SURFACE_ALT)
    val Button = Color(SsTokens.BUTTON)
    val Raised = Color(SsTokens.RAISED)
    val FocusButton = Color(SsTokens.FOCUS_BUTTON)
    val Border = Color(SsTokens.BORDER)
    val BorderSubtle = Color(SsTokens.BORDER_SUBTLE)
    val BorderStrong = Color(SsTokens.BORDER_STRONG)
    val TextPrimary = Color(SsTokens.TEXT_PRIMARY)
    val TextBody = Color(SsTokens.TEXT_BODY)
    val TextSecondary = Color(SsTokens.TEXT_SECONDARY)
    val TextMuted = Color(SsTokens.TEXT_MUTED)
    val Accent = Color(SsTokens.ACCENT)
    val AccentSoft = Color(SsTokens.ACCENT_SOFT)
    val AccentInk = Color(SsTokens.ACCENT_INK)
    val LogoTeal = Color(SsTokens.LOGO_TEAL)
    val Cyan = Color(SsTokens.CYAN)
    val OkPillBg = Color(SsTokens.OK_PILL_BG)
    val OkPillText = Color(SsTokens.OK_PILL_TEXT)
    val WarnPillBg = Color(SsTokens.WARN_PILL_BG)
    val WarnPillText = Color(SsTokens.WARN_PILL_TEXT)
    val DangerCardBg = Color(SsTokens.DANGER_CARD_BG)
    val DangerCardText = Color(SsTokens.DANGER_CARD_TEXT)
    val InfoPillBg = Color(SsTokens.INFO_PILL_BG)
    val InfoPillText = Color(SsTokens.INFO_PILL_TEXT)

    val SignalGreen = Color(SsTokens.SIGNAL_GREEN)
    val SignalCyan = Color(SsTokens.SIGNAL_CYAN)
    val SignalAmber = Color(SsTokens.SIGNAL_AMBER)
    val SignalOrange = Color(SsTokens.SIGNAL_ORANGE)
    val SignalRed = Color(SsTokens.SIGNAL_RED)

    val Scrim = Color(SsTokens.SCRIM)
    val AmbientEmerald = Color(SsTokens.AMBIENT_EMERALD)
    val AmbientCyan = Color(SsTokens.AMBIENT_CYAN)
}

fun signalAccent(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> SsColors.TextSecondary
    SsSignalTone.GREEN -> SsColors.SignalGreen
    SsSignalTone.CYAN -> SsColors.SignalCyan
    SsSignalTone.AMBER -> SsColors.SignalAmber
    SsSignalTone.ORANGE -> SsColors.SignalOrange
    SsSignalTone.RED -> SsColors.SignalRed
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
    SsSignalTone.NEUTRAL -> SsColors.SurfaceAlt
    SsSignalTone.GREEN -> SsColors.OkPillBg
    SsSignalTone.CYAN -> SsColors.InfoPillBg
    SsSignalTone.AMBER, SsSignalTone.ORANGE -> SsColors.WarnPillBg
    SsSignalTone.RED -> SsColors.DangerCardBg
}

fun signalBadgeFg(tone: SsSignalTone): Color = when (tone) {
    SsSignalTone.NEUTRAL -> SsColors.TextSecondary
    SsSignalTone.GREEN -> SsColors.OkPillText
    SsSignalTone.CYAN -> SsColors.InfoPillText
    SsSignalTone.AMBER -> SsColors.SignalAmber
    SsSignalTone.ORANGE -> SsColors.SignalOrange
    SsSignalTone.RED -> SsColors.DangerCardText
}

val SsFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
)

/**
 * TV typography built on [SsFontFamily] with tabular numbers available via [tabular].
 * Colours stay unset so text inside focusable controls inherits focused/unfocused content colour.
 */
object SsType {
    val Display = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.DISPLAY_SP.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    )
    val Headline = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.HEADLINE_SP.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    )
    val Title = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.TITLE_SP.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val Body = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.BODY_SP.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
    )
    val Caption = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.CAPTION_SP.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
    )
    val Eyebrow = TextStyle(
        fontFamily = SsFontFamily,
        fontSize = SsTokens.EYEBROW_SP.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
    )
}

/** Applies tabular numeral figures so timings, storage counts, and gauges align cleanly. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Spacing and layout geometry tokens. [ScreenH] keeps content inside the overscan-safe area. */
object SsDimens {
    val ScreenH = 48.dp
    val ScreenV = 32.dp
    val FocusRing = 2.dp
    val Icon = 36.dp
    val RailWidth = 220.dp
    val RailCollapsedWidth = 76.dp
    val CardRadius = 14.dp
    val ButtonRadius = 10.dp
}

private val colorScheme = darkColorScheme(
    primary = SsColors.Accent,
    onPrimary = SsColors.AccentInk,
    secondary = SsColors.Cyan,
    background = SsColors.Background,
    onBackground = SsColors.TextBody,
    surface = SsColors.Surface,
    onSurface = SsColors.TextBody,
    surfaceVariant = SsColors.SurfaceAlt,
    onSurfaceVariant = SsColors.TextSecondary,
    border = SsColors.Accent,
    error = SsColors.DangerCardText,
    errorContainer = SsColors.DangerCardBg,
    onErrorContainer = SsColors.DangerCardText,
)

private val typography = Typography(
    displaySmall = SsType.Display,
    headlineLarge = SsType.Headline,
    headlineMedium = SsType.Headline,
    headlineSmall = SsType.Title,
    titleLarge = SsType.Title,
    titleMedium = SsType.Title,
    titleSmall = SsType.Body,
    bodyLarge = SsType.Body,
    bodyMedium = SsType.Body,
    bodySmall = SsType.Caption,
    labelLarge = SsType.Body,
    labelMedium = SsType.Caption,
    labelSmall = SsType.Eyebrow,
)

@Composable
fun SideSpeedTheme(content: @Composable () -> Unit) {
    // The MainActivity root: layout follows the language actually shown, so a chosen
    // language that never shipped (or a device language with no translation) keeps
    // English text left to right. Debug ar-XB still maps to itself, so it stays RTL.
    val direction =
        if (TextUtils.getLayoutDirectionFromLocale(AppLanguage.effectiveLocale(LocalContext.current)) ==
            View.LAYOUT_DIRECTION_RTL
        ) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
    }
}
