package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.apps.sortForPicker
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.history.OP_HISTORY_PER_APP
import io.github.devjardins.sidespeed.history.OpHistoryStore
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.history.OpResult
import io.github.devjardins.sidespeed.launch.CompileTargets
import io.github.devjardins.sidespeed.launch.LaunchReadingStore
import io.github.devjardins.sidespeed.launch.LaunchShareStore
import io.github.devjardins.sidespeed.launch.PickReason
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.CompileFloor
import io.github.devjardins.sidespeed.maintenance.JobPhase
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.maintenance.MaintenanceState
import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.sources.SourceStore
import io.github.devjardins.sidespeed.storage.AppSizeSource
import io.github.devjardins.sidespeed.storage.SizeTier
import io.github.devjardins.sidespeed.storage.StorageFilter
import io.github.devjardins.sidespeed.storage.sizeTier
import io.github.devjardins.sidespeed.storage.storageRows
import io.github.devjardins.sidespeed.sources.installOfferFor
import io.github.devjardins.sidespeed.sources.pickRelease
import io.github.devjardins.sidespeed.maintenance.RecoveryReason
import io.github.devjardins.sidespeed.status.BadgeSource
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.tools.CheckupResult
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.Finding
import io.github.devjardins.sidespeed.tools.FindingId
import io.github.devjardins.sidespeed.tools.MemoryInfo
import io.github.devjardins.sidespeed.tools.Snapshot
import io.github.devjardins.sidespeed.tools.StorageInfo
import io.github.devjardins.sidespeed.tools.AnimationKey
import io.github.devjardins.sidespeed.tools.AnimationLevel
import io.github.devjardins.sidespeed.tools.Animations
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.DeviceMatch
import io.github.devjardins.sidespeed.tools.Extras
import io.github.devjardins.sidespeed.tools.ExtrasIndex
import io.github.devjardins.sidespeed.tools.ExtrasMatchResult
import io.github.devjardins.sidespeed.tools.ExtrasRowKind
import io.github.devjardins.sidespeed.tools.HomeCardState
import io.github.devjardins.sidespeed.tools.hasCautionNote
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
import io.github.devjardins.sidespeed.tools.HomeSwitcher
import io.github.devjardins.sidespeed.tools.RebootRecoveryController
import io.github.devjardins.sidespeed.tools.benchmarkSubmission
import io.github.devjardins.sidespeed.tools.RecoveryNotice
import io.github.devjardins.sidespeed.tools.SkipReason
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.tools.upstreamCommitShort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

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

internal fun cleanupSkipCode(skipped: String?): String? = when (skipped) {
    null -> null
    SkipReason.HELPER_DOWN.name -> RemoteWire.CODE_HELPER_DOWN
    SkipReason.HELPER_OUTDATED.name -> RemoteWire.CODE_HELPER_OUTDATED
    SkipReason.REFUSED.name -> RemoteWire.CODE_REFUSED
    else -> RemoteWire.CODE_FAILED
}

internal fun CleanupThreshold.toWireToken(): String = when (this) {
    CleanupThreshold.OFF -> RemoteWire.THRESHOLD_OFF
    CleanupThreshold.MB_500 -> RemoteWire.THRESHOLD_MB_500
    CleanupThreshold.GB_1 -> RemoteWire.THRESHOLD_GB_1
    CleanupThreshold.GB_2 -> RemoteWire.THRESHOLD_GB_2
}

internal fun CompileFloor.toWireToken(): String = when (this) {
    CompileFloor.MB_500 -> RemoteWire.FLOOR_MB_500
    CompileFloor.GB_1 -> RemoteWire.FLOOR_GB_1
    CompileFloor.GB_2 -> RemoteWire.FLOOR_GB_2
}

