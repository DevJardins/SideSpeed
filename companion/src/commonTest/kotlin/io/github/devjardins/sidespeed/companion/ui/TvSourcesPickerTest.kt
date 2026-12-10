package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.companion.remote.RemoteAppRow
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import kotlin.test.Test
import kotlin.test.assertEquals

class TvSourcesPickerTest {
    private fun row(pkg: String, sideloaded: Boolean = true) = RemoteAppRow(
        pkg = pkg,
        label = pkg,
        sideloaded = sideloaded,
        kept = false,
        phase = "idle",
        lastMs = null,
        lastMode = null,
        badge = null,
    )

    @Test fun sourcePickerAppsDropsSideSpeedPackagesAndStoreApps() {
        val rows = listOf(
            row(SideSpeedPackages.RELEASE),
            row(SideSpeedPackages.DEBUG),
            row("io.github.devjardins.sidespeed.companion"),
            row("com.example.app"),
            row("com.store.app", sideloaded = false),
        )
        assertEquals(
            listOf("io.github.devjardins.sidespeed.companion", "com.example.app"),
            sourcePickerApps(rows).map { it.pkg },
        )
    }
}