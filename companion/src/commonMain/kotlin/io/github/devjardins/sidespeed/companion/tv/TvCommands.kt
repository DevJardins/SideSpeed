package io.github.devjardins.sidespeed.companion.tv

import io.github.devjardins.sidespeed.helper.HelperLaunch
import io.github.devjardins.sidespeed.helper.HelperProtocol
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.launch.LaunchLog
import io.github.devjardins.sidespeed.launch.LaunchTuple
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.sources.AssetGlob
import io.github.devjardins.sidespeed.sources.SourceUrl
import io.github.devjardins.sidespeed.sources.SourceUrlResult

/** Parsed output from `adb shell content call --uri .../status/now`. */
sealed interface ContentCallResult {
    /** [job] is the started remote job's topic (RemoteWire.KEY_JOB), or null when no job started. */
    data class Ok(val queued: Int, val reqSeq: Long, val job: String? = null) : ContentCallResult
    data class Error(val error: String?, val reqSeq: Long = 0L) : ContentCallResult
    data object Unsupported : ContentCallResult
}

/** Installed package metadata extracted from `dumpsys package <pkg>`. */
data class InstalledPackageInfo(
    val versionCode: Long,
    val versionName: String?,
    val installerPackage: String?,
    val isSystem: Boolean,
) {
    val isStoreInstalled: Boolean get() = installerPackage in PackageNames.STORE_INSTALLERS
}

/**
 * The only shell commands the companion ever sends to a TV. The TV trusts the companion's key, so nothing
 * else is built from outside input. Parameters are validated explicitly (pid, checked hex, or [PackageNames.isValid]).
 */
object TvCommands {
    private val HEX = Regex("^[0-9a-f]+$")
    const val STATUS_BASE = "content://io.github.devjardins.sidespeed.status"
    const val STATUS_URI = "$STATUS_BASE/now"

    /** Fixed reads of the TV's remote topics; parsed by the companion's remote models. */
    const val QUERY_CHECKUP = "content query --uri $STATUS_BASE/checkup"
    const val QUERY_HEALTH = "content query --uri $STATUS_BASE/health"
    const val QUERY_JOBS = "content query --uri $STATUS_BASE/jobs"
    const val QUERY_SPACE = "content query --uri $STATUS_BASE/space"
    const val QUERY_ANIMATIONS = "content query --uri $STATUS_BASE/animations"
    const val QUERY_HOME = "content query --uri $STATUS_BASE/home"
    const val QUERY_EXTRAS = "content query --uri $STATUS_BASE/extras"
    const val QUERY_RECOVERY = "content query --uri $STATUS_BASE/recovery"
    const val QUERY_APPS = "content query --uri $STATUS_BASE/apps"
    const val QUERY_HISTORY = "content query --uri $STATUS_BASE/history"
    const val QUERY_ABOUT = "content query --uri $STATUS_BASE/about"

    /**
     * Reads the Extras topic. Without a variant this is the fixed default view; with one it reads
     * `/extras?variant=<id>`, single-quoted because `?` is a shell glob metacharacter.
     */
    fun queryExtras(variant: String? = null): String {
        if (variant == null) return QUERY_EXTRAS
        require(RemoteWire.isValidExtrasVariant(variant)) { "unknown extras variant: $variant" }
        return "content query --uri '$STATUS_BASE/extras?${RemoteWire.QUERY_PARAM_VARIANT}=$variant'"
    }

    /**
     * Reads one app's row. The package is single-quoted with the URI: `?` is a shell glob
     * metacharacter, like the Extras variant read.
     */
    fun queryApp(pkg: String): String {
        requirePackage(pkg)
        return "content query --uri '$STATUS_BASE/app?${RemoteWire.QUERY_PARAM_PKG}=$pkg'"
    }

    /** Reads one app's History. `?` is quoted because it is a shell glob metacharacter. */
    fun queryOps(pkg: String): String {
        requirePackage(pkg)
        return "content query --uri '$STATUS_BASE/ops?${RemoteWire.QUERY_PARAM_PKG}=$pkg'"
    }

    /** Reads the Storage list. No parameters. */
    const val QUERY_STORAGE = "content query --uri $STATUS_BASE/storage"

