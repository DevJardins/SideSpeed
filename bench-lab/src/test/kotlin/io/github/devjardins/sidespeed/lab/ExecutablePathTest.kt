package io.github.devjardins.sidespeed.lab

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
        val error = assertFailsWith<IllegalStateException> {
            resolveExecutable("not-a-real-sidespeed-git", pathEnv = "/usr/bin")
        }
        assertTrue(error.message!!.contains("not-a-real-sidespeed-git"))
        assertTrue(error.message!!.contains("not found"))
    }

    @Test fun aConfiguredRelativePathIsRefused() {
        val error = assertFailsWith<IllegalStateException> {
            resolveExecutable("git", configured = "git")
        }
        assertTrue(error.message!!.contains("not absolute"))
    }

    @Test fun aConfiguredAbsolutePathIsUsed() {
        val git = Files.createTempDirectory("git-bin").resolve("git").toFile()
        git.writeText("#!/bin/sh\n")
        git.setExecutable(true)
        assertEquals(
            git.absoluteFile,
            resolveExecutable("ignored", configured = git.absolutePath, pathEnv = ""),
        )
    }

    @Test fun aConfiguredAbsolutePathThatIsMissingSaysWhere() {
        val missing = Files.createTempDirectory("git-bin").resolve("missing-git").toFile()
        val error = assertFailsWith<IllegalStateException> {
            resolveExecutable("git", configured = missing.absolutePath)
        }
        assertTrue(error.message!!.contains(missing.absolutePath))
        assertTrue(error.message!!.contains("not found"))
    }
}
