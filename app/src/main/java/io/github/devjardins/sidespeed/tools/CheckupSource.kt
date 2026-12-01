package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

sealed interface FixOutcome {
    data class Freed(val bytes: Long) : FixOutcome
    data class Queued(val count: Int) : FixOutcome
    data object Restored : FixOutcome
    data object Opened : FixOutcome
    data object HelperDown : FixOutcome
    data class Failed(val reason: UiText) : FixOutcome
}

/**
 * Gathers the check-up [Snapshot], assesses it, and runs one-press fixes.
 * [gather] is the AppContainer lambda built from the existing sources; it runs
 * on [Dispatchers.IO]. The assessed [result] is cached for [cacheMs] and kept
 * when a later gather throws.
 */
class CheckupSource(
    private val gather: suspend () -> Snapshot,
    private val clean: suspend () -> CleanupRecord,
    private val optimizeNow: suspend () -> Int,
    private val retry: (String) -> Unit,
    private val gaveUpPackages: () -> Set<String>,
    private val restore: suspend () -> Unit,
    private val helperUp: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheMs: Long = 60_000L,
) {
    private val _result = MutableStateFlow<CheckupResult?>(null)
    private val _checkedAtMs = MutableStateFlow<Long?>(null)

    /** Null until the first [refresh]. */
    val result: StateFlow<CheckupResult?> = _result.asStateFlow()
    val checkedAtMs: StateFlow<Long?> = _checkedAtMs.asStateFlow()

    private var lastGatherMs: Long? = null

    /** Reuses the cached result within [cacheMs] unless [force]. A throwing gather keeps the previous result. */
    suspend fun refresh(force: Boolean = false) {
        val last = lastGatherMs
        if (!force && last != null && clock() - last < cacheMs) return
        val snapshot = try {
            withContext(Dispatchers.IO) { gather() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        _result.value = assess(snapshot)
        _checkedAtMs.value = clock()
        lastGatherMs = _checkedAtMs.value
    }

    /** Runs one fix, then re-assesses. */
    suspend fun fix(action: FixAction): FixOutcome {
        val outcome = runFix(action)
        refresh(force = true)
        return outcome
    }

    /** Runs the safe fixes in [fixAllOrder]; stops at the first [FixOutcome.HelperDown], then re-assesses once. */
    suspend fun fixAll(): List<FixOutcome> {
        val ordered = when (val current = result.value) {
            is CheckupResult.Findings -> fixAllOrder(current.items)
            else -> emptyList()
        }
        val outcomes = mutableListOf<FixOutcome>()
        for (finding in ordered) {
            val outcome = runFix(finding.fix)
            outcomes += outcome
            if (outcome == FixOutcome.HelperDown) break
        }
        refresh(force = true)
        return outcomes
    }

    private suspend fun runFix(action: FixAction): FixOutcome = when (action) {
        FixAction.CLEAN_UP -> {
            val record = clean()
            if (record.skipped == SkipReason.HELPER_DOWN.name) {
                FixOutcome.HelperDown
            } else if (record.skipped != null) {
                FixOutcome.Failed(record.skipText()!!)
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
