package io.github.devjardins.sidespeed.lab

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MainTest {

    private val printed = mutableListOf<String>()
    private val errors = mutableListOf<String>()

    private fun writeDevices(dir: File) =
        dir.resolve("lab-devices.json").apply {
            writeText("""[{"address":"emulator-5554","nickname":"emulator","restart":false}]""")
        }

    private fun writeApps(dir: File) =
        dir.resolve("apps.json").apply {
            writeText(
                """[{"pkg":"org.fdroid.fdroid","activity":"org.fdroid.MainActivity",""" +
                    """"category":"sideloaded-no-profile","scroll":[]}]""",
            )
        }

    private fun idleMediaSession(): String = "MEDIA SESSION SERVICE (dumpsys media_session)\n\nSessions Stack - have 0 sessions:\n"

    private fun healthyPreflightStubs(adb: FakeAdb, pkg: String) {
        adb.onShell("dumpsys", "media_session", out = idleMediaSession())
            .onShell("dumpsys", "thermalservice", out = "Thermal Status: 0\n")
            .onShell("pm", "path", pkg, out = "package:/data/app/~~x==/$pkg-y==/base.apk")
            .onShell(
                "df", "-k", "/data",
                out = "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-37 10167132 2131212 7888464 22% /data\n",
            )
            .onShell("dumpsys", "package", "dexopt", out = "  [$pkg]\n      arm64: [status=verify]\n")
            .onShell("getprop", "ro.product.model", out = "sdk_google_atv64_arm64\n")
            .onShell("getprop", "ro.build.version.release", out = "14\n")
            .onShell("getprop", "ro.build.version.sdk", out = "34\n")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell(
                "dumpsys", "package", pkg,
                out = "Packages:\n  Package [$pkg] (1):\n    versionCode=1020300 minSdk=24\n",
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

    private fun launchOut(pkg: String, component: String, totalMs: Long): String =
        "Status: ok\nLaunchState: COLD\nActivity: $component\nTotalTime: $totalMs\nWaitTime: ${totalMs + 20}\n"

    @Test
    fun mainRefusesUnknownCommand() {
        val env = envFor(FakeAdb(), tempDir("out"))
        assertEquals(1, runCli(arrayOf("bogus"), env))
        assertTrue(errors.any { it.contains("Unknown command bogus") }, errors.joinToString("\n"))
    }

    @Test
    fun mainParsesCompareArgs() {
        val opts = parseCompareOptions(
            mapOf("device" to "emulator", "app" to "org.fdroid.fdroid", "a" to "verify", "b" to "speed"),
        )
        assertEquals(
            CompareOptions("emulator", "org.fdroid.fdroid", "verify", "speed", "ABBA", 2, 8, null, null, null),
            opts,
        )
        val custom = parseCompareOptions(
            mapOf(
                "device" to "emulator", "app" to "org.fdroid.fdroid", "a" to "verify", "b" to "speed",
                "order" to "ABAB", "warmups" to "1", "per-block" to "3",
                "claim" to "fdroid-speed", "label" to "nightly", "out" to "/tmp/x",
            ),
        )
        assertEquals("ABAB", custom.order)
        assertEquals(1, custom.warmups)
        assertEquals(3, custom.perBlock)
        assertEquals("fdroid-speed", custom.claim)
        assertEquals("nightly", custom.label)
        assertEquals("/tmp/x", custom.out)
        assertFailsWith<IllegalArgumentException> {
            parseCompareOptions(mapOf("device" to "e", "app" to "p", "a" to "verify", "b" to "x", "warmups" to "many"))
        }
        assertFailsWith<IllegalArgumentException> {
            parseCompareOptions(mapOf("device" to "e", "app" to "p", "a" to "verify"))
        }
    }

    @Test
    fun mainReportsPreflightRefusal() {
        val pkg = "org.fdroid.fdroid"
        val adb = FakeAdb()
        healthyPreflightStubs(adb, pkg)
        adb.onShell("dumpsys", "media_session", out = "state=PlaybackState {state=3, position=1}\n")
        val base = tempDir("out")
        val code = runCli(
            arrayOf("compare", "--device", "emulator", "--app", pkg, "--a", "verify", "--b", "speed"),
            envFor(adb, base),
        )
        assertEquals(1, code)
        assertTrue(errors.any { it.contains("Something is playing on the TV.") }, errors.joinToString("\n"))
        assertTrue((base.listFiles() ?: emptyArray()).isEmpty(), "refused runs write nothing")
    }

    @Test
    fun mainRunsCompareEndToEnd() {
        val pkg = "org.fdroid.fdroid"
        val component = "$pkg/org.fdroid.MainActivity"
        val adb = FakeAdb()
        healthyPreflightStubs(adb, pkg)
        var current = "verify"
        adb.intercept = { call ->
            val args = call.drop(1)
            when {
                args.take(4) == listOf("cmd", "package", "compile", "-m") -> {
                    current = args[4]
                    null
                }
                args.take(3) == listOf("dumpsys", "package", "dexopt") ->
                    AdbResult(0, "  [$pkg]\n      arm64: [status=$current]\n", "")
                else -> null
            }
        }
        adb.onShell("cmd", "package", "compile", "-m", "verify", "-f", pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed", "-f", pkg, out = "Success\n")
            .onShell("am", "force-stop", pkg, out = "")
            .onShell(
                "wc", "-c", "/data/app/~~x==/$pkg-y==/oat/arm64/base.odex",
                out = "100 /data/app/~~x==/$pkg-y==/oat/arm64/base.odex\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/$pkg-y==/oat/arm64/base.vdex",
                out = "200 /data/app/~~x==/$pkg-y==/oat/arm64/base.vdex\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/$pkg-y==/oat/arm64/base.art",
                out = "300 /data/app/~~x==/$pkg-y==/oat/arm64/base.art\n",
            )
        // ABBA with 1 warm-up and 2 timed per block: A slow, B fast.
        val times = listOf(1000L, 1000, 1000, 700, 700, 700, 700, 700, 700, 1000, 1000, 1000)
        adb.onShellSequence(
            "am", "start", "-W", "-S", "-n", component,
            results = times.map { AdbResult(0, launchOut(pkg, component, it), "") },
        )
        adb.hostHandler = { call ->
            if (call.drop(1).take(1) == listOf("pull")) {
                File(call[3]).writeText("fake-apk-bytes")
                AdbResult(0, "", "")
            } else {
                null
            }
        }
        val base = tempDir("out")
        val code = runCli(
            arrayOf(
                "compare", "--device", "emulator", "--app", pkg,
                "--a", "verify", "--b", "speed", "--warmups", "1", "--per-block", "2",
            ),
            envFor(adb, base),
        )
        assertEquals(0, code)
        val runDir = base.resolve("2026-12-01-fdroid-verify-vs-speed")
        assertTrue(runDir.isDirectory, "run dir ${runDir.name} was written")
        assertTrue(printed.any { it.startsWith("Faster:") }, printed.joinToString("\n"))
        for (name in listOf("manifest.json", "samples.jsonl", "report.md", "report.html")) {
            val text = runDir.resolve(name).readText()
            assertTrue(!text.contains("emulator-5554"), "$name leaks the device address")
        }
    }
}
