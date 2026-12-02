package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.theme.SsTokens
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Plain-English run reports: Markdown for the media kit, self-contained script-free HTML with charts. */
object Report {

    private fun hex(argb: Long): String = "#" + argb.toString(16).takeLast(6).uppercase()

    private fun statesOf(m: Manifest, run: CompareRun): Pair<String, String> {
        val distinct = run.blocks.map { it.state }.distinct()
        val a = m.settings["stateA"] as? String ?: distinct.getOrElse(0) { "?" }
        val b = m.settings["stateB"] as? String ?: distinct.getOrElse(1) { a }
        return a to b
    }

    /** The one-line verdict, also printed to the console and the PR: never a bare number. */
    fun verdictLine(m: Manifest, run: CompareRun): String = verdictText(run.verdict)

    /** The one-line verdict from the verdict alone, for runs without blocks (recheck). */
    fun verdictText(v: BenchVerdict?): String {
        val verdict = v ?: return "Can't tell: too few timed launches for a verdict."
        val beforeMs = verdict.before.medianMs.roundToLong()
        val afterMs = verdict.after.medianMs.roundToLong()
        return when (verdict.verdict) {
            Verdict.FASTER ->
                "Faster: ${verdict.gainLowPct.roundToInt()}–${verdict.gainHighPct.roundToInt()}% " +
                    "(median $beforeMs ms → $afterMs ms)"
            Verdict.SLOWER -> {
                val low = ((verdict.ratioLow - 1) * 100).roundToInt()
                val high = ((verdict.ratioHigh - 1) * 100).roundToInt()
                "Slower: $low–$high% (median $beforeMs ms → $afterMs ms)"
            }
            Verdict.CANT_TELL ->
                "Can't tell: the difference is inside normal variation " +
                    "(${verdict.gainLowPct.roundToInt()}–${verdict.gainHighPct.roundToInt()}%)"
        }
    }

    private data class StateStats(
        val launches: Int,
        val median: Long,
        val q1: Long,
        val q3: Long,
        val min: Long,
        val max: Long,
        val compiledMb: Long?,
        val compileSec: Double?,
    )

    private fun statsOf(run: CompareRun, state: String): StateStats? {
        val blocks = run.blocks.filter { it.state == state }
        val times = run.samples.filter { it.state == state }.map { it.sample.totalMs }.sorted()
        if (times.isEmpty()) return null
        val bytes = blocks.mapNotNull { it.compiledBytes }
        val compileMs = blocks.map { it.compileMs }
        return StateStats(
            launches = times.size,
            median = BenchStats.median(times).roundToLong(),
            q1 = BenchStats.quantile(times, 0.25).roundToLong(),
            q3 = BenchStats.quantile(times, 0.75).roundToLong(),
            min = times.first(),
            max = times.last(),
            compiledMb = if (bytes.isEmpty()) null else (bytes.average() / 1_000_000).roundToLong(),
            compileSec = if (compileMs.isEmpty()) null else compileMs.average() / 1_000.0,
        )
    }

    private fun surveyTableRow(s: StateSummary): String {
        val summary = s.summary
        val compiled = s.compiledBytes?.let { "${(it / 1_000_000.0).roundToLong()} MB" } ?: "n/a"
        val compile = "%.1f s".format(s.compileMs / 1_000.0)
        return "| ${s.state} | ${summary.count} | ${summary.medianMs.roundToLong()} ms | " +
            "${summary.q1Ms.roundToLong()}–${summary.q3Ms.roundToLong()} ms | " +
            "${summary.minMs}–${summary.maxMs} ms | $compiled | $compile |"
    }

    /** Plain-English survey report: every pair's verdict, one row per state, the winner, restore. */
    fun surveyMarkdown(m: Manifest, run: SurveyRun): String {
        val out = StringBuilder()
        out.appendLine("# ${m.appPkg} on ${m.device}: survey of ${run.states.joinToString(", ") { it.state }}")
        out.appendLine()
        for (pair in run.pairs) {
            out.appendLine("${pair.candidate} vs ${pair.baseline}: ${verdictText(pair.verdict)}")
        }
        out.appendLine()
        if (m.claimId == null) {
            out.appendLine("Exploratory run (no claim written in advance).")
        } else {
            out.appendLine("Claim: ${m.claimId}.")
        }
        out.appendLine()
        out.appendLine("| state | launches | median | IQR | min–max | compiled | compile time |")
        out.appendLine("|---|---|---|---|---|---|---|")
        for (state in run.states) {
            out.appendLine(surveyTableRow(state))
        }
        out.appendLine()
        if (run.fastest == null) {
            out.appendLine("Fastest: no clear winner")
        } else {
            out.appendLine("Fastest: ${run.fastest}")
        }
        out.appendLine()
        val filter = m.filterAfter ?: m.filterBefore
        if (run.restored) {
            out.appendLine("Restored to $filter: yes")
        } else {
            out.appendLine("Restored to $filter: no")
        }
        return out.toString()
    }

