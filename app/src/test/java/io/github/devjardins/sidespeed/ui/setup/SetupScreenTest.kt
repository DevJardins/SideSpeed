package io.github.devjardins.sidespeed.ui.setup

import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.resolve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupScreenTest {
    @Test
    fun setupWarningKeepsAdbCaveatsAndOnlyPointsSupportedTvsToRestartRecovery() {
        val googleTv = setupWarningTexts(isFireOs = false, sdkInt = 34).map { it.english() }
        val fireTv = setupWarningTexts(isFireOs = true, sdkInt = 34).map { it.english() }
        val olderTv = setupWarningTexts(isFireOs = false, sdkInt = 29).map { it.english() }

        val warning = googleTv.first()
        assertTrue(warning.contains("ADB debugging must stay on"))
        assertTrue(warning.contains("Anyone on your network could ask your TV for access."))
        assertTrue(warning.contains("installs updates"))
        assertTrue(warning.contains("Tools"))
        assertEquals(listOf(warning), fireTv)
        assertEquals(listOf(warning), olderTv)
        assertTrue(googleTv.drop(1).single().contains("“Auto-start helper” in Tools"))
    }

    @Test
    fun setupFireOsCompanionHint_english_is_unchanged() {
        assertEquals(
            "Open SideSpeed Companion on your phone or computer. It starts the helper for you. Get it from github.com/DevJardins/SideSpeed/releases",
            setupFireOsCompanionHint().english(),
        )
    }

    @Test
    fun setupFireOsCompanionHint_rtl_isolates_url() {
        assertEquals(
            "Open SideSpeed Companion on your phone or computer. It starts the helper for you. Get it from \u2066github.com/DevJardins/SideSpeed/releases\u2069",
            setupFireOsCompanionHint().resolve(EnglishStrings, rtl = true),
        )
    }
}
