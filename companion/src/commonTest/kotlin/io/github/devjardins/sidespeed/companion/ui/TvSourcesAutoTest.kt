package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.companion.remote.RemoteSource
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvSourcesAutoTest {
    private fun row(kind: String, pkg: String? = "com.example.app") = RemoteSource(
        id = "abcdef012345",
        sourceKind = kind,
        url = "https://github.com/owner/repo",
        pkg = pkg,
        state = RemoteWire.SOURCE_OK,
        latest = "1.1",
        prerelease = false,
        filter = null,
        lastCheckMs = 1L,
        error = null,
    )

    @Test fun versionedInstalledRowShowsSwitch() {
        assertTrue(showAutoUpdateSwitch(row("github"), RemoteWire.API_LEVEL_AUTO, "Example"))
    }

    @Test fun directUrlRowNeverShowsSwitch() {
        assertFalse(showAutoUpdateSwitch(row("direct_url"), RemoteWire.API_LEVEL_AUTO, "Example"))
    }

    @Test fun missingAppHidesSwitch() {
        assertFalse(showAutoUpdateSwitch(row("github"), RemoteWire.API_LEVEL_AUTO, null))
    }

    @Test fun oldTvHidesSwitch() {
        assertFalse(showAutoUpdateSwitch(row("github"), RemoteWire.API_LEVEL_AUTO - 1, "Example"))
    }
}
