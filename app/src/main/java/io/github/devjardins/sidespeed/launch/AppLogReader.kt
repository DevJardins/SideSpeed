package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.helper.CommandAllowlist
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Reads launch times from the system log inside the app process, for when the helper is down.
 * The app holds `android.permission.READ_LOGS` only after the helper grants it; [permitted]
 * also covers the person's opt-out and, on API 33+, their one-time consent from the row.
 * [exec] runs the fixed [CommandAllowlist.launchLogArgv] and returns its stdout lines, or
 * null when the read failed. [read] returns null unless [permitted].
 */
class AppLogReader(
    private val exec: (List<String>) -> List<String>?,
    private val permitted: () -> Boolean,
) {
    fun read(sinceSec: Long): List<LaunchTuple>? {
        if (!permitted()) return null
        return exec(CommandAllowlist.launchLogArgv(sinceSec))?.let(LaunchLog::parse)
    }
}

/** Stdout cap for the in-app log read, mirroring the helper's `launch-log` cap. */
internal const val APP_LOG_MAX_BYTES = 1 * 1024 * 1024

/** Deadline for the in-app log read, mirroring the helper's `launch-log` deadline. */
internal const val APP_LOG_TIMEOUT_MS = 5_000L

/**
 * Runs the fixed logcat argv from the app process and returns its stdout lines, or
 * null when the read failed. stderr joins stdout (the parser ignores anything that is
 * not a launch line); a hang or non-zero exit fails closed with null.
 */
internal fun runLaunchLogcat(argv: List<String>): List<String>? {
    val process = try {
        ProcessBuilder(argv).redirectErrorStream(true).start()
    } catch (_: Exception) {
        return null
    }
    val lines = mutableListOf<String>()
    var bytes = 0
    val pump = thread(isDaemon = true, name = "launch-log-pump") {
        try {
            process.inputStream.bufferedReader().useLines { seq ->
                seq.forEach { line ->
                    if (bytes < APP_LOG_MAX_BYTES) {
                        synchronized(lines) { lines += line }
                        bytes += line.length + 1
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }
    return try {
        process.outputStream.close()
        if (!process.waitFor(APP_LOG_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            pump.join(2_000)
            return null
        }
        pump.join(2_000)
        if (process.exitValue() != 0) null else synchronized(lines) { lines.toList() }
    } catch (_: Exception) {
        process.destroyForcibly()
        null
    }
}
