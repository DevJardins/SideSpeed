package io.github.devjardins.sidespeed.tools

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
