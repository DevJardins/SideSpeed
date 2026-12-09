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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvToolsPageTest {
    private class FakeSession(
        val outputs: Map<String, String>,
        val gateOn: String? = null,
        val gate: CompletableDeferred<Unit>? = null,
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

    private fun healthRow() =
        "Row: 0 v=1, kind=head, free_bytes=1200000000, total_bytes=8000000000, " +
            "avail_mem=900000000, total_mem=4000000000, name=Living%20Room, manufacturer=TestMaker, " +
            "model=Test%20Box, android=14, sdk=34, helper=up, " +
            "recovery_on=1, recovery_last=started_again, recovery_refresh_failed=0, " +
            "state=, checked_ms=, incomplete=, id=, severity=, fix=, safe_for_all=, count=, labels=, more="

    private fun spaceRows() =
        "Row: 0 v=1, kind=head, threshold=gb_1, last_at_ms=1731000000000, last_freed=500000000, last_skipped="

    private fun animationsRows() =
        "Row: 0 v=1, kind=head, level=faster, has_originals=1, fire_os=0"

    private fun homeRows(state: String = "ready", current: String = "com.example.home/com.example.home.MainActivity") =
        "Row: 0 v=1, kind=head, state=$state, current=$current, original=, drifted=0, component=, label=\n" +
            "Row: 1 v=1, kind=item, state=, current=, original=, drifted=, " +
            "component=com.example.home/com.example.home.MainActivity, label=Test%20Home\n" +
            "Row: 2 v=1, kind=item, state=, current=, original=, drifted=, " +
            "component=com.other.home/com.other.home.MainActivity, label=Other%20Home"

    private fun recoveryRows(enabled: String = "0", fireOs: String = "0") =
        "Row: 0 v=1, kind=head, can_enable=1, enabled=$enabled, pending_revoke=0, fire_os=$fireOs, notice="

    private fun api2Outputs(
        checkup: String = checkupHead(),
        home: String = homeRows(),
        recovery: String = recoveryRows(),
    ): Map<String, String> = mapOf(
        TvCommands.STATUS_QUERY to statusRow("2"),
        TvCommands.QUERY_CHECKUP to checkup,
        TvCommands.QUERY_HEALTH to healthRow(),
        TvCommands.QUERY_SPACE to spaceRows(),
        TvCommands.QUERY_ANIMATIONS to animationsRows(),
        TvCommands.QUERY_HOME to home,
        TvCommands.QUERY_RECOVERY to recovery,
    )

    private fun loadedController(outputs: Map<String, String>, scope: CoroutineScope): Pair<TvRemoteController, FakeSession> {
        val fake = FakeSession(outputs)
        val ctrl = TvRemoteController(scope, stillAllowed = { true }, open = { fake }, io = Dispatchers.Unconfined, clock = { 0L })
        ctrl.show("tv-1", "Living Room")
        return ctrl to fake
    }

    private fun renderPage(ctrl: TvRemoteController, initialTab: TvTab = TvTab.TOOLS): ImageComposeScene {
        val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
            TvPage("tv-1", "Living Room", ctrl, onBack = {}, onOpenExtras = {}, onOpenSources = {}, onOpenApp = {}, initialTab = initialTab)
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

    @Test fun fireOsHomeShowsOnlyFireOsLine() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, _) = loadedController(api2Outputs(home = homeRows(state = "fire_os", current = "")), scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.hasText("Fire TV doesn't allow other home screens."))
                assertFalse(scene.hasText("Current Home:"))
                assertTrue(scene.clickableNodes("Make this Home").isEmpty())
                assertFalse(scene.hasText("Back to stock"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun noOtherHomeShowsOnlyNoOtherLine() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, _) = loadedController(api2Outputs(home = homeRows(state = "no_other")), scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.hasText("Install another home screen app first, then come back here."))
                assertTrue(scene.hasText("Current Home: Test Home"))
                assertTrue(scene.clickableNodes("Make this Home").isEmpty())
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun animationsShowsCaveat() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, _) = loadedController(api2Outputs(), scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.hasText("It does not make apps load faster."))
                assertTrue(scene.hasText("Animations"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun fireOsHidesRecovery() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, _) = loadedController(api2Outputs(recovery = recoveryRows(fireOs = "1")), scope)
            scene = renderPage(ctrl)
            try {
                assertFalse(scene.hasText("Auto-start helper"))
                assertTrue(scene.hasText("Free up space"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun homeMakeAsksConfirmBeforeDispatching() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, fake) = loadedController(api2Outputs(), scope)
            val make = TvCommands.callHomeMake("com.other.home/com.other.home.MainActivity")
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.clickText("Make this Home"))
                scene.render()
                // The inline confirm opens; declining dispatches nothing.
                assertTrue(scene.hasText("Make Other Home your home screen?"))
                assertFalse(make in fake.sent)
                assertTrue(scene.clickText("Cancel"))
                scene.render()
                assertFalse(make in fake.sent)
                assertFalse(scene.hasText("Make Other Home your home screen?"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun homeMakeConfirmDispatches() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val make = TvCommands.callHomeMake("com.other.home/com.other.home.MainActivity")
            val outputs = api2Outputs().toMutableMap()
            outputs[make] = "Bundle[{ok=true, job=home, req_seq=0}]"
            outputs[TvCommands.QUERY_JOBS] = "Row: 0 v=1, kind=item, topic=home, action=make, " +
                "state=done, code=ok, bytes=, count=, started_ms=100, finished_ms=200"
            val (ctrl, fake) = loadedController(outputs, scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.clickText("Make this Home"))
                scene.render()
                assertTrue(scene.hasText("Make Other Home your home screen?"))
                // Confirm replaces the trigger button inline, leaving only the confirm button.
                assertTrue(scene.clickText("Make this Home"))
                assertTrue(make in fake.sent)
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun safeCleanupDispatchesOnOneTap() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.CALL_CLEANUP_NOW] = "Bundle[{ok=true, job=space, req_seq=0}]"
            outputs[TvCommands.QUERY_JOBS] = "Row: 0 v=1, kind=item, topic=space, action=cleanup_now, " +
                "state=done, code=freed, bytes=500000000, count=, started_ms=100, finished_ms=200"
            val (ctrl, fake) = loadedController(outputs, scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.clickText("Clean up now"))
                assertTrue(TvCommands.CALL_CLEANUP_NOW in fake.sent)
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun recoveryOnAsksConfirmBeforeDispatching() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val (ctrl, fake) = loadedController(api2Outputs(), scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.clickText("Start the helper again after the TV restarts"))
                scene.render()
                assertTrue(scene.hasText("Turn on"))
                assertFalse(TvCommands.CALL_RECOVERY_ON in fake.sent)
                assertTrue(scene.clickText("Cancel"))
                scene.render()
                assertFalse(TvCommands.CALL_RECOVERY_ON in fake.sent)
                assertFalse(scene.hasText("Turn on"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun recoveryOffDispatchesImmediately() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val outputs = api2Outputs(recovery = recoveryRows(enabled = "1")).toMutableMap()
            outputs[TvCommands.CALL_RECOVERY_OFF] = "Bundle[{ok=true, req_seq=2}]"
            val (ctrl, fake) = loadedController(outputs, scope)
            scene = renderPage(ctrl)
            try {
                assertTrue(scene.clickText("Start the helper again after the TV restarts"))
                assertTrue(TvCommands.CALL_RECOVERY_OFF in fake.sent)
                assertFalse(scene.hasText("Turn on"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun openRecoveryLinksOnlyOnApi2() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val finding =
                "Row: 1 v=1, kind=item, state=, checked_ms=, incomplete=, id=restart_recovery, severity=info, " +
                    "fix=open_reboot_recovery, safe_for_all=0, free_bytes=, total_bytes=, count=, labels=, more="
            val checkup = "${checkupHead("findings")}\n$finding"
            val (ctrl2, _) = loadedController(api2Outputs(checkup = checkup), scope)
            val scene2 = renderPage(ctrl2, TvTab.OVERVIEW)
            try {
                assertTrue(scene2.hasText("Opens its settings so you can see why."))
            } finally {
                scene2.close()
            }
            val oldOutputs = mapOf(
                TvCommands.STATUS_QUERY to statusRow("1"),
                TvCommands.QUERY_CHECKUP to checkup,
                TvCommands.QUERY_HEALTH to healthRow(),
            )
            val (ctrl1, _) = loadedController(oldOutputs, scope)
            val scene1 = renderPage(ctrl1, TvTab.OVERVIEW)
            try {
                assertTrue(scene1.hasText("Finish this on your TV."))
                assertFalse(scene1.hasText("Opens its settings so you can see why."))
            } finally {
                scene1.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun extrasHomeFlagAsksConfirmBeforeTicking() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val extras =
                "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=abc123, variants=abc123, " +
                    "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=0, " +
                    "recorded=1, current_home_label=Test%20Home, pkg=, label=, row_kind=, selectable=, " +
                    "optional=, home_flag=, home_blocked=, failed=\n" +
                    "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                    "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                    "pkg=com.example.home, label=Test%20Home, row_kind=on, selectable=1, optional=0, " +
                    "home_flag=1, home_blocked=0, failed="
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.queryExtras(null)] = extras
            val (ctrl, fake) = loadedController(outputs, scope)
            val extrasScene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            scene = extrasScene
            try {
                scene.render()
                scene.render()
                scene.render()
                assertTrue(scene.hasText("Test Home"))
                // Ticking a home screen app asks first in a sheet; declining ticks nothing and sends nothing.
                assertTrue(scene.clickText("Turn off"))
                scene.render()
                assertTrue(scene.hasText("Turn off a home screen app?"))
                assertFalse(fake.sent.any { it.contains("extras_off") })
                assertTrue(scene.clickText("Cancel"))
                scene.render()
                assertFalse(scene.hasText("Turn off a home screen app?"))
                assertFalse(fake.sent.any { it.contains("extras_off") })
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun extrasRowFailureLine() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scene: ImageComposeScene
        try {
            val extras =
                "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=abc123, variants=abc123, " +
                    "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=0, " +
                    "recorded=1, current_home_label=, pkg=, label=, row_kind=, selectable=, optional=, " +
                    "home_flag=, home_blocked=, failed=\n" +
                    "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                    "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                    "pkg=com.example.one, label=First%20App, row_kind=on, selectable=1, optional=0, " +
                    "home_flag=0, home_blocked=0, failed=refused"
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.queryExtras(null)] = extras
            val (ctrl, _) = loadedController(outputs, scope)
            val extrasScene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            scene = extrasScene
            try {
                scene.render()
                scene.render()
                scene.render()
                assertTrue(scene.hasText("Failed: refused"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun loadingPageDoesNotFlashUpdateCard() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        try {
            val fake = FakeSession(api2Outputs(), gateOn = TvCommands.STATUS_QUERY, gate = gate)
            val ctrl = TvRemoteController(scope, stillAllowed = { true }, open = { fake }, io = Dispatchers.Unconfined, clock = { 0L })
            ctrl.show("tv-1", "Living Room")
            val scene = renderPage(ctrl)
            try {
                assertTrue(ctrl.state.value!!.loading)
                assertFalse(scene.hasText("Update SideSpeed on your TV to use this from here."))
            } finally {
                gate.complete(Unit)
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun extrasProtectionFailedDisablesActionButtons() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val extras =
                "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=abc123, variants=abc123, " +
                    "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=1, " +
                    "recorded=1, current_home_label=, pkg=, label=, row_kind=, selectable=, optional=, " +
                    "home_flag=, home_blocked=, failed=\n" +
                    "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                    "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                    "pkg=com.example.one, label=First%20App, row_kind=on, selectable=1, optional=0, " +
                    "home_flag=0, home_blocked=0, failed="
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.queryExtras(null)] = extras
            val (ctrl, fake) = loadedController(outputs, scope)
            val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            try {
                scene.render()
                scene.render()
                scene.render()
                assertTrue(scene.hasText("Couldn't check which apps are safe to turn off. Try again."))
                for (label in listOf("Restore everything", "Turn off selected", "Turn on selected")) {
                    val node = scene.clickableNodes(label).single()
                    assertTrue(node.config.contains(SemanticsProperties.Disabled), "Expected '$label' to be disabled")
                }
                assertTrue(fake.sent.none { it.contains("extras_restore_all") })
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun extrasFilterShowsOnlyTurnedOff() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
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
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.queryExtras(null)] = extras
            val (ctrl, _) = loadedController(outputs, scope)
            val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            try {
                scene.render()
                scene.render()
                scene.render()
                assertTrue(scene.hasText("First App"))
                assertTrue(scene.hasText("Second App"))
                assertTrue(scene.clickText("Turned off"))
                scene.render()
                assertFalse(scene.hasText("First App"))
                assertTrue(scene.hasText("Second App"))
                assertTrue(scene.clickText("All"))
                scene.render()
                assertTrue(scene.hasText("First App"))
                assertTrue(scene.hasText("Second App"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun extrasFilterClearsHiddenSelectionAndShowsEmptyTurnedOff() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val extras =
                "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=abc123, variants=abc123, " +
                    "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=0, " +
                    "recorded=1, current_home_label=, pkg=, label=, row_kind=, selectable=, optional=, " +
                    "home_flag=, home_blocked=, failed=\n" +
                    "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, " +
                    "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                    "pkg=com.example.one, label=First%20App, row_kind=on, selectable=1, optional=0, " +
                    "home_flag=0, home_blocked=0, failed="
            val outputs = api2Outputs().toMutableMap()
            outputs[TvCommands.queryExtras(null)] = extras
            val (ctrl, _) = loadedController(outputs, scope)
            val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
                TvExtrasPage("tv-1", "Living Room", ctrl, onBack = {})
            }
            try {
                scene.render()
                scene.render()
                scene.render()
                assertTrue(scene.clickText("Turn off"))
                scene.render()
                val turnOffBefore = scene.clickableNodes("Turn off selected").single()
                assertFalse(turnOffBefore.config.contains(SemanticsProperties.Disabled))
                assertTrue(scene.clickText("Turned off"))
                scene.render()
                assertFalse(scene.hasText("First App"))
                assertTrue(scene.hasText("No extras are turned off."))
                val turnOffAfter = scene.clickableNodes("Turn off selected").single()
                assertTrue(turnOffAfter.config.contains(SemanticsProperties.Disabled))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun homeLoadingDoesNotFlashCurrentHomeUnknown() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val loadingHome =
                "Row: 0 v=1, kind=head, state=loading, current=, original=, drifted=0, component=, label="
            val (ctrl, _) = loadedController(api2Outputs(home = loadingHome), scope)
            val scene = renderPage(ctrl)
            try {
                assertTrue(scene.hasText("Home screen"))
                assertFalse(scene.hasText("Current Home: unknown"))
            } finally {
                scene.close()
            }
        } finally {
            scope.cancel()
        }
    }
}
