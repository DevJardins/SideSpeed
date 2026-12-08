package io.github.devjardins.sidespeed.companion.desktop

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class DesktopTrayTest {
    @Test
    fun linuxUsesTheNativeTray() {
        assertEquals(TrayBackend.LINUX_NATIVE, trayBackendFor("Linux"))
    }

    @Test
    fun macAndWindowsKeepTheJavaTray() {
        assertEquals(TrayBackend.JAVA, trayBackendFor("Mac OS X"))
        assertEquals(TrayBackend.JAVA, trayBackendFor("Windows 11"))
    }

    @Test
    fun gdbusReplyTrueMeansATrayHostIsRunning() {
        assertTrue(LinuxTrayHost.parseNameHasOwner("(true,)\n"))
    }

    @Test
    fun dbusSendReplyTrueMeansATrayHostIsRunning() {
        val reply = "method return time=1.2 sender=org.freedesktop.DBus -> destination=:1.9 serial=3 reply_serial=2\n" +
            "   boolean true\n"
        assertTrue(LinuxTrayHost.parseNameHasOwner(reply))
    }

    @Test
    fun falseEmptyOrErrorRepliesMeanNoTrayHost() {
        assertFalse(LinuxTrayHost.parseNameHasOwner("(false,)\n"))
        assertFalse(LinuxTrayHost.parseNameHasOwner("   boolean false\n"))
        assertFalse(LinuxTrayHost.parseNameHasOwner(""))
        assertFalse(LinuxTrayHost.parseNameHasOwner("Error: Cannot autolaunch D-Bus without X11 \$DISPLAY"))
        assertFalse(LinuxTrayHost.parseNameHasOwner("bash: gdbus: command not found (true,)"))
    }

    @Test
    fun notifySendEndsOptionsBeforeTitleAndBody() {
        assertEquals(
            listOf("notify-send", "--app-name=SideSpeed Companion", "--", "-title", "--body"),
            notifySendArgv("SideSpeed Companion", "-title", "--body"),
        )
    }
}
