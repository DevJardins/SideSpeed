package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreflightTest {

    private val app = LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile", emptyList())

    private fun fixture(name: String): String =
        javaClass.getResource("/fixtures/$name")!!.readText()

    /** FakeAdb with everything healthy: idle TV, thermal 0, F-Droid installed at speed, room to spare. */
    private fun healthyAdb(): FakeAdb = FakeAdb()
        .onShell("dumpsys", "media_session", out = fixture("media_session.txt"))
        .onShell("dumpsys", "thermalservice", out = fixture("thermal.txt"))
        .onShell("df", "-k", "/data", out = fixture("df.txt"))
        .onShell("pm", "path", app.pkg, out = "package:/data/app/~~x==/org.fdroid.fdroid-y==/base.apk")
        .onShell("dumpsys", "package", "dexopt", out = fixture("dexopt.txt"))
        .onShell("getprop", "ro.product.model", out = "sdk_google_atv64_arm64\n")
        .onShell("getprop", "ro.build.version.release", out = "14\n")
        .onShell("getprop", "ro.build.version.sdk", out = "34\n")
        .onShell("getprop", "ro.product.cpu.abi", out = "arm64-v8a\n")

    @Test
    fun readyReportsFilterAndInfo() {
        val result = preflight(healthyAdb(), app)
        assertTrue(result is Preflight.Ready, "expected Ready, was $result")
        assertEquals(DeviceInfo("sdk_google_atv64_arm64", "14", 34, "arm64-v8a"), result.info)
        assertEquals(0, result.thermal)
        assertEquals("speed", result.filter)
        assertEquals(7888464L * 1024L, result.freeBytes)
    }

    @Test
    fun refusesWhilePlaying() {
        val adb = healthyAdb()
            .onShell("dumpsys", "media_session", out = fixture("media_session_playing.txt"))
        assertEquals(Preflight.Refused("Something is playing on the TV."), preflight(adb, app))
    }

    @Test
    fun refusesWhenWarm() {
        val adb = healthyAdb()
            .onShell("dumpsys", "thermalservice", out = "Thermal Status: 2\n")
        assertEquals(Preflight.Refused("The TV is warm (thermal status 2)."), preflight(adb, app))
    }

    @Test
    fun thermalUnavailableIsRecorded() {
        val adb = healthyAdb()
            .onShell("dumpsys", "thermalservice", out = fixture("thermal_missing.txt"))
        val result = preflight(adb, app)
        assertTrue(result is Preflight.Ready, "expected Ready, was $result")
        assertNull(result.thermal)
    }

    @Test
    fun refusesLowStorage() {
        val adb = healthyAdb()
            .onShell(
                "df", "-k", "/data",
                out = "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-37 10167132 9000000 100000 99% /data\n",
            )
        assertEquals(
            Preflight.Refused("Not enough free space: 102 MB free, 300 MB needed."),
            preflight(adb, app),
        )
    }

    @Test
    fun refusesWhenNotInstalled() {
        val adb = healthyAdb().onShell("pm", "path", app.pkg, out = "")
        assertEquals(
            Preflight.Refused("org.fdroid.fdroid is not installed."),
            preflight(adb, app),
        )
    }

    @Test
    fun refusesWhenFilterUnreadable() {
        val adb = healthyAdb()
            .onShell("dumpsys", "package", "dexopt", out = "no such package block here")
        assertEquals(
            Preflight.Refused("Couldn't read org.fdroid.fdroid's compile state."),
            preflight(adb, app),
        )
    }

    @Test
    fun prefersDeclaredActivity() {
        val adb = FakeAdb()
        assertEquals("org.fdroid.MainActivity", resolveActivity(adb, app))
        assertTrue(adb.calls.isEmpty(), "declared activity must not touch adb")
    }

    @Test
    fun resolvesLeanbackActivity() {
        val leanback = LabApp("com.google.android.youtube.tv", null, "store-cloud-profile", emptyList())
        val adb = FakeAdb().onShell(
            "cmd", "package", "resolve-activity", "--brief",
            "-a", "android.intent.action.MAIN",
            "-c", "android.intent.category.LEANBACK_LAUNCHER",
            leanback.pkg,
            out = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n" +
                "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity\n",
        )
        assertEquals(
            "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity",
            resolveActivity(adb, leanback),
        )
    }

    @Test
    fun resolvesLauncherFallback() {
        val leanback = LabApp("com.example.app", null, "sideloaded-no-profile", emptyList())
        val adb = FakeAdb()
            .onShell(
                "cmd", "package", "resolve-activity", "--brief",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LEANBACK_LAUNCHER",
                leanback.pkg, out = "",
            )
            .onShell(
                "cmd", "package", "resolve-activity", "--brief",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                leanback.pkg,
                out = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n" +
                    "com.example.app/com.example.app.Main\n",
            )
        assertEquals("com.example.app/com.example.app.Main", resolveActivity(adb, leanback))
        assertNull(resolveActivity(FakeAdb(), leanback.copy(pkg = "com.example.gone")))
    }
}
