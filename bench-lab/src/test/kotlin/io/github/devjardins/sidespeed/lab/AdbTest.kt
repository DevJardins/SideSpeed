package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AdbTest {

    @Test
    fun unsafeArgumentsAreRefused() {
        for (bad in listOf("a b", "x\$y", "a;b", "a'b", "a|b", "a&b", "", "~/x", ";reboot", "`id`")) {
            assertFailsWith<UnsafeArgument>("'$bad' should be refused") { requireSafe(bad) }
        }
    }

    @Test
    fun safeArgumentsAreAccepted() {
        assertEquals("org.fdroid.fdroid/org.fdroid.MainActivity", requireSafe("org.fdroid.fdroid/org.fdroid.MainActivity"))
        assertEquals("speed-profile", requireSafe("speed-profile"))
        assertEquals(
            "/data/app/~~ab==/org.fdroid.fdroid-cd==/base.apk",
            requireSafe("/data/app/~~ab==/org.fdroid.fdroid-cd==/base.apk"),
        )
        assertEquals("emulator-5554", requireSafe("emulator-5554"))
        assertEquals("192.168.1.20:5555", requireSafe("192.168.1.20:5555"))
    }

    @Test
    fun hostCommandsNameTheDevice() {
        val dir = java.nio.file.Files.createTempDirectory("fakeadb").toFile()
        val script = java.io.File(dir, "adb").apply {
            writeText("#!/bin/sh\necho \"$@\"\n")
            setExecutable(true)
        }
        val adb = ProcessAdb(script.absolutePath, "emulator-5554")
        assertEquals("-s emulator-5554 reboot", adb.host("reboot").out.trim())
        assertEquals("-s emulator-5554 pull /sdcard/x.mp4 /tmp/x.mp4", adb.pull("/sdcard/x.mp4", "/tmp/x.mp4").out.trim())
        assertEquals("connect 10.0.0.5:5555", adb.host("connect", "10.0.0.5:5555").out.trim())
    }

    @Test
    fun pullLeavesLocalPathsAlone() {
        val dir = java.nio.file.Files.createTempDirectory("fakeadb").toFile()
        val script = java.io.File(dir, "adb").apply {
            writeText("#!/bin/sh\necho \"$@\"\n")
            setExecutable(true)
        }
        val adb = ProcessAdb(script.absolutePath, "emulator-5554")
        // A space in the out dir (e.g. "/Users/Jane Doe/...") must not refuse the pull:
        // the local path goes to ProcessBuilder argv directly, never a device shell.
        assertEquals(
            "-s emulator-5554 pull /data/misc/perfetto-traces/sslab.pftrace /tmp/with space/sslab.pftrace",
            adb.pull("/data/misc/perfetto-traces/sslab.pftrace", "/tmp/with space/sslab.pftrace").out.trim(),
        )
    }

    @Test
    fun pullStillValidatesTheDevicePath() {
        val adb = ProcessAdb("/bin/true", "emulator-5554")
        assertFailsWith<UnsafeArgument> { adb.pull("/sdcard/a;b", "/tmp/x.mp4") }
    }

    @Test
    fun findAdbPrefersAndroidHome() {
        assertEquals("/sdk/platform-tools/adb", findAdb(mapOf("ANDROID_HOME" to "/sdk")))
        assertEquals("adb", findAdb(emptyMap()))
        assertEquals("adb", findAdb(mapOf("ANDROID_HOME" to "")))
    }
}
