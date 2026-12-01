package io.github.devjardins.sidespeed.lab

/** One timed `am start -W` launch, as measured on the TV (so ADB delay never counts). */
data class LaunchSample(val totalMs: Long, val waitMs: Long?, val launchState: String?)

/** Frame statistics from one `dumpsys gfxinfo` read. */
data class FrameStats(val totalFrames: Int, val jankyPct: Double, val p50Ms: Int, val p90Ms: Int, val p99Ms: Int)

/** Memory totals from one `dumpsys meminfo` read, in KiB. */
data class MemStats(val pssKb: Long, val rssKb: Long?)

/** Parsers for fixed `adb shell` output. Anything unrecognized yields null, never a throw. */
object Probes {

    private val totalTime = Regex("TotalTime: (\\d+)")
    private val waitTime = Regex("WaitTime: (\\d+)")
    private val launchState = Regex("LaunchState: (\\S+)")
    private val dexoptStatus = Regex("\\[status=([^\\]]+)\\]")
    private val packageHeader = Regex("^\\s*\\[[^\\]]+\\]\\s*$")
    private val thermalStatus = Regex("Thermal Status: (\\d+)")
    private val totalFrames = Regex("Total frames rendered: (\\d+)")
    private val jankyFrames = Regex("Janky frames: \\d+ \\(([\\d.]+)%\\)")
    private val percentile = { name: String -> Regex("$name percentile: (\\d+)ms") }
    private val totalPss = Regex("TOTAL PSS:\\s+(\\d+)")
    private val totalRss = Regex("TOTAL RSS:\\s+(\\d+)")

    /** `am start -W` output (`TotalTime: 515`, `WaitTime: 527`, `LaunchState: COLD`). */
    fun parseAmStart(out: String): LaunchSample? {
        val total = totalTime.find(out)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return LaunchSample(
            totalMs = total,
            waitMs = waitTime.find(out)?.groupValues?.get(1)?.toLongOrNull(),
            launchState = launchState.find(out)?.groupValues?.get(1),
        )
    }

    /** First `[status=<f>]` inside the `[<pkg>]` block of `dumpsys package dexopt`. */
    fun parseDexoptFilter(dump: String, pkg: String): String? {
        var inBlock = false
        for (line in dump.lineSequence()) {
            val trimmed = line.trim()
            if (!inBlock) {
                if (trimmed == "[$pkg]") inBlock = true
                continue
            }
            dexoptStatus.find(line)?.let { return it.groupValues[1] }
            if (packageHeader.matches(line) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) return null
        }
        return null
    }

    /** `dumpsys thermalservice` (`Thermal Status: 0`); null when absent (Fire OS, old Android). */
    fun parseThermalStatus(out: String): Int? =
        thermalStatus.find(out)?.groupValues?.get(1)?.toIntOrNull()

    /** `dumpsys gfxinfo <pkg>` frame counts and percentiles. */
    fun parseGfxinfo(out: String): FrameStats? {
        val frames = totalFrames.find(out)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        fun pct(name: String): Int? = percentile(name).find(out)?.groupValues?.get(1)?.toIntOrNull()
        return FrameStats(
            totalFrames = frames,
            jankyPct = jankyFrames.find(out)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0,
            p50Ms = pct("50th") ?: return null,
            p90Ms = pct("90th") ?: return null,
            p99Ms = pct("99th") ?: return null,
        )
    }

    /** `dumpsys meminfo <pkg>` (`TOTAL PSS:` / `TOTAL RSS:` line). */
    fun parseMeminfo(out: String): MemStats? {
        val pss = totalPss.find(out)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return MemStats(pssKb = pss, rssKb = totalRss.find(out)?.groupValues?.get(1)?.toLongOrNull())
    }

    /** True when any media session reports an actively playing state. */
    fun isPlaying(mediaSessionDump: String): Boolean =
        mediaSessionDump.contains("state=PlaybackState {state=3")

    /** `df -k /data` last line, Available column × 1024. */
    fun parseFreeBytes(dfOut: String): Long? {
        val last = dfOut.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.lastOrNull()
            ?: return null
        val available = last.split(Regex("\\s+")).getOrNull(3)?.toLongOrNull() ?: return null
        return available * 1024L
    }

    /** `getprop sys.boot_completed`: trimmed output is `1`. */
    fun parseBootCompleted(out: String): Boolean = out.trim() == "1"
}
