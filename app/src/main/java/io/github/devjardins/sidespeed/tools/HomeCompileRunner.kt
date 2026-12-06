package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

private val HOME_RESTORE_ERROR: UiText = UiText.Res(R.string.compile_home_restore_error)

/**
 * Measures whether the faster compile helps the current home screen app, which Android 14+
 * keeps at speed-profile even when a speed compile is requested. The sequence times launches
 * first (while the app is still Home), moves the default Home to SideSpeed's own placeholder
 * activity so the speed compile actually applies, verifies the badge really reads speed, times
 * again, and keeps speed only on a FASTER verdict; the original Home is restored and the
 * placeholder disabled last in every path. A [HomeCompilePending] record is written ahead of
 * each destructive step, so a crash or cancel undoes the experiment per phase ([restorePending]).
 * Single-flight: one sequence at a time; extra starts return null.
 */
class HomeCompileRunner(
    private val commands: ToolsCommands,
    private val home: HomeSwitcher,
    private val placeholder: HomePlaceholder,
    private val store: ToolsStore,
    private val prefs: Prefs,
    private val compile: CompileRunner,
    private val checker: StatusChecker,
    private val scope: CoroutineScope,
    private val awaitEngineIdle: suspend (String) -> Unit = {},
    /** Suspends until no self-compile is running; awaited before the before-timing. */
    private val awaitSelfIdle: suspend () -> Unit = {},
    private val versionOf: (String) -> PkgVersion? = { null },
    private val keepAlive: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val runs: Int = LaunchRunner.DEFAULT_RUNS,
    private val warmups: Int = LaunchRunner.DEFAULT_WARMUPS,
    /** Live compile status; the restore-path recompiles report through it. */
    private val status: CompileStatus? = null,
    private val helperUp: suspend () -> Boolean = { true },
    private val labelOf: (String) -> String? = { null },
    private val homeLock: Mutex = Mutex(),
    private val readConditions: () -> BenchmarkConditions = { BenchmarkConditions() },
) {
    private val _measuring = MutableStateFlow<String?>(null)

    /** Package with an in-flight home-compile sequence, or null. Drives the service hold and the engine skip. */
    val measuring: StateFlow<String?> = _measuring.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, LaunchProgress>>(emptyMap())
    val progress: StateFlow<Map<String, LaunchProgress>> = _progress.asStateFlow()

    fun isBusy(): Boolean = _measuring.value != null

    fun progressFor(pkg: String): Flow<LaunchProgress?> = progress.map { it[pkg] }

    /** Stored result for the home package; the screen observes it so a finished sequence refreshes. */
    fun storedResults(pkg: String): Flow<LaunchResult?> = store.launchResult(pkg)

    /** What the Compile screen shows for a package that may be the current Home holder. */
    data class HomePkg(
        val fireOs: Boolean,
        val isCurrentHome: Boolean,
        val cls: String?,
        val version: PkgVersion?,
        val stored: LaunchResult?,
    )

    /** Resolution for the Compile screen; failures degrade to a hidden section. */
    suspend fun describe(pkg: String): HomePkg = try {
        val current = home.currentWithFallback()
        val isHome = current != null && current.pkg == pkg
        HomePkg(
            fireOs = home.isFireOs,
            isCurrentHome = isHome,
            cls = if (isHome) current.cls else null,
            version = versionOf(pkg),
            stored = store.launchResult(pkg).first(),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        HomePkg(fireOs = false, isCurrentHome = false, cls = null, version = null, stored = null)
    }

    fun clearError(pkg: String) {
        _progress.value = _progress.value.let { cur -> if (cur[pkg]?.busy == null) cur - pkg else cur }
    }

    @Volatile
    private var activeJob: Job? = null

    /**
     * Times before and after a speed compile of the current Home holder, keeping speed only on
     * a FASTER verdict. The checkbox gating lives with the caller; null means another sequence
     * is running.
     */
    fun start(pkg: PackageName, uiCompile: UiCompile): Job? {
        if (!homeLock.tryLock()) return null
        if (!_measuring.compareAndSet(null, pkg.value)) {
            homeLock.unlock()
            return null
        }
        setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_waiting_app))
        try {
            keepAlive()
        } catch (e: Exception) {
            setProgress(pkg.value, null)
            _measuring.value = null
            homeLock.unlock()
            throw e
        }
        inFlight = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var failMsg: UiText? = null
            try {
                failMsg = runHomeCompile(pkg, uiCompile)
            } finally {
                withContext(NonCancellable) { finishSequence(pkg.value, failMsg) }
            }
        }
        activeJob = job
        // Completion follows rollback and also runs if the scope was cancelled before launch.
        job.invokeOnCompletion {
            try {
                activeJob = null
                if (_progress.value[pkg.value]?.busy != null) setProgress(pkg.value, null)
                _measuring.value = null
            } finally {
                homeLock.unlock()
            }
        }
        job.start()
        return job
    }

    /**
     * Cancels any active Try speed sequence, waits for it to stop, runs [restorePending], and
     * returns true only when a non-placeholder Home is confirmed and the placeholder is disabled.
     * Never throws except on scope cancellation.
     */
    suspend fun revertNow(): Boolean {
        val job = activeJob
        if (job != null) {
            job.cancel()
            try {
                job.join()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        restorePending()
        return try {
            if (store.homeCompilePending.first() != null) return false
            if (placeholder.isEnabled()) return false
            val current = home.currentWithFallback()
            current != null && current.pkg != placeholder.component.pkg
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Undoes a pending record, if any: reverts to speed-profile when the package was left at
     * speed without a keep decision (phase COMPILED), then restores the recorded Home and
     * disables the placeholder. With no pending record, disables an idle placeholder whose
     * component is not the current Home (healing a crash between restore and disable). No-op
     * when a sequence is running (its finally owns the restore). Never throws except on scope
     * cancellation.
     */
    suspend fun restorePending() {
        if (isBusy()) return
        homeLock.withLock {
            try {
                val pending = store.homeCompilePending.first()
                if (pending == null) {
                    if (_measuring.value == null && placeholder.isEnabled()) {
                        val current = home.currentWithFallback()
                        if (current != null && current.pkg != placeholder.component.pkg) {
                            placeholder.setEnabled(false)
                        }
                    }
                    return
                }
                if (!_measuring.compareAndSet(null, pending.pkg)) return
                try {
                    var ok = true
                    if (pending.phase == HomeCompilePhase.COMPILED) {
                        PackageName.parse(pending.pkg)?.let { ok = quietCompile(it, CompileMode.SPEED_PROFILE) && ok }
                    }
                    val homeOk = restoreHomeQuiet(HomeComponent(pending.pkg, pending.cls))
                    if (homeOk) placeholder.setEnabled(false)
                    if (ok && homeOk) clearPendingQuietly()
                    else setProgress(pending.pkg, LaunchProgress(error = HOME_RESTORE_ERROR))
                } finally {
                    _measuring.compareAndSet(pending.pkg, null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * In-memory copy of the write-ahead record, so the finally below still undoes the
     * experiment when a store write failed. Only the sequence holding [_measuring] touches it;
     * [finishSequence] always consumes it. Survives coroutine cancellation, unlike locals.
     */
    private var inFlight: HomeCompilePending? = null

    /** Returns the failure message, or null when the result was stored and the Home restored. */
    private suspend fun runHomeCompile(pkg: PackageName, uiCompile: UiCompile): UiText? {
        try {
            val current = home.currentWithFallback()
            if (current == null || current.pkg != pkg.value) {
                return UiText.Res(R.string.compile_home_error_not_current)
            }
            val ver = versionOf(pkg.value) ?: return UiText.Res(R.string.compile_launch_error_version)
            try {
                awaitEngineIdle(pkg.value)
                awaitSelfIdle()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return UiText.Res(R.string.compile_launch_error_start)
            }
            // Already at speed (compiled before it became Home): nothing to fix, and the
            // experiment would only risk demoting a working setup.
            setBusy(pkg.value, UiText.Res(R.string.compile_home_busy_checking))
            val beforeFilter = readFilter(pkg.value)
            if (beforeFilter == CompileMode.SPEED.arg) {
                _progress.value = _progress.value +
                    (pkg.value to LaunchProgress(note = UiText.Res(R.string.compile_home_already_speed)))
                return null
            }
            val timer = LaunchTimer(commands, runs)
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_before))
            val beforeSamples = when (val r = timer.samplesMs(pkg.value, current.cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            // Write-ahead: persist BEFORE the Home switch so a crash or cancel in the gap still
            // restores. Best effort: if the write itself fails, the memory copy below still does.
            record(HomeCompilePending(pkg.value, current.cls, HomeCompilePhase.SWITCHED))
            setBusy(pkg.value, UiText.Res(R.string.compile_home_busy_switching))
            placeholder.setEnabled(true)
            when (val r = home.makePlaceholderHome(placeholder.component)) {
                is HomeResult.Ok -> {}
                else -> return homeErrorMessage(r)
            }
            // Write-ahead again: once the compile starts the package may end up at speed even if
            // this process dies (the helper finishes it), so a restore must revert it.
            record(HomeCompilePending(pkg.value, current.cls, HomeCompilePhase.COMPILED))
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_compiling))
            val compileStart = clock()
            val result = uiCompile(pkg, CompileMode.SPEED)
            val compileMs = (clock() - compileStart).takeIf { it > 0L }
            // The screen shows the compile failure; the finally restores the Home.
            if (!result.success) return null
            // A successful exit is not proof: Android 14 replaces the requested filter for the
            // Home holder, so verify the filter really reads speed before trusting it.
            setBusy(pkg.value, UiText.Res(R.string.compile_home_busy_checking))
            val afterFilter = readFilter(pkg.value)
            if (afterFilter != CompileMode.SPEED.arg) {
                return uiText(R.string.compile_result_android_used, UiText.Ltr(CompileMode.SPEED_PROFILE.arg))
            }
            setBusy(pkg.value, UiText.Res(R.string.compile_launch_busy_timing_after))
            val afterSamples = when (val r = timer.samplesMs(pkg.value, current.cls, warmups)) {
                is ToolResult.Ok -> r.value
                else -> return timingMessage(r)
            }
            val endVer = versionOf(pkg.value)
            if (endVer != null && (endVer.versionCode != ver.versionCode || endVer.lastUpdateTime != ver.lastUpdateTime)) {
                return UiText.Res(R.string.compile_launch_error_changed)
            }
            val endFilter = readFilter(pkg.value)
            if (endFilter != null && endFilter != afterFilter) {
                return UiText.Res(R.string.compile_launch_error_filter_changed)
            }
            val conditions = runCatching { readConditions() }.getOrDefault(BenchmarkConditions())
            val v = try {
                BenchStats.compare(beforeSamples, afterSamples)
            } catch (_: IllegalArgumentException) {
                return UiText.Res(R.string.compile_launch_error_measure)
            }
            if (v.verdict != Verdict.FASTER) {
                setBusy(pkg.value, UiText.Res(R.string.compile_home_busy_reverting))
                // The package is still at speed; put it back before the keep decision lands.
                if (!quietCompile(pkg, CompileMode.SPEED_PROFILE)) {
                    return UiText.Res(R.string.compile_home_error_revert)
                }
            }
            record(HomeCompilePending(pkg.value, current.cls, HomeCompilePhase.KEEP))
            // Restore the original Home LAST: while it is Home again, any dexopt of it would
            // force speed-profile and clobber a kept-speed result or skew the after numbers.
            setBusy(pkg.value, UiText.Res(R.string.compile_home_busy_restoring))
            when (val r = home.restoreHome(current)) {
                is HomeResult.Ok -> placeholder.setEnabled(false)
                else -> return homeErrorMessage(r)
            }
            val stored = LaunchResult(
                pkg = pkg.value,
                versionCode = ver.versionCode,
                lastUpdateTime = ver.lastUpdateTime,
                beforeMs = v.before.medianMs.roundToLong(),
                afterMs = v.after.medianMs.roundToLong(),
                atMs = clock(),
                benchmarkMode = CompileMode.SPEED,
                verdict = v.verdict,
                gainLowPct = rangeForVerdict(v).first,
                gainHighPct = rangeForVerdict(v).second,
                launchesEach = runs,
                homeCompile = true,
                beforeFilter = beforeFilter,
                afterFilter = afterFilter,
                beforeRunsMs = beforeSamples,
                afterRunsMs = afterSamples,
                warmups = warmups,
                compileMs = compileMs,
                methodV = LaunchRunner.BENCHMARK_METHOD_VERSION,
                thermalStatus = conditions.thermalStatus,
                lowMemory = conditions.lowMemory,
            )
            return try {
                store.setLaunchResult(stored)
                clearPendingQuietly()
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

    /** Writes the pending record ahead of a destructive step; the memory copy always lands. */
    private suspend fun record(r: HomeCompilePending) {
        try {
            store.setHomeCompilePending(r)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        inFlight = r
    }

    /**
     * Undoes the experiment per its phase when a sequence ends without completing it. The
     * write-ahead may have landed even if the memory copy did not (cancel during the store
     * write), so recover from whichever record exists; [inFlight] wins when both do.
     */
    private suspend fun finishSequence(pkg: String, failMsg: UiText?) {
        val mem = inFlight
        inFlight = null
        val stored = try {
            store.homeCompilePending.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (stored != null && stored.pkg != pkg) {
            // Not ours; leave it for its own restorer.
            setProgress(pkg, failMsg?.let { LaunchProgress(error = it) })
            return
        }
        val rec = mem ?: stored
        if (rec == null) {
            // Nothing destructive happened: the sequence failed before its first write-ahead.
            // A note without a busy label (e.g. "already at speed") survives; everything else clears.
            val cur = _progress.value[pkg]
            setProgress(pkg, when {
                failMsg != null -> LaunchProgress(error = failMsg)
                cur?.note != null && cur.busy == null -> cur
                else -> null
            })
            return
        }
        var ok = true
        if (rec.phase == HomeCompilePhase.COMPILED) {
            PackageName.parse(rec.pkg)?.let { ok = quietCompile(it, CompileMode.SPEED_PROFILE) && ok }
        }
        val homeOk = restoreHomeQuiet(HomeComponent(rec.pkg, rec.cls))
        if (homeOk && placeholder.isEnabled()) placeholder.setEnabled(false)
        if (ok && homeOk) clearPendingQuietly()
        val error = when {
            ok && homeOk -> failMsg
            failMsg == null -> HOME_RESTORE_ERROR
            else -> uiText(R.string.compile_launch_error_with_restore, failMsg, HOME_RESTORE_ERROR)
        }
        setProgress(pkg, error?.let { LaunchProgress(error = it) })
    }

    /** The package's current compiler filter; null when the status can't be read. */
    private suspend fun readFilter(pkg: String): String? = try {
        checker.check(pkg).filter
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Puts the recorded Home back; true when it is confirmed Home again. */
    private suspend fun restoreHomeQuiet(component: HomeComponent): Boolean = try {
        home.restoreHome(component) is HomeResult.Ok
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Restore-path compile: reports exactly one onStart/onFinish pair, mirroring the
     * maintenance engine (helper loss reports interrupted).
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

    private suspend fun clearPendingQuietly() {
        try {
            store.setHomeCompilePending(null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun setProgress(pkg: String, p: LaunchProgress?) {
        _progress.value = if (p == null) _progress.value - pkg else _progress.value + (pkg to p)
    }

    private fun setBusy(pkg: String, label: UiText) = setProgress(pkg, LaunchProgress(busy = label))

    /** Same helper-state mapping as the launch measurement. */
    private fun timingMessage(r: ToolResult<*>): UiText = UiText.Res(
        when (r) {
            is ToolResult.Ok -> R.string.compile_launch_error_time
            is ToolResult.HelperDown -> R.string.compile_launch_error_helper_down
            is ToolResult.HelperOutdated -> R.string.compile_launch_error_helper_outdated
            is ToolResult.Refused -> R.string.compile_launch_error_helper_refused
            is ToolResult.Failed -> R.string.compile_launch_error_time
        },
    )

    /** Same Home-failure mapping as the Tools screen's home card. */
    private fun homeErrorMessage(r: HomeResult): UiText = when (r) {
        // Unreachable: callers handle Ok before mapping; keep the when exhaustive.
        is HomeResult.Ok -> UiText.Res(R.string.tools_home_changed)
        is HomeResult.CouldntChange -> homeCouldntChangeMessage(null)
        is HomeResult.NoOriginal -> UiText.Res(R.string.tools_home_no_original)
        is HomeResult.StockDisabledElsewhere -> UiText.Res(R.string.tools_home_stock_disabled_elsewhere)
        is HomeResult.FireOs -> UiText.Res(R.string.tools_home_fire_os)
        is HomeResult.HelperDown -> UiText.Res(R.string.tools_helper_down)
        is HomeResult.HelperOutdated -> UiText.Res(R.string.tools_helper_outdated)
        is HomeResult.Refused -> UiText.Res(R.string.tools_home_refused)
        is HomeResult.Failed -> r.message
    }
}
