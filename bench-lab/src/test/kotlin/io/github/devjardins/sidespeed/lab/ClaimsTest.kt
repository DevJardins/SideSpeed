package io.github.devjardins.sidespeed.lab

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ClaimsTest {

    @Test
    fun claimMissingIsRefused() {
        val error = assertFailsWith<IllegalArgumentException> {
            Claims.load(tempDir("claims"), "fdroid-speed")
        }
        assertEquals("No claim fdroid-speed; write it before the run", error.message)
    }

    @Test
    fun claimHashRecorded() {
        val dir = tempDir("claims")
        val body = "# F-Droid is faster compiled with speed\n\nPass: Faster of 5% or more.\n"
        dir.resolve("fdroid-speed.md").writeText(body)
        assertEquals(body, Claims.load(dir, "fdroid-speed"))
        val expected = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") {
            it.toInt().and(0xFF).toString(16).padStart(2, '0')
        }
        assertEquals(expected, Claims.sha256(body))
    }
}
