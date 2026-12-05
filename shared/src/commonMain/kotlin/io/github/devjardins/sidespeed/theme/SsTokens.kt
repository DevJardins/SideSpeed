package io.github.devjardins.sidespeed.theme

/**
 * Semantic signal tones shared across TV cards, Companion TV cards, check-up items, tools, and badges.
 */
enum class SsSignalTone {
    NEUTRAL,
    GREEN,
    CYAN,
    AMBER,
    ORANGE,
    RED,
}

/**
 * Shared button hierarchy across TV and Companion surfaces.
 */
enum class SsButtonStyle {
    PRIMARY,
    SECONDARY,
    SUBTLE,
    DANGER,
    GHOST,
}

/**
 * Obsidian & Emerald-Cyan 2026 design tokens (Revision 5), shared by the TV app and Companion.
 * Colours are ARGB as Long so this module stays toolkit-free. Never pure white; no lime.
 */
object SsTokens {
    // Obsidian layered surfaces
    const val BACKGROUND = 0xFF080C11
    const val SURFACE = 0xFF10161F
    const val SURFACE_ALT = 0xFF161F2B
    const val BUTTON = 0xFF161F2B
    const val RAISED = 0xFF1E2A3A
    const val FOCUS_BUTTON = 0xFF243346

    /** Modal scrim: black at 60% alpha (0x99 = 153/255). */
    const val SCRIM = 0x99000000

    // Hairline borders & dividers
    const val BORDER = 0x1FFFFFFF
    const val BORDER_SUBTLE = 0x12FFFFFF
    const val BORDER_STRONG = 0x2EFFFFFF

    // Crisp cool-mist ink (never pure white)
    const val TEXT_PRIMARY = 0xFFEEF2F7
    const val TEXT_BODY = 0xFFD0D9E6
    const val TEXT_SECONDARY = 0xFF8C9BB0
    const val TEXT_MUTED = 0xFF5D6C80

    // Primary emerald & cyan live accents
    const val ACCENT = 0xFF34D399
    const val ACCENT_SOFT = 0xFF6EE7B7
    const val ACCENT_INK = 0xFF052E1F
    /** Deep teal stop of the logo bolt gradient (`SsLogoMark` / QR badge): ACCENT_SOFT -> ACCENT -> LOGO_TEAL. */
    const val LOGO_TEAL = 0xFF14B8A6
    const val CYAN = 0xFF38BDF8

    // Semantic pill / status fills & inks
    const val OK_PILL_BG = 0xFF112921
    const val OK_PILL_TEXT = 0xFF6EE7B7
    const val WARN_PILL_BG = 0xFF2A2112
    const val WARN_PILL_TEXT = 0xFFF5B74F
    const val DANGER_CARD_BG = 0xFF2C1619
    const val DANGER_CARD_TEXT = 0xFFFCA5A5
    const val INFO_PILL_BG = 0xFF102436
    const val INFO_PILL_TEXT = 0xFF7DD3FC

    /** TV card reach & signal accents: emerald (LAN), cyan (Tailnet), orange (Trust), coral (Unreachable). */
    const val GLOW_LAN = ACCENT
    const val GLOW_TAILNET = CYAN
    const val GLOW_UNREACHABLE = 0xFFF87171
    /** Warm orange for a TV waiting to be trusted (distinct from amber warning and coral danger). */
    const val GLOW_TRUST = 0xFFFB923C

    // Signal tone accents, borders, and washes
    const val SIGNAL_GREEN = ACCENT
    const val SIGNAL_CYAN = CYAN
    const val SIGNAL_AMBER = WARN_PILL_TEXT
    const val SIGNAL_ORANGE = GLOW_TRUST
    const val SIGNAL_RED = GLOW_UNREACHABLE

    const val SIGNAL_NEUTRAL_BORDER = BORDER
    const val SIGNAL_GREEN_BORDER = 0x7A34D399
    const val SIGNAL_CYAN_BORDER = 0x7A38BDF8
    const val SIGNAL_AMBER_BORDER = 0x7AF5B74F
    const val SIGNAL_ORANGE_BORDER = 0x7AFB923C
    const val SIGNAL_RED_BORDER = 0x7AF87171

    const val SIGNAL_GREEN_WASH = 0x1734D399
    const val SIGNAL_CYAN_WASH = 0x1738BDF8
    const val SIGNAL_AMBER_WASH = 0x17F5B74F
    const val SIGNAL_ORANGE_WASH = 0x17FB923C
    const val SIGNAL_RED_WASH = 0x17F87171

    // Subtle canvas radial washes
    const val AMBIENT_EMERALD = 0x1834D399
    const val AMBIENT_CYAN = 0x1238BDF8

    /** Type sizes in sp. */
    const val DISPLAY_SP = 34
    const val HEADLINE_SP = 28
    const val TITLE_SP = 20
    const val BODY_SP = 16
    const val CAPTION_SP = 13
    const val EYEBROW_SP = 11
}
