package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.adb.FakeAdbBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun snapshotWith(
    freeBytes: Long? = 8_000_000_000L,
    optimizationLost: List<String> = emptyList(),
    gaveUpApps: List<String> = emptyList(),
    restorePendingLabel: String? = null,
): Snapshot = Snapshot(
    freeBytes = freeBytes,
    totalBytes = 16_000_000_000L,
    optimizationLost = optimizationLost,
    badgesReadable = true,
    gaveUpApps = gaveUpApps,
    restorePendingLabel = restorePendingLabel,
    updateCount = 0,
    recoveryFailed = false,
)

private class Fakes(
    var snapshot: Snapshot = snapshotWith(),
    var cleanRecord: CleanupRecord = CleanupRecord(atMs = 1L, freedBytes = 0L, skipped = null),
    var optimizeCount: Int = 0,
    var helperUp: Boolean = true,
    var gaveUp: Set<String> = emptySet(),
    var now: Long = 0L,
) {
    var gathers = 0
    val calls = mutableListOf<String>()
    val retried = mutableListOf<String>()
    var restores = 0

    fun source(cacheMs: Long = 60_000L) = CheckupSource(
        gather = { gathers++; snapshot },
        clean = { calls += "clean"; cleanRecord },
        optimizeNow = { calls += "optimize"; optimizeCount },
        retry = { calls += "retry:$it"; retried += it },
        gaveUpPackages = { gaveUp },
        restore = { calls += "restore"; restores++ },
        helperUp = { helperUp },
        clock = { now },
        cacheMs = cacheMs,
    )
}

class CheckupSourceTest {
    @Test fun checkupAndRemoteCleanupCannotOverlap() = runTest {
        val fake = FakeAdbBackend()
        val device = FakeDeviceInfo(listOf(StorageInfo(100_000_000L, 8_000_000_000L)))
        val cleanup = Cleanup(ToolsCommands(fake) { true }, device, FakeUpdateStore())
        var gathers = 0
        val checkup = CheckupSource(
            gather = { gathers++; snapshotWith(freeBytes = 100_000_000L) },
            clean = { cleanup.tryCleanNow() },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
        )
        val command = "pm trim-caches ${Cleanup.CLEAN_NOW_TARGET_BYTES}"
        fake.hangShellFor += command

        val remote = async(start = CoroutineStart.UNDISPATCHED) { cleanup.tryCleanNow() }
        assertNull(checkup.tryFix(FixAction.CLEAN_UP))
        assertEquals(FixOutcome.Busy, checkup.fix(FixAction.CLEAN_UP))
        assertEquals(0, gathers)
        assertEquals(listOf(command), fake.commands)
        remote.cancelAndJoin()

        val fix = async(start = CoroutineStart.UNDISPATCHED) { checkup.tryFix(FixAction.CLEAN_UP) }
        assertNull(cleanup.tryCleanNow())
        assertEquals(listOf(command, command), fake.commands)
        fix.cancelAndJoin()

        fake.hangShellFor -= command
        fake.on(command) { emptyList<String>() to 0 }
        assertEquals(FixOutcome.Freed(0L), checkup.tryFix(FixAction.CLEAN_UP))
        assertEquals(listOf(FixAction.CLEAN_UP to FixOutcome.Freed(0L)), checkup.tryFixAll())
        assertEquals(4, fake.commands.size)
    }

    @Test fun refreshWithinCacheDoesNotGatherAgain() = runTest {
        val fakes = Fakes()
        val source = fakes.source()
        source.refresh()
        fakes.now = 30_000L
        source.refresh()
        assertEquals(1, fakes.gathers)
        fakes.now = 61_000L
        source.refresh()
        assertEquals(2, fakes.gathers)
    }

    @Test fun forceRefreshGathers() = runTest {
        val fakes = Fakes()
        val source = fakes.source()
        source.refresh()
        source.refresh(force = true)
        assertEquals(2, fakes.gathers)
    }

    @Test fun firstRefreshAssessesTheSnapshot() = runTest {
        val fakes = Fakes(snapshot = snapshotWith())
        val source = fakes.source()
        assertNull(source.result.value)
        assertNull(source.checkedAtMs.value)
        fakes.now = 5_000L
        source.refresh()
        assertEquals(CheckupResult.AllGood, source.result.value)
        assertEquals(5_000L, source.checkedAtMs.value)
    }

