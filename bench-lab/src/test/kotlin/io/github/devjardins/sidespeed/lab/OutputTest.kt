package io.github.devjardins.sidespeed.lab

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutputTest {

    @Test
    fun runDirAddsSuffix() {
        val base = tempDir("runs")
        val first = Output.runDir(base, "2026-12-01", "fdroid-verify-vs-speed")
        assertEquals("2026-12-01-fdroid-verify-vs-speed", first.name)
        val second = Output.runDir(base, "2026-12-01", "fdroid-verify-vs-speed")
        assertEquals("2026-12-01-fdroid-verify-vs-speed-2", second.name)
    }

    @Test
    fun samplesJsonlHasOneLinePerLaunch() {
        val run = timedRun(listOf(1000, 1005, 995, 1010), listOf(700, 710, 690, 705))
        val dir = Output.runDir(tempDir("runs"), "2026-12-01", "x")
        Output.write(dir, sampleManifest(), run)
        val lines = dir.resolve("samples.jsonl").readLines().filter { it.isNotBlank() }
        assertEquals(8, lines.size)
        val first = JSONObject(lines[0])
        assertEquals(0, first.getInt("block"))
        assertEquals("verify", first.getString("state"))
        assertEquals(1, first.getInt("seq"))
        assertEquals(1000, first.getLong("totalMs"))
        assertEquals(1020, first.getLong("waitMs"))
        assertEquals("COLD", first.getString("launchState"))
    }

    @Test
    fun manifestHasNoSerialOrIp() {
        val serial = "ABCD1234EFGH"
        val address = "192.168.1.20:5555"
        val run = timedRun(listOf(1000, 1005, 995, 1010), listOf(700, 710, 690, 705))
        val dir = Output.runDir(tempDir("runs"), "2026-12-01", "x")
        Output.write(dir, sampleManifest(), run)
        val names = listOf("manifest.json", "samples.jsonl", "report.md", "report.html")
        assertEquals(names.sorted(), dir.listFiles()!!.map { it.name }.sorted())
        for (name in names) {
            val text = dir.resolve(name).readText()
            assertFalse(text.contains(serial), "$name contains a device serial")
            assertFalse(text.contains(address), "$name contains an IP address")
        }
        val manifest = JSONObject(dir.resolve("manifest.json").readText())
        assertEquals("emulator", manifest.getString("device"))
        assertEquals("org.fdroid.fdroid", manifest.getString("appPkg"))
    }
}
