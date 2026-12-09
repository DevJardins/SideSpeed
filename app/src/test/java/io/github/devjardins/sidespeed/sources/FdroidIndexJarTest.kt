package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FdroidIndexJarTest {
    @Test
    fun index_cap_fits_the_main_fdroid_repo() {
        // f-droid.org/repo's index-v1.json was 79,437,073 bytes on 2026-12-08.
        assertTrue(MAX_INDEX_JSON_BYTES >= 79_437_073L * 3 / 2)
    }

    @Test fun goodJarVerifies() {
        val index = verifyIndexJar(loadFixture("good.jar"), TEST_FINGERPRINT)
        val expected = loadFixture("index-v1.json")
        assertArrayEquals(expected, index)
    }

    @Test fun wrongFingerprintRefused() {
        assertNull(verifyIndexJar(loadFixture("good.jar"), "0".repeat(64)))
    }

    @Test fun tamperedJarRefused() {
        assertNull(verifyIndexJar(loadFixture("tampered.jar"), TEST_FINGERPRINT))
    }

    @Test fun unsignedJarRefused() {
        assertNull(verifyIndexJar(loadFixture("unsigned.jar"), TEST_FINGERPRINT))
    }

    @Test fun extraEntryRefused() {
        assertNull(verifyIndexJar(loadFixture("extra-entry.jar"), TEST_FINGERPRINT))
    }

    @Test fun garbageBytesRefused() {
        assertNull(verifyIndexJar(ByteArray(256) { it.toByte() }, TEST_FINGERPRINT))
        assertNull(verifyIndexJar(ByteArray(0), TEST_FINGERPRINT))
    }

    @Test
    fun oversizedIndexRefusedWithoutReadingItAll() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.jar.JarOutputStream(bytes).use { jar ->
            jar.putNextEntry(java.util.jar.JarEntry("index-v1.json"))
            val zeros = ByteArray(1024 * 1024)
            repeat(65) { jar.write(zeros) }
            jar.closeEntry()
        }
        org.junit.Assert.assertNull(verifyIndexJar(bytes.toByteArray(), "0".repeat(64)))
    }
}
