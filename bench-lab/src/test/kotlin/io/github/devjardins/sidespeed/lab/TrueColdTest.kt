package io.github.devjardins.sidespeed.lab

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrueColdTest {

    private val device = LabDevice("emulator-5554", "emulator", true)
    private val noRestartDevice = LabDevice("emulator-5554", "emulator", false)
    private val app = LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile", emptyList())
    private val component = "org.fdroid.fdroid/org.fdroid.MainActivity"

    private fun launchOut(totalMs: Long): String =
        "Stopping: ${app.pkg}\nStarting: Intent { cmp=$component }\nStatus: ok\n" +
            "LaunchState: COLD\nActivity: $component\nTotalTime: $totalMs\nWaitTime: ${totalMs + 20}\nComplete\n"

    private fun dexoptOut(status: String): String =
        "  [${app.pkg}]\n    path: /data/app/~~x==/${app.pkg}-y==/base.apk\n" +
            "      arm64: [status=$status] [reason=cmdline] [primary-abi]\n"

    private class Clock {
        var now = 0L
        fun sleep(ms: Long) {
            now += ms
        }

        fun nowMs(): Long = now
    }

    private fun trueColdAdb(launchTimes: List<Long>, bootOut: String = "1\n"): FakeAdb {
        var current = "verify"
        val adb = FakeAdb()
            .onShell("cmd", "package", "compile", "-m", "verify", "-f", app.pkg, out = "Success\n")
            .onShell("cmd", "package", "compile", "-m", "speed", "-f", app.pkg, out = "Success\n")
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
            .onShell("getprop", "sys.boot_completed", out = bootOut)
            .onShell("am", "force-stop", app.pkg, out = "")
            .onHost("reboot", out = "")
            .onHost("wait-for-device", out = "")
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

    private fun tempStore(): RestoreStore =
        RestoreStore(Files.createTempDirectory("restore").toFile())

    private fun settings(perBlock: Int = 2, order: String = "ABBA"): CompareSettings =
        CompareSettings(stateA = "verify", stateB = "speed", order = order, warmups = 0, perBlock = perBlock, settleMs = 0)

    @Test
    fun trueColdRefusedWithoutPermission() {
        val adb = trueColdAdb(listOf(800L))
        val clock = Clock()
        val error = assertFailsWith<IllegalArgumentException> {
            TrueCold(adb, tempStore(), clock::sleep, clock::nowMs)
                .run(noRestartDevice, app, "verify", settings(perBlock = 1, order = "A"))
        }
        assertEquals("Restarts are off for emulator in lab-devices.json.", error.message)
        assertTrue(adb.calls.isEmpty(), "refused runs must not run any command")
    }

    @Test
    fun trueColdRebootsPerLaunch() {
        val adb = trueColdAdb(List(8) { 800L })
        val clock = Clock()
        val run = TrueCold(adb, tempStore(), clock::sleep, clock::nowMs)
            .run(device, app, "verify", settings(perBlock = 2))
        val hosts = adb.calls.filter { it.firstOrNull() == "host" }.map { it.drop(1) }
        assertEquals(8, hosts.count { it == listOf("reboot") })
        assertEquals(8, adb.countShell("getprop", "sys.boot_completed"))
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals(listOf("verify", "speed", "speed", "verify", "verify"), compiles)
        assertEquals(8, run.samples.size)
        assertEquals(listOf("verify", "speed", "speed", "verify"), run.blocks.map { it.state })
        assertTrue(run.restored)
    }

    @Test
    fun trueColdTimesOutAndRestores() {
        val adb = trueColdAdb(listOf(800L), bootOut = "0\n")
        val clock = Clock()
        val restore = tempStore()
        assertFailsWith<IllegalStateException> {
            TrueCold(adb, restore, clock::sleep, clock::nowMs)
                .run(device, app, "verify", settings(perBlock = 1, order = "A"))
        }
        assertTrue(clock.now >= 5 * 60_000L, "gave up only after 5 minutes of fake time, was ${clock.now}")
        val compiles = adb.shells()
            .filter { it.take(3) == listOf("cmd", "package", "compile") }
            .map { it[4] }
        assertEquals("verify", compiles.last(), "the original filter was compiled back after the timeout")
        assertTrue(restore.pending().isEmpty(), "pending cleared after the read-back matched")
    }

    @Test
    fun trueColdReconnectsOnlyWithPort() {
        val wifi = LabDevice("10.0.0.5:5555", "tv", true)
        val wifiAdb = trueColdAdb(listOf(800L))
            .onHost("connect", "10.0.0.5:5555", out = "already connected\n")
        val wifiClock = Clock()
        TrueCold(wifiAdb, tempStore(), wifiClock::sleep, wifiClock::nowMs)
            .run(wifi, app, "verify", settings(perBlock = 1, order = "A"))
        val wifiHosts = wifiAdb.calls.filter { it.firstOrNull() == "host" }.map { it.drop(1) }
        assertEquals(1, wifiHosts.count { it == listOf("connect", "10.0.0.5:5555") })

        val usbAdb = trueColdAdb(listOf(800L))
        val usbClock = Clock()
        TrueCold(usbAdb, tempStore(), usbClock::sleep, usbClock::nowMs)
            .run(device, app, "verify", settings(perBlock = 1, order = "A"))
        val usbHosts = usbAdb.calls.filter { it.firstOrNull() == "host" }.map { it.drop(1) }
        assertTrue(usbHosts.none { it.firstOrNull() == "connect" }, "emulator-5554 needs no reconnect")
    }

    @Test
    fun trueColdReconnectsBeforePollingBoot() {
        val wifi = LabDevice("10.0.0.5:5555", "tv", true)
        val adb = trueColdAdb(listOf(800L))
            .onHost("connect", "10.0.0.5:5555", out = "connected\n")
        val clock = Clock()
        TrueCold(adb, tempStore(), clock::sleep, clock::nowMs)
            .run(wifi, app, "verify", settings(perBlock = 1, order = "A"))
        val names = adb.calls.map { it.drop(1).joinToString(" ") }
        val reboot = names.indexOf("reboot")
        val connect = names.indexOf("connect 10.0.0.5:5555")
        val poll = names.indexOf("getprop sys.boot_completed")
        assertTrue(reboot in 0 until connect && connect < poll, "reconnect before polling boot, was $names")
        assertTrue("wait-for-device" !in names, "a wireless TV drops off after a restart; never block on wait-for-device")
    }

    @Test
    fun trueColdKeepsPollingWhileTheTvIsOffline() {
        val adb = trueColdAdb(listOf(800L))
        var polls = 0
        adb.intercept = { call ->
            if (call.drop(1) == listOf("getprop", "sys.boot_completed")) {
                polls++
                if (polls < 3) throw IllegalStateException("adb timed out") else AdbResult(0, "1\n", "")
            } else null
        }
        val clock = Clock()
        val run = TrueCold(adb, tempStore(), clock::sleep, clock::nowMs)
            .run(device, app, "verify", settings(perBlock = 1, order = "A"))
        assertEquals(3, polls)
        assertEquals(1, run.samples.size)
    }
}