/**
 * Non-blocking in-memory snapshots for `CompileStatusProvider.query()` on the remote topics
 * Binder threads never wait on I/O, helper pings, or DataStore.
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
    private val toolsStore: ToolsStore? = null,
    private val animations: Animations? = null,
    private val homeSwitcher: HomeSwitcher? = null,
    private val extras: (() -> Extras)? = null,
    private val extrasIndex: (() -> ExtrasIndex)? = null,
    private val device: DeviceMatch? = null,
    private val recovery: RebootRecoveryController? = null,
    private val recoveryStore: RebootRecoveryStore? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    // Phase 3 (Apps) sources: the same list, filters and stores the TV's My Apps screens use.
    private val appEntries: (() -> List<AppEntry>)? = null,
    private val maintenanceStore: MaintenanceStore? = null,
    private val maintenanceState: StateFlow<MaintenanceState>? = null,
    private val hasLearnedData: (suspend () -> Boolean)? = null,
    private val lastCompiles: Flow<Map<String, LastCompile>>? = null,
    private val badgeSource: BadgeSource? = null,
    private val launchActivityOf: ((String) -> String?)? = null,
    private val appVersionOf: ((String) -> PkgVersion?)? = null,
    private val readingStore: LaunchReadingStore? = null,
    private val shareSettings: LaunchShareStore? = null,
    private val benchmarkShares: BenchmarkShareRepository? = null,
    private val tvModel: String = "",
    private val androidApi: Int = 0,
    private val appVersion: String = "",
    private val socModel: String? = null,
    private val ramGb: Int? = null,
    private val compileTargets: CompileTargets? = null,
    // Update sources: the same store the TV's Sources screen reads.
    private val sourceStore: SourceStore? = null,
    /** True when the package is installed at all (store and system apps included). */
    private val isInstalled: ((String) -> Boolean)? = null,
    /** Device ABIs for the install offer's asset pick. */
    private val supportedAbis: List<String> = emptyList(),
    /** Per-app History. Local only; the cache is what `/ops` serves. */
    private val opHistory: OpHistoryStore? = null,
    /** Every installed package, including ones My Apps leaves out, for `/storage`. */
    private val allApps: (() -> List<AppEntry>)? = null,
    /** Size readings for `/storage`. Null sizes stay empty on the wire, never 0. */
    private val appSizes: AppSizeSource? = null,
    /** Android SDK level used to choose the storage tier. */
    private val storageSdk: Int = 0,
) {
    private data class SpaceSnapshot(val threshold: CleanupThreshold, val last: CleanupRecord?)
    private class Sample(val rows: List<List<String>>) {
        private val taken = TimeSource.Monotonic.markNow()
        fun isFresh(maxAgeMs: Long): Boolean = taken.elapsedNow() < maxAgeMs.milliseconds
    }

    private data class ExtrasSnapshot(
        val generation: Long = 0,
        val match: ExtrasMatchResult? = null,
        // Null denotes the single head for a device with no effective list.
        val samples: Map<String?, Sample> = emptyMap(),
        val failures: Map<String, String> = emptyMap(),
    )

    private val refresherStarted = AtomicBoolean(false)
    private val spaceLock = Mutex()
    private val animationsLock = Mutex()
    private val homeLock = Mutex()
    private val extrasLock = Mutex()
    private val extrasGeneration = AtomicLong()
    private val recoveryLock = Mutex()
    private val appsLock = Mutex()
    private val pendingRefreshes = mutableSetOf<String>()

    private val summary by lazy { deviceInfo.summary() }
    @Volatile private var space = SpaceSnapshot(CleanupThreshold.OFF, null)
    @Volatile private var animationRows: Sample? = null
    @Volatile private var hasOriginals = false
    @Volatile private var homeRows: Sample? = null
    @Volatile private var extrasSnapshot = ExtrasSnapshot()
    @Volatile private var recoveryRows: Sample? = null

    @Volatile private var deviceNameLoaded = false
    @Volatile private var cachedDeviceName: String = ""
    @Volatile private var cachedStorage: StorageInfo = StorageInfo(freeBytes = 0L, totalBytes = 0L)
    @Volatile private var cachedMemory: MemoryInfo = MemoryInfo(availBytes = 0L, totalBytes = 0L)
    @Volatile private var sizesLoaded = false
    @Volatile private var cachedHelper: Boolean? = null
    @Volatile private var cachedRecovery: HealthRecoveryState = HealthRecoveryState(
        enabled = (recoveryEnabled as? StateFlow<Boolean>)?.value ?: false,
        lastRecovery = (lastRecovery as? StateFlow<RecoveryOutcome?>)?.value,
        dailyRefreshFailed = (dailyRefreshFailed as? StateFlow<Boolean>)?.value ?: false,
    )

    private data class AppsData(
        val mode: AutoOptimizeMode,
        val rows: List<List<String>>,
        val details: Map<String, List<String>>,
    )

    private data class SourceSnapshot(
        val sources: List<AppSource>,
        val states: Map<String, SourceState>,
        val sample: Sample,
    )

    private val sourcesLock = Mutex()
    private val storageLock = Mutex()
    private val sourceSnapshotLock = Any()
    private val compileStateLock = Any()
    private val opsLock = Any()
    private var sourceGeneration = 0L

    /** Both source endpoints read the same snapshot without blocking. */
    @Volatile private var sourceSnapshot: SourceSnapshot? = null

    @Volatile private var appsData: AppsData? = null
    @Volatile private var appsTakenAt: TimeSource.Monotonic.ValueTimeMark? = null
    @Volatile private var cachedHistory: List<JobRecord> = emptyList()
    @Volatile private var cachedReadingOff: Boolean = false
    @Volatile private var cachedShareLaunches: Boolean = false

    /** Compile-state readings shared with the Compile screen. Empty until a read. */
    @Volatile private var compileStates: Map<String, Pair<CompileState, Long>> = emptyMap()

    @Volatile private var cachedOps: List<OpRecord> = emptyList()

    private data class StorageSnapshot(val rows: List<List<String>>) {
        private val taken = TimeSource.Monotonic.markNow()
        fun isFresh(maxAgeMs: Long): Boolean = taken.elapsedNow() < maxAgeMs.milliseconds
    }

    @Volatile private var storageSnapshot: StorageSnapshot? = null

    private fun appsFresh(): Boolean =
        appsTakenAt?.elapsedNow()?.let { it < refreshIntervalMs.milliseconds } == true

    /** Keeps health's helper, storage, memory, device name and recovery fields fresh while the process lives. */
    fun startRefresher(scope: CoroutineScope) {
        if (!refresherStarted.compareAndSet(false, true)) return
        scope.launch {
            combine(recoveryEnabled, lastRecovery, dailyRefreshFailed) { on, last, failed ->
                HealthRecoveryState(enabled = on, lastRecovery = last, dailyRefreshFailed = failed)
            }.collect { cachedRecovery = it }
        }
        if (recovery != null) launchRefresh(RemoteWire.TOPIC_RECOVERY) { refreshRecovery() }
        maintenanceStore?.let { store ->
            scope.launch { store.history.collect { cachedHistory = it } }
        }
        // A removed or changed source must not keep serving its old rows: any
        // store change drops the cached snapshot and sample, so reads in
        // between return the loading head rows (which the Companion retries)
        // until the refresh below samples the store again.
        sourceStore?.let { store ->
            scope.launch {
                combine(store.sources, store.states) { sources, states -> sources to states }
                    .distinctUntilChanged()
                    .collect {
                        synchronized(sourceSnapshotLock) {
                            sourceGeneration++
                            sourceSnapshot = null
                        }
                        launchRefresh(RemoteWire.TOPIC_SOURCES) { refreshSources() }
                    }
            }
        }
        readingStore?.let { store ->
            scope.launch { store.readingOff.collect { cachedReadingOff = it } }
        }
        shareSettings?.let { settings ->
            scope.launch { settings.shareLaunches.collect { cachedShareLaunches = it } }
        }
        opHistory?.let { store ->
            scope.launch {
                store.records.collect { next ->
                    synchronized(opsLock) { cachedOps = next }
                }
            }
        }
        toolsStore?.let { store ->
            scope.launch {
                combine(store.cleanupThreshold, store.lastCleanup) { _, _ -> Unit }.collect { refreshSpace() }
            }
            scope.launch {
                store.animationOriginals.collect { hasOriginals = it != null }
            }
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
            cachedDeviceName = runCatching { withContext(io) { readDeviceName() } }
                .getOrNull().orEmpty()
            deviceNameLoaded = true
        }
        runCatching { withContext(io) { deviceInfo.storage() } }
            .getOrNull()?.let { cachedStorage = it }
        runCatching { withContext(io) { deviceInfo.memory() } }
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
        startRefresher(scope)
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
                RemoteWire.COL_FAILED_COUNT to (slot.failedCount?.toString().orEmpty()),
                RemoteWire.COL_STARTED_MS to slot.startedMs.toString(),
                RemoteWire.COL_FINISHED_MS to (slot.finishedMs?.toString().orEmpty()),
            ),
        )
    }

    fun spaceRows(): List<List<String>> {
        startRefresher(scope)
        val (threshold, last) = space
        return listOf(wireRow(
            RemoteWire.spaceColumns,
            RemoteWire.COL_THRESHOLD to threshold.toWireToken(),
            RemoteWire.COL_LAST_AT_MS to last?.atMs?.toString().orEmpty(),
            RemoteWire.COL_LAST_FREED to last?.freedBytes?.toString().orEmpty(),
            RemoteWire.COL_LAST_SKIPPED to cleanupSkipCode(last?.skipped).orEmpty(),
        ))
    }

    suspend fun refreshSpace() {
        val store = toolsStore ?: return
        spaceLock.withLock {
            space = SpaceSnapshot(store.cleanupThreshold.first(), store.lastCleanup.first())
        }
    }

    fun animationsRows(): List<List<String>> {
        startRefresher(scope)
        val sample = animationRows
        if (sample?.isFresh(refreshIntervalMs) == true) return sample.rows
        launchRefresh(RemoteWire.TOPIC_ANIMATIONS) { refreshAnimations() }
        // A stale sample is still the best answer; "loading" only before the first one.
        return sample?.rows ?: listOf(animationRow(RemoteWire.ANIM_LOADING))
    }

    suspend fun refreshAnimations() = animationsLock.withLock {
        val controller = animations ?: return@withLock
        val current = withContext(io) { controller.current() }
        val unreadable = current.none { (key, value) ->
            value != null && (!controller.isFireOs || key != AnimationKey.ANIMATOR)
        }
        val level = if (unreadable) RemoteWire.ANIM_UNREADABLE else when (controller.matchCurrent(current)) {
            AnimationLevel.NORMAL -> RemoteWire.ANIM_NORMAL
            AnimationLevel.FASTER -> RemoteWire.ANIM_FASTER
            AnimationLevel.OFF -> RemoteWire.ANIM_OFF
            null -> RemoteWire.ANIM_CUSTOM
        }
        hasOriginals = toolsStore?.animationOriginals?.first() != null
        animationRows = Sample(listOf(animationRow(level)))
    }

    private fun animationRow(level: String) = wireRow(
        RemoteWire.animationsColumns,
        RemoteWire.COL_LEVEL to level,
        RemoteWire.COL_HAS_ORIGINALS to hasOriginals.toBit(),
        RemoteWire.COL_FIRE_OS to (animations?.isFireOs == true).toBit(),
    )

    fun homeRows(): List<List<String>> {
        val sample = homeRows
        if (sample?.isFresh(refreshIntervalMs) == true) return sample.rows
        launchRefresh(RemoteWire.TOPIC_HOME) { refreshHome() }
        return sample?.rows ?: listOf(wireRow(RemoteWire.homeColumns, RemoteWire.COL_STATE to RemoteWire.STATE_LOADING))
    }

    suspend fun refreshHome() = homeLock.withLock {
        val controller = homeSwitcher ?: return@withLock
        homeRows = Sample(withContext(io) {
            val columns = RemoteWire.homeColumns
            val state = controller.cardState()
            val head = when (state) {
                HomeCardState.FireOs -> wireRow(columns, RemoteWire.COL_STATE to RemoteWire.HOME_STATE_FIRE_OS)
                is HomeCardState.NoOtherLauncher -> wireRow(
                    columns,
                    RemoteWire.COL_STATE to RemoteWire.HOME_STATE_NO_OTHER,
                    RemoteWire.COL_CURRENT to state.current?.flattened.orEmpty(),
                )
                is HomeCardState.Ready -> wireRow(
                    columns,
                    RemoteWire.COL_STATE to RemoteWire.HOME_STATE_READY,
                    RemoteWire.COL_CURRENT to state.current?.flattened.orEmpty(),
                    RemoteWire.COL_ORIGINAL to state.original?.flattened.orEmpty(),
                    RemoteWire.COL_DRIFTED to state.drifted.toBit(),
                )
            }
            val launchers = when (state) {
                HomeCardState.FireOs -> emptyList()
                is HomeCardState.NoOtherLauncher -> controller.launchers()
                is HomeCardState.Ready -> state.launchers
            }
            listOf(head) + launchers.map {
                wireRow(
                    columns,
                    RemoteWire.COL_COMPONENT to it.component.flattened,
                    RemoteWire.COL_LABEL to RemoteWire.encodeText(it.label),
                    kind = RemoteWire.KIND_ITEM,
                )
            }
        })
    }

    fun extrasRows(requestedVariant: String? = null): List<List<String>>? {
        if (requestedVariant != null && !RemoteWire.isValidExtrasVariant(requestedVariant)) return null
        val snapshot = extrasSnapshot.takeIf { it.generation == extrasGeneration.get() } ?: ExtrasSnapshot()
        val matched = snapshot.match as? ExtrasMatchResult.Matched
        if (requestedVariant != null && snapshot.match != null &&
            matched?.variants?.any { it.variant == requestedVariant } != true
        ) return null
        val variant = requestedVariant ?: matched?.variants?.firstOrNull()?.variant
        val sample = snapshot.samples[variant]
        if (sample?.isFresh(refreshIntervalMs) == true) return sample.rows
        // Only one pending Extras sample, even if a cold process receives many different IDs.
        launchRefresh(RemoteWire.TOPIC_EXTRAS) { sampleExtras(requestedVariant) }
        return sample?.rows ?: listOf(wireRow(RemoteWire.extrasColumns, RemoteWire.COL_MATCH to RemoteWire.STATE_LOADING))
    }

    suspend fun refreshExtras(variantId: String? = null, failedCodes: Map<String, String>? = null) =
        sampleExtras(variantId, invalidate = true, failedCodes = failedCodes)

    internal fun scheduleExtrasRefresh() {
        extrasGeneration.incrementAndGet()
        launchRefresh(RemoteWire.METHOD_EXTRAS_SUGGESTION) { sampleExtras(null) }
    }

    private suspend fun sampleExtras(
        variantId: String?,
        invalidate: Boolean = false,
        failedCodes: Map<String, String>? = null,
    ) = extrasLock.withLock {
        val generation = extrasGeneration.get()
        val controller = withContext(io) { extras?.invoke() } ?: return@withLock
        val tv = device ?: return@withLock
        val match = withContext(io) { effectiveExtrasMatch(controller, tv) }
        val previous = extrasSnapshot.takeIf { it.generation == generation } ?: ExtrasSnapshot()
        val failures = failedCodes?.filterValues { it == RemoteWire.CODE_REFUSED || it == RemoteWire.CODE_FAILED }
            ?: previous.failures.takeIf { previous.match == match }.orEmpty()
        val samples = previous.samples.takeIf { !invalidate && previous.match == match }.orEmpty()
        extrasSnapshot = ExtrasSnapshot(generation, match, samples, failures)
        val matched = match as? ExtrasMatchResult.Matched
        val meta = if (variantId == null) matched?.variants?.firstOrNull()
        else matched?.variants?.firstOrNull { it.variant == variantId }
        if (variantId != null && meta == null) return@withLock
        val columns = RemoteWire.extrasColumns
        val rows = when (match) {
            ExtrasMatchResult.NoList -> listOf(wireRow(columns, RemoteWire.COL_MATCH to RemoteWire.EXTRAS_MATCH_NO_LIST))
            ExtrasMatchResult.Ambiguous -> listOf(wireRow(columns, RemoteWire.COL_MATCH to RemoteWire.EXTRAS_MATCH_AMBIGUOUS))
            is ExtrasMatchResult.Suggested -> listOf(wireRow(
                columns,
                RemoteWire.COL_MATCH to RemoteWire.EXTRAS_MATCH_SUGGESTED,
                RemoteWire.COL_FOLDER to match.folderId,
                RemoteWire.COL_SUGGESTED to RemoteWire.encodeText(match.tvHeader),
            ))
            is ExtrasMatchResult.Matched -> {
                if (meta == null) return@withLock
                withContext(io) {
                    val result = controller.refresh(meta)
                    val helper = when (result.helperMessage) {
                        null -> ""
                        Extras.HELPER_OUTDATED_MSG -> RemoteWire.CODE_HELPER_OUTDATED
                        else -> RemoteWire.CODE_HELPER_DOWN
                    }
                    val home = homeSwitcher?.currentWithFallback()
                    val label = homeSwitcher?.launchers()?.firstOrNull { it.component.pkg == home?.pkg }?.label
                        ?: home?.pkg.orEmpty()
                    val name = meta.tv.substringBefore("(").trim().ifEmpty { meta.tv }
                    val head = wireRow(
                        columns,
                        RemoteWire.COL_MATCH to RemoteWire.EXTRAS_MATCH_MATCHED,
                        RemoteWire.COL_FOLDER to match.folderId,
                        RemoteWire.COL_VARIANT to meta.variant,
                        RemoteWire.COL_VARIANTS to RemoteWire.encodeList(match.variants.map { it.variant }),
                        RemoteWire.COL_HEADER to RemoteWire.encodeText("$name · ${meta.os}"),
                        RemoteWire.COL_COMMIT to upstreamCommitShort(extrasIndex?.invoke()?.upstreamCommit.orEmpty()),
                        RemoteWire.COL_HELPER_BLOCK to helper,
                        RemoteWire.COL_PROTECTION_FAILED to result.protectionCheckFailed.toBit(),
                        RemoteWire.COL_RECORDED to result.recordedCount.toString(),
                        RemoteWire.COL_CURRENT_HOME_LABEL to RemoteWire.encodeText(label),
                    )
                    listOf(head) + result.rows.map { row ->
                        val kind = when (row.kind) {
                            ExtrasRowKind.On -> RemoteWire.EXTRAS_ROW_ON
                            ExtrasRowKind.Off -> RemoteWire.EXTRAS_ROW_OFF
                            ExtrasRowKind.NotInstalled -> RemoteWire.EXTRAS_ROW_NOT_INSTALLED
                            ExtrasRowKind.Protected -> RemoteWire.EXTRAS_ROW_PROTECTED
                        }
                        wireRow(
                            columns,
                            RemoteWire.COL_PKG to row.entry.pkg,
                            RemoteWire.COL_LABEL to RemoteWire.encodeText(row.label),
                            RemoteWire.COL_ROW_KIND to kind,
                            RemoteWire.COL_SELECTABLE to row.selectable.toBit(),
                            RemoteWire.COL_OPTIONAL to (row.entry.optional || row.entry.hasCautionNote()).toBit(),
                            RemoteWire.COL_HOME_FLAG to row.entry.home.toBit(),
                            RemoteWire.COL_HOME_BLOCKED to
                                (row.entry.home && row.kind == ExtrasRowKind.On && !row.selectable).toBit(),
                            RemoteWire.COL_FAILED to failures[row.entry.pkg].orEmpty(),
                            kind = RemoteWire.KIND_ITEM,
                        )
                    }
                }
            }
        }
        extrasSnapshot = ExtrasSnapshot(generation, match, samples + (meta?.variant to Sample(rows)), failures)
    }

    fun recoveryRows(): List<List<String>> {
        startRefresher(scope)
        val sample = recoveryRows
        if (sample?.isFresh(refreshIntervalMs) != true) {
            launchRefresh(RemoteWire.TOPIC_RECOVERY) { refreshRecovery() }
        }
        return sample?.rows ?: listOf(
            recoveryRow(
                canEnable = recovery?.canEnable() == true,
                enabled = cachedRecovery.enabled,
            ),
        )
    }

    suspend fun refreshRecovery() = recoveryLock.withLock {
        val controller = recovery ?: return@withLock
        val store = recoveryStore ?: return@withLock
        val notice = if (!controller.isFireOs && store.enabled.first()) {
            withContext(io) { controller.syncTrustedBssidsIfEnabled() }
        } else null
        // Re-read enabled after the notice sample, which can wait for a concurrent action.
        val enabled = store.enabled.first()
        val pending = !enabled && store.pendingRevokes.first() && controller.hasPendingSecureSettingsRevoke()
        val noticeCode = if (enabled && !controller.isFireOs) when (notice) {
            RecoveryNotice.NEEDS_LOCATION_SETTING -> RemoteWire.CODE_NEEDS_LOCATION_SETTING
            RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE -> RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_TOGGLE
            else -> ""
        } else ""
        recoveryRows = Sample(listOf(recoveryRow(controller.canEnable(), enabled, pending, noticeCode)))
    }

    private fun recoveryRow(
        canEnable: Boolean = false,
        enabled: Boolean = false,
        pending: Boolean = false,
        notice: String = "",
    ) = wireRow(
        RemoteWire.recoveryColumns,
        RemoteWire.COL_CAN_ENABLE to canEnable.toBit(),
        RemoteWire.COL_ENABLED to enabled.toBit(),
        RemoteWire.COL_PENDING_REVOKE to pending.toBit(),
        RemoteWire.COL_FIRE_OS to (recovery?.isFireOs == true).toBit(),
        RemoteWire.COL_NOTICE to notice,
    )

    internal fun scheduleHealthRefresh() {
        launchRefresh(RemoteWire.TOPIC_HEALTH) { refreshHealthOnce() }
    }

    /**
     * `apps` rows: one head with the Auto-optimize mode plus one item per app in the TV's
     * My Apps order. Cold or stale snapshots trigger a background sample and serve what the
     * last one held; an empty mode reads as loading on the Companion, which reads again.
     */
    fun appsRows(): List<List<String>>? {
        startRefresher(scope)
        if (appEntries == null || maintenanceStore == null) return null
        val data = appsData
        if (data == null || !appsFresh()) launchRefresh(RemoteWire.TOPIC_APPS) { refreshApps() }
        return data?.rows ?: listOf(wireRow(RemoteWire.appsColumns))
    }

    /** One `app` row for [pkg], or null when it is not in the TV's apps list (no cursor). */
    fun appRow(pkg: String): List<List<String>>? {
        startRefresher(scope)
        if (!PackageNames.isValid(pkg)) return null
        val data = appsData
        if (data == null || !appsFresh()) launchRefresh(RemoteWire.TOPIC_APPS) { refreshApps() }
        return data?.details?.get(pkg)?.let { listOf(withCompileState(pkg, it)) }
    }

    /**
     * Records a compile-state read so `/app` and the Compile screen agree.
     * [readMs] is the epoch millis of the read.
     */
    fun recordCompileState(pkg: String, state: CompileState, readMs: Long) {
        synchronized(compileStateLock) {
            compileStates = compileStates + (pkg to (state to readMs))
        }
    }

    /** The stored compile-state reading, or null when this package has not been read. */
    fun compileReading(pkg: String): Pair<CompileState, Long>? = compileStates[pkg]

    /**
     * One app's History, newest first, at most [OP_HISTORY_PER_APP] rows.
     * Null when [pkg] fails the same check as [appRow] (no cursor). Unknown values are empty.
     */
    fun opsRows(pkg: String): List<List<String>>? {
        startRefresher(scope)
        if (!PackageNames.isValid(pkg)) return null
        val data = appsData
        if (data == null || !appsFresh()) launchRefresh(RemoteWire.TOPIC_APPS) { refreshApps() }
        if (data?.details?.containsKey(pkg) != true) return null
        val records = synchronized(opsLock) { cachedOps }
        return records
            .filter { it.pkg == pkg }
            .sortedByDescending { it.atMs }
            .take(OP_HISTORY_PER_APP)
            .map(::opRow)
    }

    /** Drops one app's cached History rows so a clear is visible before the store flow emits. */
    fun dropCachedOps(pkg: String) {
        synchronized(opsLock) { cachedOps = cachedOps.filter { it.pkg != pkg } }
    }

    /**
     * Storage rows: a head, then one item per installed app in [storageRows] order.
     * Null when storage is not wired. Before the first read, one head with `state` `loading`.
     */
    fun storageRows(): List<List<String>>? {
        if (allApps == null || appSizes == null) return null
        startRefresher(scope)
        val snap = storageSnapshot
        if (snap == null || !snap.isFresh(refreshIntervalMs)) {
            launchRefresh(RemoteWire.TOPIC_STORAGE) { refreshStorage() }
        }
        return snap?.rows ?: listOf(loadingStorageRow())
    }

    suspend fun refreshStorage() = storageLock.withLock {
        val listFn = allApps ?: return@withLock
        val sizes = appSizes ?: return@withLock
        try {
            val apps = withContext(io) { listFn() }
            val granted = withContext(io) { sizes.usageAccessGranted() }
            val page = withContext(io) { sizes.usageAccessPageExists() }
            val tier = sizeTier(storageSdk, granted)
            val read = withContext(io) { sizes.sizes(apps.map { it.packageName }, tier) }
            val ticked = maintenanceStore?.maintained?.first().orEmpty()
            val info = withContext(io) { deviceInfo.storage() }
            val ordered = storageRows(apps, read, StorageFilter.ALL, ticked)
            val head = wireRow(
                RemoteWire.storageColumns,
                RemoteWire.COL_FREE_BYTES to info.freeBytes.toString(),
                RemoteWire.COL_TOTAL_BYTES to info.totalBytes.toString(),
                RemoteWire.COL_STATE to RemoteWire.STORAGE_STATE_OK,
                RemoteWire.COL_TIER to tier.toWireToken(),
                RemoteWire.COL_USAGE_PAGE to page.toBit(),
            )
            val items = ordered.map { row ->
                wireRow(
                    RemoteWire.storageColumns,
                    RemoteWire.COL_PKG to row.app.packageName,
                    RemoteWire.COL_NAME to RemoteWire.encodeText(row.app.label),
                    RemoteWire.COL_SIDELOADED to row.app.isSideloaded.toBit(),
                    RemoteWire.COL_KEPT to (row.app.packageName in ticked).toBit(),
                    RemoteWire.COL_APP_BYTES to row.size.appBytes.wireBytes(),
                    RemoteWire.COL_DATA_BYTES to row.size.dataBytes.wireBytes(),
                    RemoteWire.COL_CACHE_BYTES to row.size.cacheBytes.wireBytes(),
                    kind = RemoteWire.KIND_ITEM,
                )
            }
            storageSnapshot = StorageSnapshot(listOf(head) + items)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            storageSnapshot = StorageSnapshot(listOf(failedStorageRow()))
        }
    }

    private fun withCompileState(pkg: String, row: List<String>): List<String> {
        val values = RemoteWire.appColumns.zip(row).toMap().toMutableMap()
        val reading = compileStates[pkg]
        values[RemoteWire.COL_COMPILE_STATE] = reading?.first?.toWireToken().orEmpty()
        values[RemoteWire.COL_STATE_READ_MS] = reading?.second?.toString().orEmpty()
        return RemoteWire.row(RemoteWire.appColumns, values)
    }

    private fun opRow(record: OpRecord): List<String> = wireRow(
        RemoteWire.opsColumns,
        RemoteWire.COL_AT_MS to record.atMs.toString(),
        RemoteWire.COL_OP to record.kind.toWireToken(),
        RemoteWire.COL_MODE to record.mode?.takeIf { it == "speed" || it == "speed-profile" }.orEmpty(),
        RemoteWire.COL_RESULT to record.result.toWireToken(),
        RemoteWire.COL_ELAPSED_MS to record.elapsedMs.toString(),
        RemoteWire.COL_BEFORE to record.before?.toWireToken().orEmpty(),
        RemoteWire.COL_AFTER to record.after?.toWireToken().orEmpty(),
        RemoteWire.COL_FREE_BEFORE to record.freeBefore.wireBytes(),
        RemoteWire.COL_FREE_AFTER to record.freeAfter.wireBytes(),
        kind = RemoteWire.KIND_ITEM,
    )

    /** One `history` item per Auto-optimize record, newest first; codes only, never free text. */
    fun historyRows(): List<List<String>> {
        startRefresher(scope)
        return cachedHistory.map { record ->
            RemoteWire.row(
                RemoteWire.historyColumns,
                mapOf(
                    RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                    RemoteWire.COL_KIND to RemoteWire.KIND_ITEM,
                    RemoteWire.COL_PKG to record.pkg,
                    RemoteWire.COL_LABEL to RemoteWire.encodeText(record.label),
                    RemoteWire.COL_MS to record.epochMs.toString(),
                    RemoteWire.COL_OK to if (record.success) "1" else "0",
                    RemoteWire.COL_CODE to RemoteWire.historyCode(record.messageKey),
                ),
            )
        }
    }

    /**
     * `sources` rows: one item per source in store order.
     * Cold or stale snapshots trigger a background sample and serve what the
     * last one held; cold reads (no sample yet) return one loading head row so
     * the companion can show its loading state instead of an empty list.
     */
    fun sourcesRows(): List<List<String>> {
        startRefresher(scope)
        val sample = sourceSnapshot?.sample
        if (sample?.isFresh(refreshIntervalMs) == true) return sample.rows
        launchRefresh(RemoteWire.TOPIC_SOURCES) { refreshSources() }
        return sample?.rows ?: listOf(loadingSourcesRow())
    }

    suspend fun refreshSources() = sourcesLock.withLock {
        val store = sourceStore ?: return@withLock
        // An invalidation can coalesce with this refresh while the store read is suspended.
        repeat(3) {
            val generation = synchronized(sourceSnapshotLock) { sourceGeneration }
            val sources = store.sources.first()
            val states = store.states.first()
            val sample = Sample(sources.map { sourceRow(it, states[it.id]) })
            synchronized(sourceSnapshotLock) {
                if (sourceGeneration == generation) {
                    sourceSnapshot = SourceSnapshot(sources, states, sample)
                    return@withLock
                }
            }
        }
    }

    private fun sourceRow(source: AppSource, state: SourceState?): List<String> {
        val picked = pickRelease(state?.releases.orEmpty(), source.includePrereleases)
        return wireRow(
            RemoteWire.sourcesColumns,
            RemoteWire.COL_ID to source.id,
            RemoteWire.COL_SOURCE_KIND to source.kind.name.lowercase(),
            // A direct URL can carry a signed link's credentials in its
            // query string or fragment; those stay on the TV.
            RemoteWire.COL_URL to RemoteWire.encodeText(source.urlForWire()),
            RemoteWire.COL_PKG to source.packageName.orEmpty(),
            RemoteWire.COL_STATE to when {
                state == null || state.lastCheckMs == 0L -> RemoteWire.SOURCE_UNCHECKED
                state.lastError != null -> RemoteWire.SOURCE_ERROR
                else -> RemoteWire.SOURCE_OK
            },
            RemoteWire.COL_LATEST to RemoteWire.encodeText(picked?.versionName.orEmpty()),
            RemoteWire.COL_PRERELEASE to source.includePrereleases.toBit(),
            RemoteWire.COL_FILTER to source.assetFilter.orEmpty(),
            RemoteWire.COL_LAST_CHECK to state?.lastCheckMs?.toString().orEmpty(),
            RemoteWire.COL_ERROR to state?.lastError?.code.orEmpty(),
            RemoteWire.COL_INSTALL to installMarker(source, state),
            RemoteWire.COL_AUTO to source.autoUpdate.toBit(),
            kind = RemoteWire.KIND_ITEM,
        )
    }

    /**
     * One `source_offer` row for [id], or none: the source must exist, its app
     * must not be installed, and its install offer must name one file. Served
     * from the last sources sample, never blocking on a binder thread. Before the
     * TV has read its sources once, one `head` row with `state` `loading`.
     */
    fun sourceOfferRows(id: String): List<List<String>> {
        startRefresher(scope)
        val (sources, states) = sourceSnapshot
            ?: run {
                launchRefresh(RemoteWire.TOPIC_SOURCES) { refreshSources() }
                return listOf(loadingOfferRow())
            }
        val source = sources.find { it.id == id } ?: return emptyList()
        val pkg = source.packageName
        if (pkg != null && isInstalled?.invoke(pkg) != false) return emptyList()
        val offer = installOfferFor(source, states[id], supportedAbis) ?: return emptyList()
        val candidate = offer.candidate ?: return emptyList()
        return listOf(
            wireRow(
                RemoteWire.offerColumns,
                RemoteWire.COL_ID to source.id,
                RemoteWire.COL_VERSION_NAME to RemoteWire.encodeText(offer.versionName),
                RemoteWire.COL_VERSION_CODE to offer.versionCode?.toString().orEmpty(),
                RemoteWire.COL_DOWNLOAD_URL to RemoteWire.encodeText(candidate.url),
                RemoteWire.COL_SHA256 to candidate.sha256.orEmpty(),
                RemoteWire.COL_SIZE to candidate.size?.toString().orEmpty(),
                RemoteWire.COL_SIGNERS to candidate.pinnedSigners.sorted().joinToString(";"),
                RemoteWire.COL_PKG to pkg.orEmpty(),
                kind = RemoteWire.KIND_ITEM,
            ),
        )
    }

    /**
     * The `/sources` install marker, under the same rule as `/source_offer`:
     * empty when the source's app is installed, else `ready` for an offer
     * naming one file, `pick_file` when the offer needs a file filter first,
     * empty when there is no offer yet.
     */
    private fun installMarker(source: AppSource, state: SourceState?): String {
        val pkg = source.packageName
        if (pkg != null && isInstalled?.invoke(pkg) != false) return ""
        return when (val offer = installOfferFor(source, state, supportedAbis)) {
            null -> ""
            else -> if (offer.needsFilter) RemoteWire.INSTALL_PICK_FILE else RemoteWire.INSTALL_READY
        }
    }

    /** One `about` head row with the launch reading and sharing switches, once wired. */
    fun aboutRows(): List<List<String>>? {
        startRefresher(scope)
        if (readingStore == null || shareSettings == null) return null
        return listOf(
            wireRow(
                RemoteWire.aboutColumns,
                RemoteWire.COL_READING_OFF to cachedReadingOff.toBit(),
                RemoteWire.COL_SHARE_LAUNCHES to cachedShareLaunches.toBit(),
            ),
        )
    }

    suspend fun refreshApps() = appsLock.withLock {
        val listFn = appEntries ?: return@withLock
        val store = maintenanceStore ?: return@withLock
        val apps = withContext(io) { sortForPicker(listFn()) }
        val mode = store.mode.first()
        val ticked = store.maintained.first()
        val leftAlone = store.leftAlone.first()
        val state = maintenanceState?.value
        val last = lastCompiles?.first().orEmpty()
        val badges = try {
            withContext(io) { badgeSource?.badges(apps.map { it.packageName }) }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        val results = toolsStore?.launchResults()?.first().orEmpty()
        val sharedAt = results.keys.associateWith { pkg ->
            try {
                toolsStore?.benchmarkSharedAt(pkg)?.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val home = withContext(io) { homeSwitcher?.currentWithFallback() }
        val fireOs = homeSwitcher?.isFireOs == true
        val learnedOn = store.learnedPicks.first()
        val floor = store.compileFloor.first()
        val head = wireRow(
            RemoteWire.appsColumns,
            RemoteWire.COL_MODE to mode.name.lowercase(),
            RemoteWire.COL_LEARNED to
                if (learnedOn) RemoteWire.AUTO_LEARNED_ON else RemoteWire.AUTO_LEARNED_OFF,
            RemoteWire.COL_LEARNED_AVAILABLE to if (hasLearnedData?.invoke() == true) "yes" else "no",
            RemoteWire.COL_COMPILE_FLOOR to floor.toWireToken(),
        )
        val rows = apps.map { app ->
            val lastCompile = last[app.packageName]
            wireRow(
                RemoteWire.appsColumns,
                RemoteWire.COL_PKG to app.packageName,
                RemoteWire.COL_LABEL to RemoteWire.encodeText(app.label),
                RemoteWire.COL_SIDELOADED to app.isSideloaded.toBit(),
                RemoteWire.COL_BOX to (app.packageName in ticked).toBit(),
                RemoteWire.COL_PHASE to phaseFor(app.packageName, state),
                RemoteWire.COL_LAST_MS to lastCompile?.epochMs?.toString().orEmpty(),
                RemoteWire.COL_LAST_MODE to lastCompile?.mode?.arg.orEmpty(),
                RemoteWire.COL_BADGE to badges[app.packageName]?.name?.lowercase()
                    ?.takeIf { it in RemoteWire.APP_BADGES }.orEmpty(),
                kind = RemoteWire.KIND_ITEM,
            )
        }
        val details = apps.associate { app ->
            val stored = results[app.packageName]
            val ver = withContext(io) { appVersionOf?.invoke(app.packageName) }
            val stale = stored != null && ver != null &&
                (stored.versionCode != ver.versionCode || stored.lastUpdateTime != ver.lastUpdateTime)
            val removalId = try {
                benchmarkShares?.previewRemovalId().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ""
            }
            // The TV's own shareability check: the same builder the send path uses.
            val shareable = stored != null && !stale && try {
                benchmarkSubmission(
                    stored, ver?.versionCode ?: -1L, tvModel, androidApi, appVersion, removalId, socModel, ramGb,
                ) != null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            val share = when {
                !shareable -> RemoteWire.SHARE_NONE
                sharedAt[app.packageName] == stored!!.atMs -> RemoteWire.SHARE_SENT
                cachedShareLaunches -> RemoteWire.SHARE_READY
                else -> RemoteWire.SHARE_OFF
            }
            val override = compileTargets?.manualOverride(app.packageName)
            val autoPick = compileTargets?.auto(app.packageName, app.versionCode)
            val modeOverrideToken = if (compileTargets == null) "" else when (override) {
                CompileMode.SPEED -> RemoteWire.APP_MODE_SPEED
                CompileMode.SPEED_PROFILE -> RemoteWire.APP_MODE_SPEED_PROFILE
                null -> RemoteWire.APP_MODE_AUTO
            }
            val autoModeToken = if (autoPick == null) "" else when (autoPick.mode) {
                CompileMode.SPEED -> RemoteWire.APP_MODE_SPEED
                CompileMode.SPEED_PROFILE -> RemoteWire.APP_MODE_SPEED_PROFILE
            }
            val autoReasonToken = if (autoPick == null) "" else if (!learnedOn) {
                RemoteWire.AUTO_REASON_SMART_OFF
            } else {
                when (autoPick.reason) {
                    PickReason.OWN -> RemoteWire.AUTO_REASON_OWN
                    PickReason.MODEL -> RemoteWire.AUTO_REASON_MODEL
                    PickReason.GLOBAL -> RemoteWire.AUTO_REASON_GLOBAL
                    PickReason.DEFAULT, PickReason.MANUAL -> RemoteWire.AUTO_REASON_DEFAULT
                }
            }
            val autoTvsToken = if (autoPick == null) "" else if (!learnedOn) "0" else autoPick.tvs.toString()
            app.packageName to wireRow(
                RemoteWire.appColumns,
                RemoteWire.COL_BADGE to badges[app.packageName]?.name?.lowercase()
                    ?.takeIf { it in RemoteWire.APP_BADGES }.orEmpty(),
                RemoteWire.COL_KEPT to (app.packageName in ticked).toBit(),
                RemoteWire.COL_LEFT_ALONE to (app.packageName in leftAlone).toBit(),
                RemoteWire.COL_BEFORE_MS to stored?.beforeMs?.toString().orEmpty(),
                RemoteWire.COL_AFTER_MS to stored?.afterMs?.toString().orEmpty(),
                RemoteWire.COL_RUNS to stored?.launchesEach?.toString().orEmpty(),
                RemoteWire.COL_VERDICT to when (stored?.verdict) {
                    Verdict.FASTER -> RemoteWire.VERDICT_FASTER
                    Verdict.SLOWER -> RemoteWire.VERDICT_SLOWER
                    Verdict.CANT_TELL -> RemoteWire.VERDICT_UNCLEAR
                    null -> ""
                },
                RemoteWire.COL_GAIN_LOW to stored?.gainLowPct?.toString().orEmpty(),
                RemoteWire.COL_GAIN_HIGH to stored?.gainHighPct?.toString().orEmpty(),
                RemoteWire.COL_BEFORE_FILTER to stored?.beforeFilter
                    ?.takeIf { it in RemoteWire.KNOWN_COMPILER_FILTERS }.orEmpty(),
                RemoteWire.COL_AFTER_FILTER to stored?.afterFilter
                    ?.takeIf { it in RemoteWire.KNOWN_COMPILER_FILTERS }.orEmpty(),
                RemoteWire.COL_STALE to stale.toBit(),
                RemoteWire.COL_LAUNCHABLE to (withContext(io) { launchActivityOf?.invoke(app.packageName) } != null).toBit(),
                RemoteWire.COL_HOME_SECTION to (!fireOs && home?.pkg == app.packageName).toBit(),
                RemoteWire.COL_SHARE to share,
                RemoteWire.COL_MODE_OVERRIDE to modeOverrideToken,
                RemoteWire.COL_AUTO_MODE to autoModeToken,
                RemoteWire.COL_AUTO_REASON to autoReasonToken,
                RemoteWire.COL_AUTO_TVS to autoTvsToken,
            )
        }
        appsData = AppsData(mode, listOf(head) + rows, details)
        appsTakenAt = TimeSource.Monotonic.markNow()
    }

    private fun phaseFor(pkg: String, state: MaintenanceState?): String {
        if (state == null) return RemoteWire.APPS_PHASE_IDLE
        return when {
            state.phases[pkg] == JobPhase.RUNNING -> RemoteWire.APPS_PHASE_RUNNING
            state.phases[pkg] == JobPhase.WAITING -> RemoteWire.APPS_PHASE_WAITING
            state.phases[pkg] == JobPhase.RETRY -> RemoteWire.APPS_PHASE_RETRY
            pkg in state.gaveUp -> RemoteWire.APPS_PHASE_GAVE_UP
            pkg in state.lowStorage -> RemoteWire.APPS_PHASE_LOW_STORAGE
            else -> RemoteWire.APPS_PHASE_IDLE
        }
    }

    private fun launchRefresh(topic: String, refresh: suspend () -> Unit) {
        if (!synchronized(pendingRefreshes) { pendingRefreshes.add(topic) }) return
        scope.launch {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last snapshot. A later query can request another sample.
            }
        }.invokeOnCompletion { synchronized(pendingRefreshes) { pendingRefreshes.remove(topic) } }
    }

    private fun Boolean.toBit() = if (this) "1" else "0"

    private fun wireRow(
        columns: List<String>,
        vararg fields: Pair<String, String>,
        kind: String = RemoteWire.KIND_HEAD,
    ): List<String> = RemoteWire.row(
        columns,
        mapOf(RemoteWire.COL_V to RemoteWire.WIRE_VERSION, RemoteWire.COL_KIND to kind, *fields),
    )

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

        /** The `source_offer` answer before the TV has read its sources once. */
        fun loadingOfferRow(): List<String> = RemoteWire.row(
            RemoteWire.offerColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                RemoteWire.COL_STATE to RemoteWire.STATE_LOADING,
            ),
        )

        /** The `storage` answer before the TV has read sizes once. */
        fun loadingStorageRow(): List<String> = RemoteWire.row(
            RemoteWire.storageColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                RemoteWire.COL_STATE to RemoteWire.STATE_LOADING,
            ),
        )

        /** The `storage` answer when the size read throws. */
        fun failedStorageRow(): List<String> = RemoteWire.row(
            RemoteWire.storageColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                RemoteWire.COL_STATE to RemoteWire.STORAGE_STATE_FAILED,
            ),
        )

        /** The `sources` answer before the TV has read its sources once. */
        fun loadingSourcesRow(): List<String> = RemoteWire.row(
            RemoteWire.sourcesColumns,
            mapOf(
                RemoteWire.COL_V to RemoteWire.WIRE_VERSION,
                RemoteWire.COL_KIND to RemoteWire.KIND_HEAD,
                RemoteWire.COL_STATE to RemoteWire.STATE_LOADING,
            ),
        )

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

