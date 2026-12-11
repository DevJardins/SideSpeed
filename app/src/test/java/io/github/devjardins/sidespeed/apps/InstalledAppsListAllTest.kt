package io.github.devjardins.sidespeed.apps

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalledAppsListAllTest {
    @Test fun mapsEveryPackageDistinctlyWithTheSameEntryDefaults() {
        val rows = entriesForInstalled(
            listOf(
                facts("com.a", "Alpha"),
                facts("com.a", "Duplicate"),
                facts("com.sys", " ", isSystem = true),
                facts("com.blank", ""),
            ),
        )
        assertEquals(listOf("com.a", "com.sys", "com.blank"), rows.map { it.packageName })
        assertEquals("Alpha", rows[0].label)
        assertFalse(rows[0].isSystem)
        assertEquals("com.sys", rows[1].label)
        assertTrue(rows[1].isSystem)
        assertEquals("com.blank", rows[2].label)
        assertNull(rows[2].versionName)
        assertEquals(0L, rows[2].versionCode)
        assertEquals(0L, rows[2].lastUpdateTime)
    }

    @Test fun systemFlagsAreSystemOrUpdatedSystem() {
        assertTrue(isInstalledSystem(ApplicationInfo.FLAG_SYSTEM))
        assertTrue(isInstalledSystem(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        assertFalse(isInstalledSystem(0))
    }

    private fun facts(pkg: String, label: String, isSystem: Boolean = false) =
        InstalledPackageFacts(pkg, label, installer = null, lastUpdateTime = 0L, isSystem = isSystem)
}
