package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FdroidIndexJarTest {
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
}
