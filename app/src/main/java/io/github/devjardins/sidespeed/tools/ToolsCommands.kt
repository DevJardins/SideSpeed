package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.adb.AdbConnectionLost
import io.github.devjardins.sidespeed.adb.CommandRunner
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.helper.CommandAllowlist
import io.github.devjardins.sidespeed.helper.HelperProtocol
import io.github.devjardins.sidespeed.helper.TrustedBssids
import io.github.devjardins.sidespeed.launch.LaunchLog
import io.github.devjardins.sidespeed.launch.LaunchTuple

sealed interface ToolResult<out T> {
    data class Ok<T>(val value: T) : ToolResult<T>
    data object HelperDown : ToolResult<Nothing>
    data object HelperOutdated : ToolResult<Nothing>
    /** The helper refused the command (exit 126: outside its allowlist). Not a stale helper. */
    data object Refused : ToolResult<Nothing>
    data class Failed(val message: String) : ToolResult<Nothing>
}

enum class AnimationKey(val key: String) {
    WINDOW("window_animation_scale"),
    TRANSITION("transition_animation_scale"),
    ANIMATOR("animator_duration_scale"),
}

/**
 * Typed wrapper over the shell-uid helper for the Tools screen. Every call checks [helperUp] first
 * (helper not running → [ToolResult.HelperDown]) and maps exit 126 (`EXIT_REFUSED`, the allowlist
 * refusal) to [ToolResult.Refused]. [ToolResult.HelperOutdated] stays for a genuinely stale helper
 * (old helper binary that predates the command); refusal alone never means "restart the helper".
 */
