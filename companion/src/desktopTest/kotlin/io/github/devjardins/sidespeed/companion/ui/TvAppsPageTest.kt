package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.unit.Density
import io.github.devjardins.sidespeed.adb.AdbConnectionLost
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvAppsPageTest {
    private class FakeSession(
        val outputs: Map<String, String>,
        val gateOn: String? = null,
        val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ) : TvSession {
        override var tlsNegotiated: Boolean = true
        val sent = mutableListOf<String>()
        var closed = false
            private set

        override suspend fun run(command: String): String {
            if (closed) throw AdbConnectionLost("session closed")
            sent += command
            if (command == gateOn) gate?.await()
            return outputs[command] ?: throw AssertionError("Unscripted command sent to TV: $command")
        }

        override fun close() {
            closed = true
        }
    }

    private fun statusRow(api: String) = "Row: 0 v=1, state=idle, pkg=, label=, mode=, started_ms=0, queue=0, " +
        "last_pkg=, last_label=, last_result=, last_ms=0, self=pending, version=1.0, api=$api"

    private fun checkupHead(state: String = "all_good") =
        "Row: 0 v=1, kind=head, state=$state, checked_ms=1731000000000, incomplete=0, " +
            "id=, severity=, fix=, safe_for_all=, free_bytes=, total_bytes=, count=, labels=, more="

    private fun updatesItem() =
        "Row: 1 v=1, kind=item, state=, checked_ms=, incomplete=, id=updates, severity=info, " +
            "fix=open_my_apps, safe_for_all=1, free_bytes=, total_bytes=, count=2, labels=, more="

    private fun healthRow() =
        "Row: 0 v=1, kind=head, free_bytes=1200000000, total_bytes=8000000000, " +
            "avail_mem=900000000, total_mem=4000000000, name=Living%20Room, manufacturer=TestMaker, " +
            "model=Test%20Box, android=14, sdk=34, helper=up, " +
            "recovery_on=1, recovery_last=started_again, recovery_refresh_failed=0, " +
            "state=, checked_ms=, incomplete=, id=, severity=, fix=, safe_for_all=, count=, labels=, more="

    private fun spaceRows() =
        "Row: 0 v=1, kind=head, threshold=gb_1, last_at_ms=1731000000000, " +
            "last_freed=500000000, last_skipped="

    private fun animationsRows() =
        "Row: 0 v=1, kind=head, level=faster, has_originals=1, fire_os=0"

    private fun homeRows() =
        "Row: 0 v=1, kind=head, state=ready, current=com.example.home/com.example.home.MainActivity, original=, drifted=0, component=, label=\n" +
            "Row: 1 v=1, kind=item, state=, current=, original=, drifted=, " +
            "component=com.example.home/com.example.home.MainActivity, label=Test%20Home"

    private fun recoveryRows() =
        "Row: 0 v=1, kind=head, can_enable=1, enabled=0, pending_revoke=0, fire_os=0, notice="

    private fun appsRows() =
        "Row: 0 v=1, kind=head, mode=selected, pkg=, label=, sideloaded=, box=, phase=, last_ms=, last_mode=, badge=\n" +
            "Row: 1 v=1, kind=item, mode=, pkg=com.example.one, label=One, sideloaded=1, box=1, " +
            "phase=idle, last_ms=7000, last_mode=speed, badge=speed_ok"

    private fun historyRows() =
        "Row: 0 v=1, kind=item, pkg=com.example.one, label=One, ms=8000, ok=1, code=success"

    private fun aboutRows() =
        "Row: 0 v=1, kind=head, reading_off=0, share_launches=0"

    private fun appRows(homeSection: String = "0") =
        "Row: 0 v=1, kind=head, badge=speed_ok, kept=1, left_alone=0, before_ms=1200, after_ms=900, " +
            "runs=7, verdict=faster, gain_low=20, gain_high=30, before_filter=verify, after_filter=speed, " +
            "stale=0, launchable=1, home_section=$homeSection, share=ready"

    private fun api3Outputs(
        checkup: String = checkupHead(),
        app: String = appRows(),
    ): Map<String, String> = mapOf(
        TvCommands.STATUS_QUERY to statusRow("3"),
        TvCommands.QUERY_CHECKUP to checkup,
        TvCommands.QUERY_HEALTH to healthRow(),
        TvCommands.QUERY_SPACE to spaceRows(),
        TvCommands.QUERY_ANIMATIONS to animationsRows(),
        TvCommands.QUERY_HOME to homeRows(),
        TvCommands.QUERY_RECOVERY to recoveryRows(),
        TvCommands.QUERY_APPS to appsRows(),
        TvCommands.QUERY_HISTORY to historyRows(),
        TvCommands.QUERY_ABOUT to aboutRows(),
        TvCommands.queryApp("com.example.one") to app,
    )

    private fun loadedController(outputs: Map<String, String>, scope: CoroutineScope): Pair<TvRemoteController, FakeSession> {
        val fake = FakeSession(outputs)
        val ctrl = TvRemoteController(scope, stillAllowed = { true }, open = { fake }, io = Dispatchers.Unconfined, clock = { 0L })
        ctrl.show("tv-1", "Living Room")
        return ctrl to fake
    }

    private fun renderAppPage(ctrl: TvRemoteController): ImageComposeScene {
        val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
            TvAppPage("tv-1", "Living Room", "com.example.one", ctrl, onBack = {})
        }
        scene.render()
        scene.render()
        return scene
    }

    private fun renderTvPage(
        ctrl: TvRemoteController,
        onOpenApp: (String) -> Unit = {},
        initialTab: TvTab = TvTab.OVERVIEW,
    ): ImageComposeScene {
        val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
            TvPage("tv-1", "Living Room", ctrl, onBack = {}, onOpenExtras = {}, onOpenSources = {}, onOpenApp = onOpenApp, initialTab = initialTab)
        }
        scene.render()
        scene.render()
        return scene
    }

    private fun <T> SemanticsConfiguration.valueOrNull(key: SemanticsPropertyKey<T>): T? =
        if (contains(key)) get(key) else null

    private fun SemanticsNode.subtreeText(): String {
        val own = config.valueOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }.orEmpty()
        return buildString {
            append(own)
            children.forEach { append(it.subtreeText()) }
        }
    }

    private fun ImageComposeScene.allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun visit(node: SemanticsNode) {
            out += node
            node.children.forEach(::visit)
        }
        semanticsOwners.forEach { visit(it.rootSemanticsNode) }
        return out
    }

    private fun ImageComposeScene.clickableNodes(text: String): List<SemanticsNode> =
        allNodes().filter { node ->
            node.config.valueOrNull(SemanticsActions.OnClick) != null && node.subtreeText() == text
        }

    private fun ImageComposeScene.hasText(text: String): Boolean =
        allNodes().any { it.subtreeText().contains(text) }

    private fun ImageComposeScene.clickText(text: String, index: Int = 0): Boolean {
        val nodes = clickableNodes(text)
        if (index >= nodes.size) return false
        return nodes[index].config.valueOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
    }

    @Test fun trySpeedHiddenUnlessHomeSection() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val (ctrl, _) = loadedController(api3Outputs(app = appRows(homeSection = "0")), scope)
            val scene = renderAppPage(ctrl)
            try {
                assertFalse(scene.hasText("Try speed"))
                assertFalse(scene.hasText("Your home screen"))
            } finally {
                scene.close()
            }
            val (homeCtrl, _) = loadedController(api3Outputs(app = appRows(homeSection = "1")), scope)
            val homeScene = renderAppPage(homeCtrl)
            try {
                assertTrue(homeScene.hasText("Try speed"))
                assertTrue(homeScene.hasText("Your home screen"))
                assertTrue(homeScene.hasText("Switches your TV to a placeholder home screen for a moment."))
            } finally {
                homeScene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun checkupMyAppsSwitchesToAppsTab() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val checkup = "${checkupHead("findings")}\n${updatesItem()}"
        try {
            val (ctrl, _) = loadedController(api3Outputs(checkup = checkup), scope)
            var opened: String? = null
            val scene = renderTvPage(ctrl, onOpenApp = { opened = it })
            try {
                // The finding links to the Apps tab instead of handing off to the TV.
                assertTrue(scene.hasText("Open My Apps"))
                assertFalse(scene.hasText("Finish this on your TV."))
                assertFalse(scene.hasText("Keep this app optimized"))
                assertTrue(scene.clickText("Open My Apps"))
                scene.render()
                // The Apps tab shows the list with its keep box and per-app Open.
                assertTrue(scene.hasText("Keep this app optimized"))
                assertTrue(scene.clickText("Open", 0))
                assertTrue(opened == "com.example.one")
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun appsTabShowsListDirectly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val (ctrl, _) = loadedController(api3Outputs(), scope)
            var opened: String? = null
            val scene = renderTvPage(ctrl, onOpenApp = { opened = it }, initialTab = TvTab.APPS)
            try {
                assertTrue(scene.hasText("Keep this app optimized"))
                assertTrue(scene.clickText("Open", 0))
                assertTrue(opened == "com.example.one")
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun shareNeedsConfirmAndShowsFilters() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val (ctrl, fake) = loadedController(api3Outputs(), scope)
            val share = TvCommands.callShareLaunch("com.example.one")
            val scene = renderAppPage(ctrl)
            try {
                assertTrue(scene.clickText("Share this result"))
                scene.render()
                // The inline confirm opens with the TV's state rows; declining dispatches nothing.
                assertTrue(scene.hasText("State before: verify"))
                assertTrue(scene.hasText("State after: speed"))
                assertFalse(share in fake.sent)
                assertTrue(scene.clickText("Cancel"))
                scene.render()
                assertFalse(share in fake.sent)
                assertFalse(scene.hasText("State before: verify"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun resetCancelClosesSheetWithoutSend() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val reset = TvCommands.callResetPackage("com.example.one")
            val (ctrl, fake) = loadedController(api3Outputs() + (reset to "Bundle[{ok=true}]"), scope)
            val scene = renderAppPage(ctrl)
            try {
                assertTrue(scene.clickText("Reset"))
                scene.render()
                // The confirm sheet opens; declining dispatches nothing.
                assertTrue(scene.hasText("Remove SideSpeed's compiled code for this app?"))
                assertFalse(reset in fake.sent)
                assertTrue(scene.clickText("Cancel"))
                scene.render()
                assertFalse(reset in fake.sent)
                assertFalse(scene.hasText("Remove SideSpeed's compiled code for this app?"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun resetConfirmInSheetDispatches() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val reset = TvCommands.callResetPackage("com.example.one")
            val (ctrl, fake) = loadedController(api3Outputs() + (reset to "Bundle[{ok=true}]"), scope)
            val scene = renderAppPage(ctrl)
            try {
                assertTrue(scene.clickText("Reset"))
                scene.render()
                assertTrue(scene.hasText("Remove SideSpeed's compiled code for this app?"))
                assertFalse(reset in fake.sent)
                // The card button and the sheet confirm share a label; the sheet's comes second.
                assertTrue(scene.clickText("Reset", 1))
                scene.render()
                assertTrue(reset in fake.sent)
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }
}
