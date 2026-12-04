package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.adb.CommandRunner
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.home.HomePlaceholderActivity
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.testing.english
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class HomeCompileRunnerTest {
    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private val ownPkg = "io.github.devjardins.sidespeed"
    private val placeholderCls = HomePlaceholderActivity::class.java.name
    private val placeholderComponent = HomeComponent(ownPkg, placeholderCls)
    private val otherPkg = "com.other.home"
    private val launchCmd = "launch-time com.nuvio.tv com.nuvio.tv.Main"
    private val forceStopCmd = "force-stop com.nuvio.tv"
    private val bringBackCmd = "bring-back"
    private val roleCmd = "home-role"
    private val switchAwayCmd = "set-home $ownPkg $placeholderCls"
    private val restoreHomeCmd = "set-home com.nuvio.tv com.nuvio.tv.Main"
    private val otherHomeCmd = "set-home $otherPkg $otherPkg.Launcher"
    private val speedCmd = "pm compile -m speed -f com.nuvio.tv"
    private val profileCmd = "pm compile -m speed-profile -f com.nuvio.tv"
    private val dexoptCmd = "dumpsys package dexopt"

    private class FakePrefs(var mode: CompileMode? = null) : Prefs {
        override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setLanWarningAcked(v: Boolean) {}
        override val pairedTls: Flow<Boolean> = MutableStateFlow(false)
        override suspend fun setPairedTls(v: Boolean) {}
        override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOnBoxAdbRefusedBuild(v: String?) {}
        override fun lastCompile(pkg: String): Flow<LastCompile?> =
            MutableStateFlow(mode?.let { LastCompile(1L, it) })
        override suspend fun setLastCompile(pkg: String, value: LastCompile) {}
        override suspend fun clearLastCompile(pkg: String) {}
        override fun lastCompiles(): Flow<Map<String, LastCompile>> = MutableStateFlow(emptyMap())
        override val selfCompile: Flow<SelfCompile?> = MutableStateFlow(null)
        override suspend fun setSelfCompile(v: SelfCompile) {}
    }

    private class FakeToolsStore(val events: MutableList<String> = mutableListOf()) : ToolsStore {
        override val cleanupThreshold: Flow<CleanupThreshold> = MutableStateFlow(CleanupThreshold.OFF)
        override suspend fun setCleanupThreshold(t: CleanupThreshold) {}
        override val lastCleanup: Flow<CleanupRecord?> = MutableStateFlow(null)
        override suspend fun setLastCleanup(r: CleanupRecord) {}
        private val launches = MutableStateFlow<Map<String, LaunchResult>>(emptyMap())
        val saved = mutableListOf<LaunchResult>()
        override fun launchResult(pkg: String): Flow<LaunchResult?> = launches.map { it[pkg] }
        override fun launchResults(): Flow<Map<String, LaunchResult>> = launches
        override suspend fun setLaunchResult(r: LaunchResult) {
            saved += r
            launches.value = launches.value + (r.pkg to r)
        }
        override val animationOriginals: Flow<AnimationOriginals?> = MutableStateFlow(null)
        override suspend fun setAnimationOriginals(o: AnimationOriginals?) {}
        val pending = MutableStateFlow<RestorePending?>(null)
        override val restorePending: Flow<RestorePending?> = pending
        var failWrites = false
        override suspend fun setRestorePending(r: RestorePending?) {
            events += if (r == null) "pending-clear" else "pending-write"
            if (failWrites) throw RuntimeException("disk")
            pending.value = r
        }
        val homePending = MutableStateFlow<HomeCompilePending?>(null)
        override val homeCompilePending: Flow<HomeCompilePending?> = homePending
        override suspend fun setHomeCompilePending(r: HomeCompilePending?) {
            events += if (r == null) "home-pending-clear" else "home-pending-write"
            if (failWrites) throw RuntimeException("disk")
            homePending.value = r
        }
        override val updateDismissedVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateDismissedVersion(v: String) {}
        override suspend fun clearUpdateDismissedVersion() {}
        override val updateLastCheckMs: Flow<Long> = MutableStateFlow(0L)
        override val updateLatestVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateCheck(atMs: Long, latest: String?) {}
        val original = MutableStateFlow<String?>(null)
        override val originalHome: Flow<String?> = original
        override suspend fun setOriginalHome(v: String?) { original.value = v }
        override val extrasDisabled: Flow<List<DisabledRecord>> = MutableStateFlow(emptyList())
        override suspend fun addExtrasDisabled(record: DisabledRecord) {}
        override suspend fun removeExtrasDisabled(pkg: String) {}
        override val extrasDismissedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun addExtrasDismissedSuggestion(folderId: String) {}
        override val extrasAcceptedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun addExtrasAcceptedSuggestion(folderId: String) {}

        private val removalId = MutableStateFlow<String?>(null)
        private val sharedAt = MutableStateFlow<Map<String, Long>>(emptyMap())
        private val pointerDone = MutableStateFlow(false)
        override val benchmarkRemovalId: Flow<String?> = removalId
        override suspend fun ensureBenchmarkRemovalId(): String =
            removalId.value ?: newRemovalId().also { removalId.value = it }
        override suspend fun setBenchmarkRemovalId(id: String) { removalId.value = id }
        override suspend fun clearBenchmarkRemovalId() {
            removalId.value = null
            sharedAt.value = emptyMap()
        }
        override fun benchmarkSharedAt(pkg: String): Flow<Long?> = sharedAt.map { it[pkg] }
        override suspend fun setBenchmarkSharedAt(pkg: String, atMs: Long) { sharedAt.value += pkg to atMs }
        override val benchmarkPointerDone: Flow<Boolean> = pointerDone
        override suspend fun setBenchmarkPointerDone() { pointerDone.value = true }
    }

    private class FakePlaceholder(
        override val component: HomeComponent,
        enabled: Boolean = false,
        val events: MutableList<String> = mutableListOf(),
    ) : HomePlaceholder {
        var enabled: Boolean = enabled
            private set
        val calls = mutableListOf<Boolean>()
        override fun isEnabled(): Boolean = enabled
        override fun setEnabled(enabled: Boolean) {
            this.enabled = enabled
            calls += enabled
            events += if (enabled) "placeholder-enable" else "placeholder-disable"
        }
    }

    private class ScriptRunner(
        val handler: (String, Int) -> Pair<List<String>, Int>,
        val events: MutableList<String> = mutableListOf(),
    ) : CommandRunner {
        val commands = mutableListOf<String>()
        val hangs = mutableSetOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        /** Hang once the command's zero-based call count reaches this value. */
        val hangAt = mutableMapOf<String, Int>()
        private val counts = mutableMapOf<String, Int>()
        override fun shell(command: String): Flow<ShellEvent> = flow {
            commands += command
            events += command
            if (command in hangs) awaitCancellation()
            gates[command]?.await()
            val n = counts.getOrDefault(command, 0).also { counts[command] = it + 1 }
            hangAt[command]?.let { threshold -> if (n >= threshold) awaitCancellation() }
            val (lines, exit) = handler(command, n)
            lines.forEach { emit(ShellEvent.Line(it)) }
            emit(ShellEvent.Exit(exit))
        }
    }

    /** Resolve is ambiguous once a second home app exists: the role holder decides. */
    private class FakeHomeQueries(
        val launchers: List<Launcher>,
        var current: HomeComponent? = null,
    ) : HomeQueries {
        override fun currentHome(): HomeComponent? = current
        override fun homeLaunchers(): List<Launcher> = launchers
        override fun isPackageDisabled(pkg: String): Boolean = false
    }

    private val defaultLaunchers = listOf(
        Launcher(HomeComponent("com.nuvio.tv", "com.nuvio.tv.Main"), "Nuvio"),
        Launcher(HomeComponent(otherPkg, "$otherPkg.Launcher"), "Other Home"),
    )

    private fun totalTime(n: Int, befores: List<Long>, afters: List<Long>) = listOf(
        "Starting: Intent { cmp=com.nuvio.tv/.Main }",
        "Status: ok",
        "TotalTime: ${when (n) {
            0 -> 1005L
            in 1..7 -> befores[n - 1]
            8 -> 705L
            else -> afters[n - 9]
        }}",
    )

    private fun dexDump(filter: String) = listOf(
        "Dexopt state:",
        "  [com.nuvio.tv]",
        "    path: x",
        "      arm64: [status=$filter]",
    )

    /**
     * The device behind the sequence. [initialRole] is the HOME role holder at start;
     * `set-home` moves it. [speedTakesEffect] models Android 14 honoring (or silently
     * replacing) a requested speed compile.
     */
    private fun homeScript(
        befores: List<Long> = List(7) { 1900L },
        afters: List<Long> = List(7) { 1100L },
        initialRole: String = "com.nuvio.tv",
        speedTakesEffect: Boolean = true,
        failSetHome: Boolean = false,
        failRestoreHome: Boolean = false,
        initialFilter: String = "speed-profile",
        failSpeedCompile: Boolean = false,
    ): ScriptRunner {
        var rolePkg = initialRole
        var filter = initialFilter
        return ScriptRunner(handler = { command, n ->
            when (command) {
                launchCmd -> totalTime(n, befores, afters) to 0
                forceStopCmd, bringBackCmd -> emptyList<String>() to 0
                roleCmd -> listOf(rolePkg) to 0
                switchAwayCmd -> {
                    if (!failSetHome) rolePkg = ownPkg
                    emptyList<String>() to (if (failSetHome) 1 else 0)
                }
                otherHomeCmd -> {
                    rolePkg = otherPkg
                    emptyList<String>() to 0
                }
                restoreHomeCmd -> {
                    val fail = failSetHome || failRestoreHome
                    if (!fail) rolePkg = "com.nuvio.tv"
                    emptyList<String>() to (if (fail) 1 else 0)
                }
                speedCmd -> {
                    if (failSpeedCompile) {
                        listOf("Failure") to 1
                    } else {
                        if (speedTakesEffect) filter = "speed"
                        listOf("Success") to 0
                    }
                }
                profileCmd -> {
                    filter = "speed-profile"
                    listOf("Success") to 0
                }
                dexoptCmd -> dexDump(filter) to 0
                else -> emptyList<String>() to 127
            }
        })
    }

    private suspend fun uiCompile(runner: CommandRunner, pkg: PackageName, mode: CompileMode): CompileEvent.Finished {
        var fin: CompileEvent.Finished? = null
        CompileRunner(runner).run(pkg, mode).collect { if (it is CompileEvent.Finished) fin = it }
        return fin!!
    }

    private fun runner(
        script: ScriptRunner,
        store: ToolsStore = FakeToolsStore(),
        scope: CoroutineScope,
        launchers: List<Launcher> = defaultLaunchers,
        currentHome: HomeComponent? = null,
        placeholder: FakePlaceholder = FakePlaceholder(placeholderComponent, events = script.events),
        awaitEngineIdle: suspend (String) -> Unit = {},
        awaitSelfIdle: suspend () -> Unit = {},
        homeLock: Mutex = Mutex(),
    ): HomeCompileRunner {
        val commands = ToolsCommands(script) { true }
        return HomeCompileRunner(
            commands = commands,
            home = HomeSwitcher(FakeHomeQueries(launchers, currentHome), commands, store, ownPkg),
            placeholder = placeholder,
            store = store,
            prefs = FakePrefs(),
            compile = CompileRunner(script),
            checker = StatusChecker(script),
            scope = scope,
            awaitEngineIdle = awaitEngineIdle,
            awaitSelfIdle = awaitSelfIdle,
            versionOf = { PkgVersion(7, 100) },
            homeLock = homeLock,
        )
    }

    /** The destructive skeleton of the run: timings, switch, compiles, restore. */
    private fun sequence(script: ScriptRunner): List<String> =
        script.commands.filter { it == launchCmd || it in setOf(switchAwayCmd, speedCmd, profileCmd, restoreHomeCmd) }

    @Test fun homeSwitchCannotRaceTrySpeed() = runTest(timeout = 10.seconds) {
        val script = homeScript(failSpeedCompile = true)
        val lock = Mutex()
        val store = FakeToolsStore()
        val other = defaultLaunchers[1].component
        val home = HomeSwitcher(
            FakeHomeQueries(defaultLaunchers), ToolsCommands(script) { true }, store, ownPkg,
            homeLock = lock,
        )
        val r = runner(script, store, scope = backgroundScope, homeLock = lock)
        val compile: UiCompile = { p, m -> uiCompile(script, p, m) }
        val before = CompletableDeferred<Unit>()
        val rollback = CompletableDeferred<Unit>()
        script.gates[launchCmd] = before
        script.gates[restoreHomeCmd] = rollback
        val job = r.start(pkg, compile)!!
        runCurrent()
        assertTrue(launchCmd in script.commands)
        assertNull(home.tryMakeHome(other))
        assertNull(home.tryBackToStock())

        before.complete(Unit)
        runCurrent()
        assertTrue(profileCmd in script.commands)
        assertTrue(restoreHomeCmd in script.commands)
        assertTrue(job.isActive)
        assertNull(home.tryMakeHome(other))
        assertNull(home.tryBackToStock())
        rollback.complete(Unit)
        job.join()

        val switchGate = CompletableDeferred<Unit>()
        script.gates[otherHomeCmd] = switchGate
        val switch = async { home.tryMakeHome(other) }
        runCurrent()
        assertTrue(otherHomeCmd in script.commands)
        assertTrue(home.busy.value)
        assertNull(r.start(pkg, compile))
        switchGate.complete(Unit)
        assertEquals(HomeResult.Ok(other), switch.await())
        assertFalse(home.busy.value)
    }

    @Test fun trySpeedUsesPlaceholderWithNoOtherLauncher() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore(script.events)
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, launchers = defaultLaunchers.take(1), placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(
            List(8) { launchCmd } + switchAwayCmd + speedCmd + List(8) { launchCmd } + restoreHomeCmd,
            sequence(script),
        )
        val enableIdx = script.events.indexOf("placeholder-enable")
        val switchIdx = script.events.indexOf(switchAwayCmd)
        assertTrue("placeholder must be enabled before set-home", enableIdx >= 0 && switchIdx >= 0 && enableIdx < switchIdx)
        assertEquals(1, store.saved.size)
        assertFalse(placeholder.enabled)
    }

    @Test fun trySpeedSetsPlaceholderHomeRightAfterEnabling() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore(script.events)
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, launchers = defaultLaunchers.take(1), placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val enableIdx = script.events.indexOf("placeholder-enable")
        assertTrue("placeholder-enable must be recorded", enableIdx >= 0)
        assertEquals(
            "no other action may come between placeholder.setEnabled(true) and setHome(placeholder)",
            switchAwayCmd,
            script.events.getOrNull(enableIdx + 1),
        )
    }

    @Test fun revertNowDuringRunRestoresOriginalAndDisablesPlaceholder() = runTest(timeout = 10.seconds) {
        val script = homeScript().apply { hangAt[launchCmd] = 9 }
        val store = FakeToolsStore(script.events)
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, launchers = defaultLaunchers.take(1), placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        var guard = 0
        while (script.commands.count { it == launchCmd } < 9 && guard++ < 200) runCurrent()
        assertTrue("placeholder must be enabled mid-run", placeholder.enabled)
        assertTrue(r.revertNow())
        assertTrue("COMPILED phase must revert to speed-profile", profileCmd in script.commands)
        assertTrue("original Home must be restored", restoreHomeCmd in script.commands)
        assertTrue(script.commands.indexOf(profileCmd) < script.commands.indexOf(restoreHomeCmd))
        assertFalse("placeholder must be disabled after restore", placeholder.enabled)
        assertNull(store.homePending.value)
        assertFalse(r.isBusy())
    }

    @Test fun revertNowWithNothingPendingIsSafe() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = "com.nuvio.tv")
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = false, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        assertTrue(r.revertNow())
        assertFalse(placeholder.enabled)
        assertTrue(placeholder.calls.isEmpty())
    }

    @Test fun revertNowKeepsPlaceholderWhenRestoreFails() = runTest(timeout = 10.seconds) {
        val script = homeScript(failRestoreHome = true).apply { hangs += speedCmd }
        val store = FakeToolsStore(script.events)
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        var guard = 0
        while (switchAwayCmd !in script.commands && guard++ < 200) runCurrent()
        assertFalse(r.revertNow())
        assertTrue("placeholder must stay enabled when restore fails", placeholder.enabled)
        assertEquals(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.COMPILED), store.homePending.value)
    }

    @Test fun trySpeedNeverEnablesOtherPackages() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertTrue(script.commands.none { it.startsWith("pm enable") })
    }

    @Test fun placeholderDisabledAfterHomeRestored() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val setHomes = script.commands.filter { it.startsWith("set-home ") }
        assertEquals(restoreHomeCmd, setHomes.last())
        assertFalse(placeholder.enabled)
        val restoreIdx = script.events.lastIndexOf(restoreHomeCmd)
        val disableIdx = script.events.lastIndexOf("placeholder-disable")
        assertTrue("placeholder must be disabled after Home is restored", restoreIdx >= 0 && disableIdx > restoreIdx)
    }

    @Test fun placeholderStaysEnabledWhenRestoreFails() = runTest(timeout = 10.seconds) {
        val script = homeScript(failRestoreHome = true)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertTrue("placeholder must stay enabled when restore fails", placeholder.enabled)
        assertEquals(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.KEEP), store.homePending.value)
    }

    @Test fun restorePendingDisablesIdlePlaceholder() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = "com.nuvio.tv")
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.restorePending()
        assertFalse(placeholder.enabled)
        assertEquals(listOf(false), placeholder.calls)
    }

    @Test fun restorePendingKeepsPlaceholderWhileItIsHome() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = ownPkg)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        val r = runner(
            script,
            store,
            scope = backgroundScope,
            currentHome = placeholderComponent,
            placeholder = placeholder,
        )
        r.restorePending()
        assertTrue(placeholder.enabled)
        assertTrue(placeholder.calls.isEmpty())
    }

    @Test fun fasterVerdictKeepsSpeedAndRestoresHomeLast() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(
            List(8) { launchCmd } + switchAwayCmd + speedCmd + List(8) { launchCmd } + restoreHomeCmd,
            sequence(script),
        )
        assertEquals(1, store.saved.size)
        val saved = store.saved.single()
        assertEquals(1900L, saved.beforeMs)
        assertEquals(1100L, saved.afterMs)
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
        assertEquals("speed-profile", saved.beforeFilter)
        assertEquals("speed", saved.afterFilter)
        assertEquals(Verdict.FASTER, saved.verdict)
        assertNull(store.homePending.value)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun temporarySwitchLeavesNoOriginalHomeRecord() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        // Back to stock and the Tools card's drift note read this record; the experiment's
        // own switch must never create one.
        assertNull(store.original.value)
    }

    @Test fun nonFasterVerdictRevertsToSpeedProfile() = runTest(timeout = 10.seconds) {
        val script = homeScript(
            befores = listOf(630, 648, 657, 660, 711, 835, 854),
            afters = listOf(639, 649, 650, 652, 739, 758, 907),
        )
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(
            List(8) { launchCmd } + switchAwayCmd + speedCmd + List(8) { launchCmd } + profileCmd + restoreHomeCmd,
            sequence(script),
        )
        val saved = store.saved.single()
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
        assertEquals("speed-profile", saved.beforeFilter)
        assertEquals("speed", saved.afterFilter)
        assertEquals(Verdict.CANT_TELL, saved.verdict)
        assertNull(store.homePending.value)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun capturesNonSpeedProfileInitialFilter() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialFilter = "verify")
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val saved = store.saved.single()
        assertEquals("verify", saved.beforeFilter)
        assertEquals("speed", saved.afterFilter)
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
    }

    @Test fun alreadyAtSpeedShowsNoteAndDoesNothing() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialFilter = "speed")
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(listOf(roleCmd, dexoptCmd), script.commands)
        assertTrue(store.saved.isEmpty())
        assertNull(store.homePending.value)
        assertEquals("It already runs at speed.", r.progress.value["com.nuvio.tv"]?.note?.english())
    }

    @Test fun badgeStillSpeedProfileAfterCompileRestoresHome() = runTest(timeout = 10.seconds) {
        val script = homeScript(speedTakesEffect = false)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(List(8) { launchCmd } + switchAwayCmd + speedCmd + profileCmd + restoreHomeCmd, sequence(script))
        assertTrue(store.saved.isEmpty())
        assertNull(store.homePending.value)
        assertFalse(placeholder.enabled)
        assertEquals("Android used speed-profile instead", r.progress.value["com.nuvio.tv"]?.error?.english())
    }

    @Test fun notCurrentHomeShowsError() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = otherPkg)
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals("This app is no longer your home screen", r.progress.value["com.nuvio.tv"]?.error?.english())
        assertTrue(launchCmd !in script.commands)
        assertTrue(switchAwayCmd !in script.commands)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun compileFailureRestoresHome() = runTest(timeout = 10.seconds) {
        val script = homeScript(failSpeedCompile = true)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(List(8) { launchCmd } + switchAwayCmd + speedCmd + profileCmd + restoreHomeCmd, sequence(script))
        assertTrue(store.saved.isEmpty())
        assertNull(store.homePending.value)
        assertFalse(placeholder.enabled)
        // The compile failure is shown by the main compile area; this section stays clean.
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun waitsForEngineBeforeSwitching() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore()
        val gate = CompletableDeferred<Unit>()
        var waitedFor: String? = null
        val r = runner(script, store, scope = backgroundScope, awaitEngineIdle = { p ->
            waitedFor = p
            gate.await()
        })
        val job = r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertEquals("com.nuvio.tv", waitedFor)
        assertEquals(
            "Waiting for SideSpeed to finish optimizing this app…",
            r.progress.value["com.nuvio.tv"]?.busy?.english(),
        )
        assertTrue("no timing or switch while the engine is busy", launchCmd !in script.commands && switchAwayCmd !in script.commands)
        gate.complete(Unit)
        job.join()
        assertEquals(1, store.saved.size)
        assertNull(r.progress.value["com.nuvio.tv"])
    }

    @Test fun cancelDuringSpeedCompileRevertsAndRestores() = runTest(timeout = 10.seconds) {
        val script = homeScript().apply { hangs += speedCmd }
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        val job = r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        var guard = 0
        while (switchAwayCmd !in script.commands && guard++ < 200) runCurrent()
        assertTrue("the switch must have happened before the hang", switchAwayCmd in script.commands)
        assertEquals("the record must say the package may be at speed before the compile starts", HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.COMPILED), store.homePending.value)
        job.cancel()
        runCurrent()
        assertTrue("cancelled sequence must still restore the home screen", restoreHomeCmd in script.commands)
        assertTrue("a compile cut short may still finish at speed, so it is reverted", profileCmd in script.commands)
        assertTrue(script.commands.indexOf(profileCmd) < script.commands.indexOf(restoreHomeCmd))
        assertFalse(placeholder.enabled)
        assertNull(store.homePending.value)
        assertTrue(r.progress.value.isEmpty())
        assertFalse(r.isBusy())
    }

    @Test fun cancelAfterCompiledRevertsAndRestores() = runTest(timeout = 10.seconds) {
        val script = homeScript().apply { hangAt[launchCmd] = 9 }
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, events = script.events)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        val job = r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        var guard = 0
        while (script.commands.count { it == launchCmd } < 9 && guard++ < 200) runCurrent()
        assertEquals(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.COMPILED), store.homePending.value)
        job.cancel()
        runCurrent()
        assertTrue("cancelled sequence must revert the speed compile", profileCmd in script.commands)
        assertTrue("and restore the home screen after it", restoreHomeCmd in script.commands)
        assertTrue(script.commands.indexOf(profileCmd) < script.commands.indexOf(restoreHomeCmd))
        assertFalse(placeholder.enabled)
        assertNull(store.homePending.value)
        assertTrue(r.progress.value.isEmpty())
        assertFalse(r.isBusy())
    }

    @Test fun restorerRestoresHomeForSwitchedPhase() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = ownPkg)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        store.setHomeCompilePending(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.SWITCHED))
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.restorePending()
        assertTrue(restoreHomeCmd in script.commands)
        assertTrue(speedCmd !in script.commands && profileCmd !in script.commands)
        assertFalse(placeholder.enabled)
        assertNull(store.homePending.value)
    }

    @Test fun restorerRevertsSpeedForCompiledPhase() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = ownPkg)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        store.setHomeCompilePending(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.COMPILED))
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.restorePending()
        assertTrue(profileCmd in script.commands)
        assertTrue(restoreHomeCmd in script.commands)
        assertTrue("revert before restore", script.commands.indexOf(profileCmd) < script.commands.indexOf(restoreHomeCmd))
        assertFalse(placeholder.enabled)
        assertNull(store.homePending.value)
    }

    @Test fun restorerOnlyRestoresForKeepPhase() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = ownPkg)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        store.setHomeCompilePending(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.KEEP))
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.restorePending()
        assertTrue(speedCmd !in script.commands && profileCmd !in script.commands)
        assertTrue(restoreHomeCmd in script.commands)
        assertFalse(placeholder.enabled)
        assertNull(store.homePending.value)
    }

    @Test fun restorerKeepsRecordWhenRestoreFails() = runTest(timeout = 10.seconds) {
        val script = homeScript(initialRole = ownPkg, failSetHome = true)
        val store = FakeToolsStore()
        val placeholder = FakePlaceholder(placeholderComponent, enabled = true, events = script.events)
        val record = HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.SWITCHED)
        store.setHomeCompilePending(record)
        val r = runner(script, store, scope = backgroundScope, placeholder = placeholder)
        r.restorePending()
        assertEquals(record, store.homePending.value)
        assertTrue(placeholder.enabled)
        assertEquals(
            "The home screen was left switched; SideSpeed will switch it back.",
            r.progress.value["com.nuvio.tv"]?.error?.english(),
        )
    }

    @Test fun restorerIsNoOpWithoutPending() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val r = runner(script, scope = backgroundScope)
        r.restorePending()
        assertTrue(script.commands.isEmpty())
    }

    @Test fun restorerSkipsWhileSequenceRunning() = runTest(timeout = 10.seconds) {
        val script = homeScript().apply { hangs += launchCmd }
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        val job = r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertTrue(r.isBusy())
        store.setHomeCompilePending(HomeCompilePending("com.nuvio.tv", "com.nuvio.tv.Main", HomeCompilePhase.SWITCHED))
        r.restorePending()
        // The in-flight sequence owns the restore; the restorer must not touch the device.
        assertTrue(switchAwayCmd !in script.commands)
        job.cancel()
        runCurrent()
    }

    @Test fun secondStartWhileBusyIsRejected() = runTest(timeout = 10.seconds) {
        val script = homeScript().apply { hangs += launchCmd }
        val r = runner(script, scope = backgroundScope)
        val first = r.start(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertTrue(r.isBusy())
        assertEquals(null, r.start(pkg) { p, m -> uiCompile(script, p, m) })
        first.cancel()
        runCurrent()
        assertFalse(r.isBusy())
    }

    @Test fun pendingIsWrittenBeforeSwitch() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        // The store records into the same event list as the device, so write and command order compare directly.
        val store = FakeToolsStore(script.events)
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val writeIdx = script.events.indexOf("home-pending-write")
        val switchIdx = script.events.indexOf(switchAwayCmd)
        assertTrue("pending must land before the home switch", writeIdx >= 0 && switchIdx >= 0 && writeIdx < switchIdx)
    }

    @Test fun pendingWriteFailureStillCompletesAndRestores() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val store = FakeToolsStore().apply { failWrites = true }
        val r = runner(script, store, scope = backgroundScope)
        r.start(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertTrue("the home switch still happened", switchAwayCmd in script.commands)
        assertTrue("and the home screen came back", restoreHomeCmd in script.commands)
    }

    @Test fun describeReportsHomeState() = runTest(timeout = 10.seconds) {
        val script = homeScript()
        val r = runner(script, scope = backgroundScope)
        val d = r.describe("com.nuvio.tv")
        assertFalse(d.fireOs)
        assertTrue(d.isCurrentHome)
        assertEquals("com.nuvio.tv.Main", d.cls)
        assertEquals(PkgVersion(7, 100), d.version)
        val other = r.describe(otherPkg)
        assertFalse(other.isCurrentHome)
    }
}
