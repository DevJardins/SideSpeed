package io.github.devjardins.sidespeed.ui.apps

import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.resolve
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateBannerTest {
    @Test
    fun updateBannerManual_english_is_unchanged() {
        assertEquals(
            "In Downloader, enter 3503400, or go to sidespeed.app/tv.",
            updateBannerManual().english(),
        )
    }

    @Test
    fun updateBanner_doesNotAutoRequestFocus_onComposition() {
        // New contract: a late banner must not steal Overview focus from Home.
        // No prior test asserted initial dismiss focus; this replaces that implicit
        // expectation (Dismiss stays reachable by D-pad in natural order, and
        // starting an update is never the focused one-press action on arrival).
        val source = sourceFile("ui/apps/UpdateBanner.kt").readText()
        assertFalse(source.contains("requestFocus()"))
        assertFalse(source.contains("dismissFocus"))
        assertTrue(source.contains("update_banner_dismiss"))
    }

    @Test
    fun updatePrompt_isTrueModal_andUsesScrimToken() {
        val source = sourceFile("ui/about/AboutScreen.kt").readText()
        assertTrue(source.contains("Dialog("))
        assertTrue(source.contains("focusGroup()"))
        assertTrue(source.contains("SsColors.Scrim"))
        assertFalse(source.contains("Color.Black.copy(alpha = 0.6f)"))
    }

    private fun sourceFile(relative: String): File {
        val direct = File("src/main/java/io/github/devjardins/sidespeed/$relative")
        if (direct.isFile) return direct
        val fromRoot = File("app/src/main/java/io/github/devjardins/sidespeed/$relative")
        if (fromRoot.isFile) return fromRoot
        error("Could not find $relative from ${File(".").absolutePath}")
    }

    @Test
    fun updateBannerManual_rtl_isolates_code_and_url() {
        assertEquals(
            "In Downloader, enter \u20663503400\u2069, or go to \u2066sidespeed.app/tv\u2069.",
            updateBannerManual().resolve(EnglishStrings, rtl = true),
        )
    }
}