    /** Reads one app's compile state again. The package is the `--arg`. */
    fun callStateRefresh(pkg: String): String {
        requirePackage(pkg)
        return "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_STATE_REFRESH} --arg $pkg"
    }

    /** Clears one app's History. The package is the `--arg`. */
    fun callOpsClear(pkg: String): String {
        requirePackage(pkg)
        return "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_OPS_CLEAR} --arg $pkg"
    }

    /** Starts a Check-up refresh on the TV; the job is then polled through [QUERY_JOBS]. */
    const val CALL_CHECKUP_REFRESH = "content call --uri $STATUS_URI --method checkup_refresh"

    /** Starts Fix all on the TV; the job is then polled through [QUERY_JOBS]. */
    const val CALL_CHECKUP_FIX_ALL = "content call --uri $STATUS_URI --method checkup_fix_all"

    /**
     * Starts one Check-up fix on the TV. Only fixes the current check-up shows a button for are
     * accepted; the two `open_*` fixes navigate on the TV itself and are refused here.
     */
    fun callCheckupFix(fix: String): String {
        require(fix in RemoteWire.RUNNABLE_FIXES) { "fix is not runnable from here: $fix" }
        return "content call --uri $STATUS_URI --method checkup_fix --arg $fix"
    }

    private object Tokens {
        const val CMD_PM_PATH_PREFIX = "pm path "
        const val CMD_DUMPSYS_PACKAGE_PREFIX = "dumpsys package "
        const val BUNDLE_PREFIX = "Bundle[{"
        const val BUNDLE_SUFFIX = "}]"
        const val RESULT_NULL = "Result: null"
        const val ARG_PACKAGE = "--pkg"
        const val UNSUPPORTED_OP = "UnsupportedOperationException"
    }

    private val NO_RESULT_PATTERN = Regex("""^No\s+result\s+found\.$""")
    private val PACKAGE_HEADER_PATTERN = Regex("""^\s*Package\s+\[""")
    private val PACKAGES_SECTION_PATTERN = Regex("""^\s*Packages:\s*$""")
    private val HIDDEN_SYSTEM_PATTERN = Regex("""^\s*Hidden\s+system\s+packages:""")
    private val VERSION_CODE_PATTERN = Regex("""\bversionCode=(\d+)\b""")
    private val VERSION_NAME_PATTERN = Regex("""\bversionName=(\S+)""")
    private val FLAGS_PATTERN = Regex("""\b(?:pkgFlags|flags)=\[\s*([^\]]*)\]""")
    private val INSTALLER_PATTERN = Regex("""^(?:installerPackageName|installingPackageName|initiatingPackageName)=(\S+)$""")

    /** Directory on the TV that holds one secret file per companion. Shell-owned, mode 0700. */
    const val IDENTITY_DIR = "/data/local/tmp/.sidespeed-id"

    /**
     * Creates [IDENTITY_DIR] with umask 077 (directory 0700, file 0600), writes [secretHex] to a temp file,
     * then moves it onto this companion's file. Both arguments are checked hex; nothing else is inserted.
     */
    fun writeSecret(companionId: String, secretHex: String): String {
        requireHex(companionId, 16)
        requireHex(secretHex, 64)
        val tmp = "$IDENTITY_DIR/$companionId.tmp"
        val dest = "$IDENTITY_DIR/$companionId"
        return "umask 077 && mkdir -p $IDENTITY_DIR && printf '%s' $secretHex > $tmp && mv -f $tmp $dest"
    }

    /**
     * Prints the hash of this companion's secret file followed by [nonceHex]. Uses `sha256sum` when the TV
     * has it, otherwise `sha1sum`. The answer's length says which one ran.
     */
    fun proveSecret(companionId: String, nonceHex: String): String {
        requireHex(companionId, 16)
        requireHex(nonceHex, 64)
        val file = "$IDENTITY_DIR/$companionId"
        return "if command -v sha256sum >/dev/null 2>&1; then h=sha256sum; else h=sha1sum; fi; " +
            "{ cat $file && printf '%s' $nonceHex; } | \$h"
    }

    /** Removes this companion's secret file. Other companions' files in the directory are left alone. */
    fun forgetSecret(companionId: String): String {
        requireHex(companionId, 16)
        return "rm -f $IDENTITY_DIR/$companionId"
    }

