package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.Verdict
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProtocolTest {

    private val device = LabDevice("emulator-5554", "emulator", false)
    private val app = LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile", emptyList())
    private val component = "org.fdroid.fdroid/org.fdroid.MainActivity"

    private fun launchOut(totalMs: Long): String =
        "Stopping: ${app.pkg}\nStarting: Intent { cmp=$component }\nStatus: ok\n" +
            "LaunchState: COLD\nActivity: $component\nTotalTime: $totalMs\nWaitTime: ${totalMs + 20}\nComplete\n"

    private fun dexoptOut(status: String): String =
        "  [${app.pkg}]\n    path: /data/app/~~x==/${app.pkg}-y==/base.apk\n" +
            "      arm64: [status=$status] [reason=cmdline] [primary-abi]\n"

    /** FakeAdb where compiles and size reads succeed and launches answer from a queue. */
    private fun protocolAdb(launchTimes: List<Long>): FakeAdb {
        var current = "verify"
        val adb = FakeAdb()
            .onShell("cmd", "package", "compile", "-m", "verify", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed", "-f", app.pkg, out = "Success\n")
            .onShell("pm", "path", app.pkg, out = "package:/data/app/~~x==/${app.pkg}-y==/base.apk")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell(
                "stat", "-t", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.odex",
                out = "f 100 8 81a4\n",
            )
            .onShell(
                "stat", "-t", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.vdex",
                out = "f 200 8 81a4\n",
            )
            .onShell(
                "stat", "-t", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.art",
                out = "f 300 8 81a4\n",
            )
            .onShell("am", "force-stop", app.pkg, out = "")
        adb.intercept = { call ->
            val args = call.drop(1)
            when {
                args.take(4) == listOf("cmd", "package", "compile", "-m") -> {
                    current = args[4]
                    null
                }
                args.take(3) == listOf("dumpsys", "package", "dexopt") ->
                    AdbResult(0, dexoptOut(current), "")
                else -> null
            }
        }
        adb.onShellSequence(
            "am", "start", "-W", "-S", "-n", component,
            results = launchTimes.map { AdbResult(0, launchOut(it), "") },
        )
        return adb
    }

    private fun protocols(adb: FakeAdb, restore: RestoreStore): Protocols {
        var now = 0L
        return Protocols(adb, restore, sleep = {}, nowMs = { now += 50; now })
    }

    private fun tempStore(): RestoreStore =
        RestoreStore(Files.createTempDirectory("restore").toFile())

    private fun slowFastTimes(): List<Long> {
        // ABBA blocks of 2 warm-ups + 8 timed: A blocks slow, B blocks fast.
        val times = mutableListOf<Long>()
        for (block in 0..3) {
            val t = if (block == 0 || block == 3) 1_000L else 700L
            repeat(10) { times += t }
        }
        return times
    }

    @Test
    fun compareRunsBlocksInOrder() {
        val adb = protocolAdb(slowFastTimes())
        val run = protocols(adb, tempStore()).compare(
            device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"),
        )
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        // Four block compiles in ABBA order, plus the final restore compile.
        assertEquals(listOf("verify", "speed", "speed", "verify", "verify"), compiles)
        assertEquals(4 * (2 + 8), adb.countShell("am", "start", "-W", "-S", "-n", component))
        assertEquals(listOf("verify", "speed", "speed", "verify"), run.blocks.map { it.state })
    }

    @Test
    fun warmupsAreDiscarded() {
        val adb = protocolAdb(slowFastTimes())
        val run = protocols(adb, tempStore()).compare(
            device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"),
        )
        assertEquals(4 * 8, run.samples.size)
        assertEquals((1..8).toList(), run.samples.take(8).map { it.seq })
    }

    @Test
    fun verdictUsesBothSides() {
        val adb = protocolAdb(slowFastTimes())
        val run = protocols(adb, tempStore()).compare(
            device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"),
        )
        assertEquals(Verdict.FASTER, run.verdict!!.verdict)
        assertTrue(run.restored)
    }

    @Test
    fun restoresOriginalAfterRun() {
        val adb = protocolAdb(slowFastTimes())
        val restore = tempStore()
        protocols(adb, restore).compare(
            device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"),
        )
        // Restore compile ran last and read back the original, so the record cleared.
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals("verify", compiles.last())
        assertTrue(restore.pending().isEmpty())
    }

    @Test
    fun restoreAfterInterruptedRun() {
        val adb = protocolAdb(slowFastTimes())
        val restore = tempStore()
        var amStarts = 0
        var pendingAtThrow: List<Triple<String, String, String>>? = null
        val tracking = adb.intercept
        adb.intercept = { call ->
            if (call.drop(1) == listOf("am", "start", "-W", "-S", "-n", component)) {
                amStarts++
                if (amStarts == 5) {
                    pendingAtThrow = restore.pending()
                    throw java.io.IOException("connection lost")
                }
            }
            tracking(call)
        }
        assertFailsWith<java.io.IOException> {
            protocols(adb, restore).compare(
                device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"),
            )
        }
        // The pending record was written before the first compile, so it existed at the throw.
        assertEquals(listOf(Triple("emulator", app.pkg, "verify")), pendingAtThrow)
        // Restore still ran in finally: the original was compiled again afterwards.
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals("verify", compiles.last())
        assertTrue(restore.pending().isEmpty())
    }

    @Test
    fun failedRestoreKeepsPendingRecord() {
        val adb = FakeAdb()
            .onShell("cmd", "package", "compile", "-m", "verify", "-f", app.pkg, out = "Success\n")
            .onShell("dumpsys", "package", "dexopt", out = dexoptOut("speed"))
        val restore = tempStore()
        restore.save(device.nickname, app.pkg, "verify")
        val protocols = protocols(adb, restore)
        assertFalse(protocols.restoreOriginal(device, app.pkg, "verify"))
        assertEquals(listOf(Triple("emulator", app.pkg, "verify")), restore.pending())
    }

    @Test
    fun refusesUnknownFilter() {
        val adb = protocolAdb(slowFastTimes())
        val protocols = protocols(adb, tempStore())
        assertFailsWith<IllegalArgumentException> {
            protocols.compare(device, app, "verify", CompareSettings(stateA = "turbo", stateB = "speed"))
        }
        assertFailsWith<IllegalArgumentException> {
            protocols.compare(device, app, "turbo", CompareSettings(stateA = "verify", stateB = "speed"))
        }
        assertFailsWith<IllegalArgumentException> {
            protocols.control(device, app, "verify", "turbo", CompareSettings(stateA = "x", stateB = "y"))
        }
        assertTrue(adb.calls.isEmpty(), "refused filters must run no adb command")
    }

    @Test
    fun controlUsesSameStateTwice() {
        val adb = protocolAdb(List(40) { 800L })
        val run = protocols(adb, tempStore()).control(
            device, app, "verify", "speed", CompareSettings(stateA = "x", stateB = "y"),
        )
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals(List(4) { "speed" } + "verify", compiles)
        assertEquals(32, run.samples.size)
    }

    @Test
    fun compiledBytesSumsThreeFiles() {
        val adb = protocolAdb(emptyList())
        assertEquals(600L, protocols(adb, tempStore()).compiledBytes(app.pkg))
    }

    @Test
    fun compiledBytesReadsSizesWithoutOpeningFiles() {
        // speed-profile output isn't readable by the shell (it reflects app usage), but
        // its size is: read metadata with `stat -t`, never the file contents.
        val adb = protocolAdb(emptyList())
        assertEquals(600L, protocols(adb, tempStore()).compiledBytes(app.pkg))
        assertTrue(adb.shells().none { it.firstOrNull() == "wc" }, "never opens compiled files")
        assertTrue(adb.shells().any { it.take(2) == listOf("stat", "-t") })
    }

    @Test
    fun compiledBytesNullWhenUnreadable() {
        val adb = FakeAdb()
            .onShell("pm", "path", app.pkg, out = "")
        assertEquals(null, protocols(adb, tempStore()).compiledBytes(app.pkg))
    }

    @Test
    fun refusesWhileAnEarlierRunIsUnrestored() {
        val adb = protocolAdb(slowFastTimes())
        val store = tempStore()
        // An earlier run crashed after compiling to speed: the true original (verify) is pending.
        store.save(device.nickname, app.pkg, "verify")
        val error = assertFailsWith<IllegalStateException> {
            protocols(adb, store).compare(device, app, "speed", CompareSettings("verify", "speed"))
        }
        assertEquals(
            "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first.",
            error.message,
        )
        assertEquals(listOf(Triple(device.nickname, app.pkg, "verify")), store.pending())
        assertTrue(adb.calls.none { it.contains("compile") })
    }
}
