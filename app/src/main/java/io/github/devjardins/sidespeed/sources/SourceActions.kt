package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.flow.first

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
 * @param checkNow awaits one forced check (the production one serialises
 * overlapping checks in [SourceCheck]); true when the state is fresh after it.
 * @param checkSoon fires one check without awaiting it (the production one
 * launches it on the app scope); only [add] uses it.
 */
class SourceActions(
    private val store: SourceStore,
    checkNow: suspend (id: String) -> Boolean,
    checkSoon: (id: String) -> Unit,
    private val eligible: (pkg: String) -> Boolean,
    private val ownPackage: String,
    private val clock: () -> Long,
) {
    private val awaitCheck = checkNow
    private val fireCheck = checkSoon
    private val pendingLock = Any()

    /**
     * Ids with a fire-and-forget check outstanding that no forced check has
     * superseded yet. A second [checkSoon] while pending is dropped.
     */
    private val pendingChecks = mutableSetOf<String>()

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
        }
    }

    suspend fun remove(id: String): Boolean = store.remove(id)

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
     * returns true at once with no network call. Returns false only when
     * nothing ran: an unknown id, a kind with no resolver, or a spent
     * rate-limit budget. Either way a forced check supersedes a pending
     * fire-and-forget one for the same id.
     */
    suspend fun checkNow(id: String): Boolean {
        try {
            val last = store.states.first()[id]?.lastCheckMs ?: 0L
            if (last > 0L && clock() - last < FORCED_CHECK_COOLDOWN_MS) return true
            return awaitCheck(id)
        } finally {
            synchronized(pendingLock) { pendingChecks.remove(id) }
        }
    }

    /**
     * Fire-and-forget check, coalesced: at most one pending check per id.
     * A second request while one is still pending is dropped.
     */
    fun checkSoon(id: String) {
        synchronized(pendingLock) { if (!pendingChecks.add(id)) return }
        fireCheck(id)
    }
}
