package io.github.devjardins.sidespeed.companion.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class TailscaleCliTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun script(body: String, name: String = "tailscale"): String {
        assumeTrue(File("/bin/sh").canExecute())
        val f = tmp.newFile(name)
        f.writeText("#!/bin/sh\n$body\n")
        f.setExecutable(true)
        return f.absolutePath
    }

    @Test fun returnsTheStatusJsonTheCliPrints() = runBlocking {
        val cli = TailscaleCli(listOf(script("""echo '{"Peer":{}}'""")), timeoutSeconds = 5)
        assertEquals("""{"Peer":{}}""", cli.statusJson()?.trim())
    }

    @Test fun aCliThatNeverFinishesIsGivenUpOnAtTheTimeout() = runBlocking {
        // Holds stdout open and sleeps: reading to the end before waiting would block here forever.
        val cli = TailscaleCli(listOf(script("sleep 30")), timeoutSeconds = 1)
        val started = System.nanoTime()
        assertNull(cli.statusJson())
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        assertTrue("took ${seconds}s", seconds < 10)
    }

    @Test fun aHungCliLeavesNoTempFileBehind() = runBlocking {
        val before = tmpDirTempFiles()
        val cli = TailscaleCli(listOf(script("sleep 30")), timeoutSeconds = 1)
        assertNull(cli.statusJson())
        assertEquals(before, tmpDirTempFiles())
    }

    private fun tmpDirTempFiles(): Set<String> {
        val dir = File(System.getProperty("java.io.tmpdir"))
        return dir.listFiles { f -> f.isFile && f.name.startsWith("te-tailscale") }?.map { it.absolutePath }?.toSet().orEmpty()
    }

    @Test fun aFailingCliOrMissingBinaryGivesNull() = runBlocking {
        assertNull(TailscaleCli(listOf(script("exit 1")), timeoutSeconds = 5).statusJson())
        assertNull(TailscaleCli(listOf("/nonexistent/tailscale"), timeoutSeconds = 5).statusJson())
    }

    @Test fun nonJsonExitZeroIsSkippedForNextCandidate() = runBlocking {
        val bad = script("echo 'The Tailscale GUI failed to start.'", "bad")
        val good = script("""echo '{"Peer":{}}'""", "good")
        val cli = TailscaleCli(listOf(bad, good), timeoutSeconds = 5)
        assertEquals("""{"Peer":{}}""", cli.statusJson()?.trim())
    }

    @Test fun allNonJsonGivesNull() = runBlocking {
        val cli = TailscaleCli(listOf(script("echo 'The Tailscale GUI failed to start.'")), timeoutSeconds = 5)
        assertNull(cli.statusJson())
    }

    @Test fun statusFileIsOwnerOnly() {
        val file = TailscaleCli.ownerOnlyTempFile("te-tailscale", ".json")
        try {
            if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
                assertEquals(
                    "rw-------",
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())),
                )
            }
            assertTrue(file.isFile)
        } finally {
            file.delete()
        }
    }

    @Test fun jsonWithLeadingWhitespaceIsAccepted() = runBlocking {
        val cli = TailscaleCli(listOf(script("""echo '   {"Peer":{}}'""")), timeoutSeconds = 5)
        assertEquals("""{"Peer":{}}""", cli.statusJson()?.trim())
    }
}
