package io.github.devjardins.sidespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAppTargetTest {
    private val installed: (String) -> Boolean = { it == "com.example.app" }

    @Test fun nullExtraIsIgnored() {
        assertNull(openAppTarget(null, installed))
    }

    @Test fun blankExtraIsIgnored() {
        assertNull(openAppTarget("", installed))
    }

    @Test fun invalidPackageNameIsIgnored() {
        assertNull(openAppTarget("not a package!", installed))
    }

    @Test fun notInstalledIsIgnored() {
        assertNull(openAppTarget("com.example.missing", installed))
    }

    @Test fun installedOpens() {
        assertEquals("com.example.app", openAppTarget("com.example.app", installed))
    }
}
