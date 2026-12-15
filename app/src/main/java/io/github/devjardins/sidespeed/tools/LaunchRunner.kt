package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Runs the device compile with screen updates; provided by the Compile screen. */
typealias UiCompile = suspend (PackageName, CompileMode) -> CompileEvent.Finished

/** Per-package launch state the Compile screen observes: in-flight busy label, sticky error, or a neutral note. */
data class LaunchProgress(val busy: UiText? = null, val error: UiText? = null, val note: UiText? = null)

/** What the Compile screen shows for a package: resolution, stored result, whether a before run is needed. */
data class LaunchPkg(
    val launchable: Boolean,
    val cls: String?,
    val version: PkgVersion?,
    val stored: LaunchResult?,
    val stale: Boolean,
    val needsBefore: Boolean,
)

private val RESTORE_ERROR: UiText = UiText.Res(R.string.compile_launch_restore_error)

/**
 * Owns launch-timing sequences in a container-level scope, so Back, screen or
 * ViewModel teardown, and cancellation never strand an app in `verify`:
 * after `resetCompiled` a [RestorePending] record is persisted and the post-reset
 * restore runs in `try/finally` under [NonCancellable]. The record is cleared
 * only after a successful recompile; a [restorePending] retry runs on app
 * start, the maintenance loop, and helper-up. Single-flight: one sequence at a
 * time; extra starts return null. Never runs from background maintenance. A
 * stored result with no gain hands the app to [onNoGain] only when
 * [autoRevertEnabled] answers true, so an explicit compile is kept by default.
 */
