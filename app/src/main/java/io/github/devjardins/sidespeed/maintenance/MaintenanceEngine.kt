package io.github.devjardins.sidespeed.maintenance

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.DexoptParser
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.ui.text.StringLookup
import io.github.devjardins.sidespeed.ui.text.resolve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

enum class JobPhase { WAITING, RUNNING, RETRY }

data class MaintenanceState(
    val maintained: Set<String> = emptySet(),
    /** Only apps with work queued, running, or a failure awaiting retry. */
    val phases: Map<String, JobPhase> = emptyMap(),
    val helperDown: Boolean = false,
    val waitingForPlayback: Boolean = false,
    val gaveUp: Set<String> = emptySet(),
    val lowStorage: Set<String> = emptySet(),
) {
    val queueLength: Int get() = phases.values.count { it == JobPhase.WAITING || it == JobPhase.RUNNING }
}

/**
 * Keeps maintained apps compiled. One serial queue, one worker; [scan] is idempotent and safe to call from any trigger.
 * The queue has no storage: it is rebuilt from staleness (see [isStale]) after a restart.
 */
class MaintenanceEngine(
    private val source: AppSource,
    private val store: MaintenanceStore,
    private val prefs: Prefs,
    private val runCompile: (PackageName, CompileMode) -> Flow<CompileEvent>,
    private val helperUp: suspend () -> Boolean,
    /** Current compiler badge per package from one status call; may throw, then staleness falls back to time alone. */
    private val badges: suspend (Collection<String>) -> Map<String, StatusBadge> = { emptyMap() },
    private val scope: CoroutineScope,
    private val ownPackage: String,
    private val strings: StringLookup,
    /** Package with an in-flight launch measurement; never compiled or queued while set. */
    private val measuring: () -> String? = { null },
    /** Fires once per helper down→up transition so a pending restore can retry. */
    private val onHelperUp: () -> Unit = {},
    private val status: CompileStatus? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryDelayMs: Long = 30 * 60_000L,
    private val maxRetries: Int = 3,
    private val helperPollMs: Long = 30_000L,
    private val playing: () -> Boolean = { false },
    private val playbackPollMs: Long = 60_000L,
    private val readFilter: suspend (String) -> String? = { null },
    private val freeBytes: () -> Long? = { null },
    /** Free bytes below which a speed compile is skipped (the person's floor; read on every check). */
    private val spaceFloor: suspend () -> Long = { CompileFloor.DEFAULT.bytes },
    /** Tags real launch times with the pre-compile filter; a failed poll never blocks a compile. */
    private val beforeCompile: suspend () -> Unit = {},
    /** The compile setting picked for each app (from real launch times, or the person's own choice). */
    private val target: suspend (AppEntry) -> CompileMode = { app -> prefs.lastCompile(app.packageName).first()?.mode ?: CompileMode.SPEED },
    /** Triggers a rescan when external learned inputs (samples, summaries, recommendations) change. */
    private val rescanTriggers: Flow<Unit> = emptyFlow(),
) {
    private class Failure(val updateTime: Long, val mode: CompileMode, val attempts: Int, val due: Boolean)
    private data class Done(val updateTime: Long, val mode: CompileMode)

    private val _state = MutableStateFlow(MaintenanceState())
    val state: StateFlow<MaintenanceState> = _state.asStateFlow()

    private val lock = Any()
    private val queue = LinkedHashSet<String>()
    private val priorityOneShot = LinkedHashSet<String>()
    private val oneShotTargets = LinkedHashSet<String>()
    private val reRequested = HashSet<String>()
    private var running: String? = null
    private var maintainedNow: Set<String> = emptySet()
    private var helperDown = false
    private var waitingForPlayback = false
    private val failures = HashMap<String, Failure>()
    private val lowStorageSkipped = HashSet<String>()

    /** `lastUpdateTime` and mode of each completed install, including when Android kept its old compile state. */
    private val done = HashMap<String, Done>()
    private val scanLock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            combine(
                store.maintained.distinctUntilChanged(),
                store.mode.distinctUntilChanged(),
                store.learnedPicks.distinctUntilChanged(),
                store.manualModes.distinctUntilChanged(),
                store.compileFloor.distinctUntilChanged(),
            ) { _, _, _, _, _ -> }
                .catch { }
                .collect { doScan() }
        }
        scope.launch {
            rescanTriggers.catch { }.collect { doScan() }
        }
        scope.launch { for (ignored in wake) drain() }
    }

    /** Finds stale maintained apps and enqueues them; prunes ticked apps that are no longer installed. */
    fun scan() {
        scope.launch { doScan() }
    }

    /** Suspends until no maintenance compile is running for [pkg]. */
    suspend fun awaitNotRunning(pkg: String) {
        state.first { it.phases[pkg] != JobPhase.RUNNING }
    }

    /** Manually retries [pkg], including when Android kept the old compile state. */
    fun retry(pkg: String) {
        if (pkg == ownPackage || !PackageNames.isValid(pkg)) return
        synchronized(lock) {
            failures.remove(pkg)
            done.remove(pkg)
            priorityOneShot.add(pkg)
            if (running == pkg) reRequested.add(pkg)
        }
        scan()
    }

    /**
     * Requests a priority one-shot compile for [pkg] (typically right after a remote install).
     * When [keepOptimized] is true, also adds [pkg] to the maintained set.
     * Never compiles [ownPackage], uninstalled packages, or a package currently under launch measurement.
     */
    suspend fun requestCompile(pkg: String, keepOptimized: Boolean): Boolean {
        if (pkg == ownPackage || !PackageNames.isValid(pkg)) return false
        val app = source.find(pkg) ?: return false
        store.setLeftAlone(pkg, false)
        if (pkg == measuring()) {
            if (keepOptimized) store.setMaintained(pkg, true)
            return false
        }
        val desired = target(app)
        synchronized(lock) {
            failures.remove(pkg)
            done.remove(pkg)
            if (desired == CompileMode.SPEED_PROFILE) lowStorageSkipped.remove(pkg)
            priorityOneShot.add(pkg)
            if (running == pkg) reRequested.add(pkg)
        }
        enqueue(pkg)
        if (keepOptimized) store.setMaintained(pkg, true)
        status?.bumpRequestSeq()
        publish()
        return true
    }

    /**
     * Clears retry backoffs and triggers an immediate optimization pass.
     * When armed, compiles stale maintained/covered apps; when unarmed (`SELECTED` with no ticked apps),
     * runs a one-shot pass over stale sideloaded apps without modifying stored mode or ticked apps.
     */
    suspend fun requestOptimizeNow(): Int = scanLock.withLock {
        synchronized(lock) { failures.clear() }
        val ticked = store.maintained.first()
        val mode = store.mode.first()
        var newlyEnqueued = 0
        if (!isArmed(mode, ticked)) {
            val skip = measuring()
            val sideloaded = source.list().filter {
                it.isSideloaded &&
                    it.packageName != ownPackage &&
                    it.packageName != skip &&
                    PackageNames.isValid(it.packageName)
            }
            val apps = sideloaded.associateBy { it.packageName }
            val notApplied = notAppliedPackages(store.history.first(), apps)
            val badgeByPkg = fetchBadges(apps.keys)
            for (app in sideloaded) {
                val last = prefs.lastCompile(app.packageName).first()
                val desired = target(app)
                if (needsCompile(app, last, badgeByPkg[app.packageName], desired) &&
                    enqueueEligible(app, notApplied, desired, keepOneShot = true)
                ) newlyEnqueued++
            }
        }
        val scanEnqueued = scanOnce()
        status?.bumpRequestSeq()
        maxOf(newlyEnqueued + scanEnqueued, _state.value.queueLength)
    }

    /** Storage or PackageManager errors must never kill the process; the next trigger retries. */
    private suspend fun doScan() = scanLock.withLock {
        try {
            scanOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun scanOnce(): Int {
        val floor = floorBytes()
        synchronized(lock) {
            if (lowStorageSkipped.isNotEmpty() && freeBytes()?.let { it >= floor } == true) {
                lowStorageSkipped.clear()
            }
        }
        val ticked = store.maintained.first()
        val mode = store.mode.first()
        val tickedApps = ticked.mapNotNull { p -> source.find(p) ?: run { store.setMaintained(p, false); null } }
        val all = if (mode == AutoOptimizeMode.SELECTED) emptyList() else source.list()
        val skip = measuring()
        val set = maintainedApps(mode, tickedApps, all, ownPackage, skip, store.leftAlone.first())
        val names = set.map { it.packageName }.toSet()
        val extraNames = synchronized(lock) {
            if (skip != null) {
                priorityOneShot.remove(skip)
                oneShotTargets.remove(skip)
                reRequested.remove(skip)
            }
            priorityOneShot.remove(ownPackage)
            oneShotTargets.remove(ownPackage)
            reRequested.remove(ownPackage)
            (priorityOneShot + oneShotTargets) - names
        }
        val extraApps = extraNames.mapNotNull { p ->
            source.find(p) ?: run {
                synchronized(lock) {
                    priorityOneShot.remove(p)
                    oneShotTargets.remove(p)
                    reRequested.remove(p)
                }
                null
            }
        }
        val apps = (set + extraApps).associateBy { it.packageName }
        val notApplied = notAppliedPackages(store.history.first(), apps)
        synchronized(lock) {
            maintainedNow = names
            val retained = names + priorityOneShot + oneShotTargets
            queue.retainAll(retained)
            failures.entries.removeAll { (pkg, failure) ->
                pkg !in retained || apps[pkg]?.let { it.lastUpdateTime != failure.updateTime } == true
            }
        }
        val badgeByPkg = fetchBadges(names)
        var enqueued = 0
        for (app in set) {
            val last = prefs.lastCompile(app.packageName).first()
            val desired = target(app)
            val isOneShot = synchronized(lock) {
                app.packageName in priorityOneShot || app.packageName in oneShotTargets
            }
            if ((isOneShot || needsCompile(app, last, badgeByPkg[app.packageName], desired)) &&
                enqueueEligible(app, notApplied, desired)
            ) enqueued++
        }
        for (app in extraApps) {
            val desired = target(app)
            if (enqueueEligible(app, notApplied, desired)) enqueued++
        }
        publish()
        return enqueued
    }

    /** The floor, or [CompileFloor.DEFAULT] when it can't be read. */
    private suspend fun floorBytes(): Long = try {
        spaceFloor()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        CompileFloor.DEFAULT.bytes
    }

    private suspend fun fetchBadges(names: Set<String>): Map<String, StatusBadge> =
        if (names.isEmpty()) emptyMap() else try {
            badges(names)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }

    private fun enqueueEligible(
        app: AppEntry,
        notApplied: Set<String>,
        desired: CompileMode,
        keepOneShot: Boolean = false,
    ): Boolean = synchronized(lock) {
        val pkg = app.packageName
        if (desired == CompileMode.SPEED && pkg in notApplied && pkg !in priorityOneShot) return false
        val failure = failures[pkg]
        if (failure != null && failure.updateTime == app.lastUpdateTime) {
            if (failure.mode != desired) failures.remove(pkg)
            else if (!failure.due) return false
        }
        if (done[pkg] == Done(app.lastUpdateTime, desired)) return false
        if (desired == CompileMode.SPEED_PROFILE) lowStorageSkipped.remove(pkg)
        if (keepOneShot) oneShotTargets.add(pkg)
        enqueue(pkg)
    }

    private fun enqueue(pkg: String): Boolean {
        val added = synchronized(lock) { pkg != running && pkg !in lowStorageSkipped && queue.add(pkg) }
        if (added) wake.trySend(Unit)
        return added
    }

    private suspend fun drain() {
        while (true) {
            val pkg = synchronized(lock) {
                priorityOneShot.firstOrNull { it in queue } ?: queue.firstOrNull()
            } ?: run {
                setWaitingForPlayback(false)
                return
            }
            // A launch sequence owns this package right now: drop it (its own
            // recompile is the maintenance), a later scan re-adds it if stale.
            if (pkg == measuring()) {
                synchronized(lock) {
                    queue.remove(pkg)
                    priorityOneShot.remove(pkg)
                    oneShotTargets.remove(pkg)
                    reRequested.remove(pkg)
                }
                publish()
                continue
            }
            if (!helperUp()) {
                setHelperDown(true)
                delay(helperPollMs)
                continue
            }
            setHelperDown(false)
            val playbackActive = playing()
            setWaitingForPlayback(playbackActive)
            if (playbackActive) {
                delay(playbackPollMs)
                continue
            }
            val taken = synchronized(lock) { (queue.remove(pkg)).also { if (it) running = pkg } }
            if (!taken) continue
            publish()
            try {
                runJob(pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                val requeue = synchronized(lock) {
                    running = null
                    reRequested.remove(pkg)
                }
                if (requeue) enqueue(pkg)
                publish()
            }
            doScan()
        }
    }

    private suspend fun runJob(pkg: String) {
        beforeCompile()
        val app = source.find(pkg) ?: run {
            store.setMaintained(pkg, false)
            dropOneShot(pkg, force = true)
            return
        }
        val name = PackageName.parse(pkg) ?: run {
            dropOneShot(pkg, force = true)
            return
        }
        val mode = target(app)
        // A launch sequence may have started after this job was taken: never compile under it.
        if (pkg == measuring()) {
            dropOneShot(pkg, force = true)
            return
        }
        if (mode == CompileMode.SPEED && freeBytes()?.let { it < floorBytes() } == true) {
            synchronized(lock) { lowStorageSkipped.add(pkg) }
            recordHistory(app, JobMessage.LOW_STORAGE, success = false)
            return
        }
        val start = clock()
        status?.onStart(pkg, app.label, mode.arg)
        var finished: CompileEvent.Finished? = null
        try {
            runCompile(name, mode).collect { if (it is CompileEvent.Finished) finished = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotEmpty() }
            finished = CompileEvent.Finished(false, false, CompileOutcome.Error(detail))
        }
        val result = finished ?: CompileEvent.Finished(false, false, CompileOutcome.Failure)
        when {
            result.success -> {
                val jobMessage = successMessage(pkg, mode)
                val applied = jobMessage != JobMessage.NOT_APPLIED
                status?.onFinish(pkg, app.label, applied)
                // An update that lands mid-compile stays newer than this attempt.
                if (applied) prefs.setLastCompile(pkg, LastCompile(start, mode))
                synchronized(lock) {
                    if (pkg !in reRequested) {
                        done[pkg] = Done(app.lastUpdateTime, mode)
                        failures.remove(pkg)
                    }
                }
                dropOneShot(pkg, force = false)
                val recordedAt = if (applied) clock() else start
                recordHistory(app, jobMessage, success = applied, at = recordedAt)
            }
            !helperUp() -> {
                status?.onHelperLost()
                synchronized(lock) { queue.add(pkg) }
            }
            else -> {
                status?.onFinish(pkg, app.label, false)
                val (jobMessage, detail) = classifyJobFailure(result.outcome)
                recordHistory(app, jobMessage, success = false, detail = detail)
                val failure = synchronized(lock) {
                    if (pkg in reRequested) {
                        null
                    } else {
                        val attempts = failures[pkg]
                            ?.takeIf { it.updateTime == app.lastUpdateTime && it.mode == mode }
                            ?.attempts?.plus(1) ?: 1
                        Failure(app.lastUpdateTime, mode, attempts, false).also { failures[pkg] = it }
                    }
                }
                if (failure != null) {
                    if (failure.attempts <= maxRetries) {
                        scope.launch {
                            delay(retryDelayMs)
                            synchronized(lock) {
                                if (failures[pkg] === failure) {
                                    failures[pkg] = Failure(failure.updateTime, failure.mode, failure.attempts, true)
                                }
                            }
                            scan()
                        }
                    } else {
                        dropOneShot(pkg, force = false)
                    }
                }
            }
        }
    }

    private suspend fun successMessage(pkg: String, mode: CompileMode): JobMessage {
        if (mode != CompileMode.SPEED) return JobMessage.SUCCESS
        val filter = try {
            readFilter(pkg)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return JobMessage.SUCCESS_UNCHECKED
        return if (DexoptParser.rank(filter) >= DexoptParser.rank(mode.arg)) {
            JobMessage.SUCCESS
        } else {
            JobMessage.NOT_APPLIED
        }
    }

    private suspend fun recordHistory(
        app: AppEntry,
        outcome: JobMessage,
        success: Boolean,
        detail: String? = null,
        at: Long = clock(),
    ) {
        val message = outcome.text(detail).resolve(strings, rtl = false)
        store.addHistory(JobRecord(app.packageName, app.label, at, success, message, outcome.name, detail))
    }

    private fun dropOneShot(pkg: String, force: Boolean) = synchronized(lock) {
        if (force) reRequested.remove(pkg)
        if (force || pkg !in reRequested) {
            priorityOneShot.remove(pkg)
            oneShotTargets.remove(pkg)
        }
    }

    private fun classifyJobFailure(outcome: CompileOutcome): Pair<JobMessage, String?> = when (outcome) {
        CompileOutcome.Success, CompileOutcome.Failure -> JobMessage.FAILURE to null
        CompileOutcome.ConnectionLost -> JobMessage.CONNECTION_LOST to null
        is CompileOutcome.Error -> JobMessage.ERROR to outcome.detail?.takeIf { it.isNotEmpty() }
    }

    private fun setHelperDown(down: Boolean) {
        val wasDown = synchronized(lock) {
            val was = helperDown
            helperDown = down
            if (down) waitingForPlayback = false
            was
        }
        // The drain loop calls with false on every pass while up; fire only on the transition.
        if (wasDown && !down) runCatching { onHelperUp() }
        status?.setHelperDown(down)
        publish()
    }

    private fun setWaitingForPlayback(waiting: Boolean) {
        synchronized(lock) {
            if (waitingForPlayback == waiting) return
            waitingForPlayback = waiting
        }
        publish()
    }

    private fun publish() {
        val (queueSize, nextState) = synchronized(lock) {
            val phases = LinkedHashMap<String, JobPhase>()
            queue.forEach { phases[it] = JobPhase.WAITING }
            running?.let { phases[it] = JobPhase.RUNNING }
            val gaveUp = mutableSetOf<String>()
            for ((pkg, failure) in failures) {
                if (failure.attempts > maxRetries) gaveUp.add(pkg)
                else if (pkg !in phases && pkg !in lowStorageSkipped) phases[pkg] = JobPhase.RETRY
            }
            queue.size to MaintenanceState(
                maintained = maintainedNow,
                phases = phases,
                helperDown = helperDown,
                waitingForPlayback = waitingForPlayback && queue.isNotEmpty(),
                gaveUp = gaveUp,
                lowStorage = lowStorageSkipped.toSet(),
            )
        }
        status?.setQueueWaiting(queueSize)
        status?.setRetrying(nextState.phases.values.count { it == JobPhase.RETRY })
        _state.value = nextState
    }
}
