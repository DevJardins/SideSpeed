package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.updates.AppUpdateRequest
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/** Failures that are tried again next run, not recorded against the version. */
private val RETRYABLE = setOf(
    UiText.Res(R.string.update_error_download_failed),
    UiText.Res(R.string.auto_update_needs_person),
)

/** What an unattended install reported: installed, or failed to install. */
enum class AutoResult { UPDATED, FAILED }

/**
 * Checks whether the same source and update are still selected for the installed app,
 * using the same rules as the daily run.
 */
internal fun unattendedStillWanted(
    request: AppUpdateRequest,
    apps: List<AppEntry>,
    sources: List<AppSource>,
    states: Map<String, SourceState>,
    supportedAbis: List<String>,
): Boolean {
    val id = request.sourceId ?: return true
    val source = sources.firstOrNull { it.id == id } ?: return false
    if (!source.autoUpdate || source.kind == SourceKind.DIRECT_URL) return false
    val update = buildSourceUpdates(apps, sources.filter { it.autoUpdate }, states, supportedAbis)[request.pkg]
        ?: return false
    return update.sourceId == id && update.versionName == request.versionName && update.candidate == request.candidate
}

/**
 * One daily background pass: rechecks due sources, installs verified updates for
 * sources the person set to auto-update, then posts one notification per new
 * update version. A failed check still notifies about stored results. Cancellation
 * propagates; every other failure is contained so the job always finishes its report.
 *
 * The auto step runs even when notifications are off (installs are not gated on
 * them) but then posts nothing. A failed version is not retried; a newer one is.
 */
class SourceUpdatesRunner(
    private val check: suspend () -> Int,
    private val apps: suspend () -> List<AppEntry>,
    private val sources: suspend () -> List<AppSource>,
    private val states: suspend () -> Map<String, SourceState>,
    private val supportedAbis: List<String>,
    private val notices: SourceNotices,
    private val canNotify: () -> Boolean,
    private val post: (SourceUpdate, label: String) -> Unit,
    private val helperUp: suspend () -> Boolean = { true },
    private val runUnattended: suspend (AppUpdateRequest, (AppUpdateUiState) -> Unit) -> AppUpdateUiState? =
        { _, _ -> null },
    private val postResult: (kind: AutoResult, pkg: String, label: String, versionName: String) -> Unit =
        { _, _, _, _ -> },
    private val maxAutoPerRun: Int = MAX_AUTO_INSTALLS_PER_DAY,
) {
    private val running = AtomicBoolean(false)

    /** One run at a time; a second call while one runs returns false and does nothing. */
    suspend fun runDaily(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        try {
            try {
                check()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed check still notifies about stored results below.
            }
            val sources = sources()
            val states = states()
            val listed = apps()
            notices.prune(sourcedPackages(sources))
            val canPost = canNotify()
            val autoLabels = listed.associate { it.packageName to it.label }
            // Unattended picks come from opt-in sources only: a higher-ranked
            // source with Auto-update off must not hide an eligible one that has it on.
            val autoUpdates = buildSourceUpdates(
                listed, sources.filter { it.autoUpdate }, states, supportedAbis,
            )
            runAutoStep(autoUpdates, sources, autoLabels, canPost)
            // Rebuild from a fresh app list: installs above changed what is installed,
            // and versions recorded above must not notify.
            val freshApps = apps()
            val updates = buildSourceUpdates(freshApps, sources, states, supportedAbis)
            // Without permission nothing posts and nothing records, so the version
            // still notifies once permission is given.
            if (!canPost) return true
            val labels = freshApps.associate { it.packageName to it.label }
            for (update in updatesToNotify(updates, notices.notified())) {
                post(update, labels[update.packageName] ?: update.packageName)
                notices.record(update.packageName, update.versionName)
            }
            return true
        } finally {
            running.set(false)
        }
    }

    /**
     * Installs verified updates for auto-update sources, oldest source first, at most
     * [maxAutoPerRun] per run. A busy updater ends the step; the rest still notify.
     * Without the helper the whole step is skipped. Posts only when [canPost].
     */
    private suspend fun runAutoStep(
        updates: Map<String, SourceUpdate>,
        sources: List<AppSource>,
        labels: Map<String, String>,
        canPost: Boolean,
    ) {
        val byId = sources.associateBy { it.id }
        val failed = notices.autoFailed()
        val candidates = updates.values
            .filter { update ->
                val source = byId[update.sourceId]
                source != null && source.autoUpdate && update.badgeWorthy &&
                    update.candidate != null &&
                    update.packageName !in SideSpeedPackages.ALL &&
                    failed[update.packageName] != update.versionName
            }
            .sortedBy { byId.getValue(it.sourceId).addedAtMs }
            .take(maxAutoPerRun)
        if (candidates.isEmpty() || !notices.hasAutoInstallSlot(System.currentTimeMillis()) || !helperUp()) return
        for (update in candidates) {
            if (!notices.hasAutoInstallSlot(System.currentTimeMillis())) break
            val candidate = update.candidate ?: continue
            // The person may have turned Auto-update off or removed the source
            // while an earlier install downloaded: re-read the store and skip
            // what is no longer opted in, moved, or the picked offer.
            val wanted = byId[update.sourceId]
            val live = this.sources().find { it.id == update.sourceId }
            if (live == null || wanted == null || !live.autoUpdate ||
                live.url != wanted.url || live.kind != wanted.kind
            ) {
                continue
            }
            val releases = this.states()[update.sourceId]?.releases.orEmpty()
            if (releases.none { release -> release.assets.any { it.url == candidate.url } }) continue
            runUnattended(
                AppUpdateRequest(
                    update.packageName,
                    candidate,
                    update.versionName,
                    unattended = true,
                    sourceId = update.sourceId,
                ),
            ) { end ->
                recordAutoResult(end, update, labels[update.packageName] ?: update.packageName, canPost)
            } ?: break
        }
    }

    /** Runs in the updater's scope, including when the daily job stops after handoff. */
    private fun recordAutoResult(end: AppUpdateUiState, update: SourceUpdate, label: String, canPost: Boolean) {
        val pkg = update.packageName
        val version = update.versionName
        val result = when (end) {
            is AppUpdateUiState.Done -> {
                notices.record(pkg, version)
                AutoResult.UPDATED
            }
            is AppUpdateUiState.Failed -> {
                if (end.reason in RETRYABLE) return
                notices.recordAutoFailed(pkg, version)
                AutoResult.FAILED
            }
            else -> return
        }
        if (canPost) postResult(result, pkg, label, version)
    }
}