    private fun requireHex(value: String, length: Int) {
        require(value.length == length && HEX.matches(value)) { "expected $length lowercase hex characters" }
    }

    private fun requirePackage(pkg: String) {
        require(PackageNames.isValid(pkg)) { "invalid package name" }
    }

    const val SERIAL = "getprop ro.serialno"
    const val PKG_PATH = "pm path io.github.devjardins.sidespeed"
    const val PIDOF = "pidof sidespeed_helper"

    /** `pid` is an Int, so it can only ever be digits; zero and negatives are refused. */
    fun cmdline(pid: Int): String {
        require(pid > 0) { "pid must be positive" }
        return "cat /proc/$pid/cmdline"
    }

    /**
     * The helper's own startup line for [pid] in its log. Some boxes (the Fire TV Cube) show only the process
     * name in /proc/<pid>/cmdline, so the install a helper runs from is read from here instead.
     */
    fun startupLine(pid: Int): String {
        require(pid > 0) { "pid must be positive" }
        return "grep \"\\[pid $pid\\] startup: uid\" ${HelperProtocol.LOG_FILE}"
    }

    val KILL: String = HelperLaunch.killCommand(SideSpeedPackages.RELEASE)
    val LAUNCH: String = HelperLaunch.command(SideSpeedPackages.RELEASE)

    /** Live compile status for the TV card; parsed by `parseActivityRow` in `TvActivity.kt`. */
    const val STATUS_QUERY = "content query --uri $STATUS_URI"

    // Pre-flight device properties and package state.
    const val PROP_ABILIST = "getprop ro.product.cpu.abilist"
    const val PROP_ABI = "getprop ro.product.cpu.abi"
    const val PROP_DENSITY = "getprop ro.sf.lcd_density"

    /** Fallback when [PROP_DENSITY] is empty (some emulators and boxes leave it unset). */
    const val WM_DENSITY = "wm density"

    private val WM_DENSITY_LINE = Regex("""^(?:(Physical)|Override) density:\s*(\d{1,4})\s*$""")

