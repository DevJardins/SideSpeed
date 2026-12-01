package io.github.devjardins.sidespeed.lab

import java.io.File
import java.util.concurrent.TimeUnit

private const val RECORD_WIDTH = "1280x720"
private const val RECORD_BIT_RATE = "6000000"
private const val RECORD_TIME_LIMIT = "12"
private const val SCENE_THRESHOLD = "0.003"
private const val MAC_ARIAL = "/System/Library/Fonts/Supplemental/Arial.ttf"

/**
 * The `video` protocol, kept separate from every timed run: `screenrecord` adds
 * CPU load, so [Protocols.compare] must never call it. Recording compiles a state,
 * films one launch, and the caller restores the original filter in a `finally`.
 */
class Video(private val adb: Adb, private val ffmpeg: String = "/opt/homebrew/bin/ffmpeg") {

    /**
     * Films one launch in [state] on the device and pulls it to `<localDir>/<state>.mp4`.
     * [state] passes [requireSafe] first; anything else throws before anything runs.
     */
    fun record(app: LabApp, state: String, localDir: java.io.File): java.io.File {
        requireSafe(state)
        val remote = "/sdcard/sslab-$state.mp4"
        requireSafe(remote)
        localDir.mkdirs()
        val local = File(localDir, "$state.mp4")
        val process = adb.startShell(
            "screenrecord",
            "--size", RECORD_WIDTH,
            "--bit-rate", RECORD_BIT_RATE,
            "--time-limit", RECORD_TIME_LIMIT,
            remote,
        )
        try {
            Thread.sleep(1_000)
            val activity = resolveActivity(adb, app)
                ?: throw IllegalStateException("Couldn't resolve a launch activity for ${app.pkg}.")
            val component = if ('/' in activity) activity else "${app.pkg}/$activity"
            adb.shell("am", "force-stop", app.pkg)
            adb.shell("am", "start", "-W", "-S", "-n", component)
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("screenrecord did not finish for $state.")
            }
            if (adb.host("pull", remote, local.absolutePath).exit != 0) {
                throw IllegalStateException("Couldn't pull the $state recording.")
            }
        } finally {
            try {
                adb.shell("rm", remote)
            } catch (_: Exception) {
            }
        }
        return local
    }

    /**
     * Seconds from the first frame change to the start of the last stretch of at
     * least a second with no change (ffmpeg `select='gt(scene,…)',showinfo`
     * timestamps); null when the picture never settles.
     */
    fun visuallyCompleteSec(video: java.io.File): Double? {
        val process = ProcessBuilder(
            ffmpeg, "-hide_banner",
            "-i", video.absolutePath,
            "-vf", "select='gt(scene,$SCENE_THRESHOLD)',showinfo",
            "-f", "null", "-",
        ).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        process.waitFor(120, TimeUnit.SECONDS)
        val changes = Regex("pts_time:([0-9.]+)").findAll(out)
            .map { it.groupValues[1].toDouble() }.toList()
        val duration = Regex("Duration: (\\d+):(\\d+):([0-9.]+)").find(out)?.let {
            it.groupValues[1].toLong() * 3_600 + it.groupValues[2].toLong() * 60 + it.groupValues[3].toDouble()
        } ?: return null
        return visuallyCompleteFromTimestamps(changes, videoEndSec = duration)
    }

    /** The ffmpeg command for [sideBySide], as a list: never a shell string. */
    fun sideBySideArgs(a: java.io.File, labelA: String, b: java.io.File, labelB: String, out: java.io.File): List<String> {
        requireSafe(labelA)
        requireSafe(labelB)
        val filter = "[0:v][1:v]hstack=inputs=2," +
            "drawtext=text='$labelA':fontfile=$MAC_ARIAL:fontsize=28:fontcolor=white:x=10:y=10," +
            "drawtext=text='$labelB':fontfile=$MAC_ARIAL:fontsize=28:fontcolor=white:x=w/2+10:y=10," +
            "drawtext=text='%{pts\\:hms}':fontfile=$MAC_ARIAL:fontsize=24:fontcolor=white:x=w-tw-10:y=10"
        return listOf(ffmpeg, "-y", "-i", a.absolutePath, "-i", b.absolutePath, "-filter_complex", filter, out.absolutePath)
    }

    /** Stacks [a] and [b] side by side with state labels and a running timer. */
    fun sideBySide(a: java.io.File, labelA: String, b: java.io.File, labelB: String, out: java.io.File) {
        val process = ProcessBuilder(sideBySideArgs(a, labelA, b, labelB, out)).start()
        if (!process.waitFor(300, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw IllegalStateException("ffmpeg could not stack ${a.name} and ${b.name}.")
        }
    }
}

/**
 * Seconds from the first change to the start of the last stretch of at least
 * [stableSec] with no change that lasts to [videoEndSec]; null when no such
 * stretch exists (the picture is still changing at the end).
 */
fun visuallyCompleteFromTimestamps(
    changeTimesSec: List<Double>,
    stableSec: Double = 1.0,
    videoEndSec: Double,
): Double? {
    if (changeTimesSec.isEmpty()) return null
    val sorted = changeTimesSec.sorted()
    val last = sorted.last()
    if (videoEndSec - last < stableSec) return null
    return last - sorted.first()
}
