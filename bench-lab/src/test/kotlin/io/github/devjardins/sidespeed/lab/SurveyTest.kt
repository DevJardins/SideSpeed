package io.github.devjardins.sidespeed.lab

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SurveyTest {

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
    private fun surveyAdb(launchTimes: List<Long>): FakeAdb {
        var current = "verify"
        val adb = FakeAdb()
            .onShell("cmd", "package", "compile", "-m", "verify", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed-profile", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "quicken", "-f", app.pkg, out = "Success\n")
            .onShell("pm", "path", app.pkg, out = "package:/data/app/~~x==/${app.pkg}-y==/base.apk")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell(
                "wc", "-c", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.odex",
                out = "100 /data/app/~~x==/${app.pkg}-y==/oat/arm64/base.odex\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.vdex",
                out = "200 /data/app/~~x==/${app.pkg}-y==/oat/arm64/base.vdex\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/${app.pkg}-y==/oat/arm64/base.art",
                out = "300 /data/app/~~x==/${app.pkg}-y==/oat/arm64/base.art\n",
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

    @Test
    fun surveyCompilesInBalancedOrder() {
        // Default order ABCCBA with 1 warm-up and 2 timed launches per block.
        val adb = surveyAdb(List(6 * 3) { 800L })
        val run = protocols(adb, tempStore()).survey(
            device, app, "quicken", SurveySettings(warmups = 1, perBlock = 2),
        )
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals(
            listOf("verify", "speed-profile", "speed", "speed", "speed-profile", "verify", "quicken"),
            compiles,
        )
        assertEquals(
            listOf("verify", "speed-profile", "speed", "speed", "speed-profile", "verify"),
            run.blocks.map { it.state },
        )
        assertEquals(6 * (1 + 2), adb.countShell("am", "start", "-W", "-S", "-n", component))
    }

    @Test
    fun surveyRefusesUnknownState() {
        val adb = surveyAdb(emptyList())
        assertFailsWith<IllegalArgumentException> {
            protocols(adb, tempStore()).survey(
                device, app, "verify", SurveySettings(states = listOf("verify", "fast")),
            )
        }
        assertTrue(adb.calls.isEmpty(), "refused states must run no adb command")
    }

    @Test
    fun surveyRefusesOrderMissingAState() {
        val adb = surveyAdb(emptyList())
        assertFailsWith<IllegalArgumentException> {
            protocols(adb, tempStore()).survey(device, app, "verify", SurveySettings(order = "ABBA"))
        }
        assertTrue(adb.calls.isEmpty(), "refused orders must run no adb command")
    }

    @Test
    fun surveyRefusesWhileUnrestored() {
        val adb = surveyAdb(emptyList())
        val store = tempStore()
        store.save(device.nickname, app.pkg, "verify")
        val error = assertFailsWith<IllegalStateException> {
            protocols(adb, store).survey(device, app, "speed", SurveySettings())
        }
        assertEquals(
            "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first.",
            error.message,
        )
        assertEquals(listOf(Triple(device.nickname, app.pkg, "verify")), store.pending())
        assertTrue(adb.calls.none { it.contains("compile") })
    }

    @Test
    fun surveyComparesEveryPair() {
        // Order ABC, one timed block per state: A slow, B and C fast.
        val adb = surveyAdb(List(4) { 1000L } + List(8) { 700L })
        val run = protocols(adb, tempStore()).survey(
            device, app, "verify",
            SurveySettings(order = "ABC", warmups = 0, perBlock = 4),
        )
        assertEquals(
            listOf(
                "verify" to "speed-profile",
                "verify" to "speed",
                "speed-profile" to "speed",
            ),
            run.pairs.map { it.baseline to it.candidate },
        )
    }

    @Test
    fun surveyPicksFastestOnlyWhenItWinsEveryPair() {
        // speed clearly faster than both others: it wins every pair.
        val adb = surveyAdb(List(4) { 1000L } + List(4) { 900L } + List(4) { 700L })
        val run = protocols(adb, tempStore()).survey(
            device, app, "verify",
            SurveySettings(order = "ABC", warmups = 0, perBlock = 4),
        )
        assertEquals("speed", run.fastest)

        // speed ties speed-profile: nobody wins every pair.
        val tied = surveyAdb(List(4) { 1000L } + List(8) { 700L })
        val tiedRun = protocols(tied, tempStore()).survey(
            device, app, "verify",
            SurveySettings(order = "ABC", warmups = 0, perBlock = 4),
        )
        assertNull(tiedRun.fastest)
    }

    @Test
    fun surveyRestoresAfterFailure() {
        val adb = surveyAdb(List(9) { 800L })
        val restore = tempStore()
        var amStarts = 0
        val tracking = adb.intercept
        adb.intercept = { call ->
            if (call.drop(1) == listOf("am", "start", "-W", "-S", "-n", component)) {
                amStarts++
                if (amStarts == 3) throw java.io.IOException("connection lost")
            }
            tracking(call)
        }
        assertFailsWith<java.io.IOException> {
            protocols(adb, restore).survey(
                device, app, "verify",
                SurveySettings(order = "ABC", warmups = 0, perBlock = 3),
            )
        }
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals("verify", compiles.last())
        assertTrue(restore.pending().isEmpty())
    }

    @Test
    fun surveyReportTableRowsMatchHeader() {
        val adb = surveyAdb(List(4) { 1000L } + List(4) { 900L } + List(4) { 700L })
        val run = protocols(adb, tempStore()).survey(
            device, app, "verify",
            SurveySettings(order = "ABC", warmups = 0, perBlock = 4),
        )
        val manifest = Manifest(
            date = "2026-12-01",
            labGitSha = "abc123",
            device = "emulator",
            model = "sdk_google_atv64_arm64",
            release = "14",
            sdk = 34,
            appPkg = app.pkg,
            appVersionCode = 1_020_300L,
            apkSha256 = null,
            protocol = "survey",
            settings = mapOf(
                "states" to listOf("verify", "speed-profile", "speed"),
                "order" to "ABC",
                "warmups" to 0,
                "perBlock" to 4,
                "settleMs" to 2_000L,
            ),
            filterBefore = "verify",
            filterAfter = "verify",
            thermal = 0,
            claimId = null,
            claimSha256 = null,
        )
        val md = Report.surveyMarkdown(manifest, run)
        assertTrue(
            md.startsWith("# ${app.pkg} on emulator: survey of verify, speed-profile, speed"),
            md.lineSequence().first(),
        )
        val tableLines = md.lines().filter { it.startsWith("|") }
        assertTrue(tableLines.size >= 4, "header plus one row per state: $tableLines")
        val widths = tableLines.map { line -> line.count { it == '|' } }.toSet()
        assertEquals(1, widths.size, "table rows and header differ: $tableLines")
        for (pair in run.pairs) {
            assertTrue(md.contains("${pair.candidate} vs ${pair.baseline}:"), md)
        }
        assertTrue(md.contains("Fastest: speed"), md)
        assertTrue(md.contains("Restored to verify: yes"), md)
    }

    private fun idleMediaSession(): String =
        "MEDIA SESSION SERVICE (dumpsys media_session)\n\nSessions Stack - have 0 sessions:\n"

    private fun cliEnv(adb: FakeAdb, base: java.io.File, appsJson: String): CliEnv {
        val dir = tempDir("cli")
        dir.resolve("lab-devices.json").writeText(
            """[{"address":"emulator-5554","nickname":"emulator","restart":false}]""",
        )
        dir.resolve("apps.json").writeText(appsJson)
        return CliEnv(
            devicesFile = dir.resolve("lab-devices.json"),
            appsFile = dir.resolve("apps.json"),
            outBase = base,
            claimsDir = tempDir("claims"),
            store = RestoreStore(tempDir("pending")),
            lockDir = tempDir("locks"),
            adbFor = { adb },
            out = {},
            err = {},
            gitSha = { "testsha" },
            clock = { "2026-12-01" },
        )
    }

    private fun healthyPreflightStubs(adb: FakeAdb, pkg: String) {
        adb.onShell("dumpsys", "media_session", out = idleMediaSession())
            .onShell("dumpsys", "thermalservice", out = "Thermal Status: 0\n")
            .onShell("pm", "path", pkg, out = "package:/data/app/~~x==/$pkg-y==/base.apk")
            .onShell(
                "df", "-k", "/data",
                out = "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-37 10167132 2131212 7888464 22% /data\n",
            )
            .onShell("getprop", "ro.product.model", out = "sdk_google_atv64_arm64\n")
            .onShell("getprop", "ro.build.version.release", out = "14\n")
            .onShell("getprop", "ro.build.version.sdk", out = "34\n")
            .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")
            .onShell(
                "dumpsys", "package", pkg,
                out = "Packages:\n  Package [$pkg] (1):\n    versionCode=1020300 minSdk=24\n",
            )
    }

    @Test
    fun surveyAllAppsSkipsFailedPreflight() {
        val good = "org.fdroid.fdroid"
        val bad = "com.example.missing"
        val goodComponent = "$good/org.fdroid.MainActivity"
        val adb = FakeAdb()
        healthyPreflightStubs(adb, good)
        // The missing app has no `pm path` stub, so preflight refuses it; the good app continues.
        var current = "verify"
        adb.intercept = { call ->
            val args = call.drop(1)
            when {
                args.take(4) == listOf("cmd", "package", "compile", "-m") -> {
                    current = args[4]
                    null
                }
                args.take(3) == listOf("dumpsys", "package", "dexopt") ->
                    AdbResult(0, "  [$good]\n      arm64: [status=$current]\n", "")
                else -> null
            }
        }
        for (filter in listOf("verify", "speed-profile", "speed")) {
            adb.onShell("cmd", "package", "compile", "-m", filter, "-f", good, out = "Success\n")
        }
        adb.onShell("am", "force-stop", good, out = "")
            .onShell(
                "wc", "-c", "/data/app/~~x==/$good-y==/oat/arm64/base.odex",
                out = "100 x\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/$good-y==/oat/arm64/base.vdex",
                out = "200 x\n",
            )
            .onShell(
                "wc", "-c", "/data/app/~~x==/$good-y==/oat/arm64/base.art",
                out = "300 x\n",
            )
        adb.onShellSequence(
            "am", "start", "-W", "-S", "-n", goodComponent,
            results = List(6 * (1 + 2)) {
                AdbResult(0, "Status: ok\nLaunchState: COLD\nTotalTime: 800\nWaitTime: 820\n", "")
            },
        )
        val base = tempDir("out")
        val appsJson = """[{"pkg":"$bad","activity":null,"category":"sideloaded-no-profile","scroll":[]},""" +
            """{"pkg":"$good","activity":"org.fdroid.MainActivity","category":"sideloaded-no-profile","scroll":[]}]"""
        val code = runCli(
            arrayOf(
                "survey", "--device", "emulator", "--app", "all",
                "--warmups", "1", "--per-block", "2",
            ),
            cliEnv(adb, base, appsJson),
        )
        assertEquals(0, code)
        assertTrue(
            base.resolve("2026-12-01-fdroid-survey").isDirectory,
            "the good app still gets a run dir: ${base.listFiles()?.map { it.name }}",
        )
    }

    @Test
    fun surveyNeverRecordsOrReboots() {
        val adb = surveyAdb(List(6 * 3) { 800L })
        protocols(adb, tempStore()).survey(
            device, app, "quicken", SurveySettings(warmups = 1, perBlock = 2),
        )
        val flat = adb.calls.flatten()
        assertTrue(flat.none { it == "screenrecord" }, "survey must never record the screen")
        assertTrue(flat.none { it == "reboot" }, "survey must never restart the TV")
    }
}
