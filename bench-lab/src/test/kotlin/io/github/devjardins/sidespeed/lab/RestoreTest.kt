package io.github.devjardins.sidespeed.lab

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RestoreTest {

    private fun tempDir(): java.io.File = Files.createTempDirectory("lab").toFile()

    @Test
    fun saveShowsPending() {
        val store = RestoreStore(tempDir())
        assertTrue(store.pending().isEmpty())
        store.save("onn", "org.fdroid.fdroid", "verify")
        assertEquals(listOf(Triple("onn", "org.fdroid.fdroid", "verify")), store.pending())
    }

    @Test
    fun saveOverwritesOneRecord() {
        val store = RestoreStore(tempDir())
        store.save("onn", "org.fdroid.fdroid", "verify")
        store.save("onn", "org.fdroid.fdroid", "speed")
        store.save("onn", "com.example.other", "verify")
        assertEquals(
            listOf(
                Triple("onn", "org.fdroid.fdroid", "speed"),
                Triple("onn", "com.example.other", "verify"),
            ),
            store.pending(),
        )
    }

    @Test
    fun clearRemovesOnlyOneRecord() {
        val store = RestoreStore(tempDir())
        store.save("onn", "org.fdroid.fdroid", "verify")
        store.save("cube", "org.fdroid.fdroid", "speed")
        store.clear("onn", "org.fdroid.fdroid")
        assertEquals(listOf(Triple("cube", "org.fdroid.fdroid", "speed")), store.pending())
    }

    @Test
    fun lockRefusesSecondRun() {
        val dir = tempDir()
        DeviceLock(dir, "onn").use {
            val error = assertFailsWith<IllegalStateException> { DeviceLock(dir, "onn") }
            assertTrue(error.message!!.startsWith("onn is busy with another run (delete "))
        }
        // Released on close: a new lock works.
        DeviceLock(dir, "onn").use { }
    }

    @Test
    fun locksArePerDevice() {
        val dir = tempDir()
        DeviceLock(dir, "onn").use {
            DeviceLock(dir, "cube").use { }
        }
    }
}
