package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText

import io.github.devjardins.sidespeed.adb.CommandRunner
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.testing.english
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchRunnerTest {
    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private val launchCmd = "launch-time com.nuvio.tv com.nuvio.tv.Main"
    private val resetCmd = "pm compile -m verify -f com.nuvio.tv"
    private val speedCmd = "pm compile -m speed -f com.nuvio.tv"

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

    private class ScriptRunner(
        val handler: (String, Int) -> Pair<List<String>, Int>,
        val events: MutableList<String> = mutableListOf(),
    ) : CommandRunner {
        val commands = mutableListOf<String>()
        val hangs = mutableSetOf<String>()
        private val counts = mutableMapOf<String, Int>()
        override fun shell(command: String): Flow<ShellEvent> = flow {
            commands += command
            events += command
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

    private fun fullScript(): ScriptRunner = ScriptRunner(handler = { command, n ->
        when {
            command == launchCmd && n < 8 -> totalTime(1900) to 0
            command == launchCmd -> totalTime(1100) to 0
            command == resetCmd -> listOf("Success") to 0
            command == speedCmd -> listOf("Success") to 0
            command == "bring-back" -> emptyList<String>() to 0
            else -> emptyList<String>() to 127
        }
    })

    private suspend fun uiCompile(runner: CommandRunner, pkg: PackageName, mode: CompileMode): CompileEvent.Finished {
        var fin: CompileEvent.Finished? = null
        CompileRunner(runner).run(pkg, mode).collect { if (it is CompileEvent.Finished) fin = it }
        return fin!!
    }

    private fun runner(
        script: ScriptRunner,
        store: ToolsStore = FakeToolsStore(),
        prefs: FakePrefs = FakePrefs(),
        scope: CoroutineScope,
        awaitEngineIdle: suspend (String) -> Unit = {},
        awaitSelfIdle: suspend () -> Unit = {},
        onNoGain: suspend (PackageName) -> Unit = {},
        autoRevertEnabled: suspend () -> Boolean = { false },
        readFilter: suspend (String) -> String? = { null },
    ) = LaunchRunner(
        commands = ToolsCommands(script) { true },
        store = store,
        prefs = prefs,
        compile = CompileRunner(script),
        scope = scope,
        awaitEngineIdle = awaitEngineIdle,
        awaitSelfIdle = awaitSelfIdle,
        launchActivityOf = { "com.nuvio.tv.Main" },
        versionOf = { PkgVersion(7, 100) },
        onNoGain = onNoGain,
        autoRevertEnabled = autoRevertEnabled,
        readFilter = readFilter,
    )

    @Test fun measureStoresBeforeAndAfter() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        val saved = store.saved.single()
        assertEquals(1900L, saved.beforeMs)
        assertEquals(1100L, saved.afterMs)
        assertEquals(7L, saved.versionCode)
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
        assertEquals(Verdict.FASTER, saved.verdict)
        assertEquals(42, saved.gainLowPct)
        assertEquals(42, saved.gainHighPct)
        assertEquals(7, saved.launchesEach)
        assertNull(store.pending.value)
        assertTrue(r.progress.value.isEmpty())
    }

    /** One warm-up launch per side is discarded; the verdict covers the 7 timed launches. */
    private fun verdictScript(befores: List<Long>, afters: List<Long>): ScriptRunner =
        ScriptRunner(handler = { command, n ->
            when {
                command == launchCmd && n == 0 -> totalTime(1005) to 0
                command == launchCmd && n in 1..7 -> totalTime(befores[n - 1]) to 0
                command == launchCmd && n == 8 -> totalTime(705) to 0
                command == launchCmd -> totalTime(afters[n - 9]) to 0
                command == resetCmd -> listOf("Success") to 0
                command == speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        })

    @Test fun measureStoresVerdict() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(971, 1011, 1064, 1064, 1126, 1146, 1208),
            afters = listOf(674, 714, 716, 729, 733, 758, 948),
        )
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        val saved = store.saved.single()
        assertEquals(1064L, saved.beforeMs)
        assertEquals(729L, saved.afterMs)
        assertEquals(Verdict.FASTER, saved.verdict)
        assertTrue((saved.gainLowPct ?: 0) >= 1)
        assertEquals(7, saved.launchesEach)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun noisyMeasureStoresUnclear() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(630, 648, 657, 660, 711, 835, 854),
            afters = listOf(639, 649, 650, 652, 739, 758, 907),
        )
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        val saved = store.saved.single()
        assertEquals(660L, saved.beforeMs)
        assertEquals(652L, saved.afterMs)
        assertEquals(Verdict.CANT_TELL, saved.verdict)
        assertEquals(7, saved.launchesEach)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun engineErrorShowsMeasureError() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner(handler = { command, _ ->
            when (command) {
                launchCmd -> totalTime(0) to 0
                resetCmd -> listOf("Success") to 0
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        })
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertTrue(store.saved.isEmpty())
        assertEquals("Couldn't measure this app", r.progress.value["com.nuvio.tv"]?.error?.english())
    }

    @Test fun cancelMidTimingStillRecompiles() = runTest(timeout = 10.seconds) {
        val script = fullScript().apply { hangs += launchCmd }
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        val job = r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertEquals(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7), store.pending.value)
        job.cancel()
        runCurrent()
        assertTrue("cancelled sequence must still recompile", speedCmd in script.commands)
        assertNull(store.pending.value)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun failedRestoreKeepsPendingRecord() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner(handler = { command, n ->
            when {
                command == launchCmd && n < 8 -> totalTime(1900) to 0
                command == launchCmd -> totalTime(1100) to 0
                command == resetCmd -> listOf("Success") to 0
                command == speedCmd -> listOf("Failure") to 1
                else -> emptyList<String>() to 0
            }
        })
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(2, script.commands.count { it == speedCmd })
        assertEquals(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7), store.pending.value)
        assertTrue(r.progress.value["com.nuvio.tv"]?.error != null)
    }

    @Test fun restorerRecompilesAndClearsOnNextStart() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        store.setRestorePending(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7))
        val r = runner(script, store, scope = backgroundScope)
        r.restorePending()
        assertTrue(speedCmd in script.commands)
        assertNull(store.pending.value)
    }

    @Test fun restorerKeepsPendingWhenHelperDown() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner(handler = { _, _ -> listOf("Failure") to 1 })
        val store = FakeToolsStore()
        store.setRestorePending(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7))
        val r = runner(script, store, scope = backgroundScope)
        r.restorePending()
        assertEquals(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7), store.pending.value)
    }

    @Test fun measureWaitsForEngineBeforeReset() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val gate = CompletableDeferred<Unit>()
        var waitedFor: String? = null
        val r = runner(script, store, scope = backgroundScope, awaitEngineIdle = { pkg ->
            waitedFor = pkg
            gate.await()
        })
        var finished = false
        val job = r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertEquals("com.nuvio.tv", waitedFor)
        assertEquals("Waiting for SideSpeed to finish optimizing this app…", r.progress.value["com.nuvio.tv"]?.busy?.english())
        assertTrue("no reset while the engine is busy", resetCmd !in script.commands)
        gate.complete(Unit)
        job.join()
        finished = true
        assertTrue(finished)
        assertEquals(1, store.saved.size)
        assertNull(r.progress.value["com.nuvio.tv"])
    }

    @Test fun measureWaitsForSelfCompileBeforeTiming() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val gate = CompletableDeferred<Unit>()
        var waited = false
        val r = runner(script, store, scope = backgroundScope, awaitSelfIdle = {
            waited = true
            gate.await()
        })
        val job = r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertTrue("before-timing must wait for the self-compile", waited)
        assertTrue("no launch timing while SideSpeed compiles itself", launchCmd !in script.commands)
        assertTrue("no reset while SideSpeed compiles itself", resetCmd !in script.commands)
        gate.complete(Unit)
        job.join()
        assertEquals(1, store.saved.size)
        assertNull(r.progress.value["com.nuvio.tv"])
    }

    @Test fun timedStartWaitsForSelfCompileBeforeTiming() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val gate = CompletableDeferred<Unit>()
        var waited = false
        val r = runner(script, store, scope = backgroundScope, awaitSelfIdle = {
            waited = true
            gate.await()
        })
        val job = r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertTrue("before-timing must wait for the self-compile", waited)
        assertTrue("no launch timing while SideSpeed compiles itself", launchCmd !in script.commands)
        gate.complete(Unit)
        job.join()
        assertEquals(1, store.saved.size)
        assertNull(r.progress.value["com.nuvio.tv"])
    }

    @Test fun restorerIsNoOpWithoutPending() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val r = runner(script, scope = backgroundScope)
        r.restorePending()
        assertTrue(script.commands.isEmpty())
    }

    @Test fun secondStartWhileBusyIsRejected() = runTest(timeout = 10.seconds) {
        val script = fullScript().apply { hangs += launchCmd }
        val r = runner(script, scope = backgroundScope)
        val first = r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        assertTrue(r.isBusy())
        assertEquals(null, r.measure(pkg) { p, m -> uiCompile(script, p, m) })
        assertEquals(null, r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) })
        first.cancel()
        runCurrent()
        assertTrue(!r.isBusy())
    }

    @Test fun resetAndRestoreFailureKeepsPending() = runTest(timeout = 10.seconds) {
        val script = ScriptRunner(handler = { command, _ ->
            when (command) {
                resetCmd -> listOf("Failure") to 1
                else -> emptyList<String>() to 0
            }
        })
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        // Restore was attempted (the reset may have run) but also failed: retry later.
        assertTrue(speedCmd in script.commands)
        assertEquals(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7), store.pending.value)
        assertTrue(store.saved.isEmpty())
        assertTrue(r.progress.value["com.nuvio.tv"]?.error != null)
    }

    @Test fun pendingIsWrittenBeforeReset() = runTest(timeout = 10.seconds) {
        val events = mutableListOf<String>()
        val script = ScriptRunner({ command, n ->
            when {
                command == launchCmd && n < 8 -> totalTime(1900) to 0
                command == launchCmd -> totalTime(1100) to 0
                command == resetCmd -> listOf("Success") to 0
                command == speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }, events)
        val store = FakeToolsStore(events)
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val writeIdx = events.indexOf("pending-write")
        val resetIdx = events.indexOf(resetCmd)
        assertTrue("pending must land before reset runs", writeIdx >= 0 && writeIdx < resetIdx)
    }

    @Test fun resetFailureKeepsPendingAndRestores() = runTest(timeout = 10.seconds) {
        val events = mutableListOf<String>()
        val script = ScriptRunner({ command, _ ->
            when (command) {
                resetCmd -> listOf("Failure") to 1
                speedCmd -> listOf("Success") to 0
                else -> emptyList<String>() to 0
            }
        }, events)
        val store = FakeToolsStore(events)
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        // The reset may have run on-device despite the failure (e.g. HelperDown
        // after a mid-command disconnect), so the pending record stays and the
        // finally recompiles; a never-reset app is harmlessly recompiled.
        assertEquals(listOf("pending-write", resetCmd, speedCmd, "pending-clear"), events)
        assertNull(store.pending.value)
        assertTrue(store.saved.isEmpty())
        assertTrue(r.progress.value["com.nuvio.tv"]?.error != null)
    }

    @Test fun cancelWithMissingRecordRestoresFromMemory() = runTest(timeout = 10.seconds) {
        val script = fullScript().apply { hangs += launchCmd }
        val store = FakeToolsStore().apply {
            // The store never holds the record: the finally must fall back to memory.
            pending.value = null
        }
        val dropping = object : ToolsStore by store {
            override suspend fun setRestorePending(r: RestorePending?) {}
            override val restorePending: Flow<RestorePending?> = MutableStateFlow(null)
        }
        val r = runner(script, dropping, scope = backgroundScope)
        val job = r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue("cancelled sequence must still recompile", speedCmd in script.commands)
        assertNull(store.pending.value)
    }

    @Test fun pendingWriteFailureStillMeasures() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore().apply { failWrites = true }
        val r = runner(script, store, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertTrue(speedCmd in script.commands)
    }

    @Test fun clearWriteFailureKeepsPendingForRetry() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val clearing = object : ToolsStore by store {
            override suspend fun setRestorePending(r: RestorePending?) {
                if (r == null) throw RuntimeException("disk")
                store.pending.value = r
            }
            override val restorePending: Flow<RestorePending?> = store.pending
        }
        val r = runner(script, clearing, scope = backgroundScope)
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertEquals(RestorePending("com.nuvio.tv", CompileMode.SPEED, 7), store.pending.value)
    }

    @Test fun noisyMeasureHandsAppToOnNoGain() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(630, 648, 657, 660, 711, 835, 854),
            afters = listOf(639, 649, 650, 652, 739, 758, 907),
        )
        val store = FakeToolsStore()
        var seen: PackageName? = null
        var savedSizeAtCall = -1
        val r = runner(script, store, scope = backgroundScope, autoRevertEnabled = { true }, onNoGain = { p ->
            seen = p
            savedSizeAtCall = store.saved.size
        })
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertEquals(pkg, seen)
        assertEquals("the result must be stored before the app is handed over", 1, savedSizeAtCall)
    }

    @Test fun slowerTimedCompileKeepsTheAppCompiled() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(674, 714, 716, 729, 733, 758, 948),
            afters = listOf(971, 1011, 1064, 1064, 1126, 1146, 1208),
        )
        val store = FakeToolsStore()
        var calls = 0
        val r = runner(script, store, scope = backgroundScope, onNoGain = { _ -> calls++ })
        r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertEquals(Verdict.SLOWER, store.saved.single().verdict)
        // The toggle is off (the default): an explicit compile is kept and
        // the no-gain verdict is only stored and shown.
        assertEquals(0, calls)
    }

    @Test fun timedCompileHandsAppToOnNoGainWhenAutoRevertOn() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(674, 714, 716, 729, 733, 758, 948),
            afters = listOf(971, 1011, 1064, 1064, 1126, 1146, 1208),
        )
        val store = FakeToolsStore()
        var calls = 0
        val r = runner(script, store, scope = backgroundScope, autoRevertEnabled = { true }, onNoGain = { _ -> calls++ })
        r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertEquals(Verdict.SLOWER, store.saved.single().verdict)
        // With the auto-reset toggle on, a no-gain timed compile still hands the app over.
        assertEquals(1, calls)
    }

    @Test fun noisyMeasureKeepsTheAppCompiledByDefault() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(630, 648, 657, 660, 711, 835, 854),
            afters = listOf(639, 649, 650, 652, 739, 758, 907),
        )
        val store = FakeToolsStore()
        var calls = 0
        val r = runner(script, store, scope = backgroundScope, onNoGain = { _ -> calls++ })
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        // Same noisy script as noisyMeasureHandsAppToOnNoGain; with the toggle off nothing is handed over.
        assertEquals(0, calls)
    }

    @Test fun fasterResultNeverCallsOnNoGain() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(971, 1011, 1064, 1064, 1126, 1146, 1208),
            afters = listOf(674, 714, 716, 729, 733, 758, 948),
        )
        val store = FakeToolsStore()
        var calls = 0
        val r = runner(script, store, scope = backgroundScope, onNoGain = { _ -> calls++ })
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertEquals(Verdict.FASTER, store.saved.single().verdict)
        assertEquals(0, calls)
    }

    @Test fun onNoGainFailureKeepsResultAndShowsNoError() = runTest(timeout = 10.seconds) {
        val script = verdictScript(
            befores = listOf(630, 648, 657, 660, 711, 835, 854),
            afters = listOf(639, 649, 650, 652, 739, 758, 907),
        )
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope, onNoGain = { throw RuntimeException("no reset") })
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(1, store.saved.size)
        assertTrue(r.progress.value.isEmpty())
    }

    @Test fun measureCapturesBeforeAndAfterFilters() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val stages = mutableListOf<String>()
        var reads = 0
        val r = runner(script, store, scope = backgroundScope) { _ ->
            reads++
            when (reads) {
                1 -> {
                    assertTrue("beforeFilter must be read after reset", resetCmd in script.commands)
                    assertTrue("beforeFilter must be read before before-timing", launchCmd !in script.commands)
                    stages += "before"
                    "verify"
                }
                2 -> {
                    assertTrue("afterFilter must be read after compile", speedCmd in script.commands)
                    assertEquals(8, script.commands.count { it == launchCmd })
                    stages += "after"
                    "speed"
                }
                else -> {
                    assertEquals(16, script.commands.count { it == launchCmd })
                    stages += "end"
                    "speed"
                }
            }
        }
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(listOf("before", "after", "end"), stages)
        val saved = store.saved.single()
        assertEquals("verify", saved.beforeFilter)
        assertEquals("speed", saved.afterFilter)
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
        assertEquals(7, saved.beforeRunsMs.size)
        assertEquals(7, saved.afterRunsMs.size)
        assertEquals(1, saved.warmups)
        assertEquals(LaunchRunner.BENCHMARK_METHOD_VERSION, saved.methodV)
    }

    @Test fun measureUsesActualAfterFilterWhenAndroidDowngrades() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val filters = ArrayDeque(listOf("verify", "speed-profile"))
        val r = runner(script, store, scope = backgroundScope) { _ -> filters.removeFirst() }
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val saved = store.saved.single()
        assertEquals("verify", saved.beforeFilter)
        assertEquals("speed-profile", saved.afterFilter)
        assertEquals(CompileMode.SPEED_PROFILE, saved.benchmarkMode)
    }

    @Test fun measureClearsBenchmarkModeWhenAfterFilterNotCompileMode() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val filters = ArrayDeque(listOf("verify", "verify"))
        val r = runner(script, store, scope = backgroundScope) { _ -> filters.removeFirst() }
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        val saved = store.saved.single()
        assertEquals("verify", saved.beforeFilter)
        assertEquals("verify", saved.afterFilter)
        assertNull(saved.benchmarkMode)
    }

    @Test fun timedCompileCapturesBeforeAndAfterFiltersAndSetsMode() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val filters = ArrayDeque(listOf("speed-profile", "speed", "speed"))
        val stages = mutableListOf<String>()
        val r = runner(script, store, scope = backgroundScope) { _ ->
            when (filters.size) {
                3 -> {
                    assertTrue("beforeFilter must be read before before-timing", launchCmd !in script.commands)
                    stages += "before"
                }
                2 -> {
                    assertTrue("afterFilter must be read after compile", speedCmd in script.commands)
                    stages += "after"
                }
                else -> stages += "end"
            }
            filters.removeFirst()
        }
        r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) }!!.join()
        assertEquals(listOf("before", "after", "end"), stages)
        val saved = store.saved.single()
        assertEquals("speed-profile", saved.beforeFilter)
        assertEquals("speed", saved.afterFilter)
        assertEquals(CompileMode.SPEED, saved.benchmarkMode)
    }

    @Test fun measureDiscardsWhenVersionOrFilterChangesMidTest() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val filters = ArrayDeque(listOf("verify", "speed", "verify"))
        val r = runner(script, store, scope = backgroundScope) { _ -> filters.removeFirst() }
        r.measure(pkg) { p, m -> uiCompile(script, p, m) }!!.join()
        assertTrue(store.saved.isEmpty())
        assertEquals(
            UiText.Res(R.string.compile_launch_error_filter_changed),
            r.progress.value[pkg.value]?.error,
        )

        val script2 = fullScript()
        val store2 = FakeToolsStore()
        var versionCalls = 0
        val r2 = LaunchRunner(
            commands = ToolsCommands(script2) { true },
            store = store2,
            prefs = FakePrefs(),
            compile = CompileRunner(script2),
            scope = backgroundScope,
            awaitEngineIdle = {},
            launchActivityOf = { "com.nuvio.tv.Main" },
            versionOf = {
                versionCalls++
                if (versionCalls == 1) PkgVersion(7, 100) else PkgVersion(8, 200)
            },
            readFilter = { "speed" },
        )
        r2.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script2, p, m) }!!.join()
        assertTrue(store2.saved.isEmpty())
        assertEquals(
            UiText.Res(R.string.compile_launch_error_changed),
            r2.progress.value[pkg.value]?.error,
        )
    }

    @Test fun timedCompileReadFilterFailureStillSavesLocally() = runTest(timeout = 10.seconds) {
        val script = fullScript()
        val store = FakeToolsStore()
        val r = runner(script, store, scope = backgroundScope) { _ -> throw RuntimeException("dexopt down") }
        r.startTimed(pkg, CompileMode.SPEED) { p, m -> uiCompile(script, p, m) }!!.join()
        val saved = store.saved.single()
        assertNull(saved.beforeFilter)
        assertNull(saved.afterFilter)
        assertNull(saved.benchmarkMode)
        assertTrue(r.progress.value.isEmpty())
    }
}
