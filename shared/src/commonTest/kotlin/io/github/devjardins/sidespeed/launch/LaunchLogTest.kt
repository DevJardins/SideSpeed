package io.github.devjardins.sidespeed.launch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaunchLogTest {
    private val procStart =
        "         1796187942.684   514   546 I am_proc_start: [0,11819,10127,org.fdroid.fdroid,next-top-activity,{org.fdroid.fdroid/org.fdroid.MainActivity}]"
    private val launchTime =
        "         1796187943.402   514   532 I wm_activity_launch_time: [0,85764727,org.fdroid.fdroid/org.fdroid.MainActivity,736]"

    @Test fun parsesColdLaunch() {
        assertEquals(
            listOf(LaunchTuple(1796187943402, "org.fdroid.fdroid", 736, cold = true)),
            LaunchLog.parse(listOf(procStart, launchTime)),
        )
    }

    @Test fun warmLaunchWithoutProcStart() {
        assertEquals(
            listOf(LaunchTuple(1796187943402, "org.fdroid.fdroid", 736, cold = false)),
            LaunchLog.parse(listOf(launchTime)),
        )
    }

    @Test fun procStartTooEarlyIsWarm() {
        val early =
            "         1796187933.401   514   546 I am_proc_start: [0,11819,10127,org.fdroid.fdroid,next-top-activity,{org.fdroid.fdroid/org.fdroid.MainActivity}]"
        assertEquals(
            listOf(LaunchTuple(1796187943402, "org.fdroid.fdroid", 736, cold = false)),
            LaunchLog.parse(listOf(early, launchTime)),
        )
    }

    @Test fun procStartForOtherReasonIsWarm() {
        val service =
            "         1796187942.684   514   546 I am_proc_start: [0,11819,10127,org.fdroid.fdroid,service,{org.fdroid.fdroid/org.fdroid.MainActivity}]"
        assertEquals(
            listOf(LaunchTuple(1796187943402, "org.fdroid.fdroid", 736, cold = false)),
            LaunchLog.parse(listOf(service, launchTime)),
        )
    }

    @Test fun oldTagParsed() {
        val old =
            "         1796187943.402   514   532 I am_activity_launch_time: [0,123,com.a.b/com.a.b.Main,512,600]"
        assertEquals(
            listOf(LaunchTuple(1796187943402, "com.a.b", 512, cold = false)),
            LaunchLog.parse(listOf(old)),
        )
    }

    @Test fun parserIgnoresCraftedLines() {
        val lines = listOf(
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,a..b/a..b.Main,500]",
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,com.a.b/com.a.b.Main,0]",
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,com.a.b/com.a.b.Main,60001]",
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,com.a.b/com.a.b.Main,99999999999]",
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,com.a.b/com.a.b.Main,500",
            "         1796187943.402   514   532 I am_proc_died: [0,11819,10127,com.a.b,restart,{com.a.b/com.a.b.Main}]",
            "         1796187943.402   514   532 I wm_activity_launch_time: [0,1,next-top-activity/com.x.Y,500]",
            "         1796187943.402   514   546 I am_proc_start: [0,1,2,com.evil.next-top-activity,service,{x/y}]",
        )
        assertTrue(LaunchLog.parse(lines).isEmpty())
    }

    @Test fun capsAtMaxTuples() {
        val lines = (1..600).map { i ->
            "         1796187943.${i.toString().padStart(3, '0')}   514   532 I wm_activity_launch_time: [0,$i,com.a.b/com.a.b.Main,$i]"
        }
        val tuples = LaunchLog.parse(lines)
        assertEquals(LaunchLog.MAX_TUPLES, tuples.size)
        assertEquals(101, tuples.first().ms)
        assertEquals(600, tuples.last().ms)
    }

    @Test fun formatRoundTrips() {
        val t = LaunchTuple(1796187943402, "org.fdroid.fdroid", 736, cold = true)
        assertEquals(t, LaunchLog.parseTuple(LaunchLog.format(t)))
        assertNull(LaunchLog.parseTuple("1 a.b 5 2"))
        assertNull(LaunchLog.parseTuple("1 a.b 5"))
        assertNull(LaunchLog.parseTuple("1 a.b 5 1 x"))
    }
}
