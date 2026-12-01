package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryTest {

    private val app = LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile", emptyList())
    private val component = "org.fdroid.fdroid/org.fdroid.MainActivity"

    private val meminfoOut = """
        Applications Memory Usage (kB):
        ** MEMINFO in pid 1234 [org.fdroid.fdroid] **
            TOTAL PSS: 123456
            TOTAL RSS: 234567
    """.trimIndent()

    @Test
    fun memoryParsesAfterSettle() {
        val adb = FakeAdb()
            .onShell("am", "force-stop", app.pkg, out = "")
            .onShell(
                "am", "start", "-W", "-S", "-n", component,
                out = "Status: ok\nLaunchState: COLD\nActivity: $component\nTotalTime: 500\nWaitTime: 520\n",
            )
            .onShell("dumpsys", "meminfo", app.pkg, out = meminfoOut)
        val settleMs = 100L
        val start = System.currentTimeMillis()
        val stats = memory(adb, app, settleMs = settleMs)
        val elapsed = System.currentTimeMillis() - start
        assertTrue(elapsed >= settleMs, "settled $settleMs ms before reading meminfo, only waited $elapsed ms")
        val shells = adb.shells()
        val launchAt = shells.indexOfFirst { it.take(2) == listOf("am", "start") }
        val meminfoAt = shells.indexOfFirst { it.take(2) == listOf("dumpsys", "meminfo") }
        assertTrue(launchAt >= 0 && meminfoAt > launchAt, "meminfo is read after the launch")
        assertEquals(MemStats(pssKb = 123456, rssKb = 234567), stats)
    }
}
