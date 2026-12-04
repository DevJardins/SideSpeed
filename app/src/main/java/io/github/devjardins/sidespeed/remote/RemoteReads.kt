package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.maintenance.RecoveryReason
import io.github.devjardins.sidespeed.tools.CheckupResult
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.Finding
import io.github.devjardins.sidespeed.tools.FindingId
import io.github.devjardins.sidespeed.tools.MemoryInfo
import io.github.devjardins.sidespeed.tools.Snapshot
import io.github.devjardins.sidespeed.tools.StorageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private data class HealthRecoveryState(
    val enabled: Boolean = false,
    val lastRecovery: RecoveryOutcome? = null,
    val dailyRefreshFailed: Boolean = false,
)

/**
 * Maps [RecoveryOutcome] to the wire token matching `HealthCard.recoveryHealthLine`.
 * Empty when recovery is off or no outcome has been recorded.
 */
internal fun recoveryToken(enabled: Boolean, lastRecovery: RecoveryOutcome?): String {
    if (!enabled || lastRecovery == null) return ""
    return when (lastRecovery) {
        is RecoveryOutcome.StartedAgain -> RemoteWire.RECOVERY_STARTED_AGAIN
        is RecoveryOutcome.Failed -> when (lastRecovery.reason) {
            RecoveryReason.NEW_NETWORK -> RemoteWire.RECOVERY_NEW_NETWORK
            RecoveryReason.LOCATION_OFF -> RemoteWire.RECOVERY_LOCATION_OFF
            RecoveryReason.PROMPTED -> RemoteWire.RECOVERY_PROMPTED
            RecoveryReason.NO_PERMISSION,
            RecoveryReason.NOT_ON_WIFI,
            RecoveryReason.WRITE_REFUSED,
            RecoveryReason.ADB_FAILED,
            -> RemoteWire.RECOVERY_FAILED
        }
    }
}

/**
 * Non-blocking in-memory snapshots for `CompileStatusProvider.query()` on the remote topics
 * (`checkup`, `health`, `jobs`). Binder threads never wait on I/O, helper pings, or DataStore.
 */
