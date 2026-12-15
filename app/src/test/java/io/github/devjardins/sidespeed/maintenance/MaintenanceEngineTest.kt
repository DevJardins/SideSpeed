package io.github.devjardins.sidespeed.maintenance

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.status.CompileLast
import io.github.devjardins.sidespeed.status.CompilePhase
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.FakeCompileStatusStore
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L

private class FakeSource : AppSource {
    val apps = linkedMapOf<String, AppEntry>()
    fun put(pkg: String, updated: Long = 100, installer: String? = null) {
        apps[pkg] = AppEntry(pkg, pkg.uppercase(), installer, updated)
    }
    fun update(pkg: String, updated: Long) { apps[pkg] = apps.getValue(pkg).copy(lastUpdateTime = updated) }
    override fun list() = apps.values.toList()
    var failFind = false
    override fun find(pkg: String): AppEntry? { if (failFind) error("pm died"); return apps[pkg] }
}

private class FakePrefs : Prefs {
    val saved = mutableMapOf<String, LastCompile>()
    val writes = mutableListOf<Pair<String, LastCompile>>()
    override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
    override suspend fun setLanWarningAcked(v: Boolean) {}
    override val pairedTls: Flow<Boolean> = MutableStateFlow(false)
    override suspend fun setPairedTls(v: Boolean) {}
    override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
    override suspend fun setOnBoxAdbRefusedBuild(v: String?) {}
    override fun lastCompile(pkg: String): Flow<LastCompile?> = flow { emit(saved[pkg]) }
    override suspend fun setLastCompile(pkg: String, value: LastCompile) { saved[pkg] = value; writes += pkg to value }
    override suspend fun clearLastCompile(pkg: String) {}
    override fun lastCompiles(): Flow<Map<String, LastCompile>> = flow { emit(saved.toMap()) }
    val selfCompileFlow = MutableStateFlow<SelfCompile?>(null)
    override val selfCompile: Flow<SelfCompile?> = selfCompileFlow
    override suspend fun setSelfCompile(v: SelfCompile) { selfCompileFlow.value = v }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Harness(
    private val testScope: TestScope,
    failingHistory: Boolean = false,
    statusStore: FakeCompileStatusStore? = null,
    private val target: (suspend (AppEntry) -> CompileMode)? = null,
    private val rescanTriggers: Flow<Unit> = emptyFlow(),
) {
    val badges = mutableMapOf<String, StatusBadge>()
    var badgesFail = false
    val source = FakeSource()
    val store: FakeMaintenanceStore = if (failingHistory) object : FakeMaintenanceStore() {
        override suspend fun addHistory(record: JobRecord) { error("disk full") }
    } else FakeMaintenanceStore()
    val prefs = FakePrefs()
    var up = true
    var now = 1000L
    val calls = mutableListOf<Pair<String, CompileMode>>()
    var script: (String) -> Flow<CompileEvent> = { success() }

    fun success(): Flow<CompileEvent> = flow {
        emit(CompileEvent.Attempt("pm compile"))
        emit(CompileEvent.Finished(true, false, CompileOutcome.Success))
    }
    fun failure(outcome: CompileOutcome = CompileOutcome.Failure): Flow<CompileEvent> =
        flow { emit(CompileEvent.Finished(false, true, outcome)) }

    var free: Long? = null
    var floor: suspend () -> Long = { LOW_STORAGE_BYTES }
    var filter: String? = "speed"
    var readBack: (String) -> String? = { filter }
    var playing = false
    var playbackChecks = 0
    var measuring: String? = null
    var helperUpCalls = 0
    var helperUpGate: CompletableDeferred<Unit>? = null
    var helperUpInvocations = 0
    val status = statusStore?.let {
        CompileStatus(it, "0.2.1", false, { false }, { now }, testScope.backgroundScope)
    }

    private var engineJob = SupervisorJob(testScope.backgroundScope.coroutineContext[Job])
    var engine = createEngine()
        private set

    private fun createEngine() = MaintenanceEngine(
        source, store, prefs,
        runCompile = { pkg, mode -> calls += pkg.value to mode; script(pkg.value) },
        helperUp = { helperUpInvocations++; helperUpGate?.await(); up },
        badges = { pkgs -> if (badgesFail) error("dumpsys failed") else badges.filterKeys { it in pkgs } },
        scope = CoroutineScope(testScope.backgroundScope.coroutineContext + engineJob),
        ownPackage = "own.pkg",
        strings = EnglishStrings,
        status = status,
        clock = { now },
        measuring = { measuring },
        playing = { playbackChecks++; playing },
        readFilter = { readBack(it) },
        freeBytes = { free },
        spaceFloor = { floor() },
        onHelperUp = { helperUpCalls++ },
        target = target ?: { app -> prefs.lastCompile(app.packageName).first()?.mode ?: CompileMode.SPEED },
        rescanTriggers = rescanTriggers,
    )
    fun restartEngine() {
        engineJob.cancel()
        engineJob = SupervisorJob(testScope.backgroundScope.coroutineContext[Job])
        engine = createEngine()
    }

    val phases get() = engine.state.value.phases
}

@OptIn(ExperimentalCoroutinesApi::class)
class MaintenanceEngineTest {
    @Test fun playbackHoldsQueuedJobUntilItStops() = runTest {
        val h = Harness(this)
        h.playing = true
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertTrue(h.calls.isEmpty())
        assertTrue(h.engine.state.value.waitingForPlayback)
        assertEquals(JobPhase.WAITING, h.phases["a.a"])

        h.playing = false
        advanceTimeBy(MIN)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertFalse(h.engine.state.value.waitingForPlayback)
    }

