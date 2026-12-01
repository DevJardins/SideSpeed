package io.github.devjardins.sidespeed.lab

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoTest {

    private val device = LabDevice("emulator-5554", "emulator", false)
    private val app = LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile", emptyList())
    private val component = "org.fdroid.fdroid/org.fdroid.MainActivity"

    private fun launchOut(totalMs: Long): String =
        "Status: ok\nLaunchState: COLD\nActivity: $component\nTotalTime: $totalMs\nWaitTime: ${totalMs + 20}\n"

    @Test
    fun visuallyCompleteFindsLastStableStart() {
        assertEquals(
            0.95,
            visuallyCompleteFromTimestamps(listOf(0.5, 0.6, 1.4, 1.45), videoEndSec = 5.0)!!,
            1e-9,
        )
    }

    @Test
    fun visuallyCompleteNullWhenNeverStable() {
        assertNull(visuallyCompleteFromTimestamps(listOf(4.5), videoEndSec = 5.0))
        assertNull(visuallyCompleteFromTimestamps(emptyList(), videoEndSec = 5.0))
    }

    @Test
    fun videoRefusesUnsafeState() {
        val adb = FakeAdb()
        val dir = Files.createTempDirectory("video").toFile()
        assertFailsWith<UnsafeArgument> {
            Video(adb).record(app, "speed;rm", dir)
        }
        assertTrue(adb.calls.isEmpty(), "an unsafe state must run nothing")
    }

    @Test
    fun videoNeverDuringTimedRun() {
        var current = "verify"
        val adb = FakeAdb()
            .onShell("cmd", "package", "compile", "-m", "verify", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed", "-f", app.pkg, out = "Success\n")
            .onShell("pm", "path", app.pkg, out = "package:/data/app/~~x==/${app.pkg}-y==/base.apk")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell("am", "force-stop", app.pkg, out = "")
        adb.intercept = { call ->
            val args = call.drop(1)
            when {
                args.take(4) == listOf("cmd", "package", "compile", "-m") -> {
                    current = args[4]
                    null
                }
                args.take(3) == listOf("dumpsys", "package", "dexopt") ->
                    AdbResult(0, "  [${app.pkg}]\n      arm64: [status=$current]\n", "")
                args.take(1) == listOf("wc") -> AdbResult(1, "", "missing")
                else -> null
            }
        }
        adb.onShellSequence(
            "am", "start", "-W", "-S", "-n", component,
            results = List(40) { AdbResult(0, launchOut(800L), "") },
        )
        val store = RestoreStore(Files.createTempDirectory("restore").toFile())
        var now = 0L
        Protocols(adb, store, sleep = {}, nowMs = { now += 50; now })
            .compare(device, app, "verify", CompareSettings(stateA = "verify", stateB = "speed"))
        assertTrue(adb.calls.none { it.contains("screenrecord") }, "timed runs must never screen-record")
    }

    @Test
    fun ffmpegArgsAreAList() {
        val dir = Files.createTempDirectory("video").toFile()
        val args = Video(FakeAdb()).sideBySideArgs(
            File(dir, "verify.mp4"), "verify",
            File(dir, "speed.mp4"), "speed",
            File(dir, "side-by-side.mp4"),
            durationSec = 12.0,
        )
        assertTrue(args.none { it == "sh" || it == "-c" }, "ffmpeg runs from a list, never a shell string")
        assertTrue(args.first().endsWith("ffmpeg"))
        assertTrue(args.contains("verify") || args.any { it.contains("verify") }, "the state label is drawn on")
        assertTrue(args.any { it.contains("hstack") })
    }
}
