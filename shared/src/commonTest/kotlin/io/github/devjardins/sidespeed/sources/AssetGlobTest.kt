package io.github.devjardins.sidespeed.sources

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class AssetGlobTest {
    @Test fun starMatchesAnyRun() {
        assertTrue(AssetGlob.matches("*.apk", "app-release.apk"))
        assertTrue(AssetGlob.matches("app-*.apk", "app-.apk"))
        assertTrue(AssetGlob.matches("*", "anything_at_all.bin"))
    }

    @Test fun questionMatchesOneChar() {
        assertTrue(AssetGlob.matches("app-?.apk", "app-1.apk"))
        assertFalse(AssetGlob.matches("app-?.apk", "app-12.apk"))
        assertFalse(AssetGlob.matches("app-?.apk", "app-.apk"))
    }

    @Test fun caseInsensitive() {
        assertTrue(AssetGlob.matches("*.APK", "app-release.apk"))
        assertTrue(AssetGlob.matches("APP-*.apk", "app-x.apk"))
    }

    @Test fun wholeNameOnly() {
        assertFalse(AssetGlob.matches("*.apk", "a.apk.sig"))
        assertFalse(AssetGlob.matches("app.apk", "app.apk.bak"))
        assertFalse(AssetGlob.matches("app.apk", "xapp.apk"))
    }

    @Test fun invalidPatternNeverMatches() {
        assertFalse(AssetGlob.matches("[a]", "a"))
        assertFalse(AssetGlob.matches("", "a"))
        assertFalse(AssetGlob.matches("*".repeat(65), "a"))
        assertFalse(AssetGlob.isValid("[a]"))
        assertFalse(AssetGlob.isValid(""))
        assertFalse(AssetGlob.isValid("*".repeat(65)))
        assertTrue(AssetGlob.isValid("app-*.apk"))
    }

    @Test fun manyStarsStayFast() {
        val pattern = "*a*a*a*a*a*a*a*a*b"
        val name = "a".repeat(10_000)
        val mark = TimeSource.Monotonic.markNow()
        assertFalse(AssetGlob.matches(pattern, name))
        assertTrue(mark.elapsedNow() < 1.seconds)
    }
}