class RemoteReads(
    private val checkup: CheckupSource,
    private val jobs: RemoteJobs,
    private val deviceInfo: DeviceInfo,
    private val manufacturer: String,
    private val readDeviceName: () -> String?,
    private val helperUp: suspend () -> Boolean,
    private val recoveryEnabled: Flow<Boolean>,
    private val lastRecovery: Flow<RecoveryOutcome?>,
    private val dailyRefreshFailed: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val refreshIntervalMs: Long = HEALTH_REFRESH_MS,
) {
    private val summary by lazy { deviceInfo.summary() }
    private val refresherStarted = AtomicBoolean(false)

    @Volatile private var deviceNameLoaded = false
    @Volatile private var cachedDeviceName: String = ""
    @Volatile private var cachedStorage: StorageInfo = StorageInfo(freeBytes = 0L, totalBytes = 0L)
    @Volatile private var cachedMemory: MemoryInfo = MemoryInfo(availBytes = 0L, totalBytes = 0L)
    @Volatile private var cachedHelper: Boolean? = null
    @Volatile private var sizesLoaded = false
    @Volatile private var cachedRecovery: HealthRecoveryState = HealthRecoveryState(
        enabled = (recoveryEnabled as? StateFlow<Boolean>)?.value ?: false,
        lastRecovery = (lastRecovery as? StateFlow<RecoveryOutcome?>)?.value,
        dailyRefreshFailed = (dailyRefreshFailed as? StateFlow<Boolean>)?.value ?: false,
    )

    /** Keeps health's helper, storage, memory, device name and recovery fields fresh while the process lives. */
    fun startRefresher(scope: CoroutineScope) {
        if (!refresherStarted.compareAndSet(false, true)) return
        scope.launch {
            combine(recoveryEnabled, lastRecovery, dailyRefreshFailed) { on, last, failed ->
                HealthRecoveryState(enabled = on, lastRecovery = last, dailyRefreshFailed = failed)
            }.collect { cachedRecovery = it }
        }
        scope.launch {
            while (true) {
                refreshHealthOnce()
                delay(refreshIntervalMs)
            }
        }
    }

    internal suspend fun refreshHealthOnce() {
        if (!deviceNameLoaded) {
            cachedDeviceName = runCatching { withContext(Dispatchers.IO) { readDeviceName() } }
                .getOrNull().orEmpty()
            deviceNameLoaded = true
        }
        runCatching { withContext(Dispatchers.IO) { deviceInfo.storage() } }
            .getOrNull()?.let { cachedStorage = it }
        runCatching { withContext(Dispatchers.IO) { deviceInfo.memory() } }
            .getOrNull()?.let { cachedMemory = it }
        sizesLoaded = true
        cachedHelper = try {
            helperUp()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        runCatching {
            HealthRecoveryState(
                enabled = recoveryEnabled.first(),
                lastRecovery = lastRecovery.first(),
                dailyRefreshFailed = dailyRefreshFailed.first(),
            )
        }.getOrNull()?.let { cachedRecovery = it }
    }

    /** `RemoteWire.checkupColumns` rows: one head row plus one item row per finding. */
    fun checkupRows(): List<List<String>> {
        val result = checkup.result.value
        val checkedMs = checkup.checkedAtMs.value?.toString().orEmpty()
        if (result == null) {
            scope.launch { checkup.tryRefresh() }
            return listOf(loadingCheckupRow())
        }
        return when (result) {
            CheckupResult.AllGood -> listOf(
                RemoteWire.row(
                    RemoteWire.checkupColumns,
                    mapOf(
                        RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                        RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                        RemoteWire.COL_STATE to RemoteWire.STATE_ALL_GOOD,
                        RemoteWire.COL_CHECKED_MS to checkedMs,
                        RemoteWire.COL_INCOMPLETE to "0",
                    ),
                ),
            )
            is CheckupResult.Findings -> {
                val snapshot = checkup.lastSnapshot.value
                val head = RemoteWire.row(
                    RemoteWire.checkupColumns,
                    mapOf(
                        RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                        RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                        RemoteWire.COL_STATE to RemoteWire.STATE_FINDINGS,
                        RemoteWire.COL_CHECKED_MS to checkedMs,
                        RemoteWire.COL_INCOMPLETE to (if (result.incomplete) "1" else "0"),
                    ),
                )
                val items = result.items.map { findingRow(it, snapshot) }
                listOf(head) + items
            }
        }
    }

    /** One head row in `RemoteWire.healthColumns` order. Starts the background refresher lazily. */
    fun healthRows(): List<List<String>> {
        startRefresher(scope)
        // Before the refresher's first pass the cache holds zeros, which would read as
        // "0 of 0". Storage and memory are quick local reads, so take them once here.
        if (!sizesLoaded) {
            runCatching { deviceInfo.storage() }.getOrNull()?.let { cachedStorage = it }
            runCatching { deviceInfo.memory() }.getOrNull()?.let { cachedMemory = it }
            sizesLoaded = true
        }
        val dev = summary
        val storage = cachedStorage
        val memory = cachedMemory
        val helper = when (cachedHelper) {
            true -> RemoteWire.HELPER_UP
            false -> RemoteWire.HELPER_DOWN
            null -> RemoteWire.HELPER_UNKNOWN
        }
        val rec = cachedRecovery
        return listOf(
            RemoteWire.row(
                RemoteWire.healthColumns,
                mapOf(
                    RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                    RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                    RemoteWire.COL_FREE_BYTES to storage.freeBytes.toString(),
                    RemoteWire.COL_TOTAL_BYTES to storage.totalBytes.toString(),
                    RemoteWire.COL_AVAIL_MEM to memory.availBytes.toString(),
                    RemoteWire.COL_TOTAL_MEM to memory.totalBytes.toString(),
                    RemoteWire.COL_NAME to RemoteWire.encodeText(cachedDeviceName),
                    RemoteWire.COL_MANUFACTURER to RemoteWire.encodeText(manufacturer),
                    RemoteWire.COL_MODEL to RemoteWire.encodeText(dev.model),
                    RemoteWire.COL_ANDROID to RemoteWire.encodeText(dev.androidVersion),
                    RemoteWire.COL_SDK to dev.sdk.toString(),
                    RemoteWire.COL_HELPER to helper,
                    RemoteWire.COL_RECOVERY_ON to (if (rec.enabled) "1" else "0"),
                    RemoteWire.COL_RECOVERY_LAST to recoveryToken(rec.enabled, rec.lastRecovery),
                    RemoteWire.COL_RECOVERY_REFRESH_FAILED to (if (rec.enabled && rec.dailyRefreshFailed) "1" else "0"),
                ),
            ),
        )
    }

    /** One item row per [JobSlot] in `RemoteWire.jobsColumns` order. */
    fun jobsRows(): List<List<String>> = jobs.snapshot().map { slot ->
        RemoteWire.row(
            RemoteWire.jobsColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_ITEM,
                RemoteWire.COL_TOPIC to slot.topic,
                RemoteWire.COL_ACTION to slot.action,
                RemoteWire.COL_STATE to (if (slot.running) RemoteWire.JOB_RUNNING else RemoteWire.JOB_DONE),
                RemoteWire.COL_CODE to slot.code,
                RemoteWire.COL_BYTES to (slot.bytes?.toString().orEmpty()),
                RemoteWire.COL_COUNT to (slot.count?.toString().orEmpty()),
                RemoteWire.COL_STARTED_MS to slot.startedMs.toString(),
                RemoteWire.COL_FINISHED_MS to (slot.finishedMs?.toString().orEmpty()),
            ),
        )
    }

    private fun findingRow(finding: Finding, snapshot: Snapshot?): List<String> {
        val values = linkedMapOf(
            RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
            RemoteWire.COL_KIND to RemoteWire.KIND_ITEM,
            RemoteWire.COL_ID to finding.id.name.lowercase(),
            RemoteWire.COL_SEVERITY to finding.severity.name.lowercase(),
            RemoteWire.COL_FIX to finding.fix.name.lowercase(),
            RemoteWire.COL_SAFE_FOR_ALL to (if (finding.safeForFixAll) "1" else "0"),
        )
        when (finding.id) {
            FindingId.STORAGE_LOW -> {
                values[RemoteWire.COL_FREE_BYTES] = snapshot?.freeBytes?.toString().orEmpty()
                values[RemoteWire.COL_TOTAL_BYTES] = snapshot?.totalBytes?.toString().orEmpty()
            }
            FindingId.OPTIMIZE_LOST -> {
                val all = snapshot?.optimizationLost.orEmpty()
                values[RemoteWire.COL_COUNT] = all.size.toString()
                values[RemoteWire.COL_LABELS] = RemoteWire.encodeList(all.take(RemoteWire.MAX_LABELS))
                values[RemoteWire.COL_MORE] = (all.size - RemoteWire.MAX_LABELS).coerceAtLeast(0).toString()
            }
            FindingId.OPTIMIZE_FAILED -> {
                val all = snapshot?.gaveUpApps.orEmpty()
                values[RemoteWire.COL_COUNT] = all.size.toString()
                values[RemoteWire.COL_LABELS] = RemoteWire.encodeList(all.take(RemoteWire.MAX_LABELS))
                values[RemoteWire.COL_MORE] = (all.size - RemoteWire.MAX_LABELS).coerceAtLeast(0).toString()
            }
            FindingId.RESTORE_PENDING -> {
                val label = snapshot?.restorePendingLabel
                values[RemoteWire.COL_LABELS] = if (label != null) RemoteWire.encodeList(listOf(label)) else ""
            }
            FindingId.UPDATES -> {
                values[RemoteWire.COL_COUNT] = (snapshot?.updateCount ?: 0).toString()
            }
            FindingId.RESTART_RECOVERY -> Unit
        }
        return RemoteWire.row(RemoteWire.checkupColumns, values)
    }

    companion object {
        const val HEALTH_REFRESH_MS = 10_000L

        fun loadingCheckupRow(): List<String> = RemoteWire.row(
            RemoteWire.checkupColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                RemoteWire.COL_STATE to RemoteWire.STATE_LOADING,
                RemoteWire.COL_CHECKED_MS to "",
                RemoteWire.COL_INCOMPLETE to "0",
            ),
        )
    }
}
