package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProbesTest {

    private fun fixture(name: String): String =
        javaClass.getResource("/fixtures/$name")!!.readText()

    @Test
    fun parsesAmStartLaunch() {
        val sample = Probes.parseAmStart(fixture("am_start.txt"))
        assertEquals(591L, sample!!.totalMs)
        assertEquals(616L, sample.waitMs)
        assertEquals("COLD", sample.launchState)
    }

    @Test
    fun amStartGarbageIsNull() {
        assertNull(Probes.parseAmStart("garbage"))
        assertNull(Probes.parseAmStart(""))
    }

    @Test
    fun parsesDexoptFilter() {
        assertEquals("speed", Probes.parseDexoptFilter(fixture("dexopt.txt"), "org.fdroid.fdroid"))
    }

    @Test
    fun dexoptFilterUnknownPackageIsNull() {
        assertNull(Probes.parseDexoptFilter(fixture("dexopt.txt"), "com.example.missing"))
    }

    @Test
    fun parsesThermalStatus() {
        assertEquals(0, Probes.parseThermalStatus(fixture("thermal.txt")))
    }

    @Test
    fun thermalUnavailableIsRecorded() {
        assertNull(Probes.parseThermalStatus(fixture("thermal_missing.txt")))
    }

    @Test
    fun parsesGfxinfoFrames() {
        val stats = Probes.parseGfxinfo(fixture("gfxinfo.txt"))
        assertEquals(29, stats!!.totalFrames)
        assertEquals(100.0, stats.jankyPct)
        assertEquals(150, stats.p50Ms)
        assertEquals(450, stats.p90Ms)
        assertEquals(500, stats.p99Ms)
    }

    @Test
    fun gfxinfoWithoutFramesIsNull() {
        assertNull(Probes.parseGfxinfo("Applications Graphics Acceleration Info:\nUptime: 1 Realtime: 1\n"))
    }

    @Test
    fun parsesMeminfoTotals() {
        val stats = Probes.parseMeminfo(fixture("meminfo.txt"))
        assertEquals(157935L, stats!!.pssKb)
        assertEquals(255420L, stats.rssKb)
    }

    @Test
    fun isPlayingDetectsPlayback() {
        assertTrue(Probes.isPlaying(fixture("media_session_playing.txt")))
        assertFalse(Probes.isPlaying(fixture("media_session.txt")))
    }

    @Test
    fun parsesFreeBytesFromDf() {
        assertEquals(7888464L * 1024L, Probes.parseFreeBytes(fixture("df.txt")))
    }

    @Test
    fun parsesBootCompleted() {
        assertTrue(Probes.parseBootCompleted("1\n"))
        assertFalse(Probes.parseBootCompleted("0\n"))
    }
}
