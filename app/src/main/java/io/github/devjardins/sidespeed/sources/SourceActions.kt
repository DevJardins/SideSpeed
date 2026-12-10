package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What linking a Companion-installed app to its source did. Refusals change nothing. */
sealed interface SourceLinkOutcome {
    data object Linked : SourceLinkOutcome
    data object Refused : SourceLinkOutcome
}

/** What adding a source did. The TV screen and the Companion calls map these to copy or codes. */
sealed interface SourceAddOutcome {
    data class Added(val source: AppSource) : SourceAddOutcome
    data class Invalid(val problem: SourceUrlProblem) : SourceAddOutcome
    /** An F-Droid repo address names another app than the one picked. */
    data object WrongPackage : SourceAddOutcome
    /** The app is not installed, is a system app, or came from a store. */
    data object NotEligible : SourceAddOutcome
    /** An F-Droid address for an app that isn't installed must name the app (`pkg=`). */
    data object NeedsPackage : SourceAddOutcome
    /** The address names an app that is already installed: add it from that app instead. */
    data object AlreadyInstalled : SourceAddOutcome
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
 * sideloaded app picked when it is added ([pkg]); [addNew] follows an app that
 * isn't installed yet; SideSpeed itself is refused either way.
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
    /** True when the package is installed at all (store and system apps included). */
    private val installed: (pkg: String) -> Boolean = { false },
    private val ownPackage: String,
    private val clock: () -> Long,
    /** Installed version code of [pkg], null when it is not installed. */
    private val installedVersionCode: (pkg: String) -> Long? = { null },
    /** Installed signing-certificate SHA-256 set of [pkg], empty when it cannot be read. */
    private val installedSigners: (pkg: String) -> Set<String> = { emptySet() },
    /** Device ABIs for the install offer's asset pick. */
    private val supportedAbis: List<String> = emptyList(),
    /** Runs after a source is removed, so its waiting first install can stop. */
    private val onSourceRemoved: (sourceId: String) -> Unit = {},
) {
    private val runCheck = checkNow
    private val pendingLock = Any()

    /** One fire-and-forget check per id; each job removes only its own entry. */
    private val pendingChecks = mutableMapOf<String, Job>()

    suspend fun add(rawUrl: String, pkg: String): SourceAddOutcome {
        if (pkg == ownPackage || pkg in SideSpeedPackages.ALL || !eligible(pkg)) return SourceAddOutcome.NotEligible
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

    /**
     * Adds a source for an app that isn't installed yet (phase 2). The source keeps no package
     * unless its address names one (F-Droid `pkg=`), and it is linked when the app is installed.
     */
    suspend fun addNew(rawUrl: String, expectedPkg: String? = null): SourceAddOutcome {
        val parsed = when (val r = SourceUrl.parse(rawUrl)) {
            is SourceUrlResult.Invalid -> return SourceAddOutcome.Invalid(r.problem)
            is SourceUrlResult.Ok -> r
        }
        if (parsed.kind == SourceKind.FDROID_REPO && parsed.packageName == null && expectedPkg == null) {
            return SourceAddOutcome.NeedsPackage
        }
        if (parsed.packageName != null && expectedPkg != null && parsed.packageName != expectedPkg) {
            return SourceAddOutcome.WrongPackage
        }
        val pkg = expectedPkg ?: parsed.packageName
        if (pkg != null && !PackageNames.isValid(pkg)) return SourceAddOutcome.Invalid(SourceUrlProblem.BAD_PACKAGE)
        if (pkg != null && (pkg == ownPackage || pkg in SideSpeedPackages.ALL)) return SourceAddOutcome.NotEligible
        if (pkg != null && installed(pkg)) return SourceAddOutcome.AlreadyInstalled
        return when (val added = store.add(parsed.kind, parsed.url, pkg, clock())) {
            is AddResult.Added -> {
                this.checkSoon(added.source.id)
                SourceAddOutcome.Added(added.source)
            }
            AddResult.Duplicate -> SourceAddOutcome.Duplicate
            AddResult.Full -> SourceAddOutcome.Full
        }
    }

    /**
     * Links a Companion-installed app to its source: the source takes the
     * installed package and pins its signer set, so later updates must match.
     * The signer set is read on the TV, never sent by the Companion. A
     * refusal changes nothing.
     */
    suspend fun link(id: String, pkg: String, versionCode: Long): SourceLinkOutcome {
        val sources = store.sources.first()
        val source = sources.find { it.id == id } ?: return SourceLinkOutcome.Refused
        if (source.pinnedSigners.isNotEmpty()) return SourceLinkOutcome.Refused
        if (source.packageName != null && source.packageName != pkg) return SourceLinkOutcome.Refused
        if (pkg == ownPackage || pkg in SideSpeedPackages.ALL || !eligible(pkg)) {
            return SourceLinkOutcome.Refused
        }
        if (installedVersionCode(pkg) != versionCode) return SourceLinkOutcome.Refused
        val signers = installedSigners(pkg)
        if (signers.isEmpty()) return SourceLinkOutcome.Refused
        val states = store.states.first()
        val offerSigners = installOfferFor(source, states[id], supportedAbis)?.candidate?.pinnedSigners.orEmpty()
        if (offerSigners.isNotEmpty() && offerSigners != signers) return SourceLinkOutcome.Refused
        var linked = false
        val updated = store.update(id) {
            if (it.pinnedSigners.isNotEmpty()) return@update it
            if (it.packageName != null && it.packageName != pkg) return@update it
            linked = true
            it.copy(packageName = pkg, pinnedSigners = signers)
        } ?: return SourceLinkOutcome.Refused
        return if (linked && updated.packageName == pkg) SourceLinkOutcome.Linked else SourceLinkOutcome.Refused
    }

    /**
     * Removes a source, then cancels its pending fire-and-forget check, if
     * any, and its waiting first install. A failed store write throws before
     * either is touched.
     */
    suspend fun remove(id: String): Boolean {
        val removed = store.remove(id)
        synchronized(pendingLock) { pendingChecks.remove(id) }?.cancel()
        if (removed) onSourceRemoved(id)
        return removed
    }

    /**
     * Changes one source's pre-release flag, asset filter and/or auto-update
     * switch in a single store write. Null [prerelease] leaves the flag
     * alone; [filter] only applies when [setFilter] is true (null clears);
     * null [auto] leaves the auto-update switch alone. An invalid glob
     * refuses without writing, as does a missing row. Turning auto-update on
     * is refused (nothing changes) for a direct file link and unless the source
     * names a package that is installed and sideloaded (never SideSpeed itself);
     * turning it off is always allowed.
     */
    suspend fun applySettings(
        id: String,
        prerelease: Boolean?,
        filter: String?,
        setFilter: Boolean,
        auto: Boolean? = null,
    ): Boolean {
        if (setFilter && filter != null && !AssetGlob.isValid(filter)) return false
        if (auto == true) {
            val source = store.sources.first().find { it.id == id } ?: return false
            // The runner never auto-updates a direct file link: the version is
            // known only after download, so the switch stays off for those.
            if (source.kind == SourceKind.DIRECT_URL) return false
            val pkg = source.packageName ?: return false
            if (pkg == ownPackage || pkg in SideSpeedPackages.ALL || !eligible(pkg) || !installed(pkg)) {
                return false
            }
        }
        return store.update(id) { old ->
            old.copy(
                includePrereleases = prerelease ?: old.includePrereleases,
                assetFilter = if (setFilter) filter else old.assetFilter,
                autoUpdate = auto ?: old.autoUpdate,
            )
        } != null
    }

    suspend fun setIncludePrereleases(id: String, on: Boolean): Boolean =
        applySettings(id, prerelease = on, filter = null, setFilter = false)

    /**
     * Turns one source's auto-update switch on or off, like the TV's Sources
     * screen. Turning it on is refused (nothing changes) for a direct file
     * link and unless the source's app is installed and sideloaded.
     */
    suspend fun setAutoUpdate(id: String, on: Boolean): Boolean =
        applySettings(id, prerelease = null, filter = null, setFilter = false, auto = on)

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