class ToolsCommands(
    private val runner: CommandRunner,
    private val helperUp: suspend () -> Boolean,
) : HomeCommands, ExtrasDisableCommands, RebootRecoveryCommands {
    suspend fun trimCaches(targetFreeBytes: Long): ToolResult<Unit> =
        run("pm trim-caches $targetFreeBytes").map { }

    /** A `settings get` answer of "null" (unset key) maps to [ToolResult.Ok] with null. */
    suspend fun getAnimationScale(key: AnimationKey): ToolResult<String?> =
        run("settings get global ${key.key}").map { lines ->
            lines.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() || it == "null" }
        }

    suspend fun putAnimationScale(key: AnimationKey, value: String): ToolResult<Unit> =
        run("settings put global ${key.key} $value").map { }

    /** Resets the app's compiled code (`pm compile -m verify -f`), before a launch-time measurement. */
    suspend fun resetCompiled(pkg: String): ToolResult<Unit> =
        run("pm compile -m verify -f $pkg").map { }

    /** Parses `TotalTime: N` from `am start -W`; `Error:` lines, non-cold `LaunchState`, or no TotalTime → [ToolResult.Failed]. */
    suspend fun launchTimeMs(pkg: String, cls: String): ToolResult<Long> =
        when (val result = run("launch-time $pkg $cls")) {
            is ToolResult.Ok -> {
                result.value.firstOrNull { it.startsWith("Error") }?.let { return ToolResult.Failed(it) }
                val launchState = result.value.firstNotNullOfOrNull {
                    LAUNCH_STATE.find(it)?.groupValues?.get(1)
                }
                if (launchState != null && !launchState.equals("COLD", ignoreCase = true)) {
                    return ToolResult.Failed("non-cold launch: $launchState")
                }
                val ms = result.value.firstNotNullOfOrNull {
                    TOTAL_TIME.find(it)?.groupValues?.get(1)?.toLongOrNull()
                }
                if (ms == null) ToolResult.Failed("no TotalTime in output") else ToolResult.Ok(ms)
            }
            is ToolResult.HelperDown -> ToolResult.HelperDown
            is ToolResult.HelperOutdated -> ToolResult.HelperOutdated
            is ToolResult.Refused -> ToolResult.Refused
            is ToolResult.Failed -> result
        }

    suspend fun forceStop(pkg: String): ToolResult<Unit> = run("force-stop $pkg").map { }

    suspend fun bringBack(): ToolResult<Unit> = run("bring-back").map { }

    override suspend fun setHome(pkg: String, cls: String): ToolResult<Unit> =
        run("set-home $pkg $cls").map { }

    /** The HOME role holder package (first non-blank line, validated), or null when unset/invalid. */
    override suspend fun homeRoleHolder(): ToolResult<String?> =
        run("home-role").map { lines ->
            lines.firstOrNull { it.isNotBlank() }?.let { PackageName.parse(it)?.value }
        }

    override suspend fun enablePackage(pkg: String): ToolResult<Unit> =
        run("pm enable $pkg").map { }

    override suspend fun disablePackage(pkg: String): ToolResult<Unit> =
        run("pm disable-user --user 0 $pkg").map { }

    /** Packages disabled for user 0, parsed from `pm list packages -d --user 0` (`package:<pkg>` lines). */
    override suspend fun disabledPackages(): ToolResult<Set<String>> =
        run("pm list packages -d --user 0").map { lines ->
            lines.mapNotNull { line ->
                line.trim().removePrefix("package:").takeIf { it != line.trim() && it.isNotEmpty() }
            }.toSet()
        }

    override suspend fun grantRebootRecovery(): ToolResult<Unit> =
        run(CommandAllowlist.GRANT_REBOOT_RECOVERY).map { }

    override suspend fun revokeSecureSettings(): ToolResult<Unit> =
        run(CommandAllowlist.REVOKE_SECURE_SETTINGS).map { }

    override suspend fun revokeRebootRecovery(): ToolResult<Unit> =
        run(CommandAllowlist.REVOKE_REBOOT_RECOVERY).map { }

    override suspend fun adbTrustedNetworks(): ToolResult<List<String>> =
        run(CommandAllowlist.ADB_TRUSTED_NETWORKS).map { lines ->
            lines.mapNotNull { TrustedBssids.normalizeBssid(it.trim()) }
        }

    /** Validated launch tuples from `launch-log <sinceSec>`; unparsable lines are dropped. */
    suspend fun launchLog(sinceSec: Long): ToolResult<List<LaunchTuple>> =
        run("launch-log $sinceSec").map { lines ->
            lines.mapNotNull { LaunchLog.parseTuple(it) }
        }

    /** Grants the app its own log-reading permission, for the launch-time backup path. */
    suspend fun grantReadLogs(): ToolResult<Unit> =
        run(CommandAllowlist.GRANT_READ_LOGS).map { }

    /** Removes the app's log-reading permission again after the person stops reading. */
    suspend fun revokeReadLogs(): ToolResult<Unit> =
        run(CommandAllowlist.REVOKE_READ_LOGS).map { }

    private fun <T, R> ToolResult<T>.map(f: (T) -> R): ToolResult<R> = when (this) {
        is ToolResult.Ok -> ToolResult.Ok(f(value))
        is ToolResult.HelperDown -> this
        is ToolResult.HelperOutdated -> this
        is ToolResult.Refused -> this
        is ToolResult.Failed -> this
    }

    private suspend fun run(command: String): ToolResult<List<String>> {
        if (!helperUp()) return ToolResult.HelperDown
        val lines = mutableListOf<String>()
        var exit: Int? = null
        try {
            runner.shell(command).collect { event ->
                when (event) {
                    is ShellEvent.Line -> lines += event.text
                    is ShellEvent.Exit -> exit = event.code
                }
            }
        } catch (_: AdbConnectionLost) {
            return ToolResult.HelperDown
        }
        return when (exit) {
            HelperProtocol.EXIT_REFUSED -> ToolResult.Refused
            0 -> ToolResult.Ok(lines)
            else -> ToolResult.Failed(lines.lastOrNull()?.trim().orEmpty().ifEmpty { "exit $exit" })
        }
    }

    private companion object {
        val TOTAL_TIME = Regex("TotalTime: (\\d+)")
        val LAUNCH_STATE = Regex("""\bLaunchState:\s*(\S+)""")
    }
}
