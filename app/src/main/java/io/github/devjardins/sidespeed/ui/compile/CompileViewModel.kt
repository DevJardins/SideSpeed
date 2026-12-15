package io.github.devjardins.sidespeed.ui.compile

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.AppCompile
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecorder
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.DexoptParser
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
import io.github.devjardins.sidespeed.tools.BenchmarkSubmission
import io.github.devjardins.sidespeed.tools.HomeCompileRunner
import io.github.devjardins.sidespeed.tools.LaunchResult
import io.github.devjardins.sidespeed.tools.LaunchRunner
import io.github.devjardins.sidespeed.tools.ShareOutcome
import io.github.devjardins.sidespeed.tools.benchmarkSubmission
import io.github.devjardins.sidespeed.tools.needsBeforeMeasure
import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

data class CompileUiState(
    val log: List<String> = emptyList(),
    val running: Boolean = false,
    val result: CompileEvent.Finished? = null,
    val badge: StatusBadge? = null,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
    /** A successful compile of an app that is not yet kept optimized: offer to tick it. */
    val offerKeepOptimized: Boolean = false,
    /** The app is ticked for automatic recompiling. */
    val kept: Boolean = false,
    /** Reset state on this screen; [ResetState.Idle] until the person asks to reset. */
    val reset: ResetState = ResetState.Idle,
    /** The app was reset from this screen and not compiled since; the undo offer stays hidden. */
    val leftAlone: Boolean = false,
    /** Android's compile state from its own records; null until read. */
    val compileState: CompileState? = null,
    /** When [compileState] was read (epoch ms); 0 before the first read. */
    val stateReadAtMs: Long = 0L,
    /** True while the state is being read. */
    val stateReading: Boolean = false,
) {
    /** Whole seconds the finished compile took (0 before it finishes). */
    val durationSeconds: Long get() = if (finishedAtMs > 0) ((finishedAtMs - startedAtMs) / 1000).coerceAtLeast(0) else 0
}

const val MAX_LOG_LINES = 2000

/**
 * True when a Home run compiled successfully on this visit. Its speed-compile card would keep
 * saying speed after the run reverted to speed-profile, so the screen drops it and the Home
 * card carries the outcome. A failed compile stays so its log shows.
 */
internal fun clearsResultAfterHomeRun(before: CompileEvent.Finished?, after: CompileEvent.Finished?): Boolean =
    after != null && after !== before && after.success

/**
 * Sharing state for one launch result on the Compile screen: hidden until a
 * complete, current measurement exists that this TV has not shared yet.
 */
sealed interface ShareState {
    data object Hidden : ShareState
    data object Ready : ShareState
    data class Confirming(val sub: BenchmarkSubmission) : ShareState
    data object Sending : ShareState
    data object Sent : ShareState
    data class Failed(val sub: BenchmarkSubmission) : ShareState
}

/**
 * Reset state on the Compile screen: [Confirming] shows the confirm view,
 * [Running] is the reset in flight, and [Done]/[Failed] show their line until
 * the next action.
 */
enum class ResetState { Idle, Confirming, Running, Done, Failed }

/**
 * Launch-timing state for one package on the Compile screen. [launchable] is
 * false when the app has no launch activity SideSpeed can open; [stale] marks
 * a stored result from an older installed version.
 */
data class LaunchUiState(
    val launchable: Boolean = false,
    val stored: LaunchResult? = null,
    val stale: Boolean = false,
    val needsBefore: Boolean = false,
    val checked: Boolean = true,
    val busy: UiText? = null,
    val error: UiText? = null,
)

/**
 * Home-compile state for one package on the Compile screen. [visible] is true while the
 * package holds the HOME role (outside Fire OS); a stored result from an older installed
 * version is [stale].
 */
