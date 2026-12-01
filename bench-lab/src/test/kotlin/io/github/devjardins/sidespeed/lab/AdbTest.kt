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
    fun findAdbPrefersAndroidHome() {
        assertEquals("/sdk/platform-tools/adb", findAdb(mapOf("ANDROID_HOME" to "/sdk")))
        assertEquals("adb", findAdb(emptyMap()))
        assertEquals("adb", findAdb(mapOf("ANDROID_HOME" to "")))
    }
}
