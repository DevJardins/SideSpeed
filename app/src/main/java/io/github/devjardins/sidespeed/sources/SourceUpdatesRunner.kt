package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.apps.AppEntry
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/**
 * One daily background pass: rechecks due sources, then posts one notification per
 * new update version. A failed check still notifies about stored results. Cancellation
 * propagates; every other failure is contained so the job always finishes its report.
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
            val apps = apps()
            val sources = sources()
            val updates = buildSourceUpdates(apps, sources, states(), supportedAbis)
            notices.prune(sourcedPackages(sources))
            // Without permission nothing posts and nothing records, so the version
            // still notifies once permission is given.
            if (!canNotify()) return true
            val labels = apps.associate { it.packageName to it.label }
            for (update in updatesToNotify(updates, notices.notified())) {
                post(update, labels[update.packageName] ?: update.packageName)
                notices.record(update.packageName, update.versionName)
            }
            return true
        } finally {
            running.set(false)
        }
    }
}