class LaunchRunner(
    private val commands: ToolsCommands,
    private val store: ToolsStore,
    private val prefs: Prefs,
    private val compile: CompileRunner,
    private val scope: CoroutineScope,
    private val awaitEngineIdle: suspend (String) -> Unit,
    /** Suspends until no self-compile is running; awaited before every before-timing. */
    private val awaitSelfIdle: suspend () -> Unit = {},
    private val launchActivityOf: (String) -> String? = { null },
    private val versionOf: (String) -> PkgVersion? = { null },
    private val keepAlive: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val runs: Int = DEFAULT_RUNS,
    private val warmups: Int = DEFAULT_WARMUPS,
    /** Live compile status; the timed/measure recompiles report through the caller's UiCompile. */
    private val status: CompileStatus? = null,
    private val helperUp: suspend () -> Boolean = { true },
    private val labelOf: (String) -> String? = { null },
    /** Called after a stored result shows no gain (slower or no clear difference) and [autoRevertEnabled] answers true; resets the app when it applies. */
    private val onNoGain: suspend (PackageName) -> Unit = {},
    /** Read when a stored result shows no gain: only a true answer lets the reset run. The Settings toggle; off by default. */
    private val autoRevertEnabled: suspend () -> Boolean = { false },
    /** Reads the package's current ART compiler filter from dexopt, or null when unavailable. */
    private val readFilter: suspend (String) -> String? = { null },
    /** Reads coarse device thermal/memory conditions during a measurement. */
    private val readConditions: () -> BenchmarkConditions = { BenchmarkConditions() },
) {
    companion object {
        /** Timed launches per side of a measurement. */
        const val DEFAULT_RUNS = 7
        /** Discarded warm-up launches per side of a measurement. */
        const val DEFAULT_WARMUPS = 1
        /** Measurement protocol version sent in v3 benchmark submissions. */
        const val BENCHMARK_METHOD_VERSION = 2
    }

    private val _measuring = MutableStateFlow<String?>(null)

    /** Package with an in-flight launch sequence, or null. Drives the service hold and the engine skip. */
    val measuring: StateFlow<String?> = _measuring.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, LaunchProgress>>(emptyMap())
    val progress: StateFlow<Map<String, LaunchProgress>> = _progress.asStateFlow()

    fun isBusy(): Boolean = _measuring.value != null

    fun progressFor(pkg: String): Flow<LaunchProgress?> = progress.map { it[pkg] }

    /** Stored launch results for one package; the screen observes it so a finished sequence refreshes. */
    fun storedResults(pkg: String): Flow<LaunchResult?> = store.launchResult(pkg)

    /** Resolution + stored result for the Compile screen; failures degrade to the disabled section. */
    suspend fun describe(pkg: String): LaunchPkg = try {
        val stored = store.launchResult(pkg).first()
        val cls = launchActivityOf(pkg)
        val ver = versionOf(pkg)
        val needs = if (ver == null) stored == null else needsBeforeMeasure(stored, ver.versionCode, ver.lastUpdateTime)
        val stale = stored != null && ver != null &&
            (stored.versionCode != ver.versionCode || stored.lastUpdateTime != ver.lastUpdateTime)
        LaunchPkg(cls != null, cls, ver, stored, stale, needs)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        LaunchPkg(launchable = false, cls = null, version = null, stored = null, stale = false, needsBefore = false)
    }

    fun clearError(pkg: String) {
        _progress.value = _progress.value.let { cur -> if (cur[pkg]?.busy == null) cur - pkg else cur }
    }

    /**
     * Option A: time before, compile, time after, store. The checkbox gating
     * lives with the caller; null means another sequence is running.
     */
    fun startTimed(pkg: PackageName, mode: CompileMode, uiCompile: UiCompile): Job? {
        if (!_measuring.compareAndSet(null, pkg.value)) return null
        setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_before))
        keepAlive()
        return scope.launch {
            var failMsg: UiText? = null
            try {
                failMsg = runTimed(pkg, mode, uiCompile)
            } finally {
                withContext(NonCancellable) { finishSequence(pkg.value, failMsg) }
            }
        }
    }

    /**
     * Option B: reset to verify, time, recompile to the app's previous mode
     * (speed when unknown), time again, store. Null when busy. On any failure
     * after the reset the app is recompiled first (or left pending for retry).
     */
    /**
     * In-memory restore state for the in-flight sequence, so the finally below
     * still recompiles when the store record is missing (failed write or read).
     * Only the sequence holding [_measuring] touches these; [finishSequence]
     * always consumes them. Survives coroutine cancellation, unlike locals.
     */
    private var inFlightMemMode: CompileMode? = null
    private var inFlightRecompiled = false

    fun measure(pkg: PackageName, uiCompile: UiCompile): Job? {
        if (!_measuring.compareAndSet(null, pkg.value)) return null
        setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_resetting))
        keepAlive()
        inFlightMemMode = null
        inFlightRecompiled = false
        return scope.launch {
            var failMsg: UiText? = null
            try {
                failMsg = runMeasure(pkg, uiCompile)
            } finally {
                withContext(NonCancellable) { finishSequence(pkg.value, failMsg) }
            }
        }
    }

    /**
     * Recompiles a pending record, if any. No-op when a sequence is running
     * (its finally owns the restore) and when there is nothing pending.
     * Never throws except on scope cancellation.
     */
    suspend fun restorePending() {
        try {
            val pending = store.restorePending.first() ?: return
            if (!_measuring.compareAndSet(null, pending.pkg)) return
            try {
                if (restoreRecord(pending)) setProgress(pending.pkg, null)
                else setProgress(pending.pkg, LaunchProgress(error = RESTORE_ERROR))
            } finally {
                _measuring.compareAndSet(pending.pkg, null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun runTimed(pkg: PackageName, mode: CompileMode, uiCompile: UiCompile): UiText? {
        try {
            val d = describe(pkg.value)
            val cls = d.cls ?: return UiText.Res(R.string.compile_launch_not_launchable)
            val ver = d.version ?: return UiText.Res(R.string.compile_launch_error_version)
            val timer = LaunchTimer(commands, runs)
            // A self-compile started on an earlier leave must finish first:
            // it compiles SideSpeed itself and would skew the before number.
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_waiting_self))
            try {
                awaitSelfIdle()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return UiText.Res(R.string.compile_launch_error_start)
            }
            val beforeFilter = currentFilter(pkg.value)
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_before))
            val beforeSamples = when (val r = timer.samplesMs(pkg.value, cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_compiling))
            val compileStart = clock()
            val result = uiCompile(pkg, mode)
            val compileMs = (clock() - compileStart).takeIf { it > 0L }
            // The screen shows the compile failure; no reset ran, so nothing to restore.
            if (!result.success) return null
            val afterFilter = currentFilter(pkg.value)
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_after))
            val afterSamples = when (val r = timer.samplesMs(pkg.value, cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            val endVer = versionOf(pkg.value)
            if (endVer != null && (endVer.versionCode != ver.versionCode || endVer.lastUpdateTime != ver.lastUpdateTime)) {
                return UiText.Res(R.string.compile_launch_error_changed)
            }
            val endFilter = currentFilter(pkg.value)
            if (afterFilter != null && endFilter != null && endFilter != afterFilter) {
                return UiText.Res(R.string.compile_launch_error_filter_changed)
            }
            val conditions = runCatching { readConditions() }.getOrDefault(BenchmarkConditions())
            val effectiveMode = afterFilter?.let { f -> CompileMode.entries.firstOrNull { it.arg == f } }
            val stored = try {
                verdictResult(
                    pkg.value,
                    ver,
                    beforeSamples,
                    afterSamples,
                    mode = effectiveMode,
                    beforeFilter = beforeFilter,
                    afterFilter = afterFilter,
                    compileMs = compileMs,
                    conditions = conditions,
                )
            } catch (_: IllegalArgumentException) {
                return UiText.Res(R.string.compile_launch_error_measure)
            }
            return try {
                store.setLaunchResult(stored)
                // A no-gain verdict only resets when the Settings auto-reset toggle is on;
                // off by default, the explicit compile is kept and the verdict is just shown.
                afterStored(pkg, stored)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UiText.Res(R.string.compile_launch_error_save)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return e.message?.let(UiText::Raw) ?: UiText.Res(R.string.compile_launch_error_measure)
        }
    }

    /**
     * Returns the failure message, or null when the result was stored. The outer
     * finally restores from the in-memory mode ([inFlightMemMode]) and the store
     * record; [inFlightRecompiled] marks a landed recompile so a leftover record
     * from a failed clear is left for the restorer instead of recompiling again.
     */
    private suspend fun runMeasure(pkg: PackageName, uiCompile: UiCompile): UiText? {
        try {
            val d = describe(pkg.value)
            val cls = d.cls ?: return UiText.Res(R.string.compile_launch_not_launchable)
            val ver = d.version ?: return UiText.Res(R.string.compile_launch_error_version)
            val mode = previousMode(pkg.value)
            val timer = LaunchTimer(commands, runs)
            // Wait out any in-flight maintenance compile first: the engine skips
            // newly measured packages, but one already running must finish.
            // A self-compile started on an earlier leave must finish too: it
            // compiles SideSpeed itself and would skew the before number.
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_waiting_app))
            try {
                awaitEngineIdle(pkg.value)
                awaitSelfIdle()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return UiText.Res(R.string.compile_launch_error_start)
            }
            // Write-ahead: persist BEFORE reset so a crash/cancel in the gap still
            // restores. Best effort: if the write itself fails, the in-memory mode
            // below still restores after reset.
            try {
                store.setRestorePending(RestorePending(pkg.value, mode, ver.versionCode))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            // Set before the reset: a HelperDown (e.g. mid-command AdbConnectionLost)
            // may mean the reset already ran on the device, so the finally must
            // restore. Never clear here; recompiling a never-reset app is harmless.
            inFlightMemMode = mode
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_resetting))
            when (val reset = commands.resetCompiled(pkg.value)) {
                is ToolResult.Ok -> {}
                else -> return timingMessage(reset)
            }
            val beforeFilter = currentFilter(pkg.value)
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing))
            val beforeSamples = when (val r = timer.samplesMs(pkg.value, cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_compiling))
            val compileStart = clock()
            val result = uiCompile(pkg, mode)
            val compileMs = (clock() - compileStart).takeIf { it > 0L }
            // The screen shows the compile failure; the outer finally restores.
            if (!result.success) return null
            // Successful recompile: the app is no longer pending. A record left by
            // a failed clear stays for the restorer; inFlightRecompiled suppresses
            // a redundant immediate recompile.
            clearPendingQuietly()
            inFlightRecompiled = true
            val afterFilter = currentFilter(pkg.value)
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_again))
            val afterSamples = when (val r = timer.samplesMs(pkg.value, cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            val endVer = versionOf(pkg.value)
            if (endVer != null && (endVer.versionCode != ver.versionCode || endVer.lastUpdateTime != ver.lastUpdateTime)) {
                return UiText.Res(R.string.compile_launch_error_changed)
            }
            val endFilter = currentFilter(pkg.value)
            if (afterFilter != null && endFilter != null && endFilter != afterFilter) {
                return UiText.Res(R.string.compile_launch_error_filter_changed)
            }
            val conditions = runCatching { readConditions() }.getOrDefault(BenchmarkConditions())
            val effectiveMode = if (afterFilter != null) {
                CompileMode.entries.firstOrNull { it.arg == afterFilter }
            } else {
                mode
            }
            val stored = try {
                verdictResult(
                    pkg.value,
                    ver,
                    beforeSamples,
                    afterSamples,
                    mode = effectiveMode,
                    beforeFilter = beforeFilter,
                    afterFilter = afterFilter,
                    compileMs = compileMs,
                    conditions = conditions,
                )
            } catch (_: IllegalArgumentException) {
                return UiText.Res(R.string.compile_launch_error_measure)
            }
            return try {
                store.setLaunchResult(stored)
                afterStored(pkg, stored)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UiText.Res(R.string.compile_launch_error_save)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return e.message?.let(UiText::Raw) ?: UiText.Res(R.string.compile_launch_error_measure)
        }
    }

    /**
     * After a stored result shows no gain (slower or no clear difference), and only when
     * [autoRevertEnabled] answers true, hands the app to [onNoGain] so it can reset. With
     * the toggle off the compiled code stays. A failing callback never turns the sequence
     * into an error; cancellation still propagates.
     */
    private suspend fun afterStored(pkg: PackageName, stored: LaunchResult) {
        if (stored.verdict != Verdict.SLOWER && stored.verdict != Verdict.CANT_TELL) return
        if (!autoRevertEnabled()) return
        setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_resetting))
        try {
            onNoGain(pkg)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun finishSequence(pkg: String, failMsg: UiText?) {
        val memMode = inFlightMemMode
        val recompiled = inFlightRecompiled
        inFlightMemMode = null
        inFlightRecompiled = false
        if (recompiled) {
            // The recompile landed; never restore here. A pending record means the
            // post-success clear failed — it stays for the restorer. Surface only
            // a save error, if any.
            setProgress(pkg, failMsg?.let { LaunchProgress(error = it) })
            _measuring.compareAndSet(pkg, null)
            return
        }
        val restored = restoreIfPending(pkg, memMode)
        val error = when {
            restored && failMsg == null -> null
            restored -> failMsg
            failMsg == null -> RESTORE_ERROR
            else -> uiText(R.string.compile_launch_error_with_restore, failMsg, RESTORE_ERROR)
        }
        setProgress(pkg, error?.let { LaunchProgress(error = it) })
        _measuring.compareAndSet(pkg, null)
    }

    /**
     * Recompiles [pkg]'s pending record when it is still ours; true when nothing
     * is left to do. Falls back to [memMode] when the store record is missing
     * (failed write or unreadable store) after a successful reset.
     */
    private suspend fun restoreIfPending(pkg: String, memMode: CompileMode?): Boolean {
        val stored = try {
            store.restorePending.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (stored != null && stored.pkg != pkg) return true
        val mode = memMode ?: stored?.mode ?: return true
        val name = PackageName.parse(pkg) ?: run {
            clearPendingQuietly()
            return true
        }
        if (!quietCompile(name, mode)) return false
        clearPendingQuietly()
        return true
    }

    private suspend fun restoreRecord(pending: RestorePending): Boolean {
        val name = PackageName.parse(pending.pkg) ?: run {
            clearPendingQuietly()
            return true
        }
        if (!quietCompile(name, pending.mode)) return false
        clearPendingQuietly()
        return true
    }

    /**
     * Restore-path compile: the resetCompiled step never reaches here, so every
     * compile here is a real recompile and reports exactly one onStart/onFinish
     * pair, mirroring the maintenance engine (helper loss reports interrupted).
     */
    private suspend fun quietCompile(pkg: PackageName, mode: CompileMode): Boolean {
        val label = labelOf(pkg.value) ?: pkg.value
        status?.onStart(pkg.value, label, mode.arg)
        var ok = false
        try {
            compile.run(pkg, mode).collect { e -> if (e is CompileEvent.Finished) ok = e.success }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ok = false
        }
        if (!ok) {
            if (!helperUp()) status?.onHelperLost() else status?.onFinish(pkg.value, label, false)
            return false
        }
        return try {
            prefs.setLastCompile(pkg.value, LastCompile(clock(), mode))
            status?.onFinish(pkg.value, label, true)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun previousMode(pkg: String): CompileMode = try {
        prefs.lastCompile(pkg).first()?.mode
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } ?: CompileMode.SPEED

    private suspend fun clearPendingQuietly() {
        try {
            store.setRestorePending(null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun setProgress(pkg: String, p: LaunchProgress?) {
        _progress.value = if (p == null) _progress.value - pkg else _progress.value + (pkg to p)
    }

    private fun setBusy(pkg: String, label: UiText) = setProgress(pkg, LaunchProgress(busy = label))

    private suspend fun currentFilter(pkg: String): String? = try {
        readFilter(pkg)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Stored result for both timed sides: rounded medians plus the engine verdict
     * and its shown range. Throws [IllegalArgumentException] when the samples
     * cannot reach the engine (too few, zero or negative); callers map that to
     * the measure error instead of crashing.
     */
    private fun verdictResult(
        pkg: String,
        ver: PkgVersion,
        beforeSamples: List<Long>,
        afterSamples: List<Long>,
        mode: CompileMode?,
        beforeFilter: String? = null,
        afterFilter: String? = null,
        compileMs: Long? = null,
        conditions: BenchmarkConditions = BenchmarkConditions(),
    ): LaunchResult {
        val v = BenchStats.compare(beforeSamples, afterSamples)
        val (low, high) = rangeForVerdict(v)
        return LaunchResult(
            pkg = pkg,
            versionCode = ver.versionCode,
            lastUpdateTime = ver.lastUpdateTime,
            beforeMs = v.before.medianMs.roundToLong(),
            afterMs = v.after.medianMs.roundToLong(),
            atMs = clock(),
            benchmarkMode = mode,
            verdict = v.verdict,
            gainLowPct = low,
            gainHighPct = high,
            launchesEach = runs,
            beforeFilter = beforeFilter,
            afterFilter = afterFilter,
            beforeRunsMs = beforeSamples,
            afterRunsMs = afterSamples,
            warmups = warmups,
            compileMs = compileMs,
            methodV = BENCHMARK_METHOD_VERSION,
            thermalStatus = conditions.thermalStatus,
            lowMemory = conditions.lowMemory,
        )
    }

    private fun timingMessage(r: ToolResult<*>): UiText = UiText.Res(
        when (r) {
            is ToolResult.Ok -> R.string.compile_launch_error_time
            is ToolResult.HelperDown -> R.string.compile_launch_error_helper_down
            is ToolResult.HelperOutdated -> R.string.compile_launch_error_helper_outdated
            is ToolResult.Refused -> R.string.compile_launch_error_helper_refused
            is ToolResult.Failed -> R.string.compile_launch_error_time
        },
    )
}

/**
 * Shown range ends for a verdict, in percent. FASTER floors both ends (at least
 * 1%); SLOWER floors the negated ends so the range stays positive; CANT_TELL
 * keeps the raw rounded range. Flooring never overstates the gain.
 */
internal fun rangeForVerdict(v: BenchVerdict): Pair<Int, Int> = when (v.verdict) {
    Verdict.FASTER -> maxOf(1, floor(v.gainLowPct).toInt()) to floor(v.gainHighPct).toInt()
    Verdict.SLOWER -> floor(-v.gainHighPct).toInt() to floor(-v.gainLowPct).toInt()
    Verdict.CANT_TELL -> v.gainLowPct.roundToInt() to v.gainHighPct.roundToInt()
}
