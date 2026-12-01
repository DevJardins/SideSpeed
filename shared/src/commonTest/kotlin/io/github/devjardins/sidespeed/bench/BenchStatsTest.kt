package io.github.devjardins.sidespeed.bench

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BenchStatsTest {
    @Test fun medianOddAndEven() {
        assertEquals(2.0, BenchStats.median(listOf(3L, 1L, 2L)))
        assertEquals(2.5, BenchStats.median(listOf(4L, 1L, 3L, 2L)))
    }

    @Test fun quantileType7() {
        assertEquals(1.75, BenchStats.quantile(listOf(1L, 2L, 3L, 4L), 0.25))
    }

    @Test fun summarizeReportsSpread() {
        val summary = BenchStats.summarize(listOf(971L, 1011L, 1064L, 1064L, 1126L, 1146L, 1208L))
        assertEquals(7, summary.count)
        assertEquals(1064.0, summary.medianMs)
        assertEquals(971, summary.minMs)
        assertEquals(1208, summary.maxMs)
        assertEquals(1037.5, summary.q1Ms)
        assertEquals(1136.0, summary.q3Ms)
    }

    @Test fun clearGainIsFaster() {
        val verdict = BenchStats.compare(
            before = listOf(971L, 1011L, 1064L, 1064L, 1126L, 1146L, 1208L),
            after = listOf(674L, 714L, 716L, 729L, 733L, 758L, 948L),
        )
        assertEquals(Verdict.FASTER, verdict.verdict)
        assertTrue(verdict.ratio in 0.68..0.69, "ratio was ${verdict.ratio}")
        assertTrue(verdict.gainLowPct > 15, "gainLowPct was ${verdict.gainLowPct}")
    }

    @Test fun clearLossIsSlower() {
        val verdict = BenchStats.compare(
            before = listOf(674L, 714L, 716L, 729L, 733L, 758L, 948L),
            after = listOf(971L, 1011L, 1064L, 1064L, 1126L, 1146L, 1208L),
        )
        assertEquals(Verdict.SLOWER, verdict.verdict)
    }

    @Test fun noiseIsCantTell() {
        val verdict = BenchStats.compare(
            before = listOf(630L, 648L, 657L, 660L, 711L, 835L, 854L),
            after = listOf(639L, 649L, 650L, 652L, 739L, 758L, 907L),
        )
        assertEquals(Verdict.CANT_TELL, verdict.verdict)
    }

    @Test fun identicalSamplesCantTell() {
        val verdict = BenchStats.compare(
            before = listOf(500L, 500L, 500L),
            after = listOf(500L, 500L, 500L),
        )
        assertEquals(Verdict.CANT_TELL, verdict.verdict)
        assertEquals(1.0, verdict.ratio)
        assertEquals(1.0, verdict.ratioLow)
        assertEquals(1.0, verdict.ratioHigh)
    }

    @Test fun sameSeedSameResult() {
        val before = listOf(971L, 1011L, 1064L, 1064L, 1126L, 1146L, 1208L)
        val after = listOf(674L, 714L, 716L, 729L, 733L, 758L, 948L)
        assertEquals(
            BenchStats.compare(before, after, seed = 7),
            BenchStats.compare(before, after, seed = 7),
        )
    }

    @Test fun rejectsTooFewSamples() {
        assertFailsWith<IllegalArgumentException> {
            BenchStats.compare(listOf(100L, 200L), listOf(100L, 200L, 300L))
        }
    }

    @Test fun rejectsNonPositiveSamples() {
        assertFailsWith<IllegalArgumentException> {
            BenchStats.compare(listOf(0L, 100L, 200L), listOf(100L, 200L, 300L))
        }
    }
}
