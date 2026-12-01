package io.github.devjardins.sidespeed.bench

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Test-only generator of simulated launch times with known noise: log-normal around
 * `medianMs` (spread `sigma`, from the measured emulator and TV data) plus an occasional
 * slow outlier. Used by `BenchCalibrationTest` to check the verdict rule.
 */
fun simulatedLaunches(
    random: Random,
    n: Int,
    medianMs: Double,
    sigma: Double = 0.08,
    outlierRate: Double = 0.05,
    outlierFactor: Double = 1.6,
): List<Long> {
    require(n >= 1) { "need at least 1 launch, got $n" }
    return List(n) {
        // Box-Muller: one standard gaussian from two uniform draws.
        val u1 = random.nextDouble().coerceAtLeast(Double.MIN_VALUE)
        val u2 = random.nextDouble()
        val gaussian = sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
        var sample = exp(ln(medianMs) + sigma * gaussian)
        if (random.nextDouble() < outlierRate) sample *= outlierFactor
        sample.roundToLong().coerceAtLeast(1L)
    }
}
