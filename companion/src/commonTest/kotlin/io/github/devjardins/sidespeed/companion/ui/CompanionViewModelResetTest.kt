package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.companion.discovery.Discovery
import io.github.devjardins.sidespeed.companion.discovery.FakeLan
import io.github.devjardins.sidespeed.companion.discovery.SweepSource
import io.github.devjardins.sidespeed.companion.net.FingerprintSource
import io.github.devjardins.sidespeed.companion.net.NetworkFingerprint
import io.github.devjardins.sidespeed.companion.net.TrustedNetwork
import io.github.devjardins.sidespeed.companion.store.InMemoryCompanionStore
import io.github.devjardins.sidespeed.companion.store.SavedTv
import io.github.devjardins.sidespeed.companion.store.TvLink
import io.github.devjardins.sidespeed.companion.store.TvStatus
import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.companion.tv.FakeTvSession
import io.github.devjardins.sidespeed.companion.tv.HelperKeeper
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvConnector
import io.github.devjardins.sidespeed.companion.upkeep.TcpScanner
import io.github.devjardins.sidespeed.companion.upkeep.Upkeep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompanionViewModelResetTest {
    private val home = NetworkFingerprint("192.168.5.1", "192.168.5.0/24", setOf("192.168.5.1"))
    private val pkgName = "com.example.app"

    private inner class Rig(
        scope: TestScope,
        extraOutputs: Map<String, String> = emptyMap(),
    ) {
        val sessions = mutableListOf<FakeTvSession>()
        var beforeConnect: suspend () -> Unit = {}
        val store = InMemoryCompanionStore(
            tvs = listOf(
                SavedTv(
                    id = "tv-1", name = "Cube", address = "192.168.5.20", serial = "SER-1", trustedNetworkId = "home",
                    link = TvLink.Classic(ackAtEpochMs = 1L), status = TvStatus.RUNNING,
                ),
            ),
            networks = listOf(TrustedNetwork("home", "Living room", home)),
        )
        val outputs: Map<String, String> = buildMap {
            put(TvCommands.SERIAL, "SER-1")
            put(TvCommands.callResetPackage(pkgName), "Result: Bundle[{ok=true, queued=0, req_seq=9}]")
            putAll(extraOutputs)
        }
        val connector = TvConnector { _, _ ->
            beforeConnect()
            FakeTvSession(outputs).also { sessions += it }
        }
        val vm = CompanionViewModel(
            store, FingerprintSource { home }, Upkeep(store, FingerprintSource { home }, connector, HelperKeeper(), TcpScanner()) { 1_000_000L }, connector,
            Discovery(listOf(SweepSource), FakeLan()), scope, { 1_000_000L }, { "tv-1" },
            ioDispatcher = UnconfinedTestDispatcher(scope.testScheduler),
        )
    }

    @Test fun resetAppSendsFixedCommand() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this)
        r.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertTrue(TvCommands.callResetPackage(pkgName) in r.sessions.flatMap { it.sent })
    }

    @Test fun resetAppOkShowsDone() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this)
        r.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertEquals("Reset Example.", r.vm.state.value.optimizeNotice["tv-1"]?.english())
        assertTrue(r.vm.state.value.resettingTvIds.isEmpty())

        val bare = Rig(this)
        bare.vm.resetApp("tv-1", pkgName, "")
        runCurrent()
        assertEquals("Reset com.example.app.", bare.vm.state.value.optimizeNotice["tv-1"]?.english())
    }

    @Test fun resetAppUnsupportedShowsUpdateLine() = runTest(UnconfinedTestDispatcher()) {
        val old = Rig(this, mapOf(TvCommands.callResetPackage(pkgName) to "Result: null"))
        old.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertEquals(
            "Update SideSpeed on the TV to reset apps from here.",
            old.vm.state.value.optimizeNotice["tv-1"]?.english(),
        )

        val unknown = Rig(
            this,
            mapOf(TvCommands.callResetPackage(pkgName) to "Result: Bundle[{ok=false, error=unknown_method, req_seq=9}]"),
        )
        unknown.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertEquals(
            "Update SideSpeed on the TV to reset apps from here.",
            unknown.vm.state.value.optimizeNotice["tv-1"]?.english(),
        )
    }

    @Test fun resetAppFailureShowsFailed() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(
            this,
            mapOf(TvCommands.callResetPackage(pkgName) to "Result: Bundle[{ok=false, error=reset_failed, req_seq=9}]"),
        )
        r.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertEquals("Couldn't reset Example.", r.vm.state.value.optimizeNotice["tv-1"]?.english())
        assertTrue(r.vm.state.value.resettingTvIds.isEmpty())
        assertTrue(noticeIsError(r.vm.state.value.optimizeNotice.getValue("tv-1")))
    }

    @Test fun resetAppIgnoresSecondPressWhileRunning() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val r = Rig(this)
        r.beforeConnect = { gate.await() }
        r.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        assertTrue("tv-1" in r.vm.state.value.resettingTvIds)
        r.vm.resetApp("tv-1", pkgName, "Example")
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, r.sessions.size)
        assertTrue(r.vm.state.value.resettingTvIds.isEmpty())
        assertEquals("Reset Example.", r.vm.state.value.optimizeNotice["tv-1"]?.english())
    }
}