    @Test fun fixCleanUpReturnsFreedAndReassesses() = runTest {
        val fakes = Fakes(
            snapshot = snapshotWith(freeBytes = 100_000_000L),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = 412_000_000L, skipped = null),
        )
        val source = fakes.source()
        source.refresh()
        val outcome = source.fix(FixAction.CLEAN_UP)
        assertEquals(FixOutcome.Freed(412_000_000L), outcome)
        assertEquals(2, fakes.gathers)
    }

    @Test fun fixRetryCallsRetryForEachGaveUpPackage() = runTest {
        val fakes = Fakes(
            snapshot = snapshotWith(gaveUpApps = listOf("B", "C")),
            gaveUp = setOf("x.y", "z.w"),
        )
        val source = fakes.source()
        source.refresh()
        val outcome = source.fix(FixAction.RETRY_FAILED)
        assertEquals(listOf("x.y", "z.w"), fakes.retried.sorted())
        assertEquals(FixOutcome.Queued(2), outcome)
    }

    @Test fun fixAllRunsInOrderAndStopsAtHelperDown() = runTest {
        val fakes = Fakes(
            snapshot = snapshotWith(
                freeBytes = 100_000_000L,
                optimizationLost = listOf("A"),
                gaveUpApps = listOf("B"),
                restorePendingLabel = "C",
            ),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = null, skipped = SkipReason.HELPER_DOWN.name),
        )
        val source = fakes.source()
        source.refresh()
        val gathersBeforeFixAll = fakes.gathers
        val outcomes = source.fixAll()
        assertEquals(listOf(FixOutcome.HelperDown), outcomes)
        assertEquals(listOf("clean"), fakes.calls)
        assertEquals(gathersBeforeFixAll + 1, fakes.gathers)
    }

    @Test fun fixAllWithHealthyHelperRunsAllSafeFixes() = runTest {
        val fakes = Fakes(
            snapshot = snapshotWith(
                freeBytes = 100_000_000L,
                optimizationLost = listOf("A"),
                gaveUpApps = listOf("B"),
                restorePendingLabel = "C",
            ),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = 10L, skipped = null),
            optimizeCount = 3,
            gaveUp = setOf("b.c"),
        )
        val source = fakes.source()
        source.refresh()
        val outcomes = source.fixAll()
        assertEquals(listOf("clean", "restore", "retry:b.c", "optimize"), fakes.calls)
        assertEquals(
            listOf(
                FixOutcome.Freed(10L),
                FixOutcome.Restored,
                FixOutcome.Queued(1),
                FixOutcome.Queued(3),
            ),
            outcomes,
        )
        assertTrue(fakes.gathers >= 2)
    }

    @Test fun gatherThrowingKeepsPreviousResult() = runTest {
        var fail = false
        val first = snapshotWith()
        val source = CheckupSource(
            gather = {
                if (fail) throw IllegalStateException("dumpsys broke")
                first
            },
            clean = { CleanupRecord(atMs = 1L, freedBytes = 0L, skipped = null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
        )
        source.refresh()
        assertEquals(CheckupResult.AllGood, source.result.value)
        fail = true
        source.refresh(force = true)
        assertEquals(CheckupResult.AllGood, source.result.value)
    }

    @Test fun fixAllOnColdSourceRefreshesFirst() = runTest {
        val fakes = Fakes(
            snapshot = snapshotWith(
                freeBytes = 100_000_000L,
                restorePendingLabel = "C",
            ),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = 250_000_000L, skipped = null),
        )
        val source = fakes.source()
        assertNull(source.result.value)
        val outcomes = source.tryFixAll()
        assertNotNull(outcomes)
        assertEquals(listOf("clean", "restore"), fakes.calls)
        assertEquals(
            listOf(
                FixAction.CLEAN_UP to FixOutcome.Freed(250_000_000L),
                FixAction.RESTORE_APP to FixOutcome.Restored,
            ),
            outcomes,
        )
        assertEquals(2, fakes.gathers)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun tryFixReturnsNullWhileBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = CheckupSource(
            gather = { snapshotWith(freeBytes = 100_000_000L) },
            clean = {
                gate.await()
                CleanupRecord(atMs = 1L, freedBytes = 10L, skipped = null)
            },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
        )
        source.refresh()

        val first = async { source.tryFix(FixAction.CLEAN_UP) }
        runCurrent()
        assertEquals(FixAction.CLEAN_UP, source.busy.value)
        assertNull(source.tryFix(FixAction.CLEAN_UP))
        assertNull(source.tryFixAll())
        assertEquals(false, source.tryRefresh())

        gate.complete(Unit)
        assertEquals(FixOutcome.Freed(10L), first.await())
        assertNull(source.busy.value)
    }

    @Test fun failedOutcomeCarriesSkipCode() = runTest {
        val outdated = Fakes(
            snapshot = snapshotWith(freeBytes = 100_000_000L),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = null, skipped = SkipReason.HELPER_OUTDATED.name),
        ).source()
        outdated.refresh()
        val outdatedOutcome = outdated.fix(FixAction.CLEAN_UP) as FixOutcome.Failed
        assertEquals(SkipReason.HELPER_OUTDATED.name, outdatedOutcome.code)

        val refused = Fakes(
            snapshot = snapshotWith(freeBytes = 100_000_000L),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = null, skipped = SkipReason.REFUSED.name),
        ).source()
        refused.refresh()
        val refusedOutcome = refused.fix(FixAction.CLEAN_UP) as FixOutcome.Failed
        assertEquals(SkipReason.REFUSED.name, refusedOutcome.code)

        val generic = Fakes(
            snapshot = snapshotWith(freeBytes = 100_000_000L),
            cleanRecord = CleanupRecord(atMs = 1L, freedBytes = null, skipped = "boom"),
        ).source()
        generic.refresh()
        val genericOutcome = generic.fix(FixAction.CLEAN_UP) as FixOutcome.Failed
        assertEquals("FAILED", genericOutcome.code)
    }
}