    @Test fun playbackHoldsPriorityOneShotToo() = runTest {
        val h = Harness(this)
        h.playing = true
        h.source.put("a.a")
        h.source.put("b.b")
        h.store.setMaintained("b.b", true)
        runCurrent()

        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        runCurrent()
        assertTrue(h.calls.isEmpty())
        assertEquals(JobPhase.WAITING, h.phases["a.a"])

        h.playing = false
        advanceTimeBy(MIN)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED, "b.b" to CompileMode.SPEED), h.calls)
    }

    @Test fun longPlaybackPollsOncePerMinute() = runTest {
        val h = Harness(this)
        h.playing = true
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        advanceTimeBy(10 * MIN)
        runCurrent()

        assertEquals(11, h.playbackChecks)
        assertTrue(h.calls.isEmpty())
    }

    @Test fun speedCompileConfirmedByReadBackIsSuccess() = runTest {
        val h = Harness(this)
        h.filter = "speed"
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        val record = h.store.historyFlow.value.single()
        assertEquals(JobMessage.SUCCESS.name, record.messageKey)
        assertTrue(record.success)
    }

    @Test fun engineCompilesToPickedTarget() = runTest {
        val h = Harness(this, target = { CompileMode.SPEED_PROFILE })
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
    }

    @Test fun unreadableFilterIsSuccessUnchecked() = runTest {
        val h = Harness(this)
        h.filter = null
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        val record = h.store.historyFlow.value.single()
        assertEquals(JobMessage.SUCCESS_UNCHECKED.name, record.messageKey)
        assertEquals("Done, couldn't confirm", record.display.english())
        assertTrue(record.success)
        advanceTimeBy(31 * MIN)
        runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun readBackErrorIsSuccessUnchecked() = runTest {
        val h = Harness(this)
        h.readBack = { error("dumpsys failed") }
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(JobMessage.SUCCESS_UNCHECKED.name, h.store.historyFlow.value.single().messageKey)
        assertEquals(LastCompile(h.now, CompileMode.SPEED), h.prefs.saved["a.a"])
    }

    @Test fun lowerFilterIsNotAppliedAndNotRetried() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        h.filter = "verify"
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        val record = h.store.historyFlow.value.single()
        assertEquals(JobMessage.NOT_APPLIED.name, record.messageKey)
        assertEquals("Android kept the old version", record.display.english())
        assertFalse(record.success)
        assertEquals(CompileLast("a.a", "A.A", false, h.now), statusStore.saved?.last)
        assertTrue(h.prefs.writes.isEmpty())
        advanceTimeBy(2 * 31 * MIN)
        h.engine.scan()
        runCurrent()
        assertEquals(1, h.calls.size)
        assertNull(h.phases["a.a"])
        assertFalse("a.a" in h.engine.state.value.gaveUp)
    }

    @Test fun speedProfileJobSkipsReadBack() = runTest {
        val h = Harness(this)
        var reads = 0
        h.readBack = { reads++; "verify" }
        h.source.put("a.a")
        h.prefs.saved["a.a"] = LastCompile(1, CompileMode.SPEED_PROFILE)
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(0, reads)
        assertEquals(JobMessage.SUCCESS.name, h.store.historyFlow.value.single().messageKey)
    }

    @Test fun notAppliedSurvivesEngineRestart() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.badges["a.a"] = StatusBadge.NEEDS_RECOMPILE
        h.filter = "verify"
        h.store.setMaintained("a.a", true)
        runCurrent()

        h.restartEngine()
        runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(JobMessage.NOT_APPLIED.name, h.store.historyFlow.value.single().messageKey)
    }

    @Test fun notAppliedClearsOnUpdate() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.filter = "verify"
        h.store.setMaintained("a.a", true)
        runCurrent()
        h.restartEngine()
        runCurrent()
        assertEquals(1, h.calls.size)

        h.source.update("a.a", updated = h.now + 1)
        h.now += 2
        h.filter = "speed"
        h.engine.scan()
        runCurrent()
        assertEquals(2, h.calls.size)
        assertEquals(JobMessage.SUCCESS.name, h.store.historyFlow.value.first().messageKey)
    }

    @Test fun retryOverridesNotApplied() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.filter = "verify"
        h.store.setMaintained("a.a", true)
        runCurrent()

        h.engine.retry("a.a")
        runCurrent()
        h.engine.scan()
        runCurrent()
        assertEquals(2, h.calls.size)
        assertEquals(listOf(JobMessage.NOT_APPLIED.name, JobMessage.NOT_APPLIED.name),
            h.store.historyFlow.value.map { it.messageKey })
    }

    @Test fun unarmedOptimizeNowRespectsNotAppliedAfterRestart() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.filter = "verify"
        h.engine.requestOptimizeNow()
        runCurrent()
        h.restartEngine()
        runCurrent()

        assertEquals(0, h.engine.requestOptimizeNow())
        runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun speedJobSkippedBelowFloor() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertTrue(h.calls.isEmpty())
        val record = h.store.historyFlow.value.single()
        assertEquals(JobMessage.LOW_STORAGE.name, record.messageKey)
        assertEquals("Skipped: not enough free space", record.display.english())
        assertFalse(record.success)
        assertEquals(setOf("a.a"), h.engine.state.value.lowStorage)
        assertTrue(h.engine.state.value.gaveUp.isEmpty())
        assertTrue(h.phases.isEmpty())
    }

    @Test fun speedProfileJobRunsBelowFloor() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.prefs.saved["a.a"] = LastCompile(1, CompileMode.SPEED_PROFILE)
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun atFloorRuns() = runTest {
        val h = Harness(this)
        h.free = 500_000_000L
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun personsFloorSkipsSpeedBelowIt() = runTest {
        val h = Harness(this)
        h.floor = { h.store.compileFloor.first().bytes }
        h.store.setCompileFloor(CompileFloor.GB_1)
        h.free = 900L * 1024 * 1024
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertTrue(h.calls.isEmpty())
        assertEquals(JobMessage.LOW_STORAGE.name, h.store.historyFlow.value.single().messageKey)
    }

    @Test fun loweringTheFloorRescansAndRuns() = runTest {
        val h = Harness(this)
        h.floor = { h.store.compileFloor.first().bytes }
        h.store.setCompileFloor(CompileFloor.GB_2)
        h.free = 1500L * 1024 * 1024
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())

        h.store.setCompileFloor(CompileFloor.GB_1)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun unreadableFloorFallsBackToTheBuiltInOne() = runTest {
        val h = Harness(this)
        h.floor = { error("store broken") }
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
    }

    @Test fun oneRecordPerLowSpaceEpisode() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        repeat(3) {
            h.engine.scan()
            runCurrent()
        }
        assertEquals(listOf(JobMessage.LOW_STORAGE.name), h.store.historyFlow.value.map { it.messageKey })

        h.free = LOW_STORAGE_BYTES
        h.engine.scan()
        runCurrent()
        h.free = LOW_STORAGE_BYTES - 1
        h.source.update("a.a", h.now + 1)
        h.now += 2
        h.engine.scan()
        runCurrent()
        assertEquals(2, h.store.historyFlow.value.count { it.messageKey == JobMessage.LOW_STORAGE.name })
        assertEquals(1, h.calls.size)
    }

    @Test fun resumesWhenSpaceRecovers() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())

        h.free = 2_000_000_000L
        h.engine.scan()
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun unknownFreeSpaceRuns() = runTest {
        val h = Harness(this)
        h.free = null
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun unreadableStorageDoesNotResetAKnownLowSpaceEpisode() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()

        h.free = null
        h.engine.scan()
        runCurrent()
        h.free = LOW_STORAGE_BYTES - 1
        h.engine.scan()
        runCurrent()
        assertTrue(h.calls.isEmpty())
        assertEquals(listOf(JobMessage.LOW_STORAGE.name), h.store.historyFlow.value.map { it.messageKey })
    }

    @Test fun priorityOneShotIsDeferredUntilSpaceRecovers() = runTest {
        val h = Harness(this)
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("a.a")
        runCurrent()

        repeat(2) {
            assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
            runCurrent()
        }
        assertTrue(h.calls.isEmpty())
        assertEquals(listOf(JobMessage.LOW_STORAGE.name), h.store.historyFlow.value.map { it.messageKey })
        assertEquals(setOf("a.a"), h.engine.state.value.lowStorage)

        h.free = LOW_STORAGE_BYTES
        h.engine.scan()
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }

    @Test fun lowStorageDefersARetryWithoutUsingItsAttempts() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.script = { h.failure() }
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(JobPhase.RETRY, h.phases["a.a"])

        h.free = LOW_STORAGE_BYTES - 1
        advanceTimeBy(30 * MIN)
        runCurrent()
        assertEquals(1, h.calls.size)
        assertNull(h.phases["a.a"])
        assertEquals(setOf("a.a"), h.engine.state.value.lowStorage)

        h.free = LOW_STORAGE_BYTES
        h.engine.scan()
        runCurrent()
        advanceTimeBy(2 * 30 * MIN)
        runCurrent()
        assertEquals(4, h.calls.size)
        assertEquals(setOf("a.a"), h.engine.state.value.gaveUp)
    }

    @Test fun tickedStaleAppCompilesInStoredModeAndRecordsLastCompile() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 500)
        h.prefs.saved["a.a"] = LastCompile(100, CompileMode.SPEED_PROFILE)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
        assertEquals(listOf("a.a" to LastCompile(1000, CompileMode.SPEED_PROFILE)), h.prefs.writes)
    }

    @Test fun neverCompiledAppUsesSpeed() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun freshAppIsNotEnqueued() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.prefs.saved["a.a"] = LastCompile(500, CompileMode.SPEED)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
    }

    @Test fun unmaintainedAppsAreIgnoredAndSwitchAddsEveryNonSystemApp() = runTest {
        val h = Harness(this)
        h.source.put("side.app", installer = null)
        h.source.put("store.app", installer = "com.android.vending")
        h.source.apps["sys.app"] = AppEntry("sys.app", "SYS", null, 100, isSystem = true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertEquals(listOf("side.app", "store.app"), h.calls.map { it.first })
    }

    @Test fun freshAppStillInSpeedProfileIsUpgradedToSpeed() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.prefs.saved["a.a"] = LastCompile(500, CompileMode.SPEED)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun neverCompiledAppsInSpeedProfileAreUpgradedToSpeedNotKeptAsIs() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun appChosenInSpeedProfileIsNotForcedToSpeed() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.prefs.saved["a.a"] = LastCompile(500, CompileMode.SPEED_PROFILE)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
    }

    @Test fun appAlreadyAtSpeedIsLeftAloneAndStatusFailureFallsBackToTime() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.source.put("b.b", updated = 100)
        h.prefs.saved["a.a"] = LastCompile(500, CompileMode.SPEED)
        h.prefs.saved["b.b"] = LastCompile(500, CompileMode.SPEED)
        h.badges["a.a"] = StatusBadge.SPEED_OK
        h.store.setMaintained("a.a", true)
        h.store.setMaintained("b.b", true)
        h.badgesFail = true
        runCurrent()
        assertTrue(h.calls.isEmpty())
    }

    @Test fun anAppThatStaysBelowSpeedAfterCompilingIsNotRecompiledInALoop() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE
        h.store.setMaintained("a.a", true)
        runCurrent()
        h.engine.scan(); runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun duplicateScansEnqueueOnce() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        h.engine.scan(); h.engine.scan(); h.engine.scan()
        runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun jobsRunOneAtATime() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.script = { flow { gate.await(); emit(CompileEvent.Finished(true, false, CompileOutcome.Success)) } }
        h.source.put("a.a"); h.source.put("b.b")
        h.store.setMaintained("a.a", true); h.store.setMaintained("b.b", true)
        runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(setOf(JobPhase.RUNNING, JobPhase.WAITING), h.phases.values.toSet())
        assertEquals(2, h.engine.state.value.queueLength)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, h.calls.size)
        assertTrue(h.phases.isEmpty())
    }

    @Test fun ownPackageIsNeverEnqueued() = runTest {
        val h = Harness(this)
        h.source.put("own.pkg")
        h.store.setMaintained("own.pkg", true)
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertTrue(h.calls.isEmpty())
    }

    @Test fun lastCompileEpochIsJobStartSoMidCompileUpdateRecompiles() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 500)
        h.store.setMaintained("a.a", true)
        var run = 0
        h.script = {
            flow {
                if (run++ == 0) { h.source.update("a.a", 1500); h.now = 2000 }
                emit(CompileEvent.Finished(true, false, CompileOutcome.Success))
            }
        }
        runCurrent()
        assertEquals(2, h.calls.size)
        assertEquals(1000L, h.prefs.writes.first().second.epochMs)
    }

    @Test fun helperDownPausesAndResumes() = runTest {
        val h = Harness(this)
        h.up = false
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
        assertTrue(h.engine.state.value.helperDown)
        assertEquals(JobPhase.WAITING, h.phases["a.a"])
        h.up = true
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, h.calls.size)
        assertFalse(h.engine.state.value.helperDown)
    }

    @Test fun measuredPackageIsSkippedUntilSequenceEnds() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 500)
        h.store.setMaintained("a.a", true)
        h.measuring = "a.a"
        runCurrent()
        assertTrue(h.calls.isEmpty())
        h.measuring = null
        h.engine.scan()
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun helperUpTransitionFiresHookOnce() = runTest {
        val h = Harness(this)
        h.up = false
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(0, h.helperUpCalls)
        h.up = true
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, h.helperUpCalls)
        assertEquals(1, h.calls.size)
    }

    @Test fun runJobSkipsMeasuredPkgAtCompileTime() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 500)
        h.store.setMaintained("a.a", true)
        h.helperUpGate = CompletableDeferred()
        runCurrent()
        // Queued and parked in the helper check, before the take: nothing compiled yet.
        assertEquals(JobPhase.WAITING, h.phases["a.a"])
        assertTrue("drain must reach the helper check", h.helperUpInvocations > 0)
        assertTrue(h.calls.isEmpty())
        h.measuring = "a.a"
        h.helperUpGate?.complete(Unit)
        h.helperUpGate = null
        advanceTimeBy(1000)
        runCurrent()
        assertTrue("measured package must not compile", h.calls.isEmpty())
        // The drain must have progressed past the take (not still parked) and
        // left nothing running: a vacuous pass would still show WAITING.
        assertNull(h.engine.state.value.phases["a.a"])
    }

    @Test fun awaitNotRunningReturnsWhenIdle() = runTest {
        val h = Harness(this)
        h.engine.awaitNotRunning("a.a")
    }

    @Test fun helperDyingMidCompileRequeuesWithoutUsingARetry() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        var run = 0
        h.script = { if (run++ == 0) flow { h.up = false; emit(CompileEvent.Finished(false, true, CompileOutcome.ConnectionLost)) } else h.success() }
        runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(JobPhase.WAITING, h.phases["a.a"])
        assertTrue(h.store.historyFlow.value.isEmpty())
        h.up = true
        advanceTimeBy(30_000); runCurrent()
        assertEquals(2, h.calls.size)
        assertEquals(listOf(true), h.store.historyFlow.value.map { it.success })
    }

    @Test fun gaveUpAfterMaxRetries() = runTest {
        val h = Harness(this)
        h.script = { h.failure() }
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        advanceTimeBy(30 * MIN - 1); runCurrent()
        assertEquals(1, h.calls.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(2, h.calls.size)
        advanceTimeBy(30 * MIN); runCurrent()
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        assertTrue(h.engine.state.value.gaveUp.isEmpty())
        advanceTimeBy(30 * MIN); runCurrent()
        assertEquals(4, h.calls.size)
        advanceTimeBy(5 * 60 * MIN); runCurrent()
        assertEquals(4, h.calls.size)
        assertNull(h.phases["a.a"])
        assertEquals(setOf("a.a"), h.engine.state.value.gaveUp)
        assertEquals(4, h.store.historyFlow.value.size)
        assertTrue(h.store.historyFlow.value.none { it.success })
    }

    @Test fun manualRetryRestartsAnExhaustedApp() = runTest {
        val h = Harness(this)
        h.script = { h.failure() }
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent()
        advanceTimeBy(3 * 30 * MIN); runCurrent()
        assertEquals(4, h.calls.size)
        h.engine.retry("a.a")
        runCurrent()
        assertEquals(5, h.calls.size)
    }

    @Test fun updateClearsTheFailureRecord() = runTest {
        val h = Harness(this)
        var run = 0
        h.script = { if (run++ == 0) h.failure() else h.success() }
        h.source.put("a.a", updated = 100)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        h.source.update("a.a", 900)
        h.engine.scan()
        runCurrent()
        assertEquals(2, h.calls.size)
        assertTrue(h.phases.isEmpty())
    }

    @Test fun uninstalledTickedAppIsSkippedAndPruned() = runTest {
        val h = Harness(this)
        h.store.setMaintained("gone.app", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
        assertTrue(h.store.maintainedFlow.value.isEmpty())
    }

    @Test fun appUninstalledWhileQueuedIsSkipped() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.script = { flow { gate.await(); emit(CompileEvent.Finished(true, false, CompileOutcome.Success)) } }
        h.source.put("a.a"); h.source.put("b.b")
        h.store.setMaintained("a.a", true); h.store.setMaintained("b.b", true)
        runCurrent()
        h.source.apps.remove("b.b")
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("a.a"), h.calls.map { it.first })
        assertEquals(setOf("a.a"), h.store.maintainedFlow.value)
    }

    @Test fun switchOffDropsWaitingSideloadedButNotTheRunningOne() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.script = { flow { gate.await(); emit(CompileEvent.Finished(true, false, CompileOutcome.Success)) } }
        h.source.put("a.a"); h.source.put("b.b")
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertEquals(setOf(JobPhase.RUNNING, JobPhase.WAITING), h.phases.values.toSet())
        h.store.setMode(AutoOptimizeMode.SELECTED)
        runCurrent()
        assertEquals(setOf(JobPhase.RUNNING), h.phases.values.toSet())
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, h.calls.size)
        assertTrue(h.phases.isEmpty())
    }

    private fun Harness.populate() {
        source.put("side.app", installer = null)
        source.put("store.app", installer = "com.android.vending")
        source.put("ticked.store", installer = "com.android.vending")
        source.apps["sys.app"] = AppEntry("sys.app", "SYS", null, 100, isSystem = true)
    }

    @Test fun selectedModeCompilesOnlyTickedApps() = runTest {
        val h = Harness(this)
        h.populate()
        h.store.setMaintained("ticked.store", true)
        runCurrent()
        assertEquals(listOf("ticked.store"), h.calls.map { it.first })
        assertEquals(setOf("ticked.store"), h.engine.state.value.maintained)
    }

    @Test fun sideloadedModeCoversSideloadedAppsAndTickedOnes() = runTest {
        val h = Harness(this)
        h.populate()
        h.store.setMaintained("ticked.store", true)
        h.store.setMode(AutoOptimizeMode.SIDELOADED)
        runCurrent()
        assertEquals(setOf("side.app", "ticked.store"), h.calls.map { it.first }.toSet())
        assertEquals(setOf("side.app", "ticked.store"), h.engine.state.value.maintained)
    }

    @Test fun allModeCoversEveryNonSystemAppAndCountMatches() = runTest {
        val h = Harness(this)
        h.populate()
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertEquals(setOf("side.app", "store.app", "ticked.store"), h.calls.map { it.first }.toSet())
        assertEquals(3, h.engine.state.value.maintained.size)
    }

    @Test fun allModeStillCoversATickedPreinstalledApp() = runTest {
        val h = Harness(this)
        h.populate()
        h.store.setMaintained("sys.app", true)
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertTrue("sys.app" in h.engine.state.value.maintained)
    }

    @Test fun switchingModesKeepsTickedAppsInTheSetAndTheyOnlyWidenCoverage() = runTest {
        val h = Harness(this)
        h.populate()
        h.store.setMaintained("ticked.store", true)
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        h.store.setMode(AutoOptimizeMode.SIDELOADED)
        runCurrent()
        h.store.setMode(AutoOptimizeMode.SELECTED)
        runCurrent()
        assertEquals(setOf("ticked.store"), h.store.maintainedFlow.value)
        assertEquals(setOf("ticked.store"), h.engine.state.value.maintained)
    }

    @Test fun narrowingModeDropsWaitingAppsThatNoLongerQualify() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.script = { flow { gate.await(); emit(CompileEvent.Finished(true, false, CompileOutcome.Success)) } }
        h.source.put("b.b", installer = null)
        h.source.put("a.a", installer = "com.android.vending")
        h.source.put("c.c", installer = null)
        h.store.setMode(AutoOptimizeMode.ALL)
        runCurrent()
        assertEquals(3, h.engine.state.value.queueLength)
        h.store.setMode(AutoOptimizeMode.SIDELOADED)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("b.b", "c.c"), h.calls.map { it.first })
        assertEquals(setOf("b.b", "c.c"), h.engine.state.value.maintained)
    }

    @Test fun storeFailureDuringAJobDoesNotCrashTheEngine() = runTest {
        val h = Harness(this, failingHistory = true)
        h.source.put("a.a", updated = 500)
        h.store.setMaintained("a.a", true)
        runCurrent()
        h.source.put("b.b", updated = 500)
        h.store.setMaintained("b.b", true)
        runCurrent()
        assertEquals(listOf("a.a", "b.b"), h.calls.map { it.first })
    }

    @Test fun sourceFailureDuringAScanDoesNotCrashTheEngine() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 500)
        h.source.failFind = true
        h.store.setMaintained("a.a", true)
        runCurrent()
        h.source.failFind = false
        h.engine.scan()
        runCurrent()
        assertEquals(listOf("a.a"), h.calls.map { it.first })
    }

    @Test fun finishedCompileIsReportedToStatus() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        h.source.put("a.a", updated = 500)
        h.prefs.saved["a.a"] = LastCompile(100, CompileMode.SPEED)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        runCurrent()
        val saved = statusStore.saved
        assertNull(saved?.current)
        assertEquals(CompileLast("a.a", "A.A", true, h.now), saved?.last)
        assertEquals(CompilePhase.IDLE, h.status!!.snapshot().phase)
    }

    @Test fun helperLossDuringCompileIsReportedAsInterrupted() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        h.script = { h.up = false; h.failure(CompileOutcome.Error("boom")) }
        h.source.put("a.a", updated = 500)
        h.prefs.saved["a.a"] = LastCompile(100, CompileMode.SPEED)
        h.store.setMaintained("a.a", true)
        runCurrent()
        runCurrent()
        val row = h.status!!.snapshot()
        assertEquals(CompilePhase.INTERRUPTED, row.phase)
        assertEquals("a.a", row.activePkg)
        assertEquals("A.A", row.activeLabel)
    }

    @Test fun helperDownWithQueueIsReportedAsWaitingHelper() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        h.up = false
        h.source.put("a.a", updated = 500)
        h.prefs.saved["a.a"] = LastCompile(100, CompileMode.SPEED)
        h.store.setMaintained("a.a", true)
        runCurrent()
        runCurrent()
        val row = h.status!!.snapshot()
        assertEquals(CompilePhase.WAITING_HELPER, row.phase)
        assertEquals(1, row.queueWaiting)
    }

    @Test fun historyRecordsSetMessageKeyAndDetail() = runTest {
        val h = Harness(this)
        h.source.put("ok.app")
        h.source.put("fail.app")
        h.source.put("conn.lost.app")
        h.source.put("ex.msg.app")
        h.source.put("ex.null.app")
        h.source.put("empty.app")
        h.script = { pkg ->
            when (pkg) {
                "ok.app" -> h.success()
                "fail.app" -> h.failure(CompileOutcome.Failure)
                "conn.lost.app" -> h.failure(CompileOutcome.ConnectionLost)
                "ex.msg.app" -> flow { throw IllegalStateException("boom") }
                "ex.null.app" -> flow { throw IllegalStateException() }
                else -> flow { }
            }
        }
        listOf("ok.app", "fail.app", "conn.lost.app", "ex.msg.app", "ex.null.app", "empty.app").forEach {
            h.store.setMaintained(it, true)
        }
        runCurrent()
        val byPkg = h.store.historyFlow.value.associateBy { it.pkg }
        assertEquals(JobMessage.SUCCESS.name, byPkg.getValue("ok.app").messageKey)
        assertNull(byPkg.getValue("ok.app").detail)
        assertEquals("Success", byPkg.getValue("ok.app").message)
        assertEquals("Success", byPkg.getValue("ok.app").display.english())

        assertEquals(JobMessage.FAILURE.name, byPkg.getValue("fail.app").messageKey)
        assertNull(byPkg.getValue("fail.app").detail)
        assertEquals("Failure", byPkg.getValue("fail.app").message)
        assertEquals("Failure", byPkg.getValue("fail.app").display.english())

        assertEquals(JobMessage.CONNECTION_LOST.name, byPkg.getValue("conn.lost.app").messageKey)
        assertNull(byPkg.getValue("conn.lost.app").detail)
        assertEquals("Connection lost", byPkg.getValue("conn.lost.app").message)
        assertEquals("Connection lost", byPkg.getValue("conn.lost.app").display.english())

        assertEquals(JobMessage.ERROR.name, byPkg.getValue("ex.msg.app").messageKey)
        assertEquals("boom", byPkg.getValue("ex.msg.app").detail)
        assertEquals("boom", byPkg.getValue("ex.msg.app").message)
        assertEquals("boom", byPkg.getValue("ex.msg.app").display.english())

        assertEquals(JobMessage.ERROR.name, byPkg.getValue("ex.null.app").messageKey)
        assertNull(byPkg.getValue("ex.null.app").detail)
        assertEquals("Error", byPkg.getValue("ex.null.app").message)
        assertEquals("Error", byPkg.getValue("ex.null.app").display.english())

        assertEquals(JobMessage.FAILURE.name, byPkg.getValue("empty.app").messageKey)
        assertNull(byPkg.getValue("empty.app").detail)
        assertEquals("Failure", byPkg.getValue("empty.app").message)
        assertEquals("Failure", byPkg.getValue("empty.app").display.english())
    }

    @Test fun requestCompile_without_keep_compiles_under_selected_mode_and_survives_concurrent_scan() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        h.source.put("com.example.new", updated = 100)
        h.helperUpGate = CompletableDeferred()

        assertTrue(h.engine.requestCompile("com.example.new", keepOptimized = false))
        assertEquals(1L, status.requestSeq())

        // Trigger a concurrent scan while queued: SELECTED + 0 ticked must not evict it.
        h.engine.scan()
        runCurrent()
        assertEquals(JobPhase.WAITING, h.phases["com.example.new"])
        assertTrue(h.calls.isEmpty())

        h.helperUpGate?.complete(Unit)
        h.helperUpGate = null
        runCurrent()

        assertEquals(listOf("com.example.new" to CompileMode.SPEED), h.calls)
        assertTrue(h.store.maintainedFlow.value.isEmpty())
        assertTrue(h.phases.isEmpty())

        // After completion it must drop out of priorityOneShot: a subsequent update + scan under SELECTED ignores it.
        h.source.update("com.example.new", 900)
        h.engine.scan()
        runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun requestCompile_with_keep_ticks_maintained_and_prioritizes_ahead_of_background_queue() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.script = { pkg ->
            flow {
                if (pkg == "bg.one") gate.await()
                emit(CompileEvent.Finished(true, false, CompileOutcome.Success))
            }
        }
        h.source.put("bg.one")
        h.source.put("bg.two")
        h.source.put("bg.three")
        h.source.put("com.example.urgent")
        h.store.setMaintained("bg.one", true)
        h.store.setMaintained("bg.two", true)
        h.store.setMaintained("bg.three", true)
        runCurrent()
        assertEquals(JobPhase.RUNNING, h.phases["bg.one"])
        assertEquals(JobPhase.WAITING, h.phases["bg.two"])
        assertEquals(JobPhase.WAITING, h.phases["bg.three"])

        assertTrue(h.engine.requestCompile("com.example.urgent", keepOptimized = true))
        assertTrue("com.example.urgent" in h.store.maintainedFlow.value)

        gate.complete(Unit)
        runCurrent()

        assertEquals(
            listOf("bg.one", "com.example.urgent", "bg.two", "bg.three"),
            h.calls.map { it.first },
        )
    }

    @Test fun requestCompile_skips_own_package_and_uninstalled_and_respects_measuring() = runTest {
        val h = Harness(this)
        h.source.put("own.pkg")
        h.source.put("com.example.measured")
        h.source.put("com.example.race")

        assertFalse(h.engine.requestCompile("own.pkg", keepOptimized = true))
        assertFalse(h.engine.requestCompile("missing.pkg", keepOptimized = true))
        assertFalse(h.engine.requestCompile("bad..pkg", keepOptimized = true))
        assertTrue(h.store.maintainedFlow.value.isEmpty())

        h.measuring = "com.example.measured"
        assertFalse(h.engine.requestCompile("com.example.measured", keepOptimized = false))
        runCurrent()
        assertTrue(h.calls.isEmpty())

        // Also verify measuring starting while a one-shot request is parked at helperUp skips compiling.
        h.measuring = null
        h.helperUpGate = CompletableDeferred()
        assertTrue(h.engine.requestCompile("com.example.race", keepOptimized = false))
        runCurrent()
        assertEquals(JobPhase.WAITING, h.phases["com.example.race"])
        h.measuring = "com.example.race"
        h.helperUpGate?.complete(Unit)
        h.helperUpGate = null
        runCurrent()
        assertTrue("measured package must never compile", h.calls.isEmpty())
        assertNull(h.phases["com.example.race"])
    }

    @Test fun scanSkipsLeftAloneApp() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.source.put("b.b")
        h.store.setMaintained("a.a", true)
        h.store.setMaintained("b.b", true)
        h.store.setLeftAlone("a.a", true)
        runCurrent()

        assertEquals(listOf("b.b" to CompileMode.SPEED), h.calls)
    }

    @Test fun requestCompileClearsLeftAlone() = runTest {
        val h = Harness(this)
        h.source.put("a.a")
        h.store.setLeftAlone("a.a", true)
        runCurrent()

        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        assertEquals(emptySet<String>(), h.store.leftAlone.first())
    }

    @Test fun requestOptimizeNow_clears_retry_backoff_when_armed() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        var attempts = 0
        h.script = { if (attempts++ == 0) h.failure() else h.success() }
        h.source.put("a.a")
        h.store.setMaintained("a.a", true)
        runCurrent(); runCurrent()

        assertEquals(1, h.calls.size)
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        assertEquals(1, status.snapshot().retrying)

        val queued = h.engine.requestOptimizeNow()
        assertEquals(1, queued)
        assertEquals(1L, status.requestSeq())
        assertEquals(0, status.snapshot().retrying)

        // Compiles immediately without waiting 30 minutes.
        runCurrent(); runCurrent()
        assertEquals(2, h.calls.size)
        assertTrue(h.phases.isEmpty())
        assertEquals(0, status.snapshot().retrying)
    }

    @Test fun requestOptimizeNow_unarmed_compiles_stale_sideloaded_without_changing_mode() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        h.source.put("side.stale", installer = null)
        h.source.put("side.fresh", updated = 100, installer = null)
        h.prefs.saved["side.fresh"] = LastCompile(500, CompileMode.SPEED)
        h.badges["side.fresh"] = StatusBadge.SPEED_OK
        h.source.put("store.stale", installer = "com.android.vending")
        h.source.apps["sys.stale"] = AppEntry("sys.stale", "SYS", null, 100, isSystem = true)
        h.source.put("own.pkg", installer = null)

        val queued = h.engine.requestOptimizeNow()
        assertEquals(1, queued)
        assertEquals(1L, status.requestSeq())
        runCurrent()

        assertEquals(listOf("side.stale" to CompileMode.SPEED), h.calls)
        assertEquals(AutoOptimizeMode.SELECTED, h.store.modeFlow.value)
        assertTrue(h.store.maintainedFlow.value.isEmpty())

        // Second call when nothing left is stale returns 0 and bumps reqSeq.
        assertEquals(0, h.engine.requestOptimizeNow())
        assertEquals(2L, status.requestSeq())
        runCurrent()
        assertEquals(1, h.calls.size)
    }

    @Test fun requestCompile_without_keep_retries_failure_then_clears_retrying_when_exhausted() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        h.script = { h.failure() }
        h.source.put("one.shot", updated = 100)

        assertTrue(h.engine.requestCompile("one.shot", keepOptimized = false))
        runCurrent(); runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(JobPhase.RETRY, h.phases["one.shot"])
        assertEquals(1, status.snapshot().retrying)

        // Retries 3 times (4 total attempts), then exhausts and clears retrying for unmaintained one-shot.
        advanceTimeBy(30 * MIN); runCurrent()
        advanceTimeBy(30 * MIN); runCurrent()
        advanceTimeBy(30 * MIN); runCurrent()
        runCurrent()
        assertEquals(4, h.calls.size)
        assertTrue(h.phases.isEmpty())
        assertEquals(0, status.snapshot().retrying)
    }

    @Test fun requestCompile_with_keep_retries_when_already_up_to_date() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        h.source.put("a.a", updated = 100)
        h.prefs.saved["a.a"] = LastCompile(500, CompileMode.SPEED)
        h.badges["a.a"] = StatusBadge.SPEED_OK
        var attempts = 0
        h.script = { if (attempts++ == 0) h.failure() else h.success() }

        assertTrue(h.engine.requestCompile("a.a", keepOptimized = true))
        runCurrent(); runCurrent()
        assertEquals(1, h.calls.size)
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        assertEquals(1, status.snapshot().retrying)

        advanceTimeBy(30 * MIN); runCurrent(); runCurrent()
        assertEquals(2, h.calls.size)
        assertTrue(h.phases.isEmpty())
        assertEquals(0, status.snapshot().retrying)
    }

    @Test fun requestCompile_while_running_reruns_after_inflight_success() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        val gate = CompletableDeferred<Unit>()
        var run = 0
        h.script = {
            flow {
                if (run++ == 0) gate.await()
                emit(CompileEvent.Finished(true, false, CompileOutcome.Success))
            }
        }
        h.source.put("a.a", updated = 100)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(JobPhase.RUNNING, h.phases["a.a"])
        assertEquals(1, h.calls.size)

        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        assertEquals(1L, status.requestSeq())

        gate.complete(Unit)
        runCurrent(); runCurrent()
        assertEquals(2, h.calls.size)
        assertTrue(h.phases.isEmpty())
    }

    @Test fun requestCompile_while_running_ignores_inflight_failure_and_keeps_full_retry_budget() = runTest {
        val statusStore = FakeCompileStatusStore()
        val h = Harness(this, statusStore = statusStore)
        val status = requireNotNull(h.status)
        val gate = CompletableDeferred<Unit>()
        var run = 0
        h.script = {
            flow {
                if (run++ == 0) gate.await()
                emit(CompileEvent.Finished(false, true, CompileOutcome.Failure))
            }
        }
        h.source.put("a.a", updated = 100)
        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        runCurrent()
        assertEquals(JobPhase.RUNNING, h.phases["a.a"])
        assertEquals(1, h.calls.size)

        // Second request arrives while the first compile is in flight.
        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        assertEquals(2L, status.requestSeq())

        // In-flight compile fails; superseded failure must not consume retry budget or wait 30m.
        gate.complete(Unit)
        runCurrent(); runCurrent()
        assertEquals(2, h.calls.size)
        assertEquals(JobPhase.RETRY, h.phases["a.a"])
        assertEquals(1, status.snapshot().retrying)

        // The re-requested compile still gets all 3 retries (calls 3, 4, 5) before exhausting.
        advanceTimeBy(30 * MIN); runCurrent(); runCurrent()
        assertEquals(3, h.calls.size)
        advanceTimeBy(30 * MIN); runCurrent(); runCurrent()
        assertEquals(4, h.calls.size)
        advanceTimeBy(30 * MIN); runCurrent(); runCurrent()
        assertEquals(5, h.calls.size)
        assertTrue(h.phases.isEmpty())
        assertEquals(0, status.snapshot().retrying)
    }

    @Test fun flipsFromSpeedToSpeedProfileInSameProcessWhenTargetChanges() = runTest {
        val triggers = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        var pickedMode = CompileMode.SPEED
        val h = Harness(
            this,
            target = { pickedMode },
            rescanTriggers = triggers,
        )
        h.source.put("a.a", updated = 100)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED), h.calls)
        h.badges["a.a"] = StatusBadge.SPEED_OK

        // Recommendation/data flips target to speed-profile in the same process.
        pickedMode = CompileMode.SPEED_PROFILE
        assertTrue(triggers.tryEmit(Unit))
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED, "a.a" to CompileMode.SPEED_PROFILE), h.calls)

        // Rescanning while still speed-profile does not loop even if badge still reads SPEED_OK.
        h.engine.scan()
        runCurrent()
        assertEquals(2, h.calls.size)
    }

    @Test fun turningLearnedPicksOffRescansAndFlipsBackToSpeed() = runTest {
        lateinit var h: Harness
        h = Harness(
            this,
            target = { app ->
                val manual = h.store.manualModesFlow.value[app.packageName]
                when {
                    manual != null -> manual
                    h.store.learnedPicksFlow.value -> CompileMode.SPEED_PROFILE
                    else -> CompileMode.SPEED
                }
            },
        )
        h.source.put("a.a", updated = 100)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE

        h.store.setLearnedPicks(false)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE, "a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun settingManualModeRescansAndCompilesOverriddenMode() = runTest {
        lateinit var h: Harness
        h = Harness(
            this,
            target = { app -> h.store.manualModesFlow.value[app.packageName] ?: CompileMode.SPEED_PROFILE },
        )
        h.source.put("a.a", updated = 100)
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
        h.badges["a.a"] = StatusBadge.SPEED_PROFILE

        h.store.setManualMode("a.a", CompileMode.SPEED)
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE, "a.a" to CompileMode.SPEED), h.calls)
    }

    @Test fun speedNotAppliedOrLowStorageDoesNotBlockFlipToSpeedProfile() = runTest {
        val triggers = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        var pickedMode = CompileMode.SPEED
        val h = Harness(
            this,
            target = { pickedMode },
            rescanTriggers = triggers,
        )
        h.source.put("a.a", updated = 100)
        h.source.put("b.b", updated = 100)
        h.filter = "verify"
        h.free = LOW_STORAGE_BYTES - 1
        h.store.setMaintained("a.a", true)
        h.store.setMaintained("b.b", true)
        runCurrent()
        // Both blocked at SPEED by low storage; clear free space for a.a to hit NOT_APPLIED first.
        assertEquals(setOf("a.a", "b.b"), h.engine.state.value.lowStorage)

        // Check NOT_APPLIED on a.a while b.b stays in lowStorageSkipped.
        h.free = LOW_STORAGE_BYTES
        h.engine.scan()
        runCurrent()
        // Both ran SPEED and hit NOT_APPLIED because filter == "verify".
        assertEquals(2, h.calls.size)
        assertEquals(JobMessage.NOT_APPLIED.name, h.store.historyFlow.value.first().messageKey)

        // Now add a low-storage SPEED skip for c.c too.
        h.free = LOW_STORAGE_BYTES - 1
        h.source.put("c.c", updated = 100)
        h.store.setMaintained("c.c", true)
        runCurrent()
        assertEquals(setOf("c.c"), h.engine.state.value.lowStorage)

        // Flip target to SPEED_PROFILE: both NOT_APPLIED (a.a, b.b) and lowStorageSkipped (c.c) compile to SPEED_PROFILE.
        pickedMode = CompileMode.SPEED_PROFILE
        assertTrue(triggers.tryEmit(Unit))
        runCurrent()
        assertEquals(
            listOf(
                "a.a" to CompileMode.SPEED,
                "b.b" to CompileMode.SPEED,
                "a.a" to CompileMode.SPEED_PROFILE,
                "b.b" to CompileMode.SPEED_PROFILE,
                "c.c" to CompileMode.SPEED_PROFILE,
            ),
            h.calls,
        )
    }

    @Test fun requestCompileRunsSpeedProfileAfterLowStorageSpeedSkip() = runTest {
        val h = Harness(this)
        h.source.put("a.a", updated = 100)
        h.free = LOW_STORAGE_BYTES - 1
        h.store.setMaintained("a.a", true)
        runCurrent()
        assertTrue(h.calls.isEmpty())
        assertEquals(setOf("a.a"), h.engine.state.value.lowStorage)

        // Flip to SPEED_PROFILE and un-tick so scan() does not auto-enqueue it; manual
        // requestCompile (Companion's "Start compile") still runs under low storage.
        h.store.setMaintained("a.a", false)
        runCurrent()
        h.prefs.saved["a.a"] = LastCompile(1L, CompileMode.SPEED_PROFILE)
        assertTrue(h.engine.requestCompile("a.a", keepOptimized = false))
        runCurrent()
        assertEquals(listOf("a.a" to CompileMode.SPEED_PROFILE), h.calls)
        assertTrue(h.engine.state.value.lowStorage.isEmpty())
    }
}