/**
 * The URL sent in a `/sources` row. Direct download URLs can carry a signed
 * link's credentials in the query string or fragment, so those are omitted;
 * every other kind sends the stored URL unchanged.
 */
internal fun AppSource.urlForWire(): String =
    if (kind == SourceKind.DIRECT_URL) url.substringBefore('?').substringBefore('#') else url

/** Match the live list with the same persisted suggestion decisions the TV applies. */
internal suspend fun effectiveExtrasMatch(extras: Extras, device: DeviceMatch): ExtrasMatchResult =
    when (val match = extras.match(device.manufacturer, device.model, device.device)) {
        is ExtrasMatchResult.Suggested -> when (match.folderId) {
            in extras.dismissedSuggestions() -> ExtrasMatchResult.NoList
            in extras.acceptedSuggestions() -> ExtrasMatchResult.Matched(match.folderId, match.variants)
            else -> match
        }
        else -> match
    }

/** Wire token for a compile state. The enum names are the tokens, lowercased. */
internal fun CompileState.toWireToken(): String = name.lowercase()

internal fun OpKind.toWireToken(): String = name.lowercase()

internal fun OpResult.toWireToken(): String = name.lowercase()

internal fun SizeTier.toWireToken(): String = name.lowercase()

/** A known byte count, or empty when the size was not read. Never `0` for unknown. */
internal fun Long?.wireBytes(): String = this?.toString().orEmpty()
