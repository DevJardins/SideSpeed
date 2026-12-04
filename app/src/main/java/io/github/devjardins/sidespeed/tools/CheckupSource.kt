package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

sealed interface FixOutcome {
    data class Freed(val bytes: Long) : FixOutcome
    data class Queued(val count: Int) : FixOutcome
    data object Restored : FixOutcome
    data object Opened : FixOutcome
    data object Busy : FixOutcome
    data object HelperDown : FixOutcome
    data class Failed(val reason: UiText, val code: String = "FAILED") : FixOutcome
}

/**
 * Gathers the check-up [Snapshot], assesses it, and runs one-press fixes.
 * [gather] is the AppContainer lambda built from the existing sources; it runs
 * on [Dispatchers.IO]. The assessed [result] is cached for [cacheMs] and kept
 * when a later gather throws.
 *
 * A single [Mutex] guards refresh, single fixes, and Fix all across the TV UI
 * and remote Companion requests.
 */
class CheckupSource(
    private val gather: suspend () -> Snapshot,
    private val clean: suspend () -> CleanupRecord?,
    private val optimizeNow: suspend () -> Int,
    private val retry: (String) -> Unit,
    private val gaveUpPackages: () -> Set<String>,
    private val restore: suspend () -> Unit,
    private val helperUp: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheMs: Long = 60_000L,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _result = MutableStateFlow<CheckupResult?>(null)
    private val _lastSnapshot = MutableStateFlow<Snapshot?>(null)
    private val _checkedAtMs = MutableStateFlow<Long?>(null)
    private val _busy = MutableStateFlow<FixAction?>(null)
    private val _fixAllBusy = MutableStateFlow(false)
    private val _refreshing = MutableStateFlow(false)

    /** Null until the first [refresh]. */
    val result: StateFlow<CheckupResult?> = _result.asStateFlow()
    val lastSnapshot: StateFlow<Snapshot?> = _lastSnapshot.asStateFlow()
    val checkedAtMs: StateFlow<Long?> = _checkedAtMs.asStateFlow()
    val busy: StateFlow<FixAction?> = _busy.asStateFlow()
    val fixAllBusy: StateFlow<Boolean> = _fixAllBusy.asStateFlow()
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    val isBusy: Boolean get() = _busy.value != null || _fixAllBusy.value || _refreshing.value

    private var lastGatherMs: Long? = null

    /** Reuses the cached result within [cacheMs] unless [force]. A throwing gather keeps the previous result. */
    suspend fun refresh(force: Boolean = false) = mutex.withLock {
        refreshUnlocked(force)
    }

    /** False when busy; otherwise [refresh] with `force = true` and true. */
    suspend fun tryRefresh(): Boolean {
        if (!mutex.tryLock()) return false
        try {
            refreshUnlocked(force = true)
            return true
        } finally {
            mutex.unlock()
        }
    }

    /** Runs one fix, then re-assesses. */
    suspend fun fix(action: FixAction): FixOutcome = mutex.withLock {
        fixUnlocked(action)
    }

    /** Null when Check-up or the requested action is already running. */
    suspend fun tryFix(action: FixAction): FixOutcome? {
        if (!mutex.tryLock()) return null
        try {
            return fixUnlocked(action).takeUnless { it == FixOutcome.Busy }
        } finally {
            mutex.unlock()
        }
    }

    /** Runs the safe fixes in [fixAllOrder]; refreshes first if cold, stops at the first [FixOutcome.HelperDown], then re-assesses once. */
    suspend fun fixAll(): List<FixOutcome> = mutex.withLock {
        fixAllUnlocked().map { it.second }
    }

    /** Null when busy. Refreshes first when [result] is null. */
    suspend fun tryFixAll(
        onFixDone: (FixAction, FixOutcome) -> Unit = { _, _ -> },
    ): List<Pair<FixAction, FixOutcome>>? {
        if (!mutex.tryLock()) return null
        try {
            return fixAllUnlocked(onFixDone)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun refreshUnlocked(force: Boolean) {
        val last = lastGatherMs
        if (!force && last != null && clock() - last < cacheMs) return
        _refreshing.value = true
        try {
            val snapshot = try {
                withContext(io) { gather() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return
            }
            _lastSnapshot.value = snapshot
            _result.value = assess(snapshot)
            _checkedAtMs.value = clock()
            lastGatherMs = _checkedAtMs.value
        } finally {
            _refreshing.value = false
        }
    }

    private suspend fun fixUnlocked(action: FixAction): FixOutcome {
        _busy.value = action
        try {
            val outcome = runFix(action)
            if (outcome != FixOutcome.Busy) refreshUnlocked(force = true)
            return outcome
        } finally {
            _busy.value = null
        }
    }

    private suspend fun fixAllUnlocked(
        onFixDone: (FixAction, FixOutcome) -> Unit = { _, _ -> },
    ): List<Pair<FixAction, FixOutcome>> {
        _fixAllBusy.value = true
        try {
            if (_result.value == null) {
                refreshUnlocked(force = true)
            }
            val ordered = when (val current = _result.value) {
                is CheckupResult.Findings -> fixAllOrder(current.items)
                else -> emptyList()
            }
            val outcomes = mutableListOf<Pair<FixAction, FixOutcome>>()
            for (finding in ordered) {
                val outcome = runFix(finding.fix)
                outcomes += finding.fix to outcome
                onFixDone(finding.fix, outcome)
                if (outcome == FixOutcome.HelperDown) break
            }
            refreshUnlocked(force = true)
            return outcomes
        } finally {
            _fixAllBusy.value = false
        }
    }

    private suspend fun runFix(action: FixAction): FixOutcome = when (action) {
        FixAction.CLEAN_UP -> {
            val record = clean()
            if (record == null) {
                FixOutcome.Busy
            } else if (record.skipped == SkipReason.HELPER_DOWN.name) {
                FixOutcome.HelperDown
            } else if (record.skipped != null) {
                val code = SkipReason.entries.firstOrNull { it.name == record.skipped }?.name ?: "FAILED"
                FixOutcome.Failed(record.skipText()!!, code = code)
            } else {
                FixOutcome.Freed(record.freedBytes ?: 0)
            }
        }
        FixAction.OPTIMIZE_NOW -> {
            if (!helperUp()) FixOutcome.HelperDown else FixOutcome.Queued(optimizeNow())
        }
        FixAction.RETRY_FAILED -> {
            if (!helperUp()) {
                FixOutcome.HelperDown
            } else {
                val packages = gaveUpPackages()
                packages.forEach(retry)
                FixOutcome.Queued(packages.size)
            }
        }
        FixAction.RESTORE_APP -> {
            if (!helperUp()) FixOutcome.HelperDown else {
                restore()
                FixOutcome.Restored
            }
        }
        FixAction.OPEN_REBOOT_RECOVERY, FixAction.OPEN_MY_APPS -> FixOutcome.Opened
    }
}
