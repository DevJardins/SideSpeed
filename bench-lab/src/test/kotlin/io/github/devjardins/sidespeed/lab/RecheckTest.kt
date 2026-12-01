package io.github.devjardins.sidespeed.lab

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecheckTest {

    private val pkg = "org.fdroid.fdroid"
    private val component = "$pkg/org.fdroid.MainActivity"

    private fun launchOut(totalMs: Long): String =
        "Status: ok\nLaunchState: COLD\nActivity: $component\nTotalTime: $totalMs\nWaitTime: ${totalMs + 20}\n"

    private fun baselineDir(): java.io.File {
        val dir = Files.createTempDirectory("baseline").toFile()
        Output.write(
            dir,
            sampleManifest(),
            timedRun(
                listOf(1000L, 1010L, 990L, 1005L),
                listOf(700L, 710L, 690L, 705L),
            ),
        )
        return dir
    }

    private fun recheckAdb(nowTimes: List<Long>, nowFilter: String): FakeAdb {
        val adb = FakeAdb()
            .onShell(
                "dumpsys", "package", "dexopt",
                out = "  [$pkg]\n      arm64: [status=$nowFilter] [reason=cmdline]\n",
            )
            .onShell(
                "cmd", "package", "resolve-activity", "--brief",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LEANBACK_LAUNCHER",
                pkg,
                out = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n$component\n",
            )
            .onShell("am", "force-stop", pkg, out = "")
        adb.onShellSequence(
            "am", "start", "-W", "-S", "-n", component,
            results = nowTimes.map { AdbResult(0, launchOut(it), "") },
        )
        return adb
    }

    @Test
    fun recheckDoesNotCompile() {
        val baseline = baselineDir()
        val adb = recheckAdb(listOf(1200L, 1100L, 1000L, 1010L, 990L), "speed")
        recheck(adb, baseline, perBlock = 3)
        assertTrue(
            adb.shells().none { it.contains("compile") },
            "a recheck only times the current state, it never compiles",
        )
    }

    @Test
    fun recheckReportsFilterChange() {
        val baseline = baselineDir()
        val adb = recheckAdb(listOf(900L, 800L, 700L, 710L, 690L), "verify")
        val result = recheck(adb, baseline, perBlock = 3)
        assertEquals("speed", result.filterThen)
        assertEquals("verify", result.filterNow)
        val report = baseline.listFiles { f -> f.isDirectory && f.name.startsWith("recheck-") }
            ?.singleOrNull()?.resolve("report.md")?.readText()
            ?: error("recheck wrote no recheck-<date>/report.md")
        assertTrue(
            report.contains("Compile state then: speed. Now: verify."),
            "report says what changed, was:\n$report",
        )
    }

    @Test
    fun recheckWarmsUpLikeTheBaseline() {
        val baseline = baselineDir()
        val adb = recheckAdb(listOf(9000L, 9000L, 700L, 710L, 690L), "speed")
        val result = recheck(adb, baseline, perBlock = 3)
        assertEquals(5, adb.countShell("am", "start", "-W", "-S", "-n", component), "2 warm-ups, then 3 timed")
        assertTrue((result.verdict?.after?.medianMs ?: 0.0) < 1000.0, "warm-up times are discarded")
    }
}
