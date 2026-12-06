package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.unit.Density
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.store.Reach
import io.github.devjardins.sidespeed.companion.store.TvStatus
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvSession
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertTrue

/** Renders the responsive shell at phone and desktop widths; saves preview PNGs. */
class ResponsiveShellPreviewTest {
    private class FakeSession(val outputs: Map<String, String>) : TvSession {
        override var tlsNegotiated: Boolean = true

        override suspend fun run(command: String): String =
            outputs[command] ?: throw AssertionError("Unscripted command sent to TV: $command")

        override fun close() = Unit
    }

    private fun card(id: String, name: String, address: String) = TvCardState(
        id = id,
        name = name,
        address = address,
        status = TvStatus.RUNNING,
        statusLabel = Copy.statusLabel(TvStatus.RUNNING),
        checkableHere = true,
        checkedAtEpochMs = null,
        note = null,
        reach = Reach.REACHED_LAN,
    )

    private fun homeState() = CompanionUiState(
        loaded = true,
        trustedNetworkName = "Home",
        tvs = listOf(
            card("tv-1", "Living room", "192.168.1.50"),
            card("tv-2", "Bedroom", "192.168.1.51"),
        ),
    )

    private fun extrasOutputs(): Map<String, String> {
        val status = "Row: 0 v=1, state=idle, pkg=, label=, mode=, started_ms=0, queue=0, " +
            "last_pkg=, last_label=, last_result=, last_ms=0, self=pending, version=1.0, api=2"
        val checkup = "Row: 0 v=1, kind=head, state=all_good, checked_ms=1731000000000, incomplete=0, " +
            "id=, severity=, fix=, safe_for_all=, free_bytes=, total_bytes=, count=, labels=, more="
        val health = "Row: 0 v=1, kind=head, free_bytes=1200000000, total_bytes=8000000000, " +
            "avail_mem=900000000, total_mem=4000000000, name=Living%20Room, manufacturer=TestMaker, " +
            "model=Test%20Box, android=14, sdk=34, helper=up, " +
            "recovery_on=1, recovery_last=started_again, recovery_refresh_failed=0, " +
            "state=, checked_ms=, incomplete=, id=, severity=, fix=, safe_for_all=, count=, labels=, more="
        val extras =
            "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=abc123, variants=abc123, " +
                "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=0, " +
                "recorded=1, current_home_label=, pkg=, label=, row_kind=, selectable=, optional=, " +
                "home_flag=, home_blocked=, failed=\n" +
                "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                "pkg=com.example.one, label=First%20App, row_kind=on, selectable=1, optional=0, " +
                "home_flag=0, home_blocked=0, failed=\n" +
                "Row: 2 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                "pkg=com.example.two, label=Second%20App, row_kind=off, selectable=1, optional=0, " +
                "home_flag=0, home_blocked=0, failed="
        return mapOf(
            TvCommands.STATUS_QUERY to status,
            TvCommands.QUERY_CHECKUP to checkup,
            TvCommands.QUERY_HEALTH to health,
            TvCommands.QUERY_SPACE to
                "Row: 0 v=1, kind=head, threshold=gb_1, last_at_ms=1731000000000, last_freed=500000000, last_skipped=",
            TvCommands.QUERY_ANIMATIONS to
                "Row: 0 v=1, kind=head, level=faster, has_originals=1, fire_os=0",
            TvCommands.QUERY_HOME to
                "Row: 0 v=1, kind=head, state=ready, current=com.example.home/com.example.home.MainActivity, original=, drifted=0, component=, label=\n" +
                    "Row: 1 v=1, kind=item, state=, current=, original=, drifted=, " +
                    "component=com.example.home/com.example.home.MainActivity, label=Test%20Home",
            TvCommands.QUERY_RECOVERY to
                "Row: 0 v=1, kind=head, can_enable=1, enabled=0, pending_revoke=0, fire_os=0, notice=",
            TvCommands.queryExtras(null) to extras,
        )
    }

    private fun <T> SemanticsConfiguration.valueOrNull(key: SemanticsPropertyKey<T>): T? =
        if (contains(key)) get(key) else null

    private fun ImageComposeScene.texts(): List<String> {
        val out = mutableListOf<String>()
        fun visit(n: SemanticsNode) {
            n.config.valueOrNull(SemanticsProperties.Text)?.let { out += it.joinToString("") { t -> t.text } }
            n.children.forEach(::visit)
        }
        semanticsOwners.forEach { visit(it.rootSemanticsNode) }
        return out
    }

    private fun renderPng(name: String, width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit): List<String> {
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            SideSpeedCompanionTheme {
                Box(Modifier.fillMaxSize().background(Ss.background)) {
                    content()
                }
            }
        }
        try {
            repeat(3) { scene.render() }
            val png = scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes
            val out = File(System.getProperty("sidespeed.previewDir") ?: "build/previews", "$name.png")
            out.parentFile.mkdirs()
            out.writeBytes(png)
            assertTrue(out.length() > 0, "$name.png is empty")
            return scene.texts()
        } finally {
            scene.close()
        }
    }

    @Test fun responsiveShellPreviews() {
        val home = renderPng("phone-home", 390, 844) {
            HomeScreen(homeState(), onRestart = {}, onAdd = {}, onSettings = {})
        }
        assertTrue(home.any { it.contains("Living room") }, "phone home shows the TV")
        assertTrue(home.any { it.contains("Add a TV") }, "phone home shows the add button")

        val desktop = renderPng("desktop-home", 1180, 780) {
            HomeScreen(homeState(), onRestart = {}, onAdd = {}, onSettings = {})
        }
        assertTrue(desktop.any { it.contains("Living room") }, "desktop home shows the first TV")
        assertTrue(desktop.any { it.contains("Bedroom") }, "desktop home shows the second TV")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fake = FakeSession(extrasOutputs())
            val ctrl = TvRemoteController(scope, stillAllowed = { true }, open = { fake }, io = Dispatchers.Unconfined, clock = { 0L })
            ctrl.show("tv-1", "Living Room")
            val extras = renderPng("phone-extras", 390, 844) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            assertTrue(extras.any { it == "All" }, "extras shows the All filter")
            assertTrue(extras.any { it.contains("Turn off selected") }, "extras shows the sticky bar")
        } finally {
            scope.cancel()
        }
    }
}
