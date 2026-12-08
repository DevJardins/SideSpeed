package io.github.devjardins.sidespeed.companion.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppImageRuntimeTest {
    @Test
    fun returnsAppImagePathWhenLauncherIsInsideAppDirOnLinux() {
        val path = AppImageRuntime.currentAppImagePath(
            osName = "Linux",
            jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
            appDir = "/tmp/.mount_SideSp123",
            appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
        )
        assertEquals("/home/user/Apps/SideSpeed-Companion.AppImage", path)
        assertTrue(
            AppImageRuntime.isRunningAsAppImage(
                osName = "Linux",
                jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
            ),
        )
    }

    @Test
    fun handlesTrailingSlashOnAppDir() {
        val path = AppImageRuntime.currentAppImagePath(
            osName = "Linux",
            jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
            appDir = "/tmp/.mount_SideSp123/",
            appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
        )
        assertEquals("/home/user/Apps/SideSpeed-Companion.AppImage", path)
    }

    @Test
    fun ignoresInheritedAppImageWhenJpackageAppPathIsMissing() {
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = null,
                appDir = "/tmp/.mount_Ide123",
                appImage = "/home/user/Apps/SomeIde.AppImage",
            ),
        )
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "  ",
                appDir = "/tmp/.mount_Ide123",
                appImage = "/home/user/Apps/SomeIde.AppImage",
            ),
        )
        assertFalse(
            AppImageRuntime.isRunningAsAppImage(
                osName = "Linux",
                jpackageAppPath = null,
                appDir = "/tmp/.mount_Ide123",
                appImage = "/home/user/Apps/SomeIde.AppImage",
            ),
        )
    }

    @Test
    fun ignoresAppImageWhenLauncherIsOutsideAppDirOrSharesPrefix() {
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "/opt/sidespeed-companion/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_Other123",
                appImage = "/home/user/Apps/Other.AppImage",
            ),
        )
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "/tmp/.mount_SideSp1234/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
            ),
        )
    }

    @Test
    fun rejectsRootAppDirOrRelativeOrBlankAppImage() {
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "/usr/bin/SideSpeed Companion",
                appDir = "/",
                appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
            ),
        )
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "SideSpeed-Companion.AppImage",
            ),
        )
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Linux",
                jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "  ",
            ),
        )
    }

    @Test
    fun returnsNullOnMacOsAndWindows() {
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Mac OS X",
                jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
            ),
        )
        assertNull(
            AppImageRuntime.currentAppImagePath(
                osName = "Windows 11",
                jpackageAppPath = "/tmp/.mount_SideSp123/usr/bin/SideSpeed Companion",
                appDir = "/tmp/.mount_SideSp123",
                appImage = "/home/user/Apps/SideSpeed-Companion.AppImage",
            ),
        )
    }
}