    private fun tableRow(state: String, s: StateStats?): String {
        if (s == null) return "| $state | no timed launches | | | | |"
        val compiled = s.compiledMb?.let { "$it MB" } ?: "n/a"
        val compile = s.compileSec?.let { "%.1f s".format(it) } ?: "n/a"
        return "| $state | ${s.launches} | ${s.median} ms | ${s.q1}–${s.q3} ms | " +
            "${s.min}–${s.max} ms | $compiled | $compile |"
    }

    /** Plain-English Markdown report: verdict first, then one table per state, costs, restore. */
    fun markdown(m: Manifest, run: CompareRun): String {
        val (a, b) = statesOf(m, run)
        val out = StringBuilder()
        out.appendLine("# ${m.appPkg} on ${m.device}: $a vs $b")
        out.appendLine()
        out.appendLine(verdictLine(m, run))
        out.appendLine()
        if (m.claimId == null) {
            out.appendLine("Exploratory run (no claim written in advance).")
        } else {
            out.appendLine("Claim: ${m.claimId}.")
        }
        out.appendLine()
        val ordered = run.blocks.map { it.state }.distinct().ifEmpty { listOf(a, b).distinct() }
        for (state in ordered) {
            out.appendLine("## $state")
            out.appendLine()
            out.appendLine("| state | launches | median | IQR | min–max | compiled | compile time |")
            out.appendLine("|---|---|---|---|---|---|---|")
            out.appendLine(tableRow(state, statsOf(run, state)))
            out.appendLine()
        }
        val bytesA = run.blocks.filter { it.state == a }.mapNotNull { it.compiledBytes }
        val bytesB = run.blocks.filter { it.state == b }.mapNotNull { it.compiledBytes }
        if (bytesA.isNotEmpty() && bytesB.isNotEmpty()) {
            val extraMb = ((bytesB.average() - bytesA.average()) / 1_000_000.0).roundToLong()
            out.appendLine("Extra space for $b: $extraMb MB")
            out.appendLine()
        }
        val filter = m.filterAfter ?: m.filterBefore
        if (run.restored) {
            out.appendLine("Restored to $filter: yes")
        } else {
            out.appendLine("Restored to $filter: NO, run `bench-lab restore`")
        }
        return out.toString()
    }

    /** Plain-English recheck report: what the compile state was, what it is now, and the fresh verdict. */
    fun recheckMarkdown(m: Manifest, filterThen: String, filterNow: String, verdict: BenchVerdict?): String {
        val out = StringBuilder()
        out.appendLine("# Recheck of ${m.appPkg} on ${m.device}")
        out.appendLine()
        out.appendLine("Compile state then: $filterThen. Now: $filterNow.")
        out.appendLine()
        out.appendLine(verdictLine(m, CompareRun(emptyList(), emptyList(), verdict, true)))
        return out.toString()
    }

    private fun videoLine(state: String, sec: Double?): String =
        if (sec == null) "Visually complete for $state: unknown."
        else "Visually complete for $state: ${"%.2f".format(sec)} s."

    /** Plain-English video report: the visually-complete seconds per state, plus the restore line. */
    fun videoMarkdown(
        m: Manifest,
        a: String,
        b: String,
        aSec: Double?,
        bSec: Double?,
        restored: Boolean,
    ): String {
        val out = StringBuilder()
        out.appendLine("# ${m.appPkg} on ${m.device}: $a vs $b (video)")
        out.appendLine()
        out.appendLine(videoLine(a, aSec))
        out.appendLine(videoLine(b, bSec))
        out.appendLine()
        val filter = m.filterAfter ?: m.filterBefore
        if (restored) {
            out.appendLine("Restored to $filter: yes")
        } else {
            out.appendLine("Restored to $filter: NO, run `bench-lab restore`")
        }
        return out.toString()
    }

