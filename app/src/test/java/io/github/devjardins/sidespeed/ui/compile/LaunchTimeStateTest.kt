package io.github.devjardins.sidespeed.ui.compile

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
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.CompileStatusStore
import io.github.devjardins.sidespeed.status.PersistedCompileStatus
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.tools.AnimationOriginals
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.DisabledRecord
import io.github.devjardins.sidespeed.tools.CleanupThreshold as ToolsCleanupThreshold
import io.github.devjardins.sidespeed.tools.HomeCompilePending
import io.github.devjardins.sidespeed.tools.LaunchResult
import io.github.devjardins.sidespeed.tools.LaunchRunner
import io.github.devjardins.sidespeed.tools.RestorePending
import io.github.devjardins.sidespeed.tools.newRemovalId
import io.github.devjardins.sidespeed.tools.ToolsCommands
import io.github.devjardins.sidespeed.tools.ToolsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchTimeStateTest {
    private val dispatcher = StandardTestDispatcher()
    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private val launchCmd = "launch-time com.nuvio.tv com.nuvio.tv.Main"
    private val resetCmd = "pm compile -m verify -f com.nuvio.tv"
    private val speedCmd = "pm compile -m speed -f com.nuvio.tv"

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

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

    private class FakeToolsStore : ToolsStore {
        override val cleanupThreshold: Flow<ToolsCleanupThreshold> =
            MutableStateFlow(ToolsCleanupThreshold.OFF)
        override suspend fun setCleanupThreshold(t: ToolsCleanupThreshold) {}
        override val lastCleanup: Flow<CleanupRecord?> = MutableStateFlow(null)
        override suspend fun setLastCleanup(r: CleanupRecord) {}
        private val launches = MutableStateFlow<Map<String, LaunchResult>>(emptyMap())
        val saved = mutableListOf<LaunchResult>()
        fun seed(r: LaunchResult) { launches.value = launches.value + (r.pkg to r) }
        override fun launchResult(pkg: String): Flow<LaunchResult?> = launches.map { it[pkg] }
        override fun launchResults(): Flow<Map<String, LaunchResult>> = launches
        override suspend fun setLaunchResult(r: LaunchResult) {
            saved += r
            launches.value = launches.value + (r.pkg to r)
        }
        override val animationOriginals: Flow<AnimationOriginals?> = MutableStateFlow(null)
        override suspend fun setAnimationOriginals(o: AnimationOriginals?) {}
        private val pending = MutableStateFlow<RestorePending?>(null)
        override val restorePending: Flow<RestorePending?> = pending
        override suspend fun setRestorePending(r: RestorePending?) { pending.value = r }
        override val homeCompilePending: Flow<HomeCompilePending?> = MutableStateFlow(null)
        override suspend fun setHomeCompilePending(r: HomeCompilePending?) {}
        override val updateDismissedVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateDismissedVersion(v: String) {}
        override suspend fun clearUpdateDismissedVersion() {}
        override val updateLastCheckMs: Flow<Long> = MutableStateFlow(0L)
        override val updateLatestVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateCheck(atMs: Long, latest: String?) {}
        override val originalHome: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOriginalHome(v: String?) {}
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

    /** Stateful scripted runner: handler sees (command, per-command call index). */
    private class ScriptRunner(val handler: (String, Int) -> Pair<List<String>, Int>) : CommandRunner {
        val commands = mutableListOf<String>()
        val hangs = mutableSetOf<String>()
        private val counts = mutableMapOf<String, Int>()
        override fun shell(command: String): Flow<ShellEvent> = flow {
            commands += command
            if (command in hangs) awaitCancellation()
            val n = counts.getOrDefault(command, 0).also { counts[command] = it + 1 }
            val (lines, exit) = handler(command, n)
            lines.forEach { emit(ShellEvent.Line(it)) }
            emit(ShellEvent.Exit(exit))
        }
    }

    private fun totalTime(ms: Long) = listOf(
        "Starting: Intent { cmp=com.nuvio.tv/.Main }",
        "Status: ok",
        "TotalTime: $ms",
    )

    private fun fullSequenceRunner(): ScriptRunner = ScriptRunner { command, n ->
        when {
            command == launchCmd && n < 8 -> totalTime(1900) to 0
            command == launchCmd -> totalTime(1100) to 0
            command == resetCmd -> listOf("Success") to 0
            command == speedCmd -> listOf("Success") to 0
            command == "bring-back" -> emptyList<String>() to 0
            command == "dumpsys package dexopt" ->
                listOf("  [com.nuvio.tv]", "      arm64: [status=speed]") to 0
            else -> emptyList<String>() to 127
        }
    }

    private fun runnerFor(
        script: ScriptRunner,
        store: FakeToolsStore,
        prefs: FakePrefs = FakePrefs(),
        scope: CoroutineScope,
        status: CompileStatus? = null,
        readFilter: suspend (String) -> String? = { null },
    ) = LaunchRunner(
        commands = ToolsCommands(script) { true },
        store = store,
        prefs = prefs,
        compile = CompileRunner(script),
        scope = scope,
        awaitEngineIdle = {},
        launchActivityOf = { "com.nuvio.tv.Main" },
        versionOf = { PkgVersion(7, 100) },
        status = status,
        labelOf = { "Nuvio" },
        readFilter = readFilter,
    )

    private suspend fun uiCollect(script: ScriptRunner, pkg: PackageName, mode: CompileMode): CompileEvent.Finished {
        var fin: CompileEvent.Finished? = null
        CompileRunner(script).run(pkg, mode).collect { if (it is CompileEvent.Finished) fin = it }
        return fin!!
    }

    private fun vm(
        script: ScriptRunner,
        store: FakeToolsStore,
        prefs: FakePrefs = FakePrefs(),
        launches: LaunchRunner,
        status: CompileStatus? = null,
    ) = CompileViewModel(
        runner = CompileRunner(script),
        checker = StatusChecker(script),
        prefs = prefs,
        dispatcher = dispatcher,
        launches = launches,
        clock = { 1234L },
        status = status,
    )

    /** Flushes the test scheduler and the ViewModel's own dispatcher. */
    private suspend fun kotlinx.coroutines.test.TestScope.settle() {
        advanceUntilIdle()
        dispatcher.scheduler.advanceUntilIdle()
        advanceUntilIdle()
    }

    // Option B through the container-level runner.

    @Test fun measureStoresBeforeAndAfterAndRefreshesScreen() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.measure(pkg, "Nuvio")!!.join(); settle()
        assertEquals(1, store.saved.size)
        assertEquals(1900L, store.saved.single().beforeMs)
        assertEquals(1100L, store.saved.single().afterMs)
        assertEquals(Verdict.FASTER, store.saved.single().verdict)
        assertEquals(42, store.saved.single().gainLowPct)
        assertEquals(42, store.saved.single().gainHighPct)
        assertEquals(7, store.saved.single().launchesEach)
        assertEquals(store.saved.single(), v.launch.value.stored)
        assertTrue(!v.launch.value.needsBefore)
        assertNull(v.launch.value.busy)
        assertNull(v.launch.value.error)
        // The sequence compile stamps its own start: the shown duration is the compile, not epoch time.
        assertEquals(0L, v.state.value.durationSeconds)
    }

    @Test fun measureFailureAfterResetStillRecompiles() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner { command, _ ->
            when (command) {
                resetCmd -> listOf("Success") to 0
                launchCmd -> listOf("Error: Activity not started, unable to resolve Intent") to 0
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.measure(pkg, "Nuvio")!!.join(); settle()
        assertTrue("recompile must run after a failed timing", speedCmd in script.commands)
        assertTrue(store.saved.isEmpty())
        assertEquals("Couldn't time this app", v.launch.value.error?.english())
    }

    @Test fun measureResetFailureRestores() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner { command, _ ->
            when (command) {
                resetCmd -> listOf("Failure") to 1
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.measure(pkg, "Nuvio")!!.join(); settle()
        // The reset may have run on-device despite the failure, so the runner
        // recompiles instead of assuming nothing changed.
        assertTrue(speedCmd in script.commands)
        assertTrue(launchCmd !in script.commands)
        assertTrue(store.saved.isEmpty())
        assertTrue(v.launch.value.error != null)
    }

    @Test fun measureWithoutLaunchActivitySetsError() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore()
        val r = LaunchRunner(
            commands = ToolsCommands(script) { true },
            store = store,
            prefs = FakePrefs(),
            compile = CompileRunner(script),
            scope = backgroundScope,
            awaitEngineIdle = {},
            launchActivityOf = { null },
            versionOf = { PkgVersion(7, 100) },
        )
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertTrue(!v.launch.value.launchable)
        v.measure(pkg, "Nuvio")!!.join(); settle()
        assertTrue(script.commands.isEmpty())
        assertEquals("This app can't be opened from SideSpeed", v.launch.value.error?.english())
    }

    @Test fun measureUsesPreviousCompileMode() = runTest(timeout = 10.seconds) {
        val profileCmd = "pm compile -m speed-profile -f com.nuvio.tv"
        val script = ScriptRunner { command, n ->
            when {
                command == launchCmd && n < 3 -> totalTime(1900) to 0
                command == launchCmd -> totalTime(1100) to 0
                command == resetCmd -> listOf("Success") to 0
                command == profileCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }
        val prefs = FakePrefs(CompileMode.SPEED_PROFILE)
        val store = FakeToolsStore()
        val r = runnerFor(script, store, prefs, backgroundScope)
        val v = vm(script, store, prefs, r)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.measure(pkg, "Nuvio")!!.join(); settle()
        assertTrue(profileCmd in script.commands)
        assertTrue(speedCmd !in script.commands)
    }

    @Test fun startIgnoredWhileRunnerBusy() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner().apply { hangs += launchCmd }
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val job = r.measure(pkg) { p, m -> uiCollect(script, p, m) }!!
        runCurrent()
        assertTrue(r.isBusy())
        val v = vm(script, store, launches = r)
        v.start(pkg, CompileMode.SPEED, "Nuvio"); settle()
        assertNull(v.state.value.result)
        assertTrue(v.state.value.log.isEmpty())
        job.cancel(); settle()
    }

    @Test fun loadLaunchShowsBusyWithoutClobbering() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner().apply { hangs += launchCmd }
        val store = FakeToolsStore()
        store.seed(LaunchResult("com.nuvio.tv", 7, 100, 1900, 1100, 1))
        val r = runnerFor(script, store, scope = backgroundScope)
        val job = r.measure(pkg) { p, m -> uiCollect(script, p, m) }!!
        runCurrent()
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertTrue(v.launch.value.busy != null)
        assertTrue(v.launch.value.launchable)
        assertEquals(1900L, v.launch.value.stored?.beforeMs)
        assertTrue(!v.launch.value.needsBefore)
        job.cancel(); settle()
    }

    // Option A through the container-level runner.

    @Test fun startMaybeTimedMeasuresBeforeAndAfter() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertTrue(v.launch.value.needsBefore)
        v.startMaybeTimed(pkg, CompileMode.SPEED, "Nuvio")!!.join()
        settle()
        assertEquals(1, store.saved.size)
        assertEquals(1900L, store.saved.single().beforeMs)
        assertEquals(1100L, store.saved.single().afterMs)
        assertEquals(Verdict.FASTER, store.saved.single().verdict)
        assertEquals(7, store.saved.single().launchesEach)
        assertTrue(v.state.value.result?.success == true)
    }

    @Test fun startMaybeTimedWithoutNeedCompilesNormally() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore().apply {
            seed(LaunchResult("com.nuvio.tv", 7, 100, 1900, 1100, 1))
        }
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertTrue(!v.launch.value.needsBefore)
        assertNull(v.startMaybeTimed(pkg, CompileMode.SPEED, "Nuvio"))
        settle()
        assertTrue(launchCmd !in script.commands)
        assertTrue(store.saved.isEmpty())
        assertTrue(v.state.value.result?.success == true)
    }

    @Test fun timedBeforeFailureSkipsCompile() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner { command, _ ->
            when (command) {
                launchCmd -> listOf("Error: Activity not started") to 0
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope)
        val v = vm(script, store, launches = r)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.startMaybeTimed(pkg, CompileMode.SPEED, "Nuvio")!!.join()
        settle()
        assertTrue(speedCmd !in script.commands)
        assertTrue(store.saved.isEmpty())
        assertEquals("Couldn't time this app", v.launch.value.error?.english())
    }

    // Compile-status reporting through the sequences: one onStart/onFinish pair
    // per compile, and the measure reset step never reports.

    private class RecordingStatusStore : CompileStatusStore {
        val saves = mutableListOf<PersistedCompileStatus?>()
        var current: PersistedCompileStatus? = null
        override suspend fun load(): PersistedCompileStatus? = current
        override suspend fun save(value: PersistedCompileStatus?) {
            current = value
            saves += value
        }
    }

    private fun TestScope.reportingStatus(store: RecordingStatusStore) =
        CompileStatus(store, "0.2.1", false, { false }, { 1234L }, backgroundScope)

    private fun assertSingleCompileReported(store: RecordingStatusStore) {
        // Exactly one onStart save (current set, no last yet) and one onFinish save.
        assertEquals(2, store.saves.size)
        val started = store.saves[0]
        assertEquals("com.nuvio.tv", started?.current?.pkg)
        assertEquals("Nuvio", started?.current?.label)
        assertEquals(CompileMode.SPEED.arg, started?.current?.mode)
        assertNull(started?.last)
        val finished = store.saves[1]
        assertNull(finished?.current)
        assertEquals("com.nuvio.tv", finished?.last?.pkg)
        assertEquals("Nuvio", finished?.last?.label)
        assertTrue(finished?.last?.ok == true)
        assertTrue(store.saves.none { it?.current?.mode == "verify" })
    }

    @Test fun measureReportsExactlyOneCompileAndResetDoesNotReport() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore()
        val statusStore = RecordingStatusStore()
        val status = reportingStatus(statusStore)
        val r = runnerFor(script, store, scope = backgroundScope, status = status)
        val v = vm(script, store, launches = r, status = status)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.measure(pkg, "Nuvio")!!.join(); settle(); runCurrent()
        assertTrue("the reset step must still run", resetCmd in script.commands)
        assertSingleCompileReported(statusStore)
        assertTrue(v.state.value.result?.success == true)
    }

    @Test fun timedCompileReportsExactlyOneCompile() = runTest(timeout = 10.seconds) {
        val script = fullSequenceRunner()
        val store = FakeToolsStore()
        val statusStore = RecordingStatusStore()
        val status = reportingStatus(statusStore)
        val r = runnerFor(script, store, scope = backgroundScope, status = status)
        val v = vm(script, store, launches = r, status = status)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertTrue(v.launch.value.needsBefore)
        v.startMaybeTimed(pkg, CompileMode.SPEED, "Nuvio")!!.join(); settle(); runCurrent()
        assertSingleCompileReported(statusStore)
        assertTrue(v.state.value.result?.success == true)
    }

    @Test fun restorePendingRecompileReportsAndClears() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner { command, _ ->
            when (command) {
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }
        val store = FakeToolsStore()
        store.setRestorePending(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7))
        val statusStore = RecordingStatusStore()
        val status = reportingStatus(statusStore)
        val r = runnerFor(script, store, scope = backgroundScope, status = status)
        r.restorePending(); settle(); runCurrent()
        assertTrue(speedCmd in script.commands)
        assertNull(store.restorePending.first())
        assertSingleCompileReported(statusStore)
    }

    // Pure display formatting.

    @Test fun formatLaunchResultFaster() {
        assertEquals("Launch: 1.9 s → 1.1 s (42% faster)", formatLaunchResult(1900, 1100, false).english())
    }

    @Test fun formatLaunchResultNoBefore() {
        assertEquals("Launch: 1.1 s", formatLaunchResult(null, 1100, false).english())
    }

    @Test fun formatLaunchResultStale() {
        assertEquals(
            "Launch: 1.9 s → 1.1 s (42% faster) · from an older version",
            formatLaunchResult(1900, 1100, true).english(),
        )
    }

    @Test fun formatLaunchResultNoFaster() {
        assertEquals("Launch: 1.0 s → 1.2 s (no faster)", formatLaunchResult(1000, 1200, false).english())
    }

    @Test fun formatLaunchResultAboutTheSame() {
        assertEquals("Launch: 0.5 s → 0.5 s (about the same)", formatLaunchResult(505, 500, false).english())
        assertEquals("Launch: 1.0 s → 1.0 s (about the same)", formatLaunchResult(1000, 1000, false).english())
        assertEquals("Launch: 1.0 s → 1.0 s (about the same)", formatLaunchResult(1000, 951, false).english())
        assertEquals("Launch: 1.0 s → 1.0 s (about the same)", formatLaunchResult(1000, 950, false).english())
    }

    @Test fun formatLaunchResultBoundaryStillFaster() {
        assertEquals("Launch: 2.0 s → 1.9 s (5% faster)", formatLaunchResult(2000, 1900, false).english())
    }

    @Test fun formatsFasterRange() {
        assertEquals(
            "Launch: 1.0 s → 0.7 s (25–34% faster)",
            formatLaunchResult(1000, 700, false, Verdict.FASTER, 25, 34).english(),
        )
    }

    @Test fun formatsSlowerRange() {
        assertEquals(
            "Launch: 0.7 s → 1.0 s (25–34% slower)",
            formatLaunchResult(700, 1000, false, Verdict.SLOWER, 25, 34).english(),
        )
    }

    @Test fun formatsUnclear() {
        assertEquals(
            "Launch: 1.0 s → 1.0 s (no clear difference)",
            formatLaunchResult(1000, 1000, false, Verdict.CANT_TELL, -3, 4).english(),
        )
    }

    @Test fun legacyResultKeepsOldWording() {
        assertEquals(
            "Launch: 1.9 s → 1.1 s (42% faster)",
            formatLaunchResult(1900, 1100, false, null, null, null).english(),
        )
        assertEquals(
            "Launch: 1.1 s",
            formatLaunchResult(null, 1100, false, null, null, null).english(),
        )
    }

    @Test fun formatLaunchMsOneDecimal() {
        assertEquals("1.9 s", formatLaunchMs(1900).english())
        assertEquals("1.1 s", formatLaunchMs(1100).english())
    }

    @Test fun timedAndMeasurePopulateFiltersThroughStatusChecker() = runTest(timeout = 10.seconds) {
        var currentFilter = "speed-profile"
        val script = ScriptRunner { command, n ->
            when {
                command == launchCmd && n % 16 < 8 -> totalTime(1900) to 0
                command == launchCmd -> totalTime(1100) to 0
                command == resetCmd -> {
                    currentFilter = "verify"
                    listOf("Success") to 0
                }
                command == speedCmd -> {
                    currentFilter = "speed"
                    listOf("Success") to 0
                }
                command == "bring-back" -> emptyList<String>() to 0
                command == "dumpsys package dexopt" ->
                    listOf("  [com.nuvio.tv]", "      arm64: [status=$currentFilter]") to 0
                else -> emptyList<String>() to 127
            }
        }
        val checker = StatusChecker(script)
        val store = FakeToolsStore()
        val r = runnerFor(script, store, scope = backgroundScope) { p -> checker.check(p).filter }
        val v = vm(script, store, launches = r)

        v.loadLaunch("com.nuvio.tv"); settle()
        v.startMaybeTimed(pkg, CompileMode.SPEED, "Nuvio")!!.join(); settle()
        val timedSaved = store.saved.last()
        assertEquals("speed-profile", timedSaved.beforeFilter)
        assertEquals("speed", timedSaved.afterFilter)
        assertEquals(CompileMode.SPEED, timedSaved.benchmarkMode)

        v.measure(pkg, "Nuvio")!!.join(); settle()
        val measureSaved = store.saved.last()
        assertEquals("verify", measureSaved.beforeFilter)
        assertEquals("speed", measureSaved.afterFilter)
        assertEquals(CompileMode.SPEED, measureSaved.benchmarkMode)
    }
}
