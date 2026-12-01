package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.testing.english
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun snapshot(
    freeBytes: Long? = null,
    totalBytes: Long? = null,
    optimizationLost: List<String> = emptyList(),
    badgesReadable: Boolean = true,
    gaveUpApps: List<String> = emptyList(),
    restorePendingLabel: String? = null,
    updateCount: Int = 0,
    recoveryFailed: Boolean = false,
) = Snapshot(
    freeBytes = freeBytes,
    totalBytes = totalBytes,
    optimizationLost = optimizationLost,
    badgesReadable = badgesReadable,
    gaveUpApps = gaveUpApps,
    restorePendingLabel = restorePendingLabel,
    updateCount = updateCount,
    recoveryFailed = recoveryFailed,
)

private fun app(updated: Long = 1_000L) = AppEntry(
    packageName = "a.a",
    label = "A",
    installer = null,
    lastUpdateTime = updated,
)

class CheckupTest {
    @Test fun emptySnapshotIsAllGood() {
        assertEquals(CheckupResult.AllGood, assess(snapshot()))
    }

    @Test fun storageAt999MbIsRecommended() {
        val result = assess(snapshot(freeBytes = 999_999_999L, totalBytes = 8_000_000_000L))
        val findings = (result as CheckupResult.Findings).items
        assertEquals(1, findings.size)
        assertEquals(FindingId.STORAGE_LOW, findings[0].id)
        assertEquals(Severity.RECOMMENDED, findings[0].severity)
    }

    @Test fun storageAt1GbExactlyIsNoFinding() {
        assertEquals(CheckupResult.AllGood, assess(snapshot(freeBytes = 1_000_000_000L)))
    }

    @Test fun storageAt499MbIsNeedsAction() {
        val result = assess(snapshot(freeBytes = 499_999_999L, totalBytes = 8_000_000_000L))
        val findings = (result as CheckupResult.Findings).items
        assertEquals(1, findings.size)
        assertEquals(Severity.NEEDS_ACTION, findings[0].severity)
    }

    @Test fun storageAt500MbExactlyIsRecommended() {
        val result = assess(snapshot(freeBytes = 500_000_000L, totalBytes = 8_000_000_000L))
        val findings = (result as CheckupResult.Findings).items
        assertEquals(1, findings.size)
        assertEquals(Severity.RECOMMENDED, findings[0].severity)
    }

    @Test fun unknownStorageIsNoFinding() {
        assertEquals(CheckupResult.AllGood, assess(snapshot(freeBytes = null)))
    }

    @Test fun storageEvidenceWithoutTotalUsesFreeOnly() {
        val result = assess(snapshot(freeBytes = 412_000_000L))
        val findings = (result as CheckupResult.Findings).items
        assertEquals("412 MB free.", findings[0].evidence.english())
    }

    @Test fun lostAppsEvidenceListsThreeThenMore() {
        val result = assess(snapshot(optimizationLost = listOf("A", "B", "C", "D", "E")))
        val findings = (result as CheckupResult.Findings).items
        assertEquals("A, B, C and 2 more", findings[0].evidence.english())
    }

    @Test fun badgesUnreadableIsNeverAllGood() {
        val result = assess(snapshot(badgesReadable = false))
        assertEquals(CheckupResult.Findings(emptyList(), incomplete = true), result)
        assertEquals("Some checks didn't run", toolsTileStatus(result).english())
    }

    @Test fun infoOnlyShowsAllGoodOnTile() {
        val result = assess(snapshot(updateCount = 2))
        assertEquals("All good", toolsTileStatus(result).english())
        assertEquals(0, reviewCount(result))
    }

    @Test fun needsActionWinsOnTile() {
        val result = assess(snapshot(freeBytes = 100_000_000L, optimizationLost = listOf("A")))
        assertEquals("Needs attention", toolsTileStatus(result).english())
    }

    @Test fun reviewCountPlural() {
        val two = assess(snapshot(optimizationLost = listOf("A"), gaveUpApps = listOf("B")))
        assertEquals("2 things to review", toolsTileStatus(two).english())
        val one = assess(snapshot(optimizationLost = listOf("A")))
        assertEquals("1 thing to review", toolsTileStatus(one).english())
    }

    @Test fun itemsSortedBySeverityThenId() {
        val result = assess(
            snapshot(
                updateCount = 1,
                recoveryFailed = true,
                restorePendingLabel = "A",
                gaveUpApps = listOf("B"),
                optimizationLost = listOf("C"),
                freeBytes = 100_000_000L,
            ),
        )
        val findings = (result as CheckupResult.Findings).items
        assertEquals(
            listOf(
                FindingId.STORAGE_LOW,
                FindingId.OPTIMIZE_LOST,
                FindingId.OPTIMIZE_FAILED,
                FindingId.RESTORE_PENDING,
                FindingId.RESTART_RECOVERY,
                FindingId.UPDATES,
            ),
            findings.map { it.id },
        )
    }

    @Test fun fixAllOrderIsCleanRestoreRetryOptimizeAndSkipsUnsafe() {
        val result = assess(
            snapshot(
                freeBytes = 100_000_000L,
                optimizationLost = listOf("A"),
                gaveUpApps = listOf("B"),
                restorePendingLabel = "C",
                recoveryFailed = true,
                updateCount = 1,
            ),
        )
        val findings = (result as CheckupResult.Findings).items
        assertEquals(
            listOf(
                FindingId.STORAGE_LOW,
                FindingId.RESTORE_PENDING,
                FindingId.OPTIMIZE_FAILED,
                FindingId.OPTIMIZE_LOST,
            ),
            fixAllOrder(findings).map { it.id },
        )
    }

    @Test fun lostOptimizationNeverCompiledIsFalse() {
        assertFalse(lostOptimization(app(), null, StatusBadge.NEEDS_RECOMPILE))
    }

    @Test fun lostOptimizationUpdatedSinceIsFalse() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED)
        assertFalse(lostOptimization(app(updated = 2_000L), last, StatusBadge.NEEDS_RECOMPILE))
    }

    @Test fun lostOptimizationNeedsRecompileIsTrue() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED)
        assertTrue(lostOptimization(app(), last, StatusBadge.NEEDS_RECOMPILE))
    }

    @Test fun lostOptimizationSpeedProfileWithSpeedTargetIsTrue() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED)
        assertTrue(lostOptimization(app(), last, StatusBadge.SPEED_PROFILE))
    }

    @Test fun lostOptimizationSpeedProfileWithSpeedProfileTargetIsFalse() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED_PROFILE)
        assertFalse(lostOptimization(app(), last, StatusBadge.SPEED_PROFILE))
    }

    @Test fun lostOptimizationSpeedOkIsFalse() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED)
        assertFalse(lostOptimization(app(), last, StatusBadge.SPEED_OK))
    }

    @Test fun lostOptimizationUnknownIsFalse() {
        val last = LastCompile(epochMs = 1_000L, mode = CompileMode.SPEED)
        assertFalse(lostOptimization(app(), last, StatusBadge.UNKNOWN))
    }
}
