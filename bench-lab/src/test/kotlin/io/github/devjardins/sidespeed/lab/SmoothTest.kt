package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmoothTest {

    private val app = LabApp(
        "org.fdroid.fdroid",
        "org.fdroid.MainActivity",
        "sideloaded-no-profile",
        listOf("DPAD_DOWN", "DPAD_DOWN"),
    )
    private val component = "org.fdroid.fdroid/org.fdroid.MainActivity"

    private val gfxinfoOut = """
        Stats since: 123456789ns
        Total frames rendered: 120
        Janky frames: 6 (5.00%)
        50th percentile: 16ms
        90th percentile: 25ms
        99th percentile: 40ms
    """.trimIndent()

    @Test
    fun smoothResetsThenScrolls() {
        val adb = FakeAdb()
            .onShell("am", "force-stop", app.pkg, out = "")
            .onShell(
                "am", "start", "-W", "-S", "-n", component,
                out = "Status: ok\nLaunchState: COLD\nActivity: $component\nTotalTime: 500\nWaitTime: 520\n",
            )
            .onShell("dumpsys", "gfxinfo", app.pkg, "reset", out = "")
            .onShell("input", "keyevent", "DPAD_DOWN", out = "")
            .onShell("dumpsys", "gfxinfo", app.pkg, out = gfxinfoOut)
        val stats = smooth(adb, app, settleMs = 0)
        val shells = adb.shells()
        val resetAt = shells.indexOf(listOf("dumpsys", "gfxinfo", app.pkg, "reset"))
        val firstKeyAt = shells.indexOfFirst { it.take(2) == listOf("input", "keyevent") }
        assertTrue(resetAt >= 0, "gfxinfo was reset")
        assertTrue(firstKeyAt > resetAt, "reset runs before the first scroll keyevent")
        assertEquals(2, shells.count { it.take(2) == listOf("input", "keyevent") }, "one keyevent per scroll step")
        assertEquals(FrameStats(totalFrames = 120, jankyPct = 5.0, p50Ms = 16, p90Ms = 25, p99Ms = 40), stats)
    }
}
