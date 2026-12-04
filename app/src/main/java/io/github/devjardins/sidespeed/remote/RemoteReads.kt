package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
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
import io.github.devjardins.sidespeed.tools.HomeSwitcher
import io.github.devjardins.sidespeed.tools.RebootRecoveryController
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

    /** Keeps health's helper, storage, memory, device name and recovery fields fresh while the process lives. */
    fun startRefresher(scope: CoroutineScope) {
        if (!refresherStarted.compareAndSet(false, true)) return
        scope.launch {
            combine(recoveryEnabled, lastRecovery, dailyRefreshFailed) { on, last, failed ->
                HealthRecoveryState(enabled = on, lastRecovery = last, dailyRefreshFailed = failed)
            }.collect { cachedRecovery = it }
        }
        if (recovery != null) launchRefresh(RemoteWire.TOPIC_RECOVERY) { refreshRecovery() }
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
        return listOf(animationRow(RemoteWire.ANIM_LOADING))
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
        return listOf(wireRow(RemoteWire.homeColumns, RemoteWire.COL_STATE to RemoteWire.STATE_LOADING))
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
        return listOf(wireRow(RemoteWire.extrasColumns, RemoteWire.COL_MATCH to RemoteWire.STATE_LOADING))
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
                            RemoteWire.COL_OPTIONAL to row.entry.optional.toBit(),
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