    /** Parses [WM_DENSITY] output: the override when present, else the physical density; null when unusable. */
    fun parseWmDensity(output: String): Int? {
        var physical: Int? = null
        var override: Int? = null
        for (line in output.lineSequence()) {
            val m = WM_DENSITY_LINE.find(line.trim()) ?: continue
            val dpi = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..2000 } ?: continue
            if (m.groupValues[1].isEmpty()) override = dpi else physical = dpi
        }
        return override ?: physical
    }
    const val PROP_LOCALE = "getprop persist.sys.locale"
    const val PROP_LOCALE_FALLBACK = "getprop ro.product.locale"

    /** Android SDK level for picking one variant out of a multi-variant bundletool `.apks`. */
    const val PROP_SDK = "getprop ro.build.version.sdk"

    /** Parses [PROP_SDK] output; null when missing or malformed. */
    fun parseSdkLevel(output: String): Int? = output.trim().toIntOrNull()?.takeIf { it > 0 }

    const val CALL_OPTIMIZE_NOW = "content call --uri $STATUS_URI --method optimize_now"

    /** Starts a Free up space run now; the job is polled through [QUERY_JOBS]. */
    const val CALL_CLEANUP_NOW = "content call --uri $STATUS_URI --method cleanup_now"

    /** Restores the TV's animation scales; the job is polled through [QUERY_JOBS]. */
    const val CALL_ANIMATIONS_RESTORE = "content call --uri $STATUS_URI --method animations_restore"

    /** Returns the TV to its recorded Home screen; the job is polled through [QUERY_JOBS]. */
    const val CALL_HOME_BACK = "content call --uri $STATUS_URI --method home_back"

    /** Restores everything Turn off extras changed; the job is polled through [QUERY_JOBS]. */
    const val CALL_EXTRAS_RESTORE_ALL = "content call --uri $STATUS_URI --method extras_restore_all"

    /** Turns Auto-start helper on. */
    const val CALL_RECOVERY_ON = "content call --uri $STATUS_URI --method recovery_on"

    /** Turns Auto-start helper off (acknowledges the persisted intent). */
    const val CALL_RECOVERY_OFF = "content call --uri $STATUS_URI --method recovery_off"

    /** Sets the Automatic cleanup threshold; only the exact threshold tokens are accepted. */
    fun callCleanupThreshold(threshold: String): String {
        require(threshold in RemoteWire.CLEANUP_THRESHOLDS) { "unknown cleanup threshold: $threshold" }
        return capped("content call --uri $STATUS_URI --method cleanup_threshold --arg $threshold")
    }

    /** Sets the TV's animation level; only the levels the TV can apply are accepted. */
    fun callAnimationsSet(level: String): String {
        require(level in RemoteWire.SET_ANIMATION_LEVELS) { "animation level is not settable here: $level" }
        return capped("content call --uri $STATUS_URI --method animations_set --arg $level")
    }

    /**
     * Makes `<pkg>/<cls>` the TV's Home screen. The component is single-quoted: the class may hold
     * `$` (nested classes) and the package separator `/` must not be re-split.
     */
    fun callHomeMake(component: String): String {
        require(RemoteWire.isValidHomeComponent(component)) { "invalid home component" }
        return capped("content call --uri $STATUS_URI --method home_make --arg '$component'")
    }

    /**
     * Turns one Extras batch off or on: a nonempty duplicate-free package list (at most
     * [RemoteWire.MAX_EXTRAS_PACKAGES]) plus the list variant it was read from. The batch is
     * single-quoted because `;` separates entries.
     */
    fun callExtrasOff(packages: List<String>, variant: String): String =
        callExtrasBatch(RemoteWire.METHOD_EXTRAS_OFF, packages, variant)

    fun callExtrasOn(packages: List<String>, variant: String): String =
        callExtrasBatch(RemoteWire.METHOD_EXTRAS_ON, packages, variant)

    private fun callExtrasBatch(method: String, packages: List<String>, variant: String): String {
        require(packages.size in 1..RemoteWire.MAX_EXTRAS_PACKAGES) { "extras batch must hold 1-100 packages" }
        require(packages.toSet().size == packages.size) { "extras batch holds a duplicate package" }
        require(packages.all(PackageNames::isValid)) { "invalid package in extras batch" }
        require(RemoteWire.isValidExtrasVariant(variant)) { "unknown extras variant: $variant" }
        return capped(
            "content call --uri $STATUS_URI --method $method " +
                "--arg '${packages.joinToString(";")}' --extra ${RemoteWire.EXTRA_VARIANT}:s:$variant",
        )
    }

    /** Accepts or dismisses the currently shown Extras suggestion folder. */
    fun callExtrasSuggestion(accept: Boolean, folder: String): String {
        require(RemoteWire.isValidExtrasFolder(folder)) { "unknown extras folder: $folder" }
        val prefix = if (accept) RemoteWire.SUGGESTION_ACCEPT_PREFIX else RemoteWire.SUGGESTION_DISMISS_PREFIX
        return capped("content call --uri $STATUS_URI --method extras_suggestion --arg '$prefix$folder'")
    }

    /** Removes every result this TV shared. There is no confirm on the TV; the page confirms. */
    const val CALL_REMOVE_SHARED = "content call --uri $STATUS_URI --method remove_shared"

    /** Ticks or unticks one app's keep box, like the TV's My Apps row. */
    fun callKeepSet(pkg: String, keep: Boolean): String {
        requirePackage(pkg)
        val flag = if (keep) "true" else "false"
        return capped("content call --uri $STATUS_URI --method keep_set --arg $pkg --extra keep:b:$flag")
    }

    /** Reads the Update sources rows; items only, no head row. */
    const val QUERY_SOURCES = "content query --uri $STATUS_BASE/sources"

    /**
     * The first Android (11) whose `content` tool splits a `--extra` binding on every `:` and
     * reads `\` as an escape. Older ones split on the first two colons only and keep the rest as is.
     */
    const val SDK_ESCAPED_BINDINGS = 30

    /**
     * Adds one update source for a package. The URL must already be normalised ([SourceUrl.parse]
     * round-trips it) with no single quote: the whole `key:type:value` token is single-quoted,
     * because `?`, `&`, `*`, `;` and `$` are shell metacharacters on the TV's `sh`.
     * From [SDK_ESCAPED_BINDINGS] ([tvSdk] from [PROP_SDK]) each `:` in the URL is sent as `\:`,
     * so the TV receives the URL unchanged on every Android version.
     */
    fun callSourceAdd(pkg: String, url: String, tvSdk: Int): String {
        requirePackage(pkg)
        val parsed = SourceUrl.parse(url)
        require(parsed is SourceUrlResult.Ok && parsed.url == url) { "source URL is not usable here: $url" }
        require(url.length <= SourceUrl.MAX_LENGTH) { "source URL is too long" }
        require(url.all { it in '!'..'~' }) { "source URL holds an unusable character" }
        require('\'' !in url) { "source URL holds a single quote" }
        require('\\' !in url) { "source URL holds a backslash" }
        val value = if (tvSdk >= SDK_ESCAPED_BINDINGS) url.replace(":", "\\:") else url
        return capped(
            "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_ADD} " +
                "--arg $pkg --extra '${RemoteWire.EXTRA_URL}:s:$value'",
        )
    }

    /**
     * Adds one update source for an app the TV doesn't have yet. The URL rules and quoting
     * match [callSourceAdd]; only the method and the missing package argument differ.
     * [pkg], when given, is the expected package the new source is pinned to, so a
     * release that ships another app is refused later instead of linked.
     */
    fun callSourceAddNew(url: String, tvSdk: Int, pkg: String? = null): String {
        val parsed = SourceUrl.parse(url)
        require(parsed is SourceUrlResult.Ok && parsed.url == url) { "source URL is not usable here: $url" }
        require(url.length <= SourceUrl.MAX_LENGTH) { "source URL is too long" }
        require(url.all { it in '!'..'~' }) { "source URL holds an unusable character" }
        require('\'' !in url) { "source URL holds a single quote" }
        require('\\' !in url) { "source URL holds a backslash" }
        if (pkg != null) requirePackage(pkg)
        val value = if (tvSdk >= SDK_ESCAPED_BINDINGS) url.replace(":", "\\:") else url
        val pkgExtra = if (pkg == null) "" else " --extra ${RemoteWire.EXTRA_PKG}:s:$pkg"
        return capped(
            "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_ADD_NEW} " +
                "--extra '${RemoteWire.EXTRA_URL}:s:$value'$pkgExtra",
        )
    }

    /**
     * Reads one not-installed source's install offer. The id is single-quoted with the URI:
     * `?` is a shell glob metacharacter, like the Extras variant read.
     */
    fun querySourceOffer(id: String): String {
        require(RemoteWire.isValidSourceId(id)) { "invalid source id" }
        return "content query --uri '$STATUS_BASE/${RemoteWire.TOPIC_SOURCE_OFFER}?${RemoteWire.QUERY_PARAM_ID}=$id'"
    }

    /**
     * Links one not-installed source to its newly installed app: the TV pins the installed
     * app's signer set. The package and version code name what the companion just installed.
     */
    fun callSourceLink(id: String, pkg: String, versionCode: Long): String {
        require(RemoteWire.isValidSourceId(id)) { "invalid source id" }
        requirePackage(pkg)
        require(versionCode > 0) { "version code must be positive" }
        return capped(
            "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_LINK} " +
                "--arg $id --extra ${RemoteWire.EXTRA_PKG}:s:$pkg --extra ${RemoteWire.EXTRA_VERSION_CODE}:l:$versionCode",
        )
    }

    /** Stops following one update source; the app stays installed. */
    fun callSourceRemove(id: String): String {
        require(RemoteWire.isValidSourceId(id)) { "invalid source id" }
        return capped("content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_REMOVE} --arg $id")
    }

    /**
     * Sets one source's pre-release switch, file filter and/or auto-update switch;
     * an empty filter clears it. The filter is single-quoted because globs hold `*` and `?`.
     */
    fun callSourceSet(id: String, prerelease: Boolean?, filter: String?, auto: Boolean? = null): String {
        require(RemoteWire.isValidSourceId(id)) { "invalid source id" }
        require(prerelease != null || filter != null || auto != null) { "source_set needs a change" }
        if (filter != null) require(filter.isEmpty() || AssetGlob.isValid(filter)) { "invalid asset filter" }
        val extras = buildList {
            if (prerelease != null) add("${RemoteWire.EXTRA_PRERELEASE}:b:$prerelease")
            if (filter != null) add("'${RemoteWire.EXTRA_FILTER}:s:$filter'")
            if (auto != null) add("${RemoteWire.EXTRA_AUTO}:b:$auto")
        }
        return capped(
            "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_SET} " +
                "--arg $id --extra " + extras.joinToString(" --extra "),
        )
    }

    /** Checks one update source now, or every due source when [id] is null. */
    fun callSourceCheck(id: String? = null): String {
        if (id == null) {
            return capped("content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_CHECK}")
        }
        require(RemoteWire.isValidSourceId(id)) { "invalid source id" }
        return capped("content call --uri $STATUS_URI --method ${RemoteWire.METHOD_SOURCE_CHECK} --arg $id")
    }

    /** Sets the Auto-optimize mode; only the modes the TV offers are accepted. */
    fun callAutoMode(mode: String): String {
        require(mode in RemoteWire.APPS_MODES) { "unknown auto-optimize mode: $mode" }
        return capped("content call --uri $STATUS_URI --method auto_mode --arg $mode")
    }

    /** Sets the Auto-optimize free-space floor; only the floors the TV offers are accepted. */
    fun callCompileFloor(floor: String): String {
        require(floor in RemoteWire.FLOOR_TOKENS) { "unknown free-space floor: $floor" }
        return capped("content call --uri $STATUS_URI --method compile_floor --arg $floor")
    }

    /** Turns learned compile picks on or off; only the switch positions the TV offers are accepted. */
    fun callAutoLearned(on: Boolean): String {
        val arg = if (on) RemoteWire.AUTO_LEARNED_ON else RemoteWire.AUTO_LEARNED_OFF
        return capped("content call --uri $STATUS_URI --method auto_learned --arg $arg")
    }

    /** Sets or clears one app's manual compile-mode override (`auto`, `speed`, or `speed_profile`). */
    fun callAppMode(pkg: String, mode: String): String {
        requirePackage(pkg)
        require(mode in RemoteWire.APP_MODE_CHOICES) { "unknown app mode override: $mode" }
        return capped(
            "content call --uri $STATUS_URI --method ${RemoteWire.METHOD_APP_MODE} " +
                "--arg $pkg --extra ${RemoteWire.EXTRA_MODE}:s:$mode",
        )
    }

    /** Measures one app's launch time now, resetting it first like the TV's Measure now. */
    fun callLaunchMeasure(pkg: String): String {
        requirePackage(pkg)
        return capped("content call --uri $STATUS_URI --method launch_measure --arg $pkg")
    }

    /** Times one app's launch before and after a compile, like the TV's timed Start compile. */
    fun callLaunchCompileTimed(pkg: String, mode: String): String {
        requirePackage(pkg)
        require(mode in RemoteWire.TIMED_MODES) { "timed compile mode is not available here: $mode" }
        return capped(
            "content call --uri $STATUS_URI --method launch_compile_timed " +
                "--arg $pkg --extra ${RemoteWire.EXTRA_MODE}:s:$mode",
        )
    }

    /** Runs the measured speed experiment for the current Home holder. */
    fun callTrySpeed(pkg: String): String {
        requirePackage(pkg)
        return capped("content call --uri $STATUS_URI --method try_speed --arg $pkg")
    }

    /** Sends the stored launch result for one app. */
    fun callShareLaunch(pkg: String): String {
        requirePackage(pkg)
        return capped("content call --uri $STATUS_URI --method share_launch --arg $pkg")
    }

    /** Starts or stops reading launch times, like the TV's About toggle. */
    fun callLaunchReading(on: Boolean): String {
        val arg = if (on) RemoteWire.ARG_ON else RemoteWire.ARG_OFF
        return capped("content call --uri $STATUS_URI --method launch_reading --arg $arg")
    }

    /** Turns the daily launch-time sharing on or off, like the TV's About switch. */
    fun callShareLaunches(on: Boolean): String {
        val arg = if (on) RemoteWire.ARG_ON else RemoteWire.ARG_OFF
        return capped("content call --uri $STATUS_URI --method share_launches --arg $arg")
    }

    /** Every parameterized Tools command fits the TV provider's read cap. */
    private fun capped(command: String): String {
        require(command.length <= RemoteWire.MAX_COMMAND_BYTES) { "command is too long" }
        return command
    }

    private val SESSION_ID = Regex("^[0-9]{1,10}$")

    /** Binds the install session to the package named in the inspected manifest. */
    fun installCreateArgs(pkg: String, sizeBytes: Long, refuseReplace: Boolean = false): Array<String> {
        requirePackage(pkg)
        require(sizeBytes > 0)
        // On Android 9 the parser can set the replacement flag while reading the first option.
        val replaceFlag = if (refuseReplace) "-R" else "-r"
        return arrayOf("install-create", replaceFlag, "-S", sizeBytes.toString(), Tokens.ARG_PACKAGE, pkg)
    }

    /** Arguments for `cmd package install-abandon`, run on a fresh session to drop a half-written install session. */
    fun installAbandonArgs(sessionId: String): Array<String> {
        require(SESSION_ID.matches(sessionId)) { "invalid install session id" }
        return arrayOf("install-abandon", sessionId)
    }

    fun packagePath(pkg: String): String {
        requirePackage(pkg)
        return "${Tokens.CMD_PM_PATH_PREFIX}$pkg"
    }

    fun packageDump(pkg: String): String {
        requirePackage(pkg)
        return "${Tokens.CMD_DUMPSYS_PACKAGE_PREFIX}$pkg"
    }

    fun callCompilePackage(pkg: String, keepOptimized: Boolean): String {
        requirePackage(pkg)
        val keepFlag = if (keepOptimized) "true" else "false"
        return "content call --uri $STATUS_URI --method compile_package --arg $pkg --extra keep:b:$keepFlag"
    }

    fun callResetPackage(pkg: String): String {
        requirePackage(pkg)
        return "content call --uri $STATUS_URI --method reset_package --arg $pkg"
    }

    /**
     * Fixed `logcat` read of the two launch-time tags, mirroring the helper's
     * `launch-log` argv. The TV drops what it already has, so callers read from 0.
     */
    fun launchLog(sinceSec: Long): String {
        require(sinceSec in 0..9_999_999_999L) { "since out of range: $sinceSec" }
        return "logcat -d -b events -v epoch -T $sinceSec.000 " +
            "-s am_proc_start:I wm_activity_launch_time:I am_activity_launch_time:I"
    }

    /** Most launch tuples one `add_launches` call carries; the TV drops what it already has. */
    const val MAX_ADD_LAUNCHES = 50

    /**
     * Fixed `content call` carrying up to [MAX_ADD_LAUNCHES] validated launch tuples
     * (`<epochMs> <pkg> <ms> <0|1>` joined by `;`). Every line must round-trip through
     * [LaunchLog.parseTuple] and carry no single quote (the argument is single-quoted).
     * Callers send the newest cold tuples.
     */
    fun callAddLaunches(tuples: List<LaunchTuple>): String {
        require(tuples.isNotEmpty()) { "no launches to add" }
        val lines = tuples.takeLast(MAX_ADD_LAUNCHES).map(LaunchLog::format)
        require(lines.all(::validLaunchLine)) { "untransmittable launch" }
        return "content call --uri $STATUS_URI --method add_launches --arg '${lines.joinToString(";")}'"
    }

    /** One transmittable line: no single quote (the argument is single-quoted) and parseable back. */
    private fun validLaunchLine(line: String): Boolean =
        !line.contains('\'') && LaunchLog.parseTuple(line) != null

    /** True when a `content query` answered with no rows ("No result found."). */
    fun isNoResult(output: String): Boolean = NO_RESULT_PATTERN.matches(output.trim())

    /** Parses `adb shell content call` stdout; returns null when output is unparseable. */
    fun parseContentCallResult(output: String): ContentCallResult? {
        val trimmed = output.trim()
        if (trimmed.isEmpty()) return null
        if (isProviderMissing(output) ||
            output.contains(Tokens.UNSUPPORTED_OP) ||
            trimmed == Tokens.RESULT_NULL ||
            NO_RESULT_PATTERN.matches(trimmed)
        ) {
            return ContentCallResult.Unsupported
        }
        val start = output.indexOf(Tokens.BUNDLE_PREFIX)
        if (start < 0) return null
        val end = output.indexOf(Tokens.BUNDLE_SUFFIX, start + Tokens.BUNDLE_PREFIX.length)
        if (end < 0) return null
        val body = output.substring(start + Tokens.BUNDLE_PREFIX.length, end)
        val map = LinkedHashMap<String, String>()
        if (body.isNotBlank()) {
            for (pair in body.split(", ")) {
                val cut = pair.indexOf('=')
                if (cut > 0) {
                    map[pair.substring(0, cut).trim()] = pair.substring(cut + 1).trim()
                }
            }
        }
        val ok = map["ok"]?.toBooleanStrictOrNull() ?: return null
        val reqSeq = map["req_seq"]?.toLongOrNull()?.takeIf { it >= 0L } ?: 0L
        if (ok) {
            val queued = map["queued"]?.toIntOrNull()?.takeIf { it >= 0 } ?: 0
            val job = map["job"]?.takeIf { it.isNotEmpty() }
            return ContentCallResult.Ok(queued = queued, reqSeq = reqSeq, job = job)
        }
        val error = map["error"]?.takeIf { it.isNotEmpty() }
        return ContentCallResult.Error(error = error, reqSeq = reqSeq)
    }

    /** Parses the active package block of `dumpsys package <pkg>`; returns null when absent. */
    fun parsePackageDump(output: String): InstalledPackageInfo? {
        if (output.isBlank()) return null
        val lines = output.lines()
        val packagesStart = lines.indexOfFirst { PACKAGES_SECTION_PATTERN.matches(it) }
        val searchFrom = if (packagesStart >= 0) packagesStart + 1 else 0
        var blockStart = -1
        for (i in searchFrom until lines.size) {
            val line = lines[i]
            if (HIDDEN_SYSTEM_PATTERN.matches(line)) break
            // A new top-level section before any Package block: the match would be outside Packages.
            if (line.isNotEmpty() && !line[0].isWhitespace() && line.trim().endsWith(":")) break
            if (PACKAGE_HEADER_PATTERN.containsMatchIn(line)) {
                blockStart = i
                break
            }
        }
        if (blockStart < 0) return null

        var versionCode: Long? = null
        var versionName: String? = null
        var isSystem = false
        val installers = ArrayList<String>()

        for (i in blockStart + 1 until lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (HIDDEN_SYSTEM_PATTERN.matches(line) || PACKAGE_HEADER_PATTERN.containsMatchIn(line)) break
            if (line.isNotEmpty() && !line[0].isWhitespace() && trimmed.endsWith(":")) break

            if (versionCode == null) {
                VERSION_CODE_PATTERN.find(trimmed)?.groupValues?.get(1)?.toLongOrNull()?.let {
                    versionCode = it
                }
            }
            if (versionName == null) {
                if (trimmed.startsWith("versionName=")) {
                    versionName = trimmed.removePrefix("versionName=").trim()
                        .takeIf { it.isNotEmpty() && it != "null" }
                } else {
                    VERSION_NAME_PATTERN.find(trimmed)?.groupValues?.get(1)
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                        ?.let { versionName = it }
                }
            }
            FLAGS_PATTERN.find(trimmed)?.groupValues?.get(1)?.let { flagBody ->
                val tokens = flagBody.trim().split(Regex("\\s+"))
                if ("SYSTEM" in tokens || "UPDATED_SYSTEM_APP" in tokens) {
                    isSystem = true
                }
            }
            INSTALLER_PATTERN.find(trimmed)?.groupValues?.get(1)?.let { candidate ->
                if (candidate != "null" && PackageNames.isValid(candidate)) {
                    installers += candidate
                }
            }
        }

        val resolvedCode = versionCode ?: return null
        val installer = installers.firstOrNull { it in PackageNames.STORE_INSTALLERS }
            ?: installers.firstOrNull()
        return InstalledPackageInfo(
            versionCode = resolvedCode,
            versionName = versionName,
            installerPackage = installer,
            isSystem = isSystem,
        )
    }

    // Add/scan only.
    const val MANUFACTURER = "getprop ro.product.manufacturer"
    const val MODEL = "getprop ro.product.model"
    const val OS_VERSION = "getprop ro.build.version.name"
}