    /** Plain-English trace report: where the trace file is, plus the restore line. */
    fun traceMarkdown(m: Manifest, state: String, fileName: String, restored: Boolean): String {
        val out = StringBuilder()
        out.appendLine("# Trace of ${m.appPkg} on ${m.device} ($state)")
        out.appendLine()
        out.appendLine("Trace: $fileName")
        out.appendLine()
        val filter = m.filterAfter ?: m.filterBefore
        if (restored) {
            out.appendLine("Restored to $filter: yes")
        } else {
            out.appendLine("Restored to $filter: NO, run `bench-lab restore`")
        }
        return out.toString()
    }

    /** Self-contained HTML report: the same words as Markdown plus an inline SVG dot chart. No scripts. */
    fun html(m: Manifest, run: CompareRun): String {
        val (a, b) = statesOf(m, run)
        val ordered = run.blocks.map { it.state }.distinct().ifEmpty { listOf(a, b).distinct() }
        val tables = ordered.joinToString("\n") { state ->
            val s = statsOf(run, state)
            val cells = if (s == null) {
                "<td colspan=\"6\">no timed launches</td>"
            } else {
                "<td>${s.launches}</td><td>${s.median} ms</td><td>${s.q1}–${s.q3} ms</td>" +
                    "<td>${s.min}–${s.max} ms</td>" +
                    "<td>${s.compiledMb?.let { "$it MB" } ?: "n/a"}</td>" +
                    "<td>${s.compileSec?.let { "%.1f s".format(it) } ?: "n/a"}</td>"
            }
            "<h2>${esc(state)}</h2>\n<table><tr><th>launches</th><th>median</th><th>IQR</th>" +
                "<th>min–max</th><th>compiled</th><th>compile time</th></tr>\n<tr>$cells</tr></table>"
        }
        val claimLine = if (m.claimId == null) {
            "<p>Exploratory run (no claim written in advance).</p>"
        } else {
            "<p>Claim: ${esc(m.claimId)}.</p>"
        }
        val filter = m.filterAfter ?: m.filterBefore
        val restoredLine = if (run.restored) {
            "<p>Restored to ${esc(filter)}: yes</p>"
        } else {
            "<p>Restored to ${esc(filter)}: NO, run <code>bench-lab restore</code></p>"
        }
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>${esc(m.appPkg)} on ${esc(m.device)}: ${esc(a)} vs ${esc(b)}</title>
<style>
body { background: ${hex(SsTokens.BACKGROUND)}; color: ${hex(SsTokens.TEXT_BODY)}; font-family: sans-serif; max-width: 760px; margin: 2em auto; padding: 0 1em; }
h1 { color: ${hex(SsTokens.TEXT_PRIMARY)}; font-size: 22px; }
h2 { color: ${hex(SsTokens.TEXT_PRIMARY)}; font-size: 17px; }
table { border-collapse: collapse; margin: 1em 0; background: ${hex(SsTokens.SURFACE)}; }
th, td { border: 1px solid ${hex(SsTokens.RAISED)}; padding: 6px 10px; text-align: left; }
th { color: ${hex(SsTokens.TEXT_SECONDARY)}; font-weight: normal; }
.verdict { font-size: 18px; color: ${hex(SsTokens.TEXT_PRIMARY)}; }
.meta { color: ${hex(SsTokens.TEXT_SECONDARY)}; font-size: 13px; }
svg text { fill: ${hex(SsTokens.TEXT_SECONDARY)}; font-size: 11px; }
</style>
</head>
<body>
<h1>${esc(m.appPkg)} on ${esc(m.device)}: ${esc(a)} vs ${esc(b)}</h1>
<p class="verdict">${esc(verdictLine(m, run))}</p>
$claimLine
$tables
${chartSvg(run, a, b)}
$restoredLine
<p class="meta">${esc(m.date)} · ${esc(m.protocol)} · ${esc(m.model)}, Android ${esc(m.release)} (SDK ${m.sdk}) · thermal ${m.thermal?.toString() ?: "unavailable"}</p>
</body>
</html>
"""
    }

    /** Self-contained HTML survey report: the same words as Markdown plus an SVG dot chart. No scripts. */
    fun surveyHtml(m: Manifest, run: SurveyRun): String {
        val title = "${m.appPkg} on ${m.device}: survey of ${run.states.joinToString(", ") { it.state }}"
        val pairLines = run.pairs.joinToString("\n") { pair ->
            "<p>${esc(pair.candidate)} vs ${esc(pair.baseline)}: ${esc(verdictText(pair.verdict))}</p>"
        }
        val rows = run.states.joinToString("\n") { state ->
            val summary = state.summary
            "<tr><td>${esc(state.state)}</td><td>${summary.count}</td>" +
                "<td>${summary.medianMs.roundToLong()} ms</td>" +
                "<td>${summary.q1Ms.roundToLong()}–${summary.q3Ms.roundToLong()} ms</td>" +
                "<td>${summary.minMs}–${summary.maxMs} ms</td>" +
                "<td>${state.compiledBytes?.let { "${(it / 1_000_000.0).roundToLong()} MB" } ?: "n/a"}</td>" +
                "<td>${"%.1f s".format(state.compileMs / 1_000.0)}</td></tr>"
        }
        val claimLine = if (m.claimId == null) {
            "<p>Exploratory run (no claim written in advance).</p>"
        } else {
            "<p>Claim: ${esc(m.claimId)}.</p>"
        }
        val fastestLine = if (run.fastest == null) {
            "<p>Fastest: no clear winner</p>"
        } else {
            "<p>Fastest: ${esc(run.fastest)}</p>"
        }
        val filter = m.filterAfter ?: m.filterBefore
        val restoredLine = if (run.restored) {
            "<p>Restored to ${esc(filter)}: yes</p>"
        } else {
            "<p>Restored to ${esc(filter)}: no</p>"
        }
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>${esc(title)}</title>
<style>
body { background: ${hex(SsTokens.BACKGROUND)}; color: ${hex(SsTokens.TEXT_BODY)}; font-family: sans-serif; max-width: 760px; margin: 2em auto; padding: 0 1em; }
h1 { color: ${hex(SsTokens.TEXT_PRIMARY)}; font-size: 22px; }
table { border-collapse: collapse; margin: 1em 0; background: ${hex(SsTokens.SURFACE)}; }
th, td { border: 1px solid ${hex(SsTokens.RAISED)}; padding: 6px 10px; text-align: left; }
th { color: ${hex(SsTokens.TEXT_SECONDARY)}; font-weight: normal; }
.meta { color: ${hex(SsTokens.TEXT_SECONDARY)}; font-size: 13px; }
svg text { fill: ${hex(SsTokens.TEXT_SECONDARY)}; font-size: 11px; }
</style>
</head>
<body>
<h1>${esc(title)}</h1>
$pairLines
$claimLine
<table><tr><th>state</th><th>launches</th><th>median</th><th>IQR</th><th>min–max</th><th>compiled</th><th>compile time</th></tr>
$rows</table>
$fastestLine
${surveyChartSvg(run)}
$restoredLine
<p class="meta">${esc(m.date)} · ${esc(m.protocol)} · ${esc(m.model)}, Android ${esc(m.release)} (SDK ${m.sdk}) · thermal ${m.thermal?.toString() ?: "unavailable"}</p>
</body>
</html>
"""
    }

