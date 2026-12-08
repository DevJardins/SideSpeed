package io.github.devjardins.sidespeed.sources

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
 * The one place sources are changed from, so the TV screen and the Companion
 * apply the same rules. In phase 1 every source belongs to an installed,
 * sideloaded app picked when it is added ([pkg]); SideSpeed itself is refused.
 */
class SourceActions(
    private val store: SourceStore,
    private val check: suspend (id: String) -> Unit,
    private val eligible: (pkg: String) -> Boolean,
    private val ownPackage: String,
    private val clock: () -> Long,
) {
    suspend fun add(rawUrl: String, pkg: String): SourceAddOutcome {
        if (pkg == ownPackage || !eligible(pkg)) return SourceAddOutcome.NotEligible
        val parsed = when (val r = SourceUrl.parse(rawUrl)) {
            is SourceUrlResult.Invalid -> return SourceAddOutcome.Invalid(r.problem)
            is SourceUrlResult.Ok -> r
        }
        if (parsed.packageName != null && parsed.packageName != pkg) return SourceAddOutcome.WrongPackage
        return when (val added = store.add(parsed.kind, parsed.url, pkg, clock())) {
            is AddResult.Added -> {
                check(added.source.id)
                SourceAddOutcome.Added(added.source)
            }
            AddResult.Duplicate -> SourceAddOutcome.Duplicate
            AddResult.Full -> SourceAddOutcome.Full
        }
    }

    suspend fun remove(id: String): Boolean = store.remove(id)

    suspend fun setIncludePrereleases(id: String, on: Boolean): Boolean =
        store.update(id) { it.copy(includePrereleases = on) } != null

    /** Null clears the filter; anything else must pass [AssetGlob.isValid]. */
    suspend fun setAssetFilter(id: String, filter: String?): Boolean {
        if (filter != null && !AssetGlob.isValid(filter)) return false
        return store.update(id) { it.copy(assetFilter = filter) } != null
    }

    suspend fun checkNow(id: String) = check(id)
}
