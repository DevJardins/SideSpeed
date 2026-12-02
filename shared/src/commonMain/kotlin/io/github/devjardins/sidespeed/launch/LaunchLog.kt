package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.helper.PackageNames

/**
 * One app launch read from the `events` log: [epochMs] is the launch-time
 * line's time in milliseconds since the Unix epoch, [ms] the time to first
 * frame (1..60_000), and [cold] whether an `am_proc_start` with
 * `next-top-activity` for the same package came at most [LaunchLog.COLD_WINDOW_MS]
 * before it. Nothing from the log leaves the parser except these fields.
 */
data class LaunchTuple(val epochMs: Long, val pkg: String, val ms: Int, val cold: Boolean)

/**
 * Parses two `events`-log tags (`logcat -v epoch -b events`) into [LaunchTuple]s:
 * `am_proc_start` marks cold starts, `wm_activity_launch_time` (and the older
 * `am_activity_launch_time`) carries the time to first frame. Lines are parsed
 * by tag name followed by `": ["`; anything else is ignored, so crafted text
 * from other apps yields no tuple or a correct one, never a wrong package.
 */
object LaunchLog {
    /** Most tuples [parse] keeps; older lines are dropped, newest last. */
    const val MAX_TUPLES = 500

    /** A proc start counts as the launch's cold start only this long before it. */
    const val COLD_WINDOW_MS = 10_000L

    /** The `events`-log tags [parse] reads. */
    val TAGS: List<String> = listOf("am_proc_start", "wm_activity_launch_time", "am_activity_launch_time")

    private const val PROC_START = "am_proc_start"
    private const val NEW_TAG = "wm_activity_launch_time"
    private const val OLD_TAG = "am_activity_launch_time"

    private const val MIN_MS = 1
    private const val MAX_MS = 60_000

    /** Parses [lines] into at most [MAX_TUPLES] tuples (the newest), in line order. */
    fun parse(lines: List<String>): List<LaunchTuple> {
        val coldMarks = mutableListOf<Pair<Long, String>>()
        val launches = mutableListOf<Triple<Long, String, Int>>()
        for (line in lines) {
            val epochMs = epochMsOf(line) ?: continue
            when (tagOf(line)) {
                PROC_START -> procStartOf(line)?.let { coldMarks += epochMs to it }
                NEW_TAG, OLD_TAG -> launchOf(line)?.let { launches += Triple(epochMs, it.first, it.second) }
                else -> Unit
            }
        }
        var mark = 0
        return launches.map { (epochMs, pkg, ms) ->
            while (mark < coldMarks.size && coldMarks[mark].first < epochMs - COLD_WINDOW_MS) mark++
            var cold = false
            var i = mark
            while (i < coldMarks.size && coldMarks[i].first <= epochMs) {
                if (coldMarks[i].second == pkg) {
                    cold = true
                    break
                }
                i++
            }
            LaunchTuple(epochMs, pkg, ms, cold)
        }.takeLast(MAX_TUPLES)
    }

    /** `"<epochMs> <pkg> <ms> <0|1>"`; only [parseTuple] may read it back. */
    fun format(t: LaunchTuple): String = "${t.epochMs} ${t.pkg} ${t.ms} ${if (t.cold) 1 else 0}"

    /** Exact inverse of [format]; null unless every field validates. */
    fun parseTuple(line: String): LaunchTuple? {
        val parts = line.split(' ')
        if (parts.size != 4 || parts.any { it.isEmpty() }) return null
        val epochMs = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val pkg = parts[1].takeIf(PackageNames::isValid) ?: return null
        val ms = parts[2].toLongOrNull()?.takeIf { it in MIN_MS..MAX_MS }?.toInt() ?: return null
        val cold = when (parts[3]) {
            "0" -> false
            "1" -> true
            else -> return null
        }
        return LaunchTuple(epochMs, pkg, ms, cold)
    }

    /** The tag name of the line (`tag: [`), or null. */
    private fun tagOf(line: String): String? {
        for (tag in TAGS) {
            if (line.contains("$tag: [")) return tag
        }
        return null
    }

    /** Milliseconds since the epoch from the line's leading `<seconds>.<fraction>` token. */
    private fun epochMsOf(line: String): Long? {
        val token = line.trimStart().split(' ', limit = 2).firstOrNull()?.takeIf { it.isNotEmpty() }
            ?: return null
        val dot = token.indexOf('.')
        val frac = if (dot < 0) "" else token.substring(dot + 1)
        val secs = (if (dot < 0) token else token.substring(0, dot)).toLongOrNull() ?: return null
        if (secs < 0 || !frac.all { it.isDigit() }) return null
        val millis = (frac + "000").substring(0, 3).toLong()
        return secs * 1000 + millis
    }

    /** Bracket fields of the line's `tag: [...]` section, or null when it never closes. */
    private fun fieldsOf(line: String, tag: String): List<String>? {
        val open = line.indexOf("$tag: [")
        if (open < 0) return null
        val start = open + tag.length + 3
        val close = line.indexOf(']', start)
        if (close < 0) return null
        return line.substring(start, close).split(',')
    }

    /** The package of an `am_proc_start` cold-start marker, or null. */
    private fun procStartOf(line: String): String? {
        val fields = fieldsOf(line, PROC_START) ?: return null
        if (fields.size < 5) return null
        if (fields[4].trim() != "next-top-activity") return null
        return fields[3].trim().takeIf(PackageNames::isValid)
    }

    /** The (package, ms) of a launch-time line, or null. */
    private fun launchOf(line: String): Pair<String, Int>? {
        val tag = tagOf(line) ?: return null
        val fields = fieldsOf(line, tag) ?: return null
        if (fields.size < 4) return null
        val pkg = fields[2].trim().substringBefore('/').takeIf(PackageNames::isValid) ?: return null
        if (!fields[2].contains('/')) return null
        val ms = fields[3].trim().toLongOrNull()?.takeIf { it in MIN_MS..MAX_MS }?.toInt() ?: return null
        return pkg to ms
    }
}
