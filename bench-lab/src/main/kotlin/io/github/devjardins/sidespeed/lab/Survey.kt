package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict
import io.github.devjardins.sidespeed.bench.SampleSummary
import io.github.devjardins.sidespeed.bench.Verdict
import kotlin.math.roundToLong

/**
 * How a `survey` run is shaped: every state in [states] compiled in [order] blocks,
 * each block compiled then measured. Letters index states: A = states[0], B = states[1], …
 */
data class SurveySettings(
    val states: List<String> = listOf("verify", "speed-profile", "speed"),
    val order: String = "ABCCBA",
    val warmups: Int = 2,
    val perBlock: Int = 8,
    val settleMs: Long = 2_000,
)

/** One surveyed state: its verdict-engine summary, and the medians over that state's blocks. */
data class StateSummary(
    val state: String,
    val summary: SampleSummary,
    val compiledBytes: Long?,
    val compileMs: Long,
)

/** Verdict for one directed pair: [baseline] first, [candidate] second. Null when too few samples. */
data class PairVerdict(val baseline: String, val candidate: String, val verdict: BenchVerdict?)

/** A finished run: per-block records, every timed sample, per-state summaries, every pair, the winner. */
data class SurveyRun(
    val blocks: List<BlockRecord>,
    val samples: List<SampleRecord>,
    val states: List<StateSummary>,
    val pairs: List<PairVerdict>,
    val fastest: String?,
    val restored: Boolean,
)

/** Assembles per-state summaries, every directed pair verdict, and the overall winner. */
internal fun buildSurveyRun(
    blocks: List<BlockRecord>,
    samples: List<SampleRecord>,
    states: List<String>,
    seed: Long,
    restored: Boolean,
): SurveyRun {
    val summaries = states.map { state ->
        val times = samples.filter { it.state == state }.map { it.sample.totalMs }
        val bytes = blocks.filter { it.state == state }.mapNotNull { it.compiledBytes }
        val compileMs = blocks.filter { it.state == state }.map { it.compileMs }
        StateSummary(
            state = state,
            summary = BenchStats.summarize(times),
            compiledBytes = if (bytes.isEmpty()) null else BenchStats.median(bytes).roundToLong(),
            compileMs = BenchStats.median(compileMs).roundToLong(),
        )
    }
    val timesByState = states.associateWith { state ->
        samples.filter { it.state == state }.map { it.sample.totalMs }
    }
    fun verdictOf(baseline: String, candidate: String): BenchVerdict? {
        val before = timesByState.getValue(baseline)
        val after = timesByState.getValue(candidate)
        if (before.size < BenchStats.MIN_SAMPLES || after.size < BenchStats.MIN_SAMPLES) return null
        return BenchStats.compare(before, after, seed = seed)
    }
    val pairs = buildList {
        for (i in 1..states.lastIndex) {
            add(PairVerdict(states[0], states[i], verdictOf(states[0], states[i])))
        }
        for (i in 1..states.lastIndex) {
            for (j in i + 1..states.lastIndex) {
                add(PairVerdict(states[i], states[j], verdictOf(states[i], states[j])))
            }
        }
    }
    return SurveyRun(blocks, samples, summaries, pairs, fastestOf(states, pairs), restored)
}

/**
 * The state that beats every other state: each pair it is in is either FASTER with it as
 * the candidate, or SLOWER with it as the baseline. Null when no state wins all its pairs.
 */
private fun fastestOf(states: List<String>, pairs: List<PairVerdict>): String? =
    states.firstOrNull { state ->
        val mine = pairs.filter { it.baseline == state || it.candidate == state }
        mine.isNotEmpty() && mine.all { pair ->
            (pair.candidate == state && pair.verdict?.verdict == Verdict.FASTER) ||
                (pair.baseline == state && pair.verdict?.verdict == Verdict.SLOWER)
        }
    }
