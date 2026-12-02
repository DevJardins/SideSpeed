package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.helper.CommandAllowlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AppLogReaderTest {
    private val raw = listOf(
        "         1796187942.684   514   546 I am_proc_start: [0,11819,10127,org.fdroid.fdroid,next-top-activity,{org.fdroid.fdroid/org.fdroid.MainActivity}]",
        "         1796187943.402   514   532 I wm_activity_launch_time: [0,85764727,org.fdroid.fdroid/org.fdroid.MainActivity,736]",
        "         1796187943.500   514   532 I am_proc_died: [0,11819,10127,org.fdroid.fdroid,restart]",
    )

    @Test fun readReturnsNullWithoutCallingExecWhenNotPermitted() {
        var called = false
        val reader = AppLogReader(exec = { called = true; raw }, permitted = { false })
        assertNull(reader.read(1796187942))
        assertFalse(called)
    }

    @Test fun readRunsTheFixedArgvAndParses() {
        var ran: List<String>? = null
        val reader = AppLogReader(exec = { argv -> ran = argv; raw }, permitted = { true })
        assertEquals(LaunchLog.parse(raw), reader.read(1796187942))
        assertEquals(CommandAllowlist.launchLogArgv(1796187942), ran)
    }

    @Test fun readReturnsNullWhenExecFails() {
        val reader = AppLogReader(exec = { null }, permitted = { true })
        assertNull(reader.read(0))
    }
}