data class HomeUiState(
    val visible: Boolean = false,
    val stored: LaunchResult? = null,
    val stale: Boolean = false,
    val busy: UiText? = null,
    val error: UiText? = null,
    val note: UiText? = null,
) {
    /** The faster compile was kept for this home app. */
    val kept: Boolean get() = stored != null && !stale && stored.verdict == Verdict.FASTER

    /** Measured and put back at its usual compile. */
    val reverted: Boolean get() = stored != null && !stale && stored.verdict != null && stored.verdict != Verdict.FASTER
}

class CompileViewModel(
    private val runner: CompileRunner,
    private val checker: StatusChecker,
    private val prefs: Prefs,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val store: MaintenanceStore? = null,
    private val launches: LaunchRunner? = null,
    private val homeCompile: HomeCompileRunner? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val status: CompileStatus? = null,
    private val helperUp: suspend () -> Boolean = { true },
    private val benchmarkShares: BenchmarkShareRepository? = null,
    private val tvModel: String = "",
    private val androidApi: Int = Build.VERSION.SDK_INT,
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val socModel: String? = null,
    private val ramGb: Int? = null,
    /** Tags real launch times with the pre-compile filter; a failed poll never blocks a compile. */
    private val beforeCompile: suspend () -> Unit = {},
    /** Records the person's compile choice as a manual pick, or clears it when it matches the automatic pick. */
    private val recordChoice: suspend (pkg: String, mode: CompileMode) -> Unit = { _, _ -> },
    /** The shared compile pipeline remote runs use; built from the screen's deps when absent. */
    appCompile: AppCompile? = null,
    /** Writes resets started here to the per-app History (compiles are recorded by [AppCompile]). */
    private val recorder: OpRecorder? = null,
    /** Shares each finished state read with the remote `/app` row. */
    private val onStateRead: (pkg: String, state: CompileState, readMs: Long) -> Unit = { _, _, _ -> },
) : ViewModel() {
    private val compileActions: AppCompile =
        appCompile ?: AppCompile(runner, prefs, store, status, helperUp, clock, beforeCompile, recordChoice)

    private val _state = MutableStateFlow(CompileUiState())
    val state: StateFlow<CompileUiState> = _state.asStateFlow()

    private val _launch = MutableStateFlow(LaunchUiState())
    val launch: StateFlow<LaunchUiState> = _launch.asStateFlow()

    private val _home = MutableStateFlow(HomeUiState())
    val home: StateFlow<HomeUiState> = _home.asStateFlow()

    private val _share = MutableStateFlow<ShareState>(ShareState.Hidden)
    val share: StateFlow<ShareState> = _share.asStateFlow()

    private var progressJob: Job? = null
    private var storedJob: Job? = null
    private var homeProgressJob: Job? = null
    private var homeStoredJob: Job? = null
    /** Bumped when the screen opens another package, so a read still in flight writes nothing. */
    @Volatile private var stateGeneration = 0
    /** The Refresh read. [reset] cancels it; post-compile and post-reset reads check [stateGeneration]. */
    private var stateReadJob: Job? = null
    private var sharePkg: String? = null
    private var shareInstalledVersion: Long? = null
    /** The stored result the share state was last computed for; equal re-emissions change nothing. */
    private var lastShareStored: LaunchResult? = null
    /** `atMs` of the result the confirm view shows; the send marks exactly that one shared. */
    private var confirmStoredAtMs: Long? = null

    /** Clears the previous run's output (called when a package is opened); ignored while a compile is running. */
    fun reset() {
        if (_state.value.running) return
        stateGeneration++
        stateReadJob?.cancel()
        stateReadJob = null
        _state.value = CompileUiState()
    }

    /** True while a launch or home-compile sequence is running; plain compiles and resets wait for it. */
    private fun sequencesBusy(): Boolean = launches?.isBusy() == true || homeCompile?.isBusy() == true

    /** Starts a compile; ignored while one is already running or a sequence owns the screen. */
    fun start(pkg: PackageName, mode: CompileMode, label: String, pinChoice: Boolean = true) {
        if (_state.value.running || sequencesBusy()) return
        val previous = _state.value
        _state.value = CompileUiState(
            running = true,
            startedAtMs = clock(),
            compileState = previous.compileState,
            stateReadAtMs = previous.stateReadAtMs,
            stateReading = previous.stateReading,
        )
        viewModelScope.launch(dispatcher) {
            if (pinChoice) compileActions.record(pkg.value, mode)
            compileActions.pollBeforeCompile()
            doCompile(pkg, mode, label)
        }
    }

    /**
     * Runs the shared compile pipeline, updates [_state], and returns the outcome. The single
     * choke point for every screen-initiated compile (manual, timed, measure): reports exactly
     * one onStart/onFinish pair per compile here so no path is missed and none double-reports.
     */
    private suspend fun doCompile(pkg: PackageName, mode: CompileMode, label: String): CompileEvent.Finished {
        // Sequences reach here without going through start(), so stamp the start here too.
        _state.value = _state.value.copy(startedAtMs = clock())
        _state.value = _state.value.copy(leftAlone = false)
        val result = compileActions.compile(pkg, mode, label, ::append)
        val finishedAt = clock()
        var badge: StatusBadge? = null
        if (result.success) {
            badge = try {
                DexoptParser.badge(checker.check(pkg.value))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StatusBadge.UNKNOWN
            }
        }
        val offer = result.success && try {
            store?.maintained?.first()?.let { pkg.value !in it } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        _state.value = _state.value.copy(
            running = false, result = result, badge = badge, finishedAtMs = finishedAt, offerKeepOptimized = offer,
        )
        readState(pkg)
        return result
    }

    /**
     * Reads [pkg]'s compile state from Android's records again and stamps the time. A failed read
     * shows [CompileState.UNKNOWN]; it never keeps showing an older answer as if it were current.
     * A second press while a read is in flight does nothing. A read that finishes after the screen
     * has opened another package writes nothing.
     */
    fun refreshState(pkg: PackageName) {
        if (_state.value.stateReading) return
        val generation = stateGeneration
        _state.value = _state.value.copy(stateReading = true)
        stateReadJob?.cancel()
        stateReadJob = viewModelScope.launch(dispatcher) { readState(pkg, generation) }
    }

    private suspend fun readState(pkg: PackageName, generation: Int = stateGeneration) {
        if (generation != stateGeneration) return
        _state.value = _state.value.copy(stateReading = true)
        val read = try {
            checker.state(pkg.value)
        } catch (e: CancellationException) {
            if (generation == stateGeneration) {
                _state.value = _state.value.copy(stateReading = false)
            }
            throw e
        } catch (_: Exception) {
            CompileState.UNKNOWN
        }
        if (generation != stateGeneration) return
        val at = clock()
        _state.value = _state.value.copy(compileState = read, stateReadAtMs = at, stateReading = false)
        onStateRead(pkg.value, read, at)
    }

    /** Ticks [pkg] so the maintenance engine keeps it compiled, then calls [onStored]; no-op without a store. */
    fun keepOptimized(pkg: PackageName, onStored: () -> Unit = {}) {
        val s = store ?: return
        viewModelScope.launch(dispatcher) {
            s.setMaintained(pkg.value, true)
            _state.value = _state.value.copy(offerKeepOptimized = false, kept = true)
            onStored()
        }
    }

    /** Unticks [pkg]; no-op without a store. */
    fun stopKeeping(pkg: PackageName) {
        val s = store ?: return
        viewModelScope.launch(dispatcher) {
            s.setMaintained(pkg.value, false)
            _state.value = _state.value.copy(kept = false)
        }
    }

    /** Reads whether [pkg] is ticked and whether it was left alone. Call after [reset] when a package is opened. */
    fun loadKept(pkg: PackageName) {
        val s = store ?: return
        viewModelScope.launch(dispatcher) {
            val kept = s.maintained.first().contains(pkg.value)
            val alone = s.leftAlone.first().contains(pkg.value)
            _state.value = _state.value.copy(kept = kept, leftAlone = alone)
        }
    }

    /** Keeps the open screen current when another reset path updates maintenance state. */
    suspend fun observeKept(pkg: PackageName) {
        val s = store ?: return
        s.maintained.combine(s.leftAlone) { maintained, alone ->
            (pkg.value in maintained) to (pkg.value in alone)
        }.collect { (kept, alone) ->
            _state.value = _state.value.copy(
                kept = kept,
                leftAlone = alone,
                offerKeepOptimized = if (alone) false else _state.value.offerKeepOptimized,
            )
        }
    }

    /** Re-reads kept and left-alone for [pkg] after a launch sequence; a left-alone app no longer offers Keep. */
    fun refreshAfterSequence(pkg: PackageName) {
        val s = store ?: return
        viewModelScope.launch(dispatcher) {
            val kept = s.maintained.first().contains(pkg.value)
            val alone = s.leftAlone.first().contains(pkg.value)
            _state.value = _state.value.copy(
                kept = kept,
                leftAlone = alone,
                offerKeepOptimized = if (alone) false else _state.value.offerKeepOptimized,
            )
        }
    }

    /** Shows the reset confirm view; ignored while a compile or a sequence owns the screen. */
    fun askReset() {
        if (_state.value.running || sequencesBusy()) return
        _state.value = _state.value.copy(reset = ResetState.Confirming)
    }

    /** Hides the reset confirm view and returns to idle. */
    fun cancelReset() {
        _state.value = _state.value.copy(reset = ResetState.Idle)
    }

    /**
     * Drops [pkg]'s compiled code. On success SideSpeed leaves the app alone until it is
     * compiled again from this screen, unticks it, forgets its stored last-compile record and
     * clears the finished dates; on failure nothing changes. Ignored
     * while a compile or a sequence owns the screen, like [start].
     */
    fun confirmReset(pkg: PackageName) {
        if (_state.value.running || sequencesBusy()) return
        _state.value = _state.value.copy(reset = ResetState.Running)
        viewModelScope.launch(dispatcher) {
            var finished: CompileEvent.Finished? = null
            try {
                val run = runner.reset(pkg)
                (recorder?.wrap(pkg.value, OpKind.RESET, null, run) ?: run).collect { e ->
                    when (e) {
                        is CompileEvent.Attempt -> append("$ ${e.command}")
                        is CompileEvent.Output -> append(e.line)
                        is CompileEvent.Finished -> finished = e
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // best effort: the missing Finished event below still reports failure
            }
            val ok = finished?.success == true
            if (ok) {
                store?.setLeftAlone(pkg.value, true)
                store?.setMaintained(pkg.value, false)
                store?.clearManualMode(pkg.value)
                prefs.clearLastCompile(pkg.value)
                loadKept(pkg)
            }
            _state.value = _state.value.copy(
                reset = if (ok) ResetState.Done else ResetState.Failed,
                leftAlone = if (ok) true else _state.value.leftAlone,
                startedAtMs = if (ok) 0L else _state.value.startedAtMs,
                finishedAtMs = if (ok) 0L else _state.value.finishedAtMs,
                offerKeepOptimized = if (ok) false else _state.value.offerKeepOptimized,
            )
            readState(pkg)
        }
    }

    /**
     * Loads the launch-timing state for [pkg]: whether SideSpeed can open the
     * app, the stored result, and whether a "before" run is still needed. Call
     * after [reset] when a package is opened.
     */
    fun loadLaunch(pkg: String) {
        val r = launches ?: return
        sharePkg = pkg
        _share.value = ShareState.Hidden
        lastShareStored = null
        confirmStoredAtMs = null
        progressJob?.cancel()
        progressJob = viewModelScope.launch(dispatcher) {
            r.progressFor(pkg).collect { p -> _launch.value = _launch.value.copy(busy = p?.busy, error = p?.error) }
        }
        storedJob?.cancel()
        storedJob = viewModelScope.launch(dispatcher) {
            val d = r.describe(pkg)
            shareInstalledVersion = d.version?.versionCode
            r.storedResults(pkg).collect { stored ->
                val stale = stored != null && d.version != null &&
                    (stored.versionCode != d.version.versionCode || stored.lastUpdateTime != d.version.lastUpdateTime)
                val needs = if (d.version == null) stored == null
                else needsBeforeMeasure(stored, d.version.versionCode, d.version.lastUpdateTime)
                _launch.value = _launch.value.copy(
                    launchable = d.launchable, stored = stored, stale = stale, needsBefore = needs, checked = true,
                )
                // The store re-emits the same result when an unrelated key changes
                // (e.g. marking this very result shared): only a new result recomputes.
                if (stored != lastShareStored) {
                    lastShareStored = stored
                    refreshShare()
                }
            }
        }
    }

    /** Builds the submission for the currently shown result, or null when it must not be shared. */
    private fun currentSubmission(removalId: String): BenchmarkSubmission? {
        val stored = _launch.value.stored ?: return null
        val installed = shareInstalledVersion ?: return null
        if (_launch.value.stale) return null
        return benchmarkSubmission(stored, installed, tvModel, androidApi, appVersion, removalId, socModel, ramGb)
    }

    /** Ready when a complete, current result exists that this TV has not shared yet. */
    private suspend fun refreshShare(allowClobber: Boolean = false) {
        if (!allowClobber) {
            when (_share.value) {
                is ShareState.Confirming, is ShareState.Sending, is ShareState.Failed -> return
                else -> Unit
            }
        }
        val shares = benchmarkShares
        val stored = _launch.value.stored
        val pkg = sharePkg
        _share.value = if (shares != null && stored != null && pkg != null && currentSubmission("") != null &&
            shares.sharedAt(pkg).first() != stored.atMs
        ) {
            ShareState.Ready
        } else {
            ShareState.Hidden
        }
    }

    /** Opens the confirm view showing the exact ID the Send will use. */
    fun onShare() {
        val shares = benchmarkShares ?: return
        if (currentSubmission("") == null) return
        if (_share.value != ShareState.Ready) return
        viewModelScope.launch(dispatcher) {
            val sub = currentSubmission(shares.previewRemovalId()) ?: return@launch
            confirmStoredAtMs = _launch.value.stored?.atMs
            _share.value = ShareState.Confirming(sub)
        }
    }

    /** Sends the shown submission; persists the shown ID first so shown == sent. */
    fun onSendShare() {
        val sub = when (val s = _share.value) {
            is ShareState.Confirming -> s.sub
            is ShareState.Failed -> s.sub
            else -> return
        }
        val shares = benchmarkShares ?: return
        val confirmedAtMs = confirmStoredAtMs ?: _launch.value.stored?.atMs ?: return
        _share.value = ShareState.Sending
        viewModelScope.launch(dispatcher) {
            when (shares.send(sub, confirmedAtMs)) {
                ShareOutcome.Sent -> _share.value = ShareState.Sent
                ShareOutcome.Failed -> _share.value = ShareState.Failed(sub)
            }
        }
    }

    /** Backs out of the confirm view; nothing is sent and no network call runs. */
    fun onCancelShare() {
        if (_share.value !is ShareState.Confirming && _share.value !is ShareState.Failed) return
        viewModelScope.launch(dispatcher) { refreshShare(allowClobber = true) }
    }

    fun setLaunchChecked(v: Boolean) {
        _launch.value = _launch.value.copy(checked = v)
    }

    /**
     * The Start-compile button path: times before and after when the checkbox
     * applies, otherwise a plain compile. Never runs from background
     * maintenance — only from this screen.
     */
    fun startMaybeTimed(pkg: PackageName, mode: CompileMode, label: String, pinChoice: Boolean = true): Job? {
        val r = launches
        val l = _launch.value
        if (r == null || !l.checked || !l.needsBefore || !l.launchable || l.busy != null) {
            start(pkg, mode, label, pinChoice = pinChoice)
            return null
        }
        if (_state.value.running || sequencesBusy()) return null
        val job = r.startTimed(pkg, mode) { p, m ->
            if (pinChoice) compileActions.record(p.value, m)
            doCompile(p, m, label)
        } ?: return null
        viewModelScope.launch(dispatcher) {
            job.join()
            refreshAfterSequence(pkg)
        }
        return job
    }

    /**
     * Option B: resets the app's compiled code, times it, compiles it back to
     * the app's previous mode (speed when unknown), times again, and stores
     * the pair. On any failure after the reset the app is recompiled first so
     * it is never left in the reset state.
     */
    fun measure(pkg: PackageName, label: String): Job? {
        val r = launches ?: return null
        if (_state.value.running || _launch.value.busy != null || sequencesBusy()) return null
        // The resetCompiled step runs through ToolsCommands, not doCompile, so it never
        // reports; the recompile back reports exactly once via doCompile.
        val job = r.measure(pkg) { p, m -> doCompile(p, m, label) } ?: return null
        viewModelScope.launch(dispatcher) {
            job.join()
            refreshAfterSequence(pkg)
        }
        return job
    }

    /**
     * Loads the home-compile state for [pkg]: whether it holds the HOME role and its stored
     * result. Call after [reset] when a package is opened; without a runner the section stays
     * hidden.
     */
    fun loadHome(pkg: String) {
        val r = homeCompile ?: return
        _home.value = HomeUiState()
        homeProgressJob?.cancel()
        homeProgressJob = viewModelScope.launch(dispatcher) {
            r.progressFor(pkg).collect { p -> _home.value = _home.value.copy(busy = p?.busy, error = p?.error, note = p?.note) }
        }
        homeStoredJob?.cancel()
        homeStoredJob = viewModelScope.launch(dispatcher) {
            val d = r.describe(pkg)
            r.storedResults(pkg).collect { s ->
                // Only the experiment's own result belongs here; a plain timed compile of the
                // same package (which on Android 14 never really reaches speed) must not show.
                val stored = s?.takeIf { it.homeCompile }
                val stale = stored != null && d.version != null &&
                    (stored.versionCode != d.version.versionCode || stored.lastUpdateTime != d.version.lastUpdateTime)
                _home.value = _home.value.copy(
                    visible = d.isCurrentHome && !d.fireOs,
                    stored = stored,
                    stale = stale,
                )
            }
        }
    }

    /**
     * Starts the measured speed experiment for the current Home holder: times it, switches the
     * default Home aside so the speed compile applies, verifies the badge, times again, and keeps
     * speed only on a FASTER verdict. The speed compile reports through [doCompile] like every
     * other screen-initiated compile; null when another sequence is running.
     */
    fun trySpeed(pkg: PackageName, label: String): Job? {
        val r = homeCompile ?: return null
        if (_state.value.running || sequencesBusy()) return null
        val before = _state.value.result
        val job = r.start(pkg) { p, m -> doCompile(p, m, label) } ?: return null
        viewModelScope.launch(dispatcher) {
            job.join()
            val cur = _state.value
            if (clearsResultAfterHomeRun(before, cur.result)) {
                _state.value = cur.copy(result = null, offerKeepOptimized = false)
            }
            refreshAfterSequence(pkg)
        }
        return job
    }

    private fun append(line: String) {
        _state.value = _state.value.let { it.copy(log = (it.log + line).takeLast(MAX_LOG_LINES)) }
    }
}
