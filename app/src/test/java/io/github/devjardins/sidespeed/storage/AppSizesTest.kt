package io.github.devjardins.sidespeed.storage

import io.github.devjardins.sidespeed.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun selectedFilterIsTheTickedApps() {
        val apps = listOf(app("a"), app("b"), app("c"))
        val rows = storageRows(apps, emptyMap(), StorageFilter.SELECTED, setOf("b", "gone"))
        assertEquals(listOf("b"), rows.map { it.app.packageName })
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
