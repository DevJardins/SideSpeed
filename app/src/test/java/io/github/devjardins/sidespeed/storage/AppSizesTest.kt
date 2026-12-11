package io.github.devjardins.sidespeed.storage

import io.github.devjardins.sidespeed.apps.AppEntry
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSizesTest {
    private fun app(pkg: String, label: String = pkg, installer: String? = null, system: Boolean = false) =
        AppEntry(pkg, label, installer, 0L, isSystem = system)

    @Test fun fullTierNeedsApi26AndUsageAccess() {
        assertEquals(SizeTier.FULL, sizeTier(26, usageAccess = true))
        assertEquals(SizeTier.FULL, sizeTier(34, usageAccess = true))
        assertEquals(SizeTier.APK_ONLY, sizeTier(34, usageAccess = false))
        assertEquals(SizeTier.APK_ONLY, sizeTier(25, usageAccess = true))
        assertEquals(SizeTier.APK_ONLY, sizeTier(24, usageAccess = false))
    }

    @Test fun unknownSizesStayNullNotZero() {
        val s = AppSize(null, null, null)
        assertNull(s.knownTotal)
        assertEquals(10L, AppSize(10L, null, null).knownTotal)
        assertEquals(16L, AppSize(10L, 4L, 2L).knownTotal)
    }

    @Test fun rowsSortLargestFirstUnknownLast() {
        val apps = listOf(app("a", "Alpha"), app("b", "Beta"), app("c", "Gamma"), app("d", "Delta"))
        val sizes = mapOf(
            "a" to AppSize(5L, null, null),
            "b" to AppSize(50L, 10L, 1L),
            "c" to AppSize(null, null, null),
        )
        val rows = storageRows(apps, sizes, StorageFilter.ALL, emptySet())
        assertEquals(listOf("b", "a", "d", "c"), rows.map { it.app.packageName })
        assertNull(rows.first { it.app.packageName == "d" }.size.knownTotal)
    }

    @Test fun sideloadedFilterUsesTheSameRuleAsMyApps() {
        val apps = listOf(
            app("side", installer = null),
            app("store", installer = "com.android.vending"),
            app("sys", system = true),
        )
        val rows = storageRows(apps, emptyMap(), StorageFilter.SIDELOADED, emptySet())
        assertEquals(listOf("side"), rows.map { it.app.packageName })
    }

    @Test fun keptFilterIsTheTickedApps() {
        val apps = listOf(app("a"), app("b"), app("c"))
        val rows = storageRows(apps, emptyMap(), StorageFilter.KEPT, setOf("b", "gone"))
        assertEquals(listOf("b"), rows.map { it.app.packageName })
    }

    @Test fun dataAppCounts() {
        assertTrue(countsOnDataStorage("/data/app/~~abc==/com.example-1/base.apk"))
        assertTrue(countsOnDataStorage("/data/app/com.example-1/base.apk"))
    }

    @Test fun systemAppDoesNotCount() {
        assertFalse(countsOnDataStorage("/system/app/Settings/Settings.apk"))
        assertFalse(countsOnDataStorage("/system/priv-app/SystemUI/SystemUI.apk"))
        assertFalse(countsOnDataStorage("/product/app/Foo/Foo.apk"))
    }

    @Test fun nullPathDoesNotCount() {
        assertFalse(countsOnDataStorage(null))
    }

    @Test fun loadFailureShowsFailedNotEmpty() {
        val outcome = storageLoadOutcome(generation = 1, latest = 1, failed = true)
        assertEquals(StorageLoad.Failed, outcome)
        assertFalse(outcome is StorageLoad.Loaded)
    }

    @Test fun olderLoadIsDropped() {
        assertNull(storageLoadOutcome(generation = 1, latest = 2, failed = false, apps = listOf(app("a"))))
        assertNull(storageLoadOutcome(generation = 1, latest = 2, failed = true))
    }

    @Test fun firstResumeDoesNotReload() {
        val gate = StorageResumeLoads()
        assertFalse(gate.onResume())
        assertTrue(gate.onResume())
        assertTrue(gate.onResume())
    }

    @Test fun busyIsBusy() {
        assertEquals(CleanCall.Busy, cleanCallResult<String>(null))
    }

    @Test fun errorIsFailedNotBusy() {
        assertEquals(CleanCall.Failed, cleanCallFailure<String>(IllegalStateException("helper")))
    }

    @Test fun cancellationPropagates() {
        assertThrows(CancellationException::class.java) {
            cleanCallFailure<String>(CancellationException("left the screen"))
        }
    }

    @Test fun dataExcludesCache() {
        assertEquals(70L, dataWithoutCache(100L, 30L))
        assertEquals(0L, dataWithoutCache(10L, 30L))
        assertNull(dataWithoutCache(null, 30L))
        assertNull(dataWithoutCache(100L, null))
    }

    @Test fun apkTotalNeedsEveryFile() {
        assertEquals(30L, apkTotal(listOf(10L, 20L)))
        assertNull(apkTotal(listOf(10L, null)))
        assertNull(apkTotal(emptyList()))
    }
}
