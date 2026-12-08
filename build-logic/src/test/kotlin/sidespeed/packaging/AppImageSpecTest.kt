package sidespeed.packaging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppImageSpecTest {
    @Test
    fun appImageArch_maps_known_architectures_and_rejects_unknown() {
        assertEquals("x86_64", AppImageSpec.appImageArch("amd64"))
        assertEquals("x86_64", AppImageSpec.appImageArch("x86_64"))
        assertEquals("x86_64", AppImageSpec.appImageArch("AMD64"))
        assertEquals("aarch64", AppImageSpec.appImageArch("aarch64"))
        assertEquals("aarch64", AppImageSpec.appImageArch("arm64"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun appImageArch_rejects_unsupported_arch() {
        AppImageSpec.appImageArch("riscv64")
    }

    @Test
    fun outputFileName_uses_expected_naming() {
        assertEquals(
            "SideSpeed-Companion-0.9.13-linux-x86_64.AppImage",
            AppImageSpec.outputFileName("0.9.13", "x86_64"),
        )
    }

    @Test
    fun desktopEntry_contains_required_keys_and_rejects_control_chars() {
        val entry = AppImageSpec.desktopEntry("0.9.13")
        val lines = entry.lines()
        assertTrue(lines.contains("[Desktop Entry]"))
        assertTrue(lines.contains("Type=Application"))
        assertTrue(lines.contains("Name=SideSpeed Companion"))
        assertTrue(lines.contains("Comment=Control SideSpeed on your TVs"))
        assertTrue(lines.contains("Exec=AppRun"))
        assertTrue(lines.contains("Icon=sidespeed-companion"))
        assertTrue(lines.contains("Terminal=false"))
        assertTrue(lines.contains("Categories=Utility;"))
        assertTrue(lines.contains("StartupWMClass=io-github-devjardins-sidespeed-companion-desktop-MainKt"))
        assertTrue(lines.contains("X-AppImage-Version=0.9.13"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun desktopEntry_rejects_newline_in_version() {
        AppImageSpec.desktopEntry("0.9.13\nExec=evil")
    }

    @Test
    fun appRunScript_uses_appdir_and_execs_launcher() {
        val script = AppImageSpec.appRunScript("SideSpeed Companion")
        val lines = script.trimEnd('\n').lines()
        assertEquals("#!/bin/sh", lines.first())
        assertTrue(lines.contains("""HERE="${'$'}{APPDIR:-$(dirname "$(readlink -f "$0")")}""""))
        assertEquals("""exec "${'$'}HERE/usr/bin/SideSpeed Companion" "$@"""", lines.last())
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_slash() {
        AppImageSpec.appRunScript("bin/SideSpeed Companion")
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_dollar() {
        AppImageSpec.appRunScript("SideSpeed\$Companion")
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_quotes() {
        AppImageSpec.appRunScript("SideSpeed\"Companion")
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_backtick() {
        AppImageSpec.appRunScript("SideSpeed`id`")
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_backslash() {
        AppImageSpec.appRunScript("SideSpeed\\Companion")
    }

    @Test(expected = IllegalArgumentException::class)
    fun appRunScript_rejects_control_char() {
        AppImageSpec.appRunScript("SideSpeed\nCompanion")
    }

    @Test
    fun stageAppDir_populates_expected_layout_symlinks_and_cleans_stale_files() {
        val tmp = Files.createTempDirectory("appimage-stage-test").toFile()
        try {
            val distributable = File(tmp, "dist").apply { mkdirs() }
            val binDir = File(distributable, "bin").apply { mkdirs() }
            val launcher = File(binDir, "SideSpeed Companion").apply {
                writeText("#!/bin/sh\necho hi\n")
                setExecutable(true, false)
            }
            assertTrue(launcher.canExecute())

            val cfgDir = File(distributable, "lib/app").apply { mkdirs() }
            File(cfgDir, "SideSpeed Companion.cfg").writeText("[Application]\n")

            val runtimeDir = File(distributable, "lib/runtime").apply { mkdirs() }
            File(runtimeDir, "release").apply {
                writeText("JAVA_VERSION=\"21\"\n")
                Files.setPosixFilePermissions(
                    toPath(),
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
                )
            }
            val libDir = File(distributable, "lib/runtime/lib").apply { mkdirs() }
            File(libDir, "libreal.so").writeText("so")
            Files.createSymbolicLink(File(libDir, "liblink.so").toPath(), File("libreal.so").toPath())

            val iconFile = File(tmp, "app.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

            val appDir = File(tmp, "SideSpeedCompanion.AppDir").apply { mkdirs() }
            val staleFile = File(appDir, "stale.txt").apply { writeText("old") }
            assertTrue(staleFile.exists())

            AppImageSpec.stageAppDir(
                distributableDir = distributable,
                iconFile = iconFile,
                appDir = appDir,
                appVersion = "0.9.13",
                launcherName = "SideSpeed Companion",
            )

            assertFalse(staleFile.exists())

            val appRun = File(appDir, "AppRun")
            assertTrue(appRun.isFile)
            assertTrue(appRun.canExecute())
            assertEquals(AppImageSpec.appRunScript("SideSpeed Companion"), appRun.readText())

            val expectedDesktop = AppImageSpec.desktopEntry("0.9.13")
            assertEquals(expectedDesktop, File(appDir, "sidespeed-companion.desktop").readText())
            assertEquals(expectedDesktop, File(appDir, "usr/share/applications/sidespeed-companion.desktop").readText())

            val expectedIcon = iconFile.readBytes()
            assertArrayEquals(expectedIcon, File(appDir, "sidespeed-companion.png").readBytes())
            assertArrayEquals(
                expectedIcon,
                File(appDir, "usr/share/icons/hicolor/512x512/apps/sidespeed-companion.png").readBytes(),
            )

            val dirIcon = File(appDir, ".DirIcon").toPath()
            assertTrue(Files.isSymbolicLink(dirIcon))
            assertEquals("sidespeed-companion.png", Files.readSymbolicLink(dirIcon).toString())
            assertTrue(Files.isRegularFile(dirIcon))

            val stagedLauncher = File(appDir, "usr/bin/SideSpeed Companion")
            assertTrue(stagedLauncher.isFile)
            assertTrue(stagedLauncher.canExecute())
            assertEquals(
                "rwxr-xr-x",
                java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(stagedLauncher.toPath())),
            )
            assertTrue(File(appDir, "usr/lib/app/SideSpeed Companion.cfg").isFile)
            val stagedRelease = File(appDir, "usr/lib/runtime/release")
            assertTrue(stagedRelease.isFile)
            assertEquals(
                "rw-r--r--",
                java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(stagedRelease.toPath())),
            )

            val stagedSymlink = File(appDir, "usr/lib/runtime/lib/liblink.so").toPath()
            assertTrue(Files.isSymbolicLink(stagedSymlink))
            assertEquals("libreal.so", Files.readSymbolicLink(stagedSymlink).toString())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun stageAppDir_fails_when_launcher_missing() {
        val tmp = Files.createTempDirectory("appimage-missing-launcher").toFile()
        try {
            val distributable = File(tmp, "dist").apply { mkdirs() }
            val iconFile = File(tmp, "app.png").apply { writeBytes(byteArrayOf(1)) }
            val appDir = File(tmp, "AppDir")
            AppImageSpec.stageAppDir(distributable, iconFile, appDir, "0.9.13", "SideSpeed Companion")
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun stageAppDir_fails_when_icon_missing() {
        val tmp = Files.createTempDirectory("appimage-missing-icon").toFile()
        try {
            val distributable = File(tmp, "dist").apply { mkdirs() }
            val binDir = File(distributable, "bin").apply { mkdirs() }
            File(binDir, "SideSpeed Companion").apply {
                writeText("#!/bin/sh\n")
                setExecutable(true, false)
            }
            val iconFile = File(tmp, "missing.png")
            val appDir = File(tmp, "AppDir")
            AppImageSpec.stageAppDir(distributable, iconFile, appDir, "0.9.13", "SideSpeed Companion")
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun resolveRuntimeFile_handles_null_blank_and_existing_absolute() {
        assertNull(AppImageSpec.resolveRuntimeFile(null))
        assertNull(AppImageSpec.resolveRuntimeFile("   "))
        val tmp = Files.createTempFile("runtime", ".bin").toFile()
        try {
            assertEquals(tmp.absoluteFile, AppImageSpec.resolveRuntimeFile(tmp.absolutePath))
        } finally {
            tmp.delete()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun resolveRuntimeFile_rejects_relative_path() {
        AppImageSpec.resolveRuntimeFile("relative/runtime-x86_64")
    }

    @Test(expected = IllegalStateException::class)
    fun resolveRuntimeFile_rejects_missing_absolute_path() {
        AppImageSpec.resolveRuntimeFile("/nonexistent/sidespeed/runtime-x86_64")
    }

    @Test
    fun buildAppImageToolCommand_builds_expected_argv() {
        val tool = File("/usr/local/bin/appimagetool")
        val runtime = File("/tmp/runtime-x86_64")
        val appDir = File("/tmp/AppDir")
        val outputFile = File("/tmp/out/SideSpeed-Companion-0.9.13-linux-x86_64.AppImage")

        assertEquals(
            listOf(
                tool.absolutePath,
                "--no-appstream",
                appDir.absolutePath,
                outputFile.absolutePath,
            ),
            AppImageSpec.buildAppImageToolCommand(tool, null, appDir, outputFile),
        )
        assertEquals(
            listOf(
                tool.absolutePath,
                "--no-appstream",
                "--runtime-file",
                runtime.absolutePath,
                appDir.absolutePath,
                outputFile.absolutePath,
            ),
            AppImageSpec.buildAppImageToolCommand(tool, runtime, appDir, outputFile),
        )
    }
}
