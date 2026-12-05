package io.github.devjardins.sidespeed.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SsTokensTest {
    @Test
    fun revision5PaletteValuesAreExactAndDarkRoomSafe() {
        assertEquals(0xFF080C11, SsTokens.BACKGROUND)
        assertEquals(0xFF10161F, SsTokens.SURFACE)
        assertEquals(0xFF161F2B, SsTokens.SURFACE_ALT)
        assertEquals(0xFF1E2A3A, SsTokens.RAISED)
        assertEquals(0xFF243346, SsTokens.FOCUS_BUTTON)
        assertEquals(0xFFEEF2F7, SsTokens.TEXT_PRIMARY)
        assertEquals(0xFF34D399, SsTokens.ACCENT)
        assertEquals(0xFF052E1F, SsTokens.ACCENT_INK)
        assertEquals(0xFF14B8A6, SsTokens.LOGO_TEAL)
        assertEquals(0xFF38BDF8, SsTokens.CYAN)
        assertEquals(0xFFF5B74F, SsTokens.WARN_PILL_TEXT)
        assertEquals(0xFFFB923C, SsTokens.GLOW_TRUST)
        assertEquals(0xFFF87171, SsTokens.GLOW_UNREACHABLE)

        // Never use pure white for text tokens.
        assertNotEquals(0xFFFFFFFF, SsTokens.TEXT_PRIMARY)
        assertNotEquals(0xFFFFFFFF, SsTokens.TEXT_BODY)
    }

    @Test
    fun scrimIsBlackAtSixtyPercent() {
        // 0x99 alpha is 153/255 = 0.6, matching the old Color.Black.copy(alpha = 0.6f).
        assertEquals(0x99000000, SsTokens.SCRIM)
        assertEquals(0x99, (SsTokens.SCRIM ushr 24).toInt())
        assertEquals(0x000000, (SsTokens.SCRIM and 0xFFFFFF).toInt())
    }

    @Test
    fun trustAndWarnAndUnreachableSignalsRemainDistinct() {
        assertEquals(SsTokens.ACCENT, SsTokens.GLOW_LAN)
        assertEquals(SsTokens.CYAN, SsTokens.GLOW_TAILNET)
        assertNotEquals(SsTokens.GLOW_TRUST, SsTokens.WARN_PILL_TEXT)
        assertNotEquals(SsTokens.GLOW_TRUST, SsTokens.GLOW_UNREACHABLE)
        assertNotEquals(SsTokens.WARN_PILL_TEXT, SsTokens.GLOW_UNREACHABLE)
    }

    @Test
    fun signalEnumsAndTypeScaleExposeAllRevision5Cases() {
        assertEquals(
            listOf(
                SsSignalTone.NEUTRAL,
                SsSignalTone.GREEN,
                SsSignalTone.CYAN,
                SsSignalTone.AMBER,
                SsSignalTone.ORANGE,
                SsSignalTone.RED,
            ),
            SsSignalTone.entries,
        )
        assertEquals(
            listOf(
                SsButtonStyle.PRIMARY,
                SsButtonStyle.SECONDARY,
                SsButtonStyle.SUBTLE,
                SsButtonStyle.DANGER,
                SsButtonStyle.GHOST,
            ),
            SsButtonStyle.entries,
        )
        assertTrue(SsTokens.DISPLAY_SP > SsTokens.HEADLINE_SP)
        assertTrue(SsTokens.EYEBROW_SP < SsTokens.CAPTION_SP)
    }
}
