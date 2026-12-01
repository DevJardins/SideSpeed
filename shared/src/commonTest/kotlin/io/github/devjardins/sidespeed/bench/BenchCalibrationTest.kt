package io.github.devjardins.sidespeed.bench

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Calibrates [VerdictRule.DEFAULT] against simulated launch noise: with no true difference
 * a confident verdict must be rare, while real gains must usually be caught.
 */
class BenchCalibrationTest {
    private fun falseCallCount(n: Int, runs: Int, seed: Long): Int {
        val random = Random(seed)
        var calls = 0
        repeat(runs) { i ->
            val before = simulatedLaunches(random, n, 1000.0)
            val after = simulatedLaunches(random, n, 1000.0)
            val verdict = BenchStats.compare(before, after, seed = seed + i, resamples = 2_000)
            if (verdict.verdict != Verdict.CANT_TELL) calls++
        }
        return calls
    }

    private fun caughtCount(n: Int, beforeMedian: Double, afterMedian: Double, runs: Int, seed: Long): Int {
        val random = Random(seed)
        var caught = 0
        repeat(runs) { i ->
            val before = simulatedLaunches(random, n, beforeMedian)
            val after = simulatedLaunches(random, n, afterMedian)
            val verdict = BenchStats.compare(before, after, seed = seed + i, resamples = 2_000)
            if (verdict.verdict == Verdict.FASTER) caught++
        }
        return caught
    }

    @Test fun noDifferenceRarelyCalledInApp() {
        val calls = falseCallCount(n = 7, runs = 1_000, seed = 42)
        println("noDifferenceRarelyCalledInApp: $calls/1000 false calls")
        assertTrue(calls <= 50, "false calls: $calls/1000")
    }

    @Test fun noDifferenceRarelyCalledInLab() {
        val calls = falseCallCount(n = 32, runs = 1_000, seed = 42)
        println("noDifferenceRarelyCalledInLab: $calls/1000 false calls")
        assertTrue(calls <= 50, "false calls: $calls/1000")
    }

    @Test fun bigGainCaughtInApp() {
        val caught = caughtCount(n = 7, beforeMedian = 1000.0, afterMedian = 750.0, runs = 1_000, seed = 42)
        println("bigGainCaughtInApp: $caught/1000 caught")
        assertTrue(caught >= 800, "caught: $caught/1000")
    }

    @Test fun tenPercentGainCaughtInLab() {
        val caught = caughtCount(n = 32, beforeMedian = 1000.0, afterMedian = 900.0, runs = 1_000, seed = 42)
        println("tenPercentGainCaughtInLab: $caught/1000 caught")
        assertTrue(caught >= 800, "caught: $caught/1000")
    }
}
