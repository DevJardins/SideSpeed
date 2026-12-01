package io.github.devjardins.sidespeed.lab

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MainExtrasTest {

    private val printed = mutableListOf<String>()
    private val errors = mutableListOf<String>()

    private fun writeDevices(dir: File) =
        dir.resolve("lab-devices.json").apply {
            writeText("""[{"address":"emulator-5554","nickname":"emulator","restart":true}]""")
        }

    private fun writeApps(dir: File) =
        dir.resolve("apps.json").apply {
            writeText(
                """[{"pkg":"org.fdroid.fdroid","activity":"org.fdroid.MainActivity",""" +
                    """"category":"sideloaded-no-profile","scroll":[]}]""",
            )
        }

    private fun envFor(adb: FakeAdb, base: File): CliEnv {
        val dir = tempDir("cli")
        return CliEnv(
            devicesFile = writeDevices(dir),
            appsFile = writeApps(dir),
            outBase = base,
            claimsDir = tempDir("claims"),
            store = RestoreStore(tempDir("pending")),
            lockDir = tempDir("locks"),
            adbFor = { adb },
            out = printed::add,
            err = errors::add,
            gitSha = { "testsha" },
            clock = { "2026-12-01" },
        )
    }

    @Test
    fun trueColdDefaultsToThreePerBlock() {
        val opts = parseTrueColdOptions(
            mapOf("device" to "emulator", "app" to "org.fdroid.fdroid", "a" to "verify", "b" to "speed"),
        )
        assertEquals("ABBA", opts.order)
        assertEquals(3, opts.perBlock)
        assertEquals(0, opts.warmups)
        assertFailsWith<IllegalArgumentException> {
            parseTrueColdOptions(mapOf("device" to "e", "app" to "p", "a" to "verify"))
        }
    }

    @Test
    fun videoNeedsBothStates() {
        val code = runCli(
            arrayOf("video", "--device", "emulator", "--app", "org.fdroid.fdroid", "--a", "verify"),
            envFor(FakeAdb(), tempDir("out")),
        )
        assertEquals(1, code)
    }

    @Test
    fun traceNeedsState() {
        val code = runCli(
            arrayOf("trace", "--device", "emulator", "--app", "org.fdroid.fdroid"),
            envFor(FakeAdb(), tempDir("out")),
        )
        assertEquals(1, code)
    }

    @Test
    fun recheckRefusesOtherAppBaseline() {
        val baseline = tempDir("baseline")
        baseline.resolve("manifest.json").writeText(
            """{"device":"emulator","appPkg":"com.example.other"}""",
        )
        val code = runCli(
            arrayOf(
                "recheck", "--device", "emulator", "--app", "org.fdroid.fdroid",
                "--baseline", baseline.absolutePath,
            ),
            envFor(FakeAdb(), tempDir("out")),
        )
        assertEquals(1, code)
        assertTrue(errors.any { it.contains("Baseline is com.example.other on emulator") }, errors.joinToString("\n"))
    }

    @Test
    fun smoothRunsEndToEnd() {
        val pkg = "org.fdroid.fdroid"
        val adb = FakeAdb()
            .onShell("dumpsys", "media_session", out = "idle\n")
            .onShell("dumpsys", "thermalservice", out = "Thermal Status: 0\n")
            .onShell("pm", "path", pkg, out = "package:/data/app/~~x==/$pkg-y==/base.apk")
            .onShell(
                "df", "-k", "/data",
                out = "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-37 10167132 2131212 7888464 22% /data\n",
            )
            .onShell("dumpsys", "package", "dexopt", out = "  [$pkg]\n      arm64: [status=speed]\n")
            .onShell("getprop", "ro.product.model", out = "m\n")
            .onShell("getprop", "ro.build.version.release", out = "14\n")
            .onShell("getprop", "ro.build.version.sdk", out = "34\n")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell("am", "force-stop", pkg, out = "")
            .onShell(
                "am", "start", "-W", "-S", "-n", "$pkg/org.fdroid.MainActivity",
                out = "Status: ok\nTotalTime: 500\n",
            )
            .onShell("dumpsys", "gfxinfo", pkg, "reset", out = "")
            .onShell(
                "dumpsys", "gfxinfo", pkg,
                out = "Total frames rendered: 10\nJanky frames: 0 (0.00%)\n" +
                    "50th percentile: 16ms\n90th percentile: 16ms\n99th percentile: 16ms\n",
            )
        val code = runCli(
            arrayOf("smooth", "--device", "emulator", "--app", pkg),
            envFor(adb, tempDir("out")),
        )
        assertEquals(0, code)
        assertTrue(printed.any { it.startsWith("Frames:") }, printed.joinToString("\n"))
    }
}