    /**
     * Every sample as a dot: x is launch order, y is milliseconds, one colour per state,
     * with a dashed median line per state.
     */
    private fun surveyChartSvg(run: SurveyRun): String {
        if (run.samples.isEmpty()) return "<p>No timed launches.</p>"
        val width = 720
        val height = 300
        val padLeft = 52
        val pad = 16
        val min = run.samples.minOf { it.sample.totalMs }.toDouble()
        val max = run.samples.maxOf { it.sample.totalMs }.toDouble()
        val span = (max - min).takeIf { it > 0 } ?: 1.0
        val n = run.samples.size
        fun x(i: Int): Double =
            if (n == 1) padLeft + (width - padLeft - pad) / 2.0
            else padLeft + i * (width - padLeft - pad).toDouble() / (n - 1)
        fun y(ms: Long): Double = pad + (1 - (ms - min) / span) * (height - 2 * pad)
        val palette = listOf(
            SsTokens.ACCENT, SsTokens.GLOW_TAILNET, SsTokens.WARN_PILL_TEXT,
            SsTokens.GLOW_TRUST, SsTokens.OK_PILL_TEXT,
        )
        val colors = run.states.mapIndexed { i, state -> state.state to hex(palette[i % palette.size]) }.toMap()
        val dots = run.samples.mapIndexed { i, s ->
            val fill = colors[s.state] ?: hex(SsTokens.TEXT_SECONDARY)
            """<circle cx="%.1f" cy="%.1f" r="4" fill="$fill"><title>${esc(s.state)} launch ${i + 1}: ${s.sample.totalMs} ms</title></circle>""".format(x(i), y(s.sample.totalMs))
        }.joinToString("\n")
        val medians = run.states.mapNotNull { state ->
            val times = run.samples.filter { it.state == state.state }.map { it.sample.totalMs }
            if (times.isEmpty()) return@mapNotNull null
            val medianY = y(BenchStats.median(times).roundToLong())
            val stroke = colors[state.state] ?: hex(SsTokens.TEXT_SECONDARY)
            """<line x1="$padLeft" y1="%.1f" x2="${width - pad}" y2="%.1f" stroke="$stroke" stroke-dasharray="6 4" stroke-width="1.5"><title>${esc(state.state)} median ${BenchStats.median(times).roundToLong()} ms</title></line>""".format(medianY, medianY)
        }.joinToString("\n")
        val lo = min.roundToLong()
        val hi = max.roundToLong()
        return """<svg width="$width" height="$height" role="img" aria-label="Launch times in milliseconds by launch order">
<text x="4" y="${y(hi) + 4}">$hi ms</text>
<text x="4" y="${y(lo) + 4}">$lo ms</text>
<text x="$padLeft" y="${height - 2}">launch order</text>
$medians
$dots
</svg>"""
    }

