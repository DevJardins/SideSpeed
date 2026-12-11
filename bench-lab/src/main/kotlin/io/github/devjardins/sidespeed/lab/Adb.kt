package io.github.devjardins.sidespeed.lab

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Result of one finished `adb` process: exit code with captured standard output and error. */
data class AdbResult(val exit: Int, val out: String, val err: String)

/** Thrown when a value bound for `adb shell` fails validation. The command never runs. */
class UnsafeArgument(val value: String) : IllegalArgumentException("Refused unsafe argument: $value")

/**
 * Values passed to `adb shell` are joined into a device shell line, so anything from
 * outside (package, activity, mode, file name) must match this: letters, digits and a
 * small safe set. `~` is allowed but never first (Android 11+ `/data/app/~~…` paths).
 * No spaces, `$`, quotes, `;`, `&` or `|`.
 */
private val SAFE_ARG = Regex("^[A-Za-z0-9_.:/=+-][A-Za-z0-9_.:/=+~-]*$")

fun requireSafe(arg: String): String {
    if (!SAFE_ARG.matches(arg)) throw UnsafeArgument(arg)
    return arg
}

/** Runs `adb` commands against one device. Every argument is validated by [requireSafe] first. */
interface Adb {
    /** `adb -s <serial> shell <args>`; every arg passes requireSafe first. */
    fun shell(vararg args: String, timeoutMs: Long = 120_000): AdbResult

    /** Host-side adb command (`reboot`, `wait-for-device`, `connect <addr>`). */
    fun host(vararg args: String, timeoutMs: Long = 120_000): AdbResult

    /**
     * `adb -s <serial> pull <remote> <local>`. Only the device path passes [requireSafe]:
     * the local path goes to `ProcessBuilder` argv directly, never a device shell, so
     * spaces (e.g. `/Users/Jane Doe/...`) and Windows separators are fine.
     */
    fun pull(remote: String, local: String, timeoutMs: Long = 120_000): AdbResult

    /** Starts `adb -s <serial> shell <args>` without waiting (screenrecord, perfetto). */
    fun startShell(vararg args: String): Process
}

private val UNTARGETED_HOST_COMMANDS = setOf("connect", "disconnect")

/** [Adb] backed by the real `adb` binary. */
class ProcessAdb(private val adbPath: String, private val serial: String) : Adb {

    override fun shell(vararg args: String, timeoutMs: Long): AdbResult {
        requireSafe(serial)
        args.forEach(::requireSafe)
        return runCommand(listOf(adbPath, "-s", serial, "shell") + args, timeoutMs)
    }

    override fun host(vararg args: String, timeoutMs: Long): AdbResult {
        args.forEach(::requireSafe)
        // connect/disconnect take the address as their argument; every other host
        // command (reboot, wait-for-device) must name the device, or adb picks
        // whichever one is attached, or refuses when several are.
        val target = if (args.firstOrNull() in UNTARGETED_HOST_COMMANDS) emptyList() else listOf("-s", requireSafe(serial))
        return runCommand(listOf(adbPath) + target + args, timeoutMs)
    }

    override fun pull(remote: String, local: String, timeoutMs: Long): AdbResult {
        requireSafe(serial)
        requireSafe(remote)
        return runCommand(listOf(adbPath, "-s", serial, "pull", remote, local), timeoutMs)
    }

    override fun startShell(vararg args: String): Process {
        requireSafe(serial)
        args.forEach(::requireSafe)
        return ProcessBuilder(listOf(adbPath, "-s", serial, "shell") + args).start()
    }

    private fun runCommand(cmd: List<String>, timeoutMs: Long): AdbResult {
        val process = ProcessBuilder(cmd).start()
        process.outputStream.close()
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val readers = listOf(
            thread { process.inputStream.copyTo(out) },
            thread { process.errorStream.copyTo(err) },
        )
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        readers.forEach { it.join(5_000) }
        if (!finished) {
            process.destroyForcibly()
            throw IllegalStateException("adb timed out after ${timeoutMs}ms: ${cmd.drop(1).joinToString(" ")}")
        }
        return AdbResult(process.exitValue(), out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }
}

/** Locates the `adb` binary: `$ANDROID_HOME/platform-tools/adb`, else `adb` on PATH. */
fun findAdb(env: Map<String, String> = System.getenv()): String {
    val home = env["ANDROID_HOME"]
    return if (home.isNullOrBlank()) "adb" else "$home/platform-tools/adb"
}
