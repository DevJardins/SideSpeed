package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.launch.LaunchSample
import io.github.devjardins.sidespeed.launch.RemoteRecommendation
import io.github.devjardins.sidespeed.maintenance.BssidState
import io.github.devjardins.sidespeed.maintenance.CompileFloor
import io.github.devjardins.sidespeed.maintenance.JobPhase
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.maintenance.RecoveryReason
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.AddResult
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.tools.AnimationKey
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.DeviceSummary
import io.github.devjardins.sidespeed.tools.LaunchResult
import io.github.devjardins.sidespeed.tools.MemoryInfo
import io.github.devjardins.sidespeed.tools.Snapshot
import io.github.devjardins.sidespeed.tools.StorageInfo
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.history.OpResult
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.status.CompileStatusProvider
import io.github.devjardins.sidespeed.storage.AppSize
import io.github.devjardins.sidespeed.storage.AppSizeSource
import io.github.devjardins.sidespeed.storage.SizeTier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeDeviceInfo(
    var storageInfo: StorageInfo = StorageInfo(freeBytes = 4_000_000_000L, totalBytes = 16_000_000_000L),
    var memoryInfo: MemoryInfo = MemoryInfo(availBytes = 1_200_000_000L, totalBytes = 3_000_000_000L),
    var deviceSummary: DeviceSummary = DeviceSummary(model = "Chromecast", androidVersion = "14", sdk = 34),
) : DeviceInfo {
    override fun storage(): StorageInfo = storageInfo
    override fun memory(): MemoryInfo = memoryInfo
    override fun summary(): DeviceSummary = deviceSummary
}

private fun snapshot(
    freeBytes: Long? = 8_000_000_000L,
    totalBytes: Long? = 16_000_000_000L,
    optimizationLost: List<String> = emptyList(),
    badgesReadable: Boolean = true,
    gaveUpApps: List<String> = emptyList(),
    restorePendingLabel: String? = null,
    updateCount: Int = 0,
    recoveryFailed: Boolean = false,
) = Snapshot(
    freeBytes = freeBytes,
    totalBytes = totalBytes,
    optimizationLost = optimizationLost,
    badgesReadable = badgesReadable,
    gaveUpApps = gaveUpApps,
    restorePendingLabel = restorePendingLabel,
    updateCount = updateCount,
    recoveryFailed = recoveryFailed,
)

