package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportTest {

    @Test
    fun markdownShowsFasterHonestly() {
        val run = timedRun(listOf(1000, 1005, 995, 1010), listOf(700, 710, 690, 705))
        val md = Report.markdown(sampleManifest(), run)
        assertTrue(md.contains("# org.fdroid.fdroid on emulator: verify vs speed"), md.lineSequence().first())
        assertTrue(md.contains("Faster:"), md)
        assertTrue(md.contains("(median 1003 ms → 703 ms)"), md)
        assertTrue(md.contains("Extra space for speed: 12 MB"), md)
        assertTrue(md.contains("Restored to verify: yes"), md)
    }

    @Test
    fun markdownShowsCantTellHonestly() {
        // Same-state noise: medians within a percent, so the honest verdict is can't tell.
        val run = timedRun(listOf(630, 648, 657, 660), listOf(639, 649, 650, 652))
        val md = Report.markdown(sampleManifest(), run)
        assertTrue(md.contains("Can't tell: the difference is inside normal variation ("), md)
    }

    @Test
    fun markdownMarksExploratory() {
        val run = timedRun(listOf(1000, 1005, 995, 1010), listOf(700, 710, 690, 705))
        assertTrue(
            Report.markdown(sampleManifest(), run)
                .contains("Exploratory run (no claim written in advance)."),
        )
        assertTrue(
            Report.markdown(sampleManifest(claimId = "fdroid-speed"), run).contains("Claim: fdroid-speed."),
        )
    }

    @Test
    fun htmlHasNoScriptTag() {
        val run = timedRun(listOf(1000, 1005, 995, 1010), listOf(700, 710, 690, 705))
        val html = Report.html(sampleManifest(), run)
        assertFalse(html.contains("<script"), "report must be script-free")
        assertFalse(html.contains("ABCD1234EFGH"))
        // Every sample is a dot: 8 circles plus one dashed median line per state.
        assertEquals(8, Regex("<circle").findAll(html).count())
        assertTrue(html.contains("#34D399"), "report uses the SsTokens emerald accent")
    }

    @Test
    fun markdownTableRowsMatchHeader() {
        val md = Report.markdown(sampleManifest(), timedRun(listOf(1000L, 1010L, 990L, 1005L), listOf(700L, 710L, 690L, 705L)))
        val tableLines = md.lines().filter { it.startsWith("|") }
        val widths = tableLines.map { line -> line.count { it == '|' } }.toSet()
        assertEquals(1, widths.size, "table rows and header differ: $tableLines")
    }
}
