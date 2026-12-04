package sidespeed.l10n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ExecutablePathTest {
    @Test fun findsAnAbsolutePathEntryAndSkipsRelativeOnes() {
        val dir = Files.createTempDirectory("git-bin")
        val git = dir.resolve("git").toFile()
        git.writeText("#!/bin/sh\n")
        git.setExecutable(true)
        val found = resolveExecutable("git", pathEnv = ".${java.io.File.pathSeparator}${dir.toAbsolutePath()}")
        assertEquals(git.absoluteFile, found)
    }

    @Test fun aMissingCommandNamesItself() {
        try {
            resolveExecutable("not-a-real-sidespeed-git", pathEnv = "/usr/bin")
            throw AssertionError("expected a missing git to fail")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not-a-real-sidespeed-git"))
            assertTrue(e.message!!.contains("not found"))
        }
    }

    @Test fun aConfiguredRelativePathIsRefused() {
        try {
            resolveExecutable("git", configured = "git")
            throw AssertionError("expected a relative path to fail")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not absolute"))
        }
    }

    @Test fun aConfiguredAbsolutePathIsUsed() {
        val git = Files.createTempDirectory("git-bin").resolve("git").toFile()
        git.writeText("#!/bin/sh\n")
        git.setExecutable(true)
        assertEquals(git.absoluteFile, resolveExecutable("ignored", configured = git.absolutePath, pathEnv = ""))
    }
}
