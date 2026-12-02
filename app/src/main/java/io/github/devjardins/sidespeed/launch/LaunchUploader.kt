package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.tools.ShareOutcome
import kotlinx.coroutines.flow.first

/** Once a day, and no more often than every 24 hours. */
internal const val LAUNCH_UPLOAD_INTERVAL_MS = 24 * 3_600_000L

/**
 * Sends per-app launch-time summaries once a day. Returns true only when a
 * batch was stored: nothing is sent until the person answers Share, while
 * sharing is off, within 24 hours of the last stored upload, or when no group
 * has enough samples. Failures record nothing, so the next check sends. The
 * sharing ID is created only when there is something to send.
 */
class LaunchUploader(
    private val store: LaunchStore,
    private val settings: LaunchShareStore,
    private val client: BenchmarkClient,
    private val removalId: suspend () -> String,
    private val now: () -> Long,
    private val tvModel: () -> String,
    private val api: Int,
    private val appVersion: String,
) {
    suspend fun maybeUpload(): Boolean {
        if (!settings.launchNoticeShown.first() || !settings.shareLaunches.first()) return false
        val atMs = now()
        val last = settings.lastLaunchUploadMs.first()
        if (last != 0L && atMs - last < LAUNCH_UPLOAD_INTERVAL_MS) return false
        val samples = store.samples.first()
        val rows = launchRows(samples, tvModel(), api, appVersion, "")
        if (rows.isEmpty()) return false
        val id = removalId()
        return when (client.sendLaunches(rows.map { it.copy(removalId = id) })) {
            ShareOutcome.Sent -> {
                settings.setLastLaunchUploadMs(atMs)
                true
            }
            ShareOutcome.Failed -> false
        }
    }
}
