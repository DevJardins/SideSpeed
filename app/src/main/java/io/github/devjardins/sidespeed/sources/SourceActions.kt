package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What adding a source did. The TV screen and the Companion calls map these to copy or codes. */
sealed interface SourceAddOutcome {
    data class Added(val source: AppSource) : SourceAddOutcome
    data class Invalid(val problem: SourceUrlProblem) : SourceAddOutcome
    /** An F-Droid repo address names another app than the one picked. */
    data object WrongPackage : SourceAddOutcome
    /** The app is not installed, is a system app, or came from a store. */
    data object NotEligible : SourceAddOutcome
    data object Duplicate : SourceAddOutcome
    data object Full : SourceAddOutcome
    /** The stored list could not be read, so nothing was added. */
    data object StoreError : SourceAddOutcome
}

/**
 * A forced check stays quiet when the last completed check is this fresh.
 * The daily scheduler keeps its own 24 h rule; this only calms repeated
 * forced checks (a Companion call right after the TV screen, or two calls).
 */
const val FORCED_CHECK_COOLDOWN_MS = 60_000L

/**
 * The one place sources are changed from, so the TV screen and the Companion
 * apply the same rules. In phase 1 every source belongs to an installed,
 * sideloaded app picked when it is added ([pkg]); SideSpeed itself is refused.
 *
 * @param checkNow runs one check of an id unless its last completed check is
 * younger than the given age (production: [SourceCheck.checkOneNow], which
 * judges freshness under its own lock).
 * @param scope where [checkSoon] runs its fire-and-forget checks.
 */
class SourceActions(
    private val store: SourceStore,
    checkNow: suspend (id: String, minAgeMs: Long) -> SourceCheckResult,
    private val scope: CoroutineScope,
    private val eligible: (pkg: String) -> Boolean,
    private val ownPackage: String,
    private val clock: () -> Long,
) {
    private val runCheck = checkNow
    private val pendingLock = Any()

    /** One fire-and-forget check per id; each job removes only its own entry. */
    private val pendingChecks = mutableMapOf<String, Job>()

    suspend fun add(rawUrl: String, pkg: String): SourceAddOutcome {
        if (pkg == ownPackage || !eligible(pkg)) return SourceAddOutcome.NotEligible
        val parsed = when (val r = SourceUrl.parse(rawUrl)) {
            is SourceUrlResult.Invalid -> return SourceAddOutcome.Invalid(r.problem)
            is SourceUrlResult.Ok -> r
        }
        if (parsed.packageName != null && parsed.packageName != pkg) return SourceAddOutcome.WrongPackage
        return when (val added = store.add(parsed.kind, parsed.url, pkg, clock())) {
            is AddResult.Added -> {
                this.checkSoon(added.source.id)
                SourceAddOutcome.Added(added.source)
            }
            AddResult.Duplicate -> SourceAddOutcome.Duplicate
            AddResult.Full -> SourceAddOutcome.Full
            AddResult.StoreError -> SourceAddOutcome.StoreError
        }
    }

    /**
     * Removes a source, then cancels its pending fire-and-forget check, if
     * any. A failed store write throws before the check is touched.
     */
    suspend fun remove(id: String): Boolean {
        val removed = store.remove(id)
        synchronized(pendingLock) { pendingChecks.remove(id) }?.cancel()
        return removed
    }

    /**
     * Changes one source's pre-release flag and/or asset filter in a single
     * store write. Null [prerelease] leaves the flag alone; [filter] only
     * applies when [setFilter] is true (null clears). An invalid glob refuses
     * without writing, as does a missing row.
     */
    suspend fun applySettings(id: String, prerelease: Boolean?, filter: String?, setFilter: Boolean): Boolean {
        if (setFilter && filter != null && !AssetGlob.isValid(filter)) return false
        return store.update(id) { old ->
            old.copy(
                includePrereleases = prerelease ?: old.includePrereleases,
                assetFilter = if (setFilter) filter else old.assetFilter,
            )
        } != null
    }

    suspend fun setIncludePrereleases(id: String, on: Boolean): Boolean =
        applySettings(id, prerelease = on, filter = null, setFilter = false)

    /** Null clears the filter; anything else must pass [AssetGlob.isValid]. */
    suspend fun setAssetFilter(id: String, filter: String?): Boolean =
        applySettings(id, prerelease = null, filter = filter, setFilter = true)

    /**
     * Forced check of one source: awaits the whole check, so a caller holding
     * an effect lock (the Companion's `source_check` job) holds it until the
     * check really finishes. A check completed within [FORCED_CHECK_COOLDOWN_MS]
     * makes it return [SourceCheckResult.FRESH] with no network call.
     */
    suspend fun checkNow(id: String): SourceCheckResult = runCheck(id, FORCED_CHECK_COOLDOWN_MS)

    /**
     * Fire-and-forget check, coalesced: at most one pending check per id, and
     * it goes through the same cooldown as [checkNow]. A second request while
     * one is still pending is dropped.
     */
    fun checkSoon(id: String) {
        val job = synchronized(pendingLock) {
            // A published job counts as pending until it completes, started or not.
            if (pendingChecks[id]?.isCompleted == false) return
            val self = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    runCheck(id, FORCED_CHECK_COOLDOWN_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed background check leaves the source as it was.
                }
            }
            pendingChecks[id] = self
            // Runs on every completion, including a cancel before the body starts.
            self.invokeOnCompletion {
                synchronized(pendingLock) { if (pendingChecks[id] === self) pendingChecks.remove(id) }
            }
            self
        }
        job.start()
    }

    /** Ids with a fire-and-forget check still pending (tests). */
    internal fun pendingIds(): Set<String> = synchronized(pendingLock) { pendingChecks.keys.toSet() }
}