    private fun esc(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /**
     * Every sample as a dot: x is launch order, y is milliseconds, one colour per state,
     * with a dashed median line per state.
     */
    private fun chartSvg(run: CompareRun, a: String, b: String): String {
        if (run.samples.isEmpty()) return "<p>No timed launches.</p>"
        val width = 720
        val height = 300
        val padLeft = 52
        val pad = 16
        val min = run.samples.minOf { it.sample.totalMs }.toDouble()
        val max = run.samples.maxOf { it.sample.totalMs }.toDouble()
        val span = (max - min).takeIf { it > 0 } ?: 1.0
        val n = run.samples.size
        fun x(i: Int): Double =
            if (n == 1) padLeft + (width - padLeft - pad) / 2.0
            else padLeft + i * (width - padLeft - pad).toDouble() / (n - 1)
        fun y(ms: Long): Double = pad + (1 - (ms - min) / span) * (height - 2 * pad)
        val colors = mapOf(a to hex(SsTokens.ACCENT), b to hex(SsTokens.GLOW_TAILNET))
        val dots = run.samples.mapIndexed { i, s ->
            val fill = colors[s.state] ?: hex(SsTokens.TEXT_SECONDARY)
            """<circle cx="%.1f" cy="%.1f" r="4" fill="$fill"><title>${esc(s.state)} launch ${i + 1}: ${s.sample.totalMs} ms</title></circle>""".format(x(i), y(s.sample.totalMs))
        }.joinToString("\n")
        val medians = run.samples.map { it.state }.distinct().mapNotNull { state ->
            val times = run.samples.filter { it.state == state }.map { it.sample.totalMs }
            if (times.isEmpty()) return@mapNotNull null
            val medianY = y(BenchStats.median(times).roundToLong())
            val stroke = colors[state] ?: hex(SsTokens.TEXT_SECONDARY)
            """<line x1="$padLeft" y1="%.1f" x2="${width - pad}" y2="%.1f" stroke="$stroke" stroke-dasharray="6 4" stroke-width="1.5"><title>${esc(state)} median ${BenchStats.median(times).roundToLong()} ms</title></line>""".format(medianY, medianY)
        }.joinToString("\n")
        val lo = min.roundToLong()
        val hi = max.roundToLong()
        return """<svg width="$width" height="$height" role="img" aria-label="Launch times in milliseconds by launch order">
<text x="4" y="${y(hi) + 4}">$hi ms</text>
<text x="4" y="${y(lo) + 4}">$lo ms</text>
<text x="$padLeft" y="${height - 2}">launch order</text>
$medians
$dots
</svg>"""
    }
}
