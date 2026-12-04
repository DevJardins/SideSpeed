package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.theme.SsTokens
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

private const val RECORD_WIDTH = "1280x720"
private const val RECORD_BIT_RATE = "6000000"
private const val RECORD_TIME_LIMIT = "12"
private const val SCENE_THRESHOLD = "0.003"
private const val VIDEO_W = 1280
private const val VIDEO_H = 720
private const val TITLE_H = 96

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
        return visuallyCompleteFromTimestamps(changes, videoEndSec = recordingEndSec(duration))
    }

    /**
     * The ffmpeg command for [sideBySide], as a list: never a shell string. The pinned
     * ffmpeg has no text filter (`drawtext`, `subtitles`), so the state labels ride in
     * above the videos on a rendered title bar instead of burned-in text. [durationSec]
     * caps the looped title stream (`-shortest` does not end it reliably).
     */
    fun sideBySideArgs(
        a: java.io.File,
        labelA: String,
        b: java.io.File,
        labelB: String,
        out: java.io.File,
        durationSec: Double,
    ): List<String> {
        requireSafe(labelA)
        requireSafe(labelB)
        val title = titleBar(labelA, labelB)
        // Each clip ends at its own last change; hold its last frame so the slower app's
        // finish is never cut off.
        val hold = "tpad=stop_mode=clone:stop_duration=%.3f".format(durationSec)
        val filter = "[1:v]scale=$VIDEO_W:$VIDEO_H,$hold[a];[2:v]scale=$VIDEO_W:$VIDEO_H,$hold[b];" +
            "[a][b]hstack=inputs=2[stack];[0:v][stack]vstack"
        return listOf(
            ffmpeg, "-y",
            "-loop", "1", "-i", title.absolutePath,
            "-i", a.absolutePath, "-i", b.absolutePath,
            "-filter_complex", filter, "-t", "%.3f".format(durationSec), out.absolutePath,
        )
    }

    /** Stacks [a] and [b] side by side under a title bar naming each state. */
    fun sideBySide(a: java.io.File, labelA: String, b: java.io.File, labelB: String, out: java.io.File) {
        val durationSec = sideBySideDurationSec(probeDurationSec(a), probeDurationSec(b))
        val process = ProcessBuilder(sideBySideArgs(a, labelA, b, labelB, out, durationSec)).start()
        if (!process.waitFor(300, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw IllegalStateException("ffmpeg could not stack ${a.name} and ${b.name}.")
        }
    }

    private fun probeDurationSec(video: java.io.File): Double {
        val ffprobe = File(ffmpeg).parent?.let { "$it/ffprobe" } ?: "ffprobe"
        val process = ProcessBuilder(ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", video.absolutePath).start()
        val out = process.inputStream.bufferedReader().readText().trim()
        process.waitFor(60, TimeUnit.SECONDS)
        return out.toDoubleOrNull()?.takeIf { it > 0 }
            ?: throw IllegalStateException("ffprobe could not read a duration from ${video.name}.")
    }
}

/**
 * Renders the two state labels into a title bar PNG the width of the stacked videos,
 * in SsTokens colours. The file name carries the labels, which are already [requireSafe]-checked.
 */
internal fun titleBar(labelA: String, labelB: String): java.io.File {
    val width = VIDEO_W * 2
    val image = java.awt.image.BufferedImage(width, TITLE_H, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.color = java.awt.Color(SsTokens.SURFACE.toInt(), true)
    g.fillRect(0, 0, width, TITLE_H)
    g.color = java.awt.Color(SsTokens.ACCENT.toInt(), true)
    g.fillRect(0, TITLE_H - 4, width, 4)
    g.color = java.awt.Color(SsTokens.TEXT_PRIMARY.toInt(), true)
    g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 44)
    val metrics = g.fontMetrics
    val y = (TITLE_H - 4 - metrics.height) / 2 + metrics.ascent
    g.drawString(labelA, 32, y)
    g.drawString(labelB, width - 32 - metrics.stringWidth(labelB), y)
    g.dispose()
    val file = ownerOnlyTempFile("sslab-title-$labelA-vs-$labelB-", ".png")
    javax.imageio.ImageIO.write(image, "png", file)
    // ImageIO may replace the file, which drops the permissions createTempFile set.
    restrictOwnerOnly(file)
    return file
}

/** A temp file only the owner can read or write. POSIX gets `rw-------`; other systems get the JDK default. */
internal fun ownerOnlyTempFile(prefix: String, suffix: String): File {
    val path = if (posixSupported()) {
        Files.createTempFile(
            prefix,
            suffix,
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
        )
    } else {
        Files.createTempFile(prefix, suffix)
    }
    return path.toFile()
}

internal fun restrictOwnerOnly(file: File) {
    if (!posixSupported()) return
    Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
}

private fun posixSupported(): Boolean =
    "posix" in FileSystems.getDefault().supportedFileAttributeViews()

/**
 * Where the recording really ended. `screenrecord` writes frames only when the screen
 * changes, so a file stops at its last change; the recording itself always ran the
 * full time limit ([Video.record] waits for it), with the screen still after that.
 */
internal fun recordingEndSec(fileDurationSec: Double): Double =
    maxOf(fileDurationSec, RECORD_TIME_LIMIT.toDouble())

/** The side-by-side runs until the longer clip ends, plus a second of the settled screens. */
internal fun sideBySideDurationSec(aSec: Double, bSec: Double): Double = maxOf(aSec, bSec) + 1.0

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