private fun rowToMap(columns: List<String>, row: List<String>): Map<String, String> =
    columns.zip(row).toMap()

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteReadsTest {
    @Test fun spaceUsesWireCodesForAllStoredSkipReasons() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        reads.spaceRows()
        fixture.toolsStore.setCleanupThreshold(CleanupThreshold.GB_1)
        val cases = mapOf(
            "HELPER_DOWN" to RemoteWire.CODE_HELPER_DOWN,
            "HELPER_OUTDATED" to RemoteWire.CODE_HELPER_OUTDATED,
            "REFUSED" to RemoteWire.CODE_REFUSED,
            "raw helper failure" to RemoteWire.CODE_FAILED,
            null to "",
        )
        for ((reason, code) in cases) {
            fixture.toolsStore.setLastCleanup(CleanupRecord(123L, null, reason))
            reads.refreshSpace()
            val row = rowToMap(RemoteWire.spaceColumns, reads.spaceRows().single())
            assertEquals(RemoteWire.THRESHOLD_GB_1, row[RemoteWire.COL_THRESHOLD])
            assertEquals("123", row[RemoteWire.COL_LAST_AT_MS])
            assertEquals(code, row[RemoteWire.COL_LAST_SKIPPED])
        }
        fixture.toolsStore.setLastCleanup(CleanupRecord(124L, 120L, null))
        runCurrent()
        assertEquals("120", rowToMap(RemoteWire.spaceColumns, reads.spaceRows().single())[RemoteWire.COL_LAST_FREED])
    }

    @Test fun animationsDistinguishLoadingUnreadableAndAllScaleLevels() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        fun level() = rowToMap(RemoteWire.animationsColumns, reads.animationsRows().single())[RemoteWire.COL_LEVEL]
        assertEquals(RemoteWire.ANIM_LOADING, level())
        runCurrent()
        assertEquals(RemoteWire.ANIM_UNREADABLE, level())
        for ((raw, expected) in mapOf("1.0" to RemoteWire.ANIM_NORMAL, "0.50" to RemoteWire.ANIM_FASTER,
            "0" to RemoteWire.ANIM_OFF, "1.5" to RemoteWire.ANIM_CUSTOM)) {
            AnimationKey.entries.forEach { fixture.scales[it] = raw }
            reads.refreshAnimations()
            assertEquals(expected, level())
        }

        val fire = RemoteToolsFixture(backgroundScope, fireOs = true)
        fire.scales[AnimationKey.ANIMATOR] = "1"
        fire.reads.refreshAnimations()
        val row = rowToMap(RemoteWire.animationsColumns, fire.reads.animationsRows().single())
        assertEquals(RemoteWire.ANIM_UNREADABLE, row[RemoteWire.COL_LEVEL])
        assertEquals("1", row[RemoteWire.COL_FIRE_OS])
    }

    @Test fun homeKeepsCurrentLauncherLabelWhenItIsTheOnlyOne() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        fun rows() = reads.homeRows().map { rowToMap(RemoteWire.homeColumns, it) }
        assertEquals(RemoteWire.STATE_LOADING, rows().single()[RemoteWire.COL_STATE])
        runCurrent()
        assertEquals(RemoteWire.HOME_STATE_READY, rows().first()[RemoteWire.COL_STATE])
        fixture.launchers.removeAll { it.component == fixture.alternate }
        reads.refreshHome()
        val (head, launcher) = rows()
        assertEquals(RemoteWire.HOME_STATE_NO_OTHER, head[RemoteWire.COL_STATE])
        assertEquals(fixture.stock.flattened, head[RemoteWire.COL_CURRENT])
        assertEquals(fixture.stock.flattened, launcher[RemoteWire.COL_COMPONENT])
        assertEquals("Stock%2C TV", launcher[RemoteWire.COL_LABEL])

        val fire = RemoteToolsFixture(backgroundScope, fireOs = true)
        fire.reads.refreshHome()
        assertEquals(RemoteWire.HOME_STATE_FIRE_OS,
            rowToMap(RemoteWire.homeColumns, fire.reads.homeRows().single())[RemoteWire.COL_STATE])
    }

    @Test fun staleToolSamplesStayServedWhileTheyRefresh() = runTest {
        // Samples go stale after 1 ms of real time, as after ten idle seconds on a real TV.
        val fixture = RemoteToolsFixture(backgroundScope, refreshIntervalMs = 1L)
        val reads = fixture.reads
        reads.animationsRows()
        reads.homeRows()
        reads.extrasRows()
        runCurrent()
        repeat(3) {
            Thread.sleep(5)
            assertEquals(RemoteWire.ANIM_UNREADABLE,
                rowToMap(RemoteWire.animationsColumns, reads.animationsRows().single())[RemoteWire.COL_LEVEL])
            assertEquals(RemoteWire.HOME_STATE_READY,
                rowToMap(RemoteWire.homeColumns, reads.homeRows().first())[RemoteWire.COL_STATE])
            assertTrue(rowToMap(RemoteWire.extrasColumns, reads.extrasRows()!!.first())[RemoteWire.COL_MATCH] !=
                RemoteWire.STATE_LOADING)
            runCurrent()
        }
    }

    @Test fun extrasEncodesLabelsAndVariantsAndOmitsNotes() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        assertEquals(RemoteWire.STATE_LOADING,
            rowToMap(RemoteWire.extrasColumns, reads.extrasRows()!!.single())[RemoteWire.COL_MATCH])
        runCurrent()
        assertNull(reads.extrasRows("unknown"))
        val rows = reads.extrasRows()!!.map { rowToMap(RemoteWire.extrasColumns, it) }
        val head = rows.first()
        assertEquals("Box%2C TV · Android%3D14", head[RemoteWire.COL_HEADER])
        assertEquals("default;keep-cast", head[RemoteWire.COL_VARIANTS])
        assertEquals("abcdef1", head[RemoteWire.COL_COMMIT])
        assertEquals("Stock%2C TV", head[RemoteWire.COL_CURRENT_HOME_LABEL])
        assertTrue(rows.all { "note" !in it })
        val optional = rows.single { it[RemoteWire.COL_PKG] == fixture.optionalPkg }
        assertEquals("Label%3B ${fixture.optionalPkg}", optional[RemoteWire.COL_LABEL])
        assertEquals("1", optional[RemoteWire.COL_OPTIONAL])
        val home = rows.single { it[RemoteWire.COL_PKG] == fixture.alternate.pkg }
        assertEquals("1", home[RemoteWire.COL_HOME_BLOCKED])
        assertEquals("0", home[RemoteWire.COL_SELECTABLE])
    }

    @Test fun recoveryDisplaysOnlyPendingSecureRevokeAndActiveNotices() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        fun row() = rowToMap(RemoteWire.recoveryColumns, reads.recoveryRows().single())
        fixture.pending.value = true
        fixture.secureGranted = true
        reads.refreshRecovery()
        assertEquals("1", row()[RemoteWire.COL_PENDING_REVOKE])
        fixture.secureGranted = false
        reads.refreshRecovery()
        assertEquals("0", row()[RemoteWire.COL_PENDING_REVOKE])
        assertTrue(fixture.pending.value)
        fixture.enabled.value = true
        reads.refreshRecovery()
        assertEquals(RemoteWire.CODE_NEEDS_LOCATION_SETTING, row()[RemoteWire.COL_NOTICE])
        fixture.bssid = BssidState.NoPermission
        reads.refreshRecovery()
        assertEquals(RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_TOGGLE, row()[RemoteWire.COL_NOTICE])
    }

    @Test fun checkupLoadingBeforeFirstResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        var gathers = 0
        val source = CheckupSource(
            gather = {
                gathers++
                gate.await()
                snapshot()
            },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            io = StandardTestDispatcher(testScheduler),
        )
        val jobs = RemoteJobs(backgroundScope)
        val reads = RemoteReads(
            checkup = source,
            jobs = jobs,
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "Google",
            readDeviceName = { "Living Room TV" },
            helperUp = { true },
            recoveryEnabled = MutableStateFlow(false),
            lastRecovery = MutableStateFlow(null),
            dailyRefreshFailed = MutableStateFlow(false),
            scope = backgroundScope,
        )

        val rows = reads.checkupRows()
        assertEquals(1, rows.size)
        val head = rowToMap(RemoteWire.checkupColumns, rows.single())
        assertEquals(RemoteWire.WIRE_VERSION, head[RemoteWire.COL_V])
        assertEquals(RemoteWire.KIND_HEAD, head[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_LOADING, head[RemoteWire.COL_STATE])
        assertEquals("", head[RemoteWire.COL_CHECKED_MS])
        assertEquals("0", head[RemoteWire.COL_INCOMPLETE])

        gate.complete(Unit)
        runCurrent()
        assertTrue(gathers >= 1)
    }

    @Test fun checkupAllGood() = runTest {
        val source = CheckupSource(
            gather = { snapshot() },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            clock = { 99_000L },
        )
        source.refresh()

        val reads = RemoteReads(
            checkup = source,
            jobs = RemoteJobs(backgroundScope),
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "Google",
            readDeviceName = { "TV" },
            helperUp = { true },
            recoveryEnabled = MutableStateFlow(false),
            lastRecovery = MutableStateFlow(null),
            dailyRefreshFailed = MutableStateFlow(false),
            scope = backgroundScope,
        )

        val rows = reads.checkupRows()
        assertEquals(1, rows.size)
        val head = rowToMap(RemoteWire.checkupColumns, rows.single())
        assertEquals(RemoteWire.STATE_ALL_GOOD, head[RemoteWire.COL_STATE])
        assertEquals("99000", head[RemoteWire.COL_CHECKED_MS])
        assertEquals("0", head[RemoteWire.COL_INCOMPLETE])
    }

    @Test fun checkupItemsEncodeLabels() = runTest {
        val source = CheckupSource(
            gather = {
                snapshot(
                    freeBytes = 400_000_000L,
                    totalBytes = 8_000_000_000L,
                    optimizationLost = listOf("A, B", "C;D", "E=F", "Fourth", "Fifth"),
                    gaveUpApps = listOf("X\nY"),
                    restorePendingLabel = "One;Two",
                    updateCount = 3,
                    badgesReadable = false,
                )
            },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            clock = { 123_456L },
        )
        source.refresh()

        val reads = RemoteReads(
            checkup = source,
            jobs = RemoteJobs(backgroundScope),
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "Google",
            readDeviceName = { "TV" },
            helperUp = { true },
            recoveryEnabled = MutableStateFlow(false),
            lastRecovery = MutableStateFlow(null),
            dailyRefreshFailed = MutableStateFlow(false),
            scope = backgroundScope,
        )

        val rows = reads.checkupRows().map { rowToMap(RemoteWire.checkupColumns, it) }
        val head = rows.first()
        assertEquals(RemoteWire.KIND_HEAD, head[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_FINDINGS, head[RemoteWire.COL_STATE])
        assertEquals("123456", head[RemoteWire.COL_CHECKED_MS])
        assertEquals("1", head[RemoteWire.COL_INCOMPLETE])

        val byId = rows.drop(1).associateBy { it[RemoteWire.COL_ID] }

        val storage = byId["storage_low"]!!
        assertEquals("needs_action", storage[RemoteWire.COL_SEVERITY])
        assertEquals(RemoteWire.FIX_CLEAN_UP, storage[RemoteWire.COL_FIX])
        assertEquals("1", storage[RemoteWire.COL_SAFE_FOR_ALL])
        assertEquals("400000000", storage[RemoteWire.COL_FREE_BYTES])
        assertEquals("8000000000", storage[RemoteWire.COL_TOTAL_BYTES])

        val lost = byId["optimize_lost"]!!
        assertEquals("5", lost[RemoteWire.COL_COUNT])
        assertEquals(listOf("A, B", "C;D", "E=F"), RemoteWire.decodeList(lost[RemoteWire.COL_LABELS]!!))
        assertEquals("2", lost[RemoteWire.COL_MORE])

        val failed = byId["optimize_failed"]!!
        assertEquals("1", failed[RemoteWire.COL_COUNT])
        assertEquals(listOf("X\nY"), RemoteWire.decodeList(failed[RemoteWire.COL_LABELS]!!))
        assertEquals("0", failed[RemoteWire.COL_MORE])

        val restore = byId["restore_pending"]!!
        assertEquals(listOf("One;Two"), RemoteWire.decodeList(restore[RemoteWire.COL_LABELS]!!))

        val updates = byId["updates"]!!
        assertEquals("3", updates[RemoteWire.COL_COUNT])
        assertEquals("0", updates[RemoteWire.COL_SAFE_FOR_ALL])
    }

    @Test fun healthMapsRecoveryTokens() = runTest {
        val enabled = MutableStateFlow(true)
        val last = MutableStateFlow<RecoveryOutcome?>(null)
        val refreshFailed = MutableStateFlow(false)

        val source = CheckupSource(
            gather = { snapshot() },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            io = StandardTestDispatcher(testScheduler),
        )
        val reads = RemoteReads(
            checkup = source,
            jobs = RemoteJobs(backgroundScope),
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "Google",
            readDeviceName = { "Living Room" },
            helperUp = { true },
            recoveryEnabled = enabled,
            lastRecovery = last,
            dailyRefreshFailed = refreshFailed,
            scope = backgroundScope,
        )

        suspend fun tokenFor(isEnabled: Boolean, outcome: RecoveryOutcome?): String {
            enabled.value = isEnabled
            last.value = outcome
            reads.refreshHealthOnce()
            return rowToMap(RemoteWire.healthColumns, reads.healthRows().single())[RemoteWire.COL_RECOVERY_LAST]!!
        }

        assertEquals("", tokenFor(true, null))
        assertEquals("", tokenFor(false, RecoveryOutcome.StartedAgain(1L)))
        assertEquals(RemoteWire.RECOVERY_STARTED_AGAIN, tokenFor(true, RecoveryOutcome.StartedAgain(1L)))
        assertEquals(RemoteWire.RECOVERY_NEW_NETWORK, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.NEW_NETWORK, 1L)))
        assertEquals(RemoteWire.RECOVERY_LOCATION_OFF, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.LOCATION_OFF, 1L)))
        assertEquals(RemoteWire.RECOVERY_PROMPTED, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.PROMPTED, 1L)))
        assertEquals(RemoteWire.RECOVERY_FAILED, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.NO_PERMISSION, 1L)))
        assertEquals(RemoteWire.RECOVERY_FAILED, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.NOT_ON_WIFI, 1L)))
        assertEquals(RemoteWire.RECOVERY_FAILED, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.WRITE_REFUSED, 1L)))
        assertEquals(RemoteWire.RECOVERY_FAILED, tokenFor(true, RecoveryOutcome.Failed(RecoveryReason.ADB_FAILED, 1L)))
    }

    @Test fun healthEncodesModel() = runTest {
        val source = CheckupSource(
            gather = { snapshot() },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            io = StandardTestDispatcher(testScheduler),
        )
        val reads = RemoteReads(
            checkup = source,
            jobs = RemoteJobs(backgroundScope),
            deviceInfo = FakeDeviceInfo(
                deviceSummary = DeviceSummary(model = "Box, v=2;pro\n1", androidVersion = "14, TV", sdk = 34),
            ),
            manufacturer = "Acme, Inc=1",
            readDeviceName = { "TV; Living=Room, 1" },
            helperUp = { true },
            recoveryEnabled = MutableStateFlow(true),
            lastRecovery = MutableStateFlow(RecoveryOutcome.StartedAgain(1L)),
            dailyRefreshFailed = MutableStateFlow(true),
            scope = backgroundScope,
        )
        reads.refreshHealthOnce()
        val head = rowToMap(RemoteWire.healthColumns, reads.healthRows().single())
        assertEquals("Box%2C v%3D2%3Bpro%0A1", head[RemoteWire.COL_MODEL])
        assertEquals("Box, v=2;pro\n1", RemoteWire.decodeText(head[RemoteWire.COL_MODEL]!!))
        assertEquals("Acme, Inc=1", RemoteWire.decodeText(head[RemoteWire.COL_MANUFACTURER]!!))
        assertEquals("TV; Living=Room, 1", RemoteWire.decodeText(head[RemoteWire.COL_NAME]!!))
        assertEquals("14, TV", RemoteWire.decodeText(head[RemoteWire.COL_ANDROID]!!))
        assertEquals("34", head[RemoteWire.COL_SDK])
        assertEquals(RemoteWire.HELPER_UP, head[RemoteWire.COL_HELPER])
        assertEquals("1", head[RemoteWire.COL_RECOVERY_ON])
        assertEquals("1", head[RemoteWire.COL_RECOVERY_REFRESH_FAILED])
    }

    @Test fun healthFirstReadHasRealSizes() = runTest {
        val source = CheckupSource(
            gather = { snapshot() },
            clean = { CleanupRecord(1L, 0L, null) },
            optimizeNow = { 0 },
            retry = {},
            gaveUpPackages = { emptySet() },
            restore = {},
            helperUp = { true },
            io = StandardTestDispatcher(testScheduler),
        )
        val reads = RemoteReads(
            checkup = source,
            jobs = RemoteJobs(backgroundScope),
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "Google",
            readDeviceName = { "TV" },
            helperUp = { true },
            recoveryEnabled = MutableStateFlow(false),
            lastRecovery = MutableStateFlow(null),
            dailyRefreshFailed = MutableStateFlow(false),
            scope = backgroundScope,
        )
        // No refresh has run yet: a cold TV's first read must not report 0 of 0 or empty summary.
        val head = rowToMap(RemoteWire.healthColumns, reads.healthRows().single())
        assertEquals("4000000000", head[RemoteWire.COL_FREE_BYTES])
        assertEquals("16000000000", head[RemoteWire.COL_TOTAL_BYTES])
        assertEquals("1200000000", head[RemoteWire.COL_AVAIL_MEM])
        assertEquals("3000000000", head[RemoteWire.COL_TOTAL_MEM])
        assertEquals("Google", RemoteWire.decodeText(head[RemoteWire.COL_MANUFACTURER]!!))
        assertEquals("Chromecast", RemoteWire.decodeText(head[RemoteWire.COL_MODEL]!!))
        assertEquals("14", RemoteWire.decodeText(head[RemoteWire.COL_ANDROID]!!))
        assertEquals("34", head[RemoteWire.COL_SDK])
    }

    @Test fun coldRecoveryRowReflectsLiveCanEnableAndCachedEnabled() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.enabled.value = true
        fixture.hasWifi = true
        // Use a fresh RemoteReads that already sees the active StateFlow before refreshRecovery runs.
        val reads = RemoteReads(
            checkup = fixture.checkup,
            jobs = fixture.jobs,
            deviceInfo = FakeDeviceInfo(),
            manufacturer = "vendor",
            readDeviceName = { "Box" },
            helperUp = { true },
            recoveryEnabled = fixture.enabled,
            lastRecovery = fixture.recoveryStore.lastRecovery,
            dailyRefreshFailed = fixture.recoveryStore.dailyRefreshFailed,
            scope = backgroundScope,
            recovery = fixture.recovery,
            recoveryStore = fixture.recoveryStore,
            io = StandardTestDispatcher(testScheduler),
        )
        val cold = rowToMap(RemoteWire.recoveryColumns, reads.recoveryRows().single())
        assertEquals("1", cold[RemoteWire.COL_CAN_ENABLE])
        assertEquals("1", cold[RemoteWire.COL_ENABLED])
    }

    @Test fun checkupRowsStartsRefresher() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.toolsStore.setCleanupThreshold(CleanupThreshold.GB_1)
        fixture.pending.value = true
        fixture.secureGranted = true
        fixture.reads.checkupRows()
        runCurrent()
        val spaceRow = rowToMap(RemoteWire.spaceColumns, fixture.reads.spaceRows().single())
        assertEquals(RemoteWire.THRESHOLD_GB_1, spaceRow[RemoteWire.COL_THRESHOLD])
        val recoveryRow = rowToMap(RemoteWire.recoveryColumns, fixture.reads.recoveryRows().single())
        assertEquals("1", recoveryRow[RemoteWire.COL_PENDING_REVOKE])
    }

    @Test fun appsRowsServeTvListWithFiltersAndPhases() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        fixture.maintStore.setMaintained("com.example.two", true)
        fixture.maintState.value = fixture.maintState.value.copy(
            phases = mapOf("com.example.one" to JobPhase.RUNNING),
            gaveUp = setOf("com.example.two"),
        )
        fixture.badges["com.example.one"] = StatusBadge.SPEED_OK
        fixture.lastCompiles.value = mapOf(
            "com.example.one" to LastCompile(7_000L, CompileMode.SPEED),
        )
        reads.refreshApps()
        val rows = reads.appsRows()!!.map { rowToMap(RemoteWire.appsColumns, it) }
        assertEquals(RemoteWire.APPS_MODE_SELECTED, rows.first()[RemoteWire.COL_MODE])
        // Sideloaded first, then by label, like the TV's My Apps.
        assertEquals(
            listOf("com.example.one", "com.example.alt", "com.example.stock", "com.example.two"),
            rows.drop(1).map { it[RemoteWire.COL_PKG] },
        )
        assertEquals("One%3B 1", rows[1][RemoteWire.COL_LABEL])
        assertEquals("1", rows[1][RemoteWire.COL_SIDELOADED])
        assertEquals("0", rows[4][RemoteWire.COL_SIDELOADED])
        assertEquals("0", rows[1][RemoteWire.COL_BOX])
        assertEquals("1", rows[4][RemoteWire.COL_BOX])
        assertEquals(RemoteWire.APPS_PHASE_RUNNING, rows[1][RemoteWire.COL_PHASE])
        assertEquals(RemoteWire.APPS_PHASE_GAVE_UP, rows[4][RemoteWire.COL_PHASE])
        assertEquals("7000", rows[1][RemoteWire.COL_LAST_MS])
        assertEquals(CompileMode.SPEED.arg, rows[1][RemoteWire.COL_LAST_MODE])
        assertEquals("", rows[4][RemoteWire.COL_LAST_MS])
        assertEquals(RemoteWire.BADGE_SPEED_OK, rows[1][RemoteWire.COL_BADGE])
        assertEquals("", rows[4][RemoteWire.COL_BADGE])
    }

    @Test fun appsHeadCarriesLearnedColumns() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        fixture.reads.refreshApps()
        val rows = reads.appsRows()!!.map { rowToMap(RemoteWire.appsColumns, it) }
        assertEquals(RemoteWire.AUTO_LEARNED_ON, rows.first()[RemoteWire.COL_LEARNED])
        assertEquals("no", rows.first()[RemoteWire.COL_LEARNED_AVAILABLE])
        assertTrue(rows.drop(1).all { it[RemoteWire.COL_LEARNED].isNullOrEmpty() })
        assertTrue(rows.drop(1).all { it[RemoteWire.COL_LEARNED_AVAILABLE].isNullOrEmpty() })
        fixture.learnedDataAvailable = true
        fixture.maintStore.setLearnedPicks(false)
        reads.refreshApps()
        val again = reads.appsRows()!!.map { rowToMap(RemoteWire.appsColumns, it) }
        assertEquals(RemoteWire.AUTO_LEARNED_OFF, again.first()[RemoteWire.COL_LEARNED])
        assertEquals("yes", again.first()[RemoteWire.COL_LEARNED_AVAILABLE])
    }

    @Test fun appsHeadCarriesFloorColumn() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        reads.refreshApps()
        val rows = reads.appsRows()!!.map { rowToMap(RemoteWire.appsColumns, it) }
        assertEquals(RemoteWire.FLOOR_MB_500, rows.first()[RemoteWire.COL_COMPILE_FLOOR])
        assertTrue(rows.drop(1).all { it[RemoteWire.COL_COMPILE_FLOOR].isNullOrEmpty() })
        fixture.maintStore.setCompileFloor(CompileFloor.GB_1)
        reads.refreshApps()
        val again = reads.appsRows()!!.map { rowToMap(RemoteWire.appsColumns, it) }
        assertEquals(RemoteWire.FLOOR_GB_1, again.first()[RemoteWire.COL_COMPILE_FLOOR])
    }

    @Test fun historyRowsMapCodesWithoutFreeText() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.maintStore.addHistory(
            JobRecord(
                pkg = "com.example.one", label = "One; 1", epochMs = 8_000L, success = true,
                message = "free text never crosses", messageKey = "SUCCESS",
            ),
        )
        fixture.maintStore.addHistory(
            JobRecord(
                pkg = "com.example.two", label = "Two", epochMs = 9_000L, success = false,
                message = "other free text", messageKey = "weird key",
            ),
        )
        fixture.reads.historyRows()
        runCurrent()
        val rows = fixture.reads.historyRows().map { rowToMap(RemoteWire.historyColumns, it) }
        assertEquals(2, rows.size)
        // Newest first.
        assertEquals("com.example.two", rows[0][RemoteWire.COL_PKG])
        assertEquals("0", rows[0][RemoteWire.COL_OK])
        assertEquals(RemoteWire.CODE_OTHER, rows[0][RemoteWire.COL_CODE])
        assertEquals("com.example.one", rows[1][RemoteWire.COL_PKG])
        assertEquals("1", rows[1][RemoteWire.COL_OK])
        assertEquals("success", rows[1][RemoteWire.COL_CODE])
        assertEquals("One%3B 1", rows[1][RemoteWire.COL_LABEL])
    }

    @Test fun appRowRefusesUnknownPackageAndServesDetail() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertNull(fixture.reads.appRow("com.example.unknown"))
        assertNull(fixture.reads.appRow("not a package!"))
        fixture.maintStore.setMaintained("com.example.one", true)
        fixture.maintStore.setLeftAlone("com.example.two", true)
        fixture.toolsStore.setLaunchResult(
            LaunchResult(
                pkg = "com.example.one", versionCode = 7L, lastUpdateTime = 1000L,
                beforeMs = 1200L, afterMs = 900L, atMs = 5_000L,
                benchmarkMode = CompileMode.SPEED, verdict = Verdict.FASTER,
                gainLowPct = 20, gainHighPct = 30, launchesEach = 1,
                beforeFilter = "verify", afterFilter = "speed",
            ),
        )
        fixture.reads.refreshApps()
        val row = rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.one")!!.single())
        assertEquals("1", row[RemoteWire.COL_KEPT])
        assertEquals("0", row[RemoteWire.COL_LEFT_ALONE])
        assertEquals("1200", row[RemoteWire.COL_BEFORE_MS])
        assertEquals("900", row[RemoteWire.COL_AFTER_MS])
        assertEquals("1", row[RemoteWire.COL_RUNS])
        assertEquals("verify", row[RemoteWire.COL_BEFORE_FILTER])
        assertEquals("speed", row[RemoteWire.COL_AFTER_FILTER])
        assertEquals("0", row[RemoteWire.COL_STALE])
        assertEquals("1", row[RemoteWire.COL_LAUNCHABLE])
        assertEquals("0", row[RemoteWire.COL_HOME_SECTION])
        // Sharing is off in the fixture, so a current unshared result reads as off.
        assertEquals(RemoteWire.SHARE_OFF, row[RemoteWire.COL_SHARE])
        val two = rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.two")!!.single())
        assertEquals("0", two[RemoteWire.COL_KEPT])
        assertEquals("1", two[RemoteWire.COL_LEFT_ALONE])
        assertEquals(RemoteWire.SHARE_NONE, two[RemoteWire.COL_SHARE])
        // The fixture's home holder gets its Try speed section.
        val home = rowToMap(RemoteWire.appColumns, fixture.reads.appRow(fixture.currentHome.pkg)!!.single())
        assertEquals("1", home[RemoteWire.COL_HOME_SECTION])
    }

    @Test fun appRowFiltersAreKnownTokensOnly() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.toolsStore.setLaunchResult(
            LaunchResult(
                pkg = "com.example.one", versionCode = 7L, lastUpdateTime = 1000L,
                beforeMs = 1200L, afterMs = 900L, atMs = 5_000L,
                benchmarkMode = CompileMode.SPEED, verdict = Verdict.FASTER,
                gainLowPct = 20, gainHighPct = 30, launchesEach = 1,
                beforeFilter = "mystery-filter", afterFilter = "speed",
            ),
        )
        fixture.reads.refreshApps()
        val row = rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.one")!!.single())
        // Unknown filters are sent empty, never across the wire; without a known pair
        // the TV's own check refuses the send and the row reads as nothing to share.
        assertEquals("", row[RemoteWire.COL_BEFORE_FILTER])
        assertEquals("speed", row[RemoteWire.COL_AFTER_FILTER])
        assertEquals(RemoteWire.SHARE_NONE, row[RemoteWire.COL_SHARE])
    }

    @Test fun sourcesRowsServeStoreOrderStatesAndLatest() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val apk = ResolvedAsset("widget.apk", "https://example.com/widget.apk", 10L, null)
        val releases = listOf(
            ResolvedRelease("3.0-beta", prerelease = true, assets = listOf(apk), page = "https://example.com/beta"),
            ResolvedRelease("2.0", versionCode = 20L, assets = listOf(apk), page = "https://example.com/stable"),
        )
        fixture.memSourceStore.add(SourceKind.GITHUB, "https://github.com/acme/widget", "com.example.one", 1L)
        fixture.memSourceStore.add(
            SourceKind.DIRECT_URL,
            "https://example.com/app.apk?x=1&y=2#frag",
            null,
            2L,
        )
        fixture.memSourceStore.add(SourceKind.GITLAB, "https://gitlab.com/acme/lib", "com.example.two", 3L)
        val ids = fixture.sourceList.value.map { it.id }
        fixture.memSourceStore.putState(SourceState(ids[0], lastCheckMs = 5_000L, releases = releases))
        fixture.memSourceStore.putState(
            SourceState(ids[1], lastCheckMs = 6_000L, lastError = ResolveError.NETWORK),
        )
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        val rows = fixture.reads.sourcesRows().map { rowToMap(cols, it) }
        assertEquals(listOf(ids[0], ids[1], ids[2]), rows.map { it[RemoteWire.COL_ID] })
        assertEquals(listOf("github", "direct_url", "gitlab"), rows.map { it[RemoteWire.COL_SOURCE_KIND] })
        // URLs and version names round-trip through the wire encoding. A direct
        // URL omits its query string and fragment: a signed link's credentials
        // stay on the TV, while every other kind sends the stored URL unchanged.
        assertEquals("https://github.com/acme/widget", RemoteWire.decodeText(rows[0][RemoteWire.COL_URL]!!))
        assertEquals(
            "https://example.com/app.apk",
            RemoteWire.decodeText(rows[1][RemoteWire.COL_URL]!!),
        )
        assertEquals(listOf("com.example.one", "", "com.example.two"), rows.map { it[RemoteWire.COL_PKG] })
        assertEquals(
            listOf(RemoteWire.SOURCE_OK, RemoteWire.SOURCE_ERROR, RemoteWire.SOURCE_UNCHECKED),
            rows.map { it[RemoteWire.COL_STATE] },
        )
        assertEquals("2.0", RemoteWire.decodeText(rows[0][RemoteWire.COL_LATEST]!!))
        assertEquals("", rows[1][RemoteWire.COL_LATEST])
        assertEquals("", rows[2][RemoteWire.COL_LATEST])
        assertEquals(listOf("0", "0", "0"), rows.map { it[RemoteWire.COL_PRERELEASE] })
        assertEquals(listOf("5000", "6000", ""), rows.map { it[RemoteWire.COL_LAST_CHECK] })
        assertEquals(
            listOf("", ResolveError.NETWORK.code, ""),
            rows.map { it[RemoteWire.COL_ERROR] },
        )
        // Including pre-releases moves the picked latest to the pre-release.
        fixture.memSourceStore.update(ids[0]) { it.copy(includePrereleases = true) }
        fixture.reads.refreshSources()
        val again = fixture.reads.sourcesRows().map { rowToMap(cols, it) }
        assertEquals("1", again[0][RemoteWire.COL_PRERELEASE])
        assertEquals("3.0-beta", RemoteWire.decodeText(again[0][RemoteWire.COL_LATEST]!!))
    }

    @Test fun sourcesRowsEndWithAuto() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.memSourceStore.add(SourceKind.GITHUB, "https://github.com/acme/widget", "com.example.one", 1L)
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        assertEquals(RemoteWire.COL_AUTO, cols.last())
        fun row() = rowToMap(cols, fixture.reads.sourcesRows().single())
        assertEquals("0", row()[RemoteWire.COL_AUTO])
        fixture.memSourceStore.update(fixture.sourceList.value.single().id) { it.copy(autoUpdate = true) }
        fixture.reads.refreshSources()
        assertEquals("1", row()[RemoteWire.COL_AUTO])
    }

    @Test fun loadingSourcesRowIsAHeadWithStateLoading() {
        // The provider serves this before the TV app has started, so it must read as loading.
        val row = rowToMap(RemoteWire.sourcesColumns, RemoteReads.loadingSourcesRow())
        assertEquals(RemoteWire.KIND_HEAD, row[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_LOADING, row[RemoteWire.COL_STATE])
        assertEquals(RemoteWire.WIRE_VERSION, row[RemoteWire.COL_V])
    }

    @Test fun sourceOfferColdReadIsOneLoadingHead() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        // Before the TV has read its sources once, the offer says loading, never "nothing".
        val row = rowToMap(RemoteWire.offerColumns, fixture.reads.sourceOfferRows("abcdef123456").single())
        assertEquals(RemoteWire.KIND_HEAD, row[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_LOADING, row[RemoteWire.COL_STATE])
        fixture.reads.refreshSources()
        assertTrue(fixture.reads.sourceOfferRows("abcdef123456").isEmpty())
    }

    @Test fun loadingOfferRowIsAHeadWithStateLoading() {
        val row = rowToMap(RemoteWire.offerColumns, RemoteReads.loadingOfferRow())
        assertEquals(RemoteWire.KIND_HEAD, row[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_LOADING, row[RemoteWire.COL_STATE])
        assertEquals(RemoteWire.WIRE_VERSION, row[RemoteWire.COL_V])
    }

    @Test fun sourcesRowsColdReadIsOneLoadingHead() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        // Cold read: no sample yet, so one head row with state=loading.
        val rows = fixture.reads.sourcesRows()
        assertEquals(1, rows.size)
        val row = rowToMap(RemoteWire.sourcesColumns, rows.single())
        assertEquals(RemoteWire.KIND_HEAD, row[RemoteWire.COL_KIND])
        assertEquals(RemoteWire.STATE_LOADING, row[RemoteWire.COL_STATE])
        // After refreshSources(), the loading head is gone and only item rows remain.
        fixture.reads.refreshSources()
        val after = fixture.reads.sourcesRows().map { rowToMap(RemoteWire.sourcesColumns, it) }
        assertTrue(after.all { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM })
    }

    @Test fun aboutRowsReflectSettings() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        reads.aboutRows()
        runCurrent()
        fun row() = rowToMap(RemoteWire.aboutColumns, reads.aboutRows()!!.single())
        assertEquals("0", row()[RemoteWire.COL_READING_OFF])
        assertEquals("0", row()[RemoteWire.COL_SHARE_LAUNCHES])
        fixture.readingOff.value = true
        fixture.shareOn.value = true
        runCurrent()
        assertEquals("1", row()[RemoteWire.COL_READING_OFF])
        assertEquals("1", row()[RemoteWire.COL_SHARE_LAUNCHES])
    }

    @Test fun appRowEmitsModeOverrideAndAutoReason() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        suspend fun readRow(): Map<String, String> {
            fixture.reads.refreshApps()
            return rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.one")!!.single())
        }

        fixture.maintStore.setLearnedPicks(false)
        val smartOff = readRow()
        assertEquals(RemoteWire.APP_MODE_AUTO, smartOff[RemoteWire.COL_MODE_OVERRIDE])
        assertEquals(RemoteWire.APP_MODE_SPEED, smartOff[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_SMART_OFF, smartOff[RemoteWire.COL_AUTO_REASON])
        assertEquals("0", smartOff[RemoteWire.COL_AUTO_TVS])

        fixture.maintStore.setLearnedPicks(true)
        val fallback = readRow()
        assertEquals(RemoteWire.APP_MODE_AUTO, fallback[RemoteWire.COL_MODE_OVERRIDE])
        assertEquals(RemoteWire.APP_MODE_SPEED, fallback[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_DEFAULT, fallback[RemoteWire.COL_AUTO_REASON])
        assertEquals("0", fallback[RemoteWire.COL_AUTO_TVS])

        fixture.recommendationItems.value = listOf(
            RemoteRecommendation("com.example.one", CompileMode.SPEED_PROFILE, confirmed = true, devices = 4, forModel = false),
        )
        val globalPick = readRow()
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, globalPick[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_GLOBAL, globalPick[RemoteWire.COL_AUTO_REASON])
        assertEquals("4", globalPick[RemoteWire.COL_AUTO_TVS])

        fixture.recommendationItems.value = listOf(
            RemoteRecommendation("com.example.one", CompileMode.SPEED_PROFILE, confirmed = false, devices = 3, forModel = true),
        )
        val modelPick = readRow()
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, modelPick[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_MODEL, modelPick[RemoteWire.COL_AUTO_REASON])
        assertEquals("3", modelPick[RemoteWire.COL_AUTO_TVS])

        fixture.launchSamples.value =
            listOf(490, 495, 500, 505, 510, 515).mapIndexed { i, ms ->
                LaunchSample("com.example.one", 7L, "speed-profile", 1_000L + i, ms)
            } + listOf(890, 895, 900, 905, 910, 915).mapIndexed { i, ms ->
                LaunchSample("com.example.one", 7L, "speed", 2_000L + i, ms)
            }
        val ownPick = readRow()
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, ownPick[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_OWN, ownPick[RemoteWire.COL_AUTO_REASON])
        assertEquals("0", ownPick[RemoteWire.COL_AUTO_TVS])

        fixture.compileTargets.setManualOverride("com.example.one", CompileMode.SPEED)
        val speedOverride = readRow()
        assertEquals(RemoteWire.APP_MODE_SPEED, speedOverride[RemoteWire.COL_MODE_OVERRIDE])
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, speedOverride[RemoteWire.COL_AUTO_MODE])
        assertEquals(RemoteWire.AUTO_REASON_OWN, speedOverride[RemoteWire.COL_AUTO_REASON])

        fixture.compileTargets.setManualOverride("com.example.one", CompileMode.SPEED_PROFILE)
        val profileOverride = readRow()
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, profileOverride[RemoteWire.COL_MODE_OVERRIDE])
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, profileOverride[RemoteWire.COL_AUTO_MODE])

        fixture.compileTargets.setManualOverride("com.example.one", null)
        assertEquals(RemoteWire.APP_MODE_AUTO, readRow()[RemoteWire.COL_MODE_OVERRIDE])
    }

    @Test fun sourceOfferServesInstallCandidateRow() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        fixture.reads.refreshSources()
        val id = fixture.sourceList.value.single().id
        val row = rowToMap(RemoteWire.offerColumns, fixture.reads.sourceOfferRows(id).single())
        assertEquals(RemoteWire.WIRE_VERSION, row[RemoteWire.COL_V])
        assertEquals(RemoteWire.KIND_ITEM, row[RemoteWire.COL_KIND])
        assertEquals(id, row[RemoteWire.COL_ID])
        assertEquals("2.0", RemoteWire.decodeText(row[RemoteWire.COL_VERSION_NAME]!!))
        assertEquals("20", row[RemoteWire.COL_VERSION_CODE])
        assertEquals("https://example.com/w.apk", RemoteWire.decodeText(row[RemoteWire.COL_DOWNLOAD_URL]!!))
        assertEquals("", row[RemoteWire.COL_SHA256])
        assertEquals("10", row[RemoteWire.COL_SIZE])
        assertEquals("", row[RemoteWire.COL_SIGNERS])
        assertEquals("", row[RemoteWire.COL_PKG])
    }

    @Test fun sourceOfferGoneAfterSourceRemoved() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        fixture.reads.refreshSources()
        val id = fixture.sourceList.value.single().id
        assertEquals(1, fixture.reads.sourceOfferRows(id).size)
        // The source is removed (from the TV screen or the Companion): the cached
        // snapshot invalidates, so the offer never serves the removed row again.
        assertTrue(fixture.sourceActions.remove(id))
        runCurrent()
        val during = fixture.reads.sourceOfferRows(id)
        assertTrue(
            "offer served the removed row",
            during.isEmpty() ||
                rowToMap(RemoteWire.offerColumns, during.single())[RemoteWire.COL_KIND] ==
                RemoteWire.KIND_HEAD,
        )
        fixture.reads.refreshSources()
        assertTrue(fixture.reads.sourceOfferRows(id).isEmpty())
    }

    @Test fun refreshThatReadBeforeARemovalDoesNotPublishTheRemovedOffer() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val reads = fixture.reads
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        reads.refreshSources()
        fun offerKind() = reads.sourceOfferRows(id).singleOrNull()
            ?.get(RemoteWire.offerColumns.indexOf(RemoteWire.COL_KIND))
        assertEquals(RemoteWire.KIND_ITEM, offerKind())
        runCurrent()

        val resumeRead = CompletableDeferred<Unit>()
        fixture.sourceStatesReadGate = resumeRead
        fixture.memSourceStore.update(id) { it.copy(includePrereleases = true) }
        runCurrent()
        assertNull(fixture.sourceStatesReadGate)

        assertTrue(fixture.sourceActions.remove(id))
        fixture.sourceStates.value -= id
        runCurrent()
        assertEquals(RemoteWire.KIND_HEAD, offerKind())

        resumeRead.complete(Unit)
        runCurrent()
        assertNull(offerKind())
        assertTrue(reads.sourcesRows().isEmpty())
    }

    @Test fun sourceOfferEmptyWithoutSourceCandidateOrInstalledApp() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.reads.refreshSources()
        assertTrue(fixture.reads.sourceOfferRows("abcdef123456").isEmpty())
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        val id = fixture.sourceList.value.single().id
        fixture.reads.refreshSources()
        // No check result yet: the source was added but its check has not landed.
        assertTrue(fixture.reads.sourceOfferRows(id).isEmpty())
        runCurrent()
        fixture.reads.refreshSources()
        assertEquals(1, fixture.reads.sourceOfferRows(id).size)
        // Linked sources still installed get no offer row.
        fixture.installedVersions["com.example.one"] = 7L
        fixture.installedSignerSets["com.example.one"] = setOf("ab".repeat(32))
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_LINK, id,
                mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to 7L),
            ).ok,
        )
        fixture.reads.refreshSources()
        assertTrue(fixture.reads.sourceOfferRows(id).isEmpty())
    }

    @Test fun sourcesInstallColumnTracksOfferShape() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        suspend fun installOf(): String {
            fixture.reads.refreshSources()
            val cols = RemoteWire.sourcesColumns
            return fixture.reads.sourcesRows().single()[cols.indexOf(RemoteWire.COL_INSTALL)]
        }
        assertEquals(RemoteWire.INSTALL_READY, installOf())
        // More than one file fits: the row asks for a file filter, with no offer row.
        fixture.sourceStates.value += id to SourceState(
            id = id,
            lastCheckMs = 200_000L,
            releases = listOf(
                ResolvedRelease(
                    versionName = "2.0",
                    versionCode = 20L,
                    assets = listOf(
                        ResolvedAsset("a.apk", "https://example.com/a.apk", 10L, null),
                        ResolvedAsset("b.apk", "https://example.com/b.apk", 11L, null),
                    ),
                    page = "https://github.com/acme/widget/releases/tag/v2.0",
                ),
            ),
        )
        assertEquals(RemoteWire.INSTALL_PICK_FILE, installOf())
        assertTrue(fixture.reads.sourceOfferRows(id).isEmpty())
        // A source for an installed app carries no install marker.
        fixture.memSourceStore.add(SourceKind.GITHUB, "https://github.com/acme/other", "com.example.one", 1L)
        // A source that names an app not installed (F-Droid pkg=) is marked like /source_offer serves it.
        val named = (fixture.memSourceStore.add(
            SourceKind.GITHUB, "https://github.com/acme/named", "com.example.absent", 2L,
        ) as AddResult.Added).source.id
        fixture.sourceStates.value += named to SourceState(
            id = named,
            lastCheckMs = 200_000L,
            releases = listOf(
                ResolvedRelease(
                    versionName = "3.0",
                    versionCode = 30L,
                    assets = listOf(ResolvedAsset("c.apk", "https://example.com/c.apk", 12L, null)),
                    page = "https://github.com/acme/named/releases/tag/v3.0",
                ),
            ),
        )
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        val rows = fixture.reads.sourcesRows()
        assertEquals(3, rows.size)
        assertEquals("", rows[1][cols.indexOf(RemoteWire.COL_INSTALL)])
        assertEquals(RemoteWire.INSTALL_READY, rows[2][cols.indexOf(RemoteWire.COL_INSTALL)])
        assertEquals(1, fixture.reads.sourceOfferRows(named).size)
    }

    @Test fun appRowStateColumnsAreEmptyUntilARead() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.reads.refreshApps()
        val before = rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.one")!!.single())
        assertEquals("", before[RemoteWire.COL_COMPILE_STATE])
        assertEquals("", before[RemoteWire.COL_STATE_READ_MS])
        fixture.reads.recordCompileState("com.example.one", CompileState.PROFILE_GUIDED, 1_700_000_000_000L)
        val after = rowToMap(RemoteWire.appColumns, fixture.reads.appRow("com.example.one")!!.single())
        assertEquals(RemoteWire.COMPILE_STATE_PROFILE, after[RemoteWire.COL_COMPILE_STATE])
        assertEquals("1700000000000", after[RemoteWire.COL_STATE_READ_MS])
    }

    @Test fun opsRefusesMissingExtraUnknownAndUninstalledPackages() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.reads.refreshApps()
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteReads = { fixture.reads }
        }
        assertNull(provider.dispatchQuery(RemoteWire.TOPIC_OPS, emptyList()))
        assertNull(
            provider.dispatchQuery(
                RemoteWire.TOPIC_OPS,
                listOf(RemoteWire.QUERY_PARAM_PKG to "com.example.one", "extra" to "1"),
            ),
        )
        assertNull(provider.dispatchQuery(RemoteWire.TOPIC_OPS, listOf(RemoteWire.QUERY_PARAM_PKG to "not a package")))
        assertNull(provider.dispatchQuery(RemoteWire.TOPIC_OPS, listOf(RemoteWire.QUERY_PARAM_PKG to "com.example.missing")))
        assertNull(fixture.reads.opsRows("com.example.missing"))
        assertNull(fixture.reads.opsRows("not a package!"))
        val table = provider.dispatchQuery(
            RemoteWire.TOPIC_OPS,
            listOf(RemoteWire.QUERY_PARAM_PKG to "com.example.one"),
        )
        assertEquals(0, table!!.rows.size)
    }

    @Test fun opsOrdersNewestFirstCapsAtTenAndEmptiesUnknowns() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.reads.refreshApps()
        fixture.opRecords.value = (1..12).map { i ->
            OpRecord(
                pkg = "com.example.one",
                atMs = i.toLong(),
                kind = OpKind.COMPILE,
                mode = "speed",
                result = OpResult.OK,
                elapsedMs = 1_500L,
                before = null,
                after = if (i == 12) null else CompileState.FULL,
                freeBefore = null,
                freeAfter = if (i == 12) null else 0L,
            )
        } + OpRecord(
            pkg = "com.example.two",
            atMs = 100L,
            kind = OpKind.RESET,
            mode = null,
            result = OpResult.UNCERTAIN,
            elapsedMs = 0L,
            before = CompileState.UNKNOWN,
            after = null,
            freeBefore = null,
            freeAfter = null,
        )
        fixture.reads.opsRows("com.example.one")
        runCurrent()
        val rows = fixture.reads.opsRows("com.example.one")!!.map { rowToMap(RemoteWire.opsColumns, it) }
        assertEquals(10, rows.size)
        assertEquals("12", rows.first()[RemoteWire.COL_AT_MS])
        assertEquals("3", rows.last()[RemoteWire.COL_AT_MS])
        assertEquals("", rows.first()[RemoteWire.COL_BEFORE])
        assertEquals("", rows.first()[RemoteWire.COL_AFTER])
        assertEquals("", rows.first()[RemoteWire.COL_FREE_BEFORE])
        assertEquals("", rows.first()[RemoteWire.COL_FREE_AFTER])
        assertEquals(RemoteWire.OP_COMPILE, rows.first()[RemoteWire.COL_OP])
        val other = rowToMap(RemoteWire.opsColumns, fixture.reads.opsRows("com.example.two")!!.single())
        assertEquals("", other[RemoteWire.COL_MODE])
        assertEquals(RemoteWire.COMPILE_STATE_UNKNOWN, other[RemoteWire.COL_BEFORE])
        assertEquals("", other[RemoteWire.COL_FREE_BEFORE])
        assertEquals("", other[RemoteWire.COL_FREE_AFTER])
        assertEquals(RemoteWire.OP_RESULT_UNCERTAIN, other[RemoteWire.COL_RESULT])
    }

    @Test fun storageLoadingThenOkRowsAndFailedHead() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.maintStore.setMaintained("com.example.one", true)
        fixture.storageList = {
            listOf(
                AppEntry("com.example.b", "Bee", installer = null, lastUpdateTime = 1L),
                AppEntry("com.example.a", "Aye", installer = "com.android.vending", lastUpdateTime = 1L, isSystem = true),
                AppEntry("com.example.c", "Cee", installer = null, lastUpdateTime = 1L),
            )
        }
        val head = {
            rowToMap(RemoteWire.storageColumns, fixture.reads.storageRows()!!.first())
        }
        assertEquals(RemoteWire.STATE_LOADING, head()[RemoteWire.COL_STATE])
        assertEquals(1, fixture.reads.storageRows()!!.size)
        runCurrent()
        assertEquals(RemoteWire.STORAGE_STATE_FAILED, head()[RemoteWire.COL_STATE])

        fixture.storageSizes = object : AppSizeSource {
            override fun usageAccessGranted() = true
            override fun usageAccessPageExists() = true
            override fun sizes(pkgs: Collection<String>, tier: SizeTier) = mapOf(
                "com.example.b" to AppSize(appBytes = 50L, dataBytes = 1L, cacheBytes = 1L),
                "com.example.a" to AppSize(appBytes = null, dataBytes = null, cacheBytes = null),
                "com.example.c" to AppSize(appBytes = 200L, dataBytes = null, cacheBytes = null),
            )
        }
        fixture.reads.refreshStorage()
        val rows = fixture.reads.storageRows()!!.map { rowToMap(RemoteWire.storageColumns, it) }
        assertEquals(RemoteWire.STORAGE_STATE_OK, rows[0][RemoteWire.COL_STATE])
        assertEquals(RemoteWire.TIER_FULL, rows[0][RemoteWire.COL_TIER])
        assertEquals("1", rows[0][RemoteWire.COL_USAGE_PAGE])
        assertEquals("100", rows[0][RemoteWire.COL_FREE_BYTES])
        assertEquals("1000", rows[0][RemoteWire.COL_TOTAL_BYTES])
        assertEquals(listOf("com.example.c", "com.example.b", "com.example.a"), rows.drop(1).map { it[RemoteWire.COL_PKG] })
        assertEquals("200", rows[1][RemoteWire.COL_APP_BYTES])
        assertEquals("", rows[1][RemoteWire.COL_DATA_BYTES])
        assertEquals("", rows[1][RemoteWire.COL_CACHE_BYTES])
        assertEquals("", rows[3][RemoteWire.COL_APP_BYTES])
        assertEquals("0", rows[3][RemoteWire.COL_SIDELOADED])
        assertEquals("1", rows[2][RemoteWire.COL_SIDELOADED])
        assertEquals("Aye", rows[3][RemoteWire.COL_NAME])
    }

    @Test fun storageApkOnlyTierWhenUsageAccessIsOff() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope, storageSdk = 24)
        fixture.storageList = { listOf(AppEntry("com.example.one", "One", null, 1L)) }
        fixture.storageSizes = object : AppSizeSource {
            override fun usageAccessGranted() = false
            override fun usageAccessPageExists() = false
            override fun sizes(pkgs: Collection<String>, tier: SizeTier): Map<String, AppSize> {
                assertEquals(SizeTier.APK_ONLY, tier)
                return pkgs.associateWith { AppSize(3L, null, null) }
            }
        }
        fixture.reads.refreshStorage()
        val head = rowToMap(RemoteWire.storageColumns, fixture.reads.storageRows()!!.first())
        assertEquals(RemoteWire.TIER_APK_ONLY, head[RemoteWire.COL_TIER])
        assertEquals("0", head[RemoteWire.COL_USAGE_PAGE])
        assertEquals(RemoteWire.STORAGE_STATE_OK, head[RemoteWire.COL_STATE])
    }
}
