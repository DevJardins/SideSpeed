package io.github.devjardins.sidespeed.bench

import kotlin.math.floor
import kotlin.random.Random

/** Launch-time verdict: the candidate is faster, slower, or the difference is inside normal variation. */
enum class Verdict { FASTER, SLOWER, CANT_TELL }

/** Medians, spread and range of one side of a launch-time comparison, in milliseconds. */
data class SampleSummary(
    val count: Int,
    val medianMs: Double,
    val q1Ms: Double,
    val q3Ms: Double,
    val minMs: Long,
    val maxMs: Long,
)

/**
 * Rule that turns a bootstrap ratio interval into a verdict.
 *
 * `confidence` is the bootstrap interval level. `minEffect` is the smallest median-ratio
 * change that counts: FASTER needs ratio at most `1 - minEffect`, SLOWER at least
 * `1 + minEffect`, so tiny but "certain" differences stay CANT_TELL.
 *
 * The default `minEffect` of 0.05 passed calibration unchanged (simulation seed 42,
 * 2 000 resamples per verdict; see `BenchCalibrationTest`): with log-normal launch noise
 * (sigma 0.08, 5% +60% outliers) false FASTER/SLOWER calls were 23/1000 in-app
 * (7 launches per side) and 14/1000 in the lab (32 per side), both at or below the 5%
 * limit, while a true 25% gain was caught 947/1000 times with 7 launches and a true 10%
 * gain 974/1000 times with 32 launches, both above the 80% floor.
 */
data class VerdictRule(val confidence: Double = 0.95, val minEffect: Double = 0.05) {
    companion object {
        val DEFAULT = VerdictRule()
    }
}

/** Verdict for one before/after launch-time comparison, with the ratio interval behind it. */
data class BenchVerdict(
    val before: SampleSummary,
    val after: SampleSummary,
    /** median(after) / median(before); below 1 means faster. */
    val ratio: Double,
    val ratioLow: Double,
    val ratioHigh: Double,
    val verdict: Verdict,
) {
    val gainPct: Double get() = (1 - ratio) * 100
    val gainLowPct: Double get() = (1 - ratioHigh) * 100
    val gainHighPct: Double get() = (1 - ratioLow) * 100
}

/**
 * Pure-Kotlin launch-time statistics. Medians and the percentile bootstrap are robust to
 * the occasional slow launch, so no samples are removed; raw samples are always kept.
 */
object BenchStats {
    const val MIN_SAMPLES = 3

    /** Median; for an even count, the mean of the two middle values. */
    fun median(xs: List<Long>): Double {
        require(xs.isNotEmpty()) { "median needs at least one sample" }
        val sorted = xs.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid].toDouble()
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    /**
     * Quantile by linear interpolation (R type 7): the rank is `p * (n - 1)` into the
     * sorted list, interpolating between neighbours. `sorted` must already be sorted.
     */
    fun quantile(sorted: List<Long>, p: Double): Double {
        require(sorted.isNotEmpty()) { "quantile needs at least one sample" }
        require(p in 0.0..1.0) { "p must be in 0..1, was $p" }
        if (sorted.size == 1) return sorted[0].toDouble()
        val rank = p * (sorted.size - 1)
        val low = floor(rank).toInt()
        val frac = rank - low
        if (frac == 0.0) return sorted[low].toDouble()
        return sorted[low] + frac * (sorted[low + 1] - sorted[low])
    }

    private fun quantileDouble(sorted: List<Double>, p: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val rank = p * (sorted.size - 1)
        val low = floor(rank).toInt()
        val frac = rank - low
        if (frac == 0.0) return sorted[low]
        return sorted[low] + frac * (sorted[low + 1] - sorted[low])
    }

    /** Count, median, quartiles and range of one sample list. */
    fun summarize(xs: List<Long>): SampleSummary {
        require(xs.size >= MIN_SAMPLES) { "need at least $MIN_SAMPLES samples, got ${xs.size}" }
        require(xs.all { it > 0 }) { "samples must be positive launch times" }
        val sorted = xs.sorted()
        return SampleSummary(
            count = xs.size,
            medianMs = median(xs),
            q1Ms = quantile(sorted, 0.25),
            q3Ms = quantile(sorted, 0.75),
            minMs = sorted.first(),
            maxMs = sorted.last(),
        )
    }

    /**
     * Compares before (A) and after (B) launch times with a seeded percentile bootstrap:
     * each resample draws `before.size` values with replacement from `before` and
     * `after.size` from `after` using `Random(seed)`, and records
     * `median(after*) / median(before*)`. The interval is the `(1 - confidence) / 2` and
     * `1 - (1 - confidence) / 2` quantiles of those ratios. FASTER when the interval's
     * high end is below 1.0 and the ratio is at most `1 - rule.minEffect`; SLOWER when the
     * low end is above 1.0 and the ratio is at least `1 + rule.minEffect`; else CANT_TELL.
     *
     * Throws [IllegalArgumentException] if either side has fewer than [MIN_SAMPLES]
     * samples or any sample is zero or negative.
     */
    fun compare(
        before: List<Long>,
        after: List<Long>,
        seed: Long = 1L,
        resamples: Int = 10_000,
        rule: VerdictRule = VerdictRule.DEFAULT,
    ): BenchVerdict {
        require(before.size >= MIN_SAMPLES) { "need at least $MIN_SAMPLES before samples, got ${before.size}" }
        require(after.size >= MIN_SAMPLES) { "need at least $MIN_SAMPLES after samples, got ${after.size}" }
        require(before.all { it > 0 } && after.all { it > 0 }) {
            "samples must be positive launch times"
        }
        require(resamples >= 1) { "need at least 1 resample, got $resamples" }
        val random = Random(seed)
        val ratios = DoubleArray(resamples) {
            val beforeStar = LongArray(before.size) { before[random.nextInt(before.size)] }
            val afterStar = LongArray(after.size) { after[random.nextInt(after.size)] }
            median(afterStar.toList()) / median(beforeStar.toList())
        }.sorted()
        val tail = (1 - rule.confidence) / 2
        val beforeSummary = summarize(before)
        val afterSummary = summarize(after)
        val ratio = afterSummary.medianMs / beforeSummary.medianMs
        val ratioLow = quantileDouble(ratios, tail)
        val ratioHigh = quantileDouble(ratios, 1 - tail)
        val verdict = when {
            ratioHigh < 1.0 && ratio <= 1 - rule.minEffect -> Verdict.FASTER
            ratioLow > 1.0 && ratio >= 1 + rule.minEffect -> Verdict.SLOWER
            else -> Verdict.CANT_TELL
        }
        return BenchVerdict(
            before = beforeSummary,
            after = afterSummary,
            ratio = ratio,
            ratioLow = ratioLow,
            ratioHigh = ratioHigh,
            verdict = verdict,
        )
    }
}
