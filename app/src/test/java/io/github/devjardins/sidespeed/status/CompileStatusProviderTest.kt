package io.github.devjardins.sidespeed.status

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.launch.LaunchTuple
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import io.github.devjardins.sidespeed.maintenance.MaintenanceEngine
import io.github.devjardins.sidespeed.remote.RemoteCalls
import io.github.devjardins.sidespeed.remote.RemoteJobs
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.remote.RemoteToolsFixture
import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.Snapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class ProviderFakeSource : AppSource {
    val apps = linkedMapOf<String, AppEntry>()
    fun put(pkg: String, updated: Long = 100L, installer: String? = null) {
        apps[pkg] = AppEntry(pkg, pkg.uppercase(), installer, updated)
    }
    override fun list(): List<AppEntry> = apps.values.toList()
    override fun find(pkg: String): AppEntry? = apps[pkg]
}

private class ProviderFakePrefs : Prefs {
    val saved = mutableMapOf<String, LastCompile>()
    override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
    override suspend fun setLanWarningAcked(v: Boolean) {}
    override val pairedTls: Flow<Boolean> = MutableStateFlow(false)
    override suspend fun setPairedTls(v: Boolean) {}
    override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
    override suspend fun setOnBoxAdbRefusedBuild(build: String?) {}
    override fun lastCompile(pkg: String): Flow<LastCompile?> = flow { emit(saved[pkg]) }
    override suspend fun setLastCompile(pkg: String, value: LastCompile) { saved[pkg] = value }
    override suspend fun clearLastCompile(pkg: String) {}
    override fun lastCompiles(): Flow<Map<String, LastCompile>> = flow { emit(saved.toMap()) }
    override val selfCompile: Flow<SelfCompile?> = MutableStateFlow(null)
    override suspend fun setSelfCompile(v: SelfCompile) {}
}

private class ProviderCallHarness(
    val ownPackage: String = "io.github.devjardins.sidespeed",
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val source = ProviderFakeSource()
    val store = FakeMaintenanceStore()
    val prefs = ProviderFakePrefs()
    val statusStore = FakeCompileStatusStore()
    val status = CompileStatus(
        store = statusStore,
        version = "0.8.0",
        debuggable = false,
        clock = { 1_000L },
        scope = scope,
    )
    var measuring: String? = null
    val compileGate = CompletableDeferred<Unit>()
    var workerStarts = 0
    val resetRequests = mutableListOf<String>()
    var resetOutcome = true
    val addedLaunches = mutableListOf<LaunchTuple>()

    val engine = MaintenanceEngine(
        source = source,
        store = store,
        prefs = prefs,
        runCompile = { _, _ ->
            flow {
                compileGate.await()
                emit(CompileEvent.Finished(true, false, CompileOutcome.Success))
            }
        },
        helperUp = { true },
        scope = scope,
        ownPackage = ownPackage,
        strings = EnglishStrings,
        measuring = { measuring },
        status = status,
        clock = { 1_000L },
    )

    val target = object : CompileStatusProvider.CallTarget {
        override val ownPackage: String get() = this@ProviderCallHarness.ownPackage
        override fun isInstalled(pkg: String): Boolean = source.find(pkg) != null
        override fun currentReqSeq(): Long = status.requestSeq()
        override suspend fun requestCompile(pkg: String, keepOptimized: Boolean): Boolean =
            engine.requestCompile(pkg, keepOptimized)
        override suspend fun requestOptimizeNow(): Int = engine.requestOptimizeNow()
        override suspend fun requestReset(pkg: String): Boolean {
            resetRequests += pkg
            return resetOutcome
        }
        override suspend fun requestAddLaunches(tuples: List<LaunchTuple>): Int {
            addedLaunches += tuples
            return tuples.size
        }
        override fun startWorker() {
            workerStarts++
        }
    }

    fun close() {
        compileGate.complete(Unit)
        scope.cancel()
    }
}

class CompileStatusProviderTest {
    @Test fun serves_idle_row_before_first_refresh() {
        val rows = CompileStatusProvider().currentRows().toMap()
        assertEquals("1", rows["v"])
        assertEquals("idle", rows["state"])
        assertEquals("", rows["pkg"])
        assertEquals("0", rows["queue"])
        assertEquals("0", rows["req_seq"])
        assertEquals("1", rows["remote"])
        assertEquals("0", rows["retrying"])
    }

    @Test fun refresh_updates_the_served_snapshot() = runTest {
        val provider = CompileStatusProvider()
        provider.refreshSource = {
            StatusRow(
                phase = CompilePhase.COMPILING,
                activePkg = "com.example.app",
                activeLabel = "Example",
                activeMode = "speed",
                activeStartedMs = 1L,
                queueWaiting = 0,
                last = null,
                self = SelfState.PENDING,
                version = "0.5.1",
            ).toWireMap()
        }
        provider.refreshOnce()
        val rows = provider.currentRows().toMap()
        assertEquals("compiling", rows["state"])
        assertEquals("com.example.app", rows["pkg"])
    }

    @Test fun refreshOnce_never_overwrites_a_newer_req_seq_snapshot() = runTest {
        val provider = CompileStatusProvider()
        var rows = StatusRow(
            phase = CompilePhase.IDLE,
            activePkg = "",
            activeLabel = "",
            activeMode = "",
            activeStartedMs = 0L,
            queueWaiting = 0,
            last = null,
            self = SelfState.PENDING,
            version = "0.5.1",
            reqSeq = 2L,
        ).toWireMap()
        provider.refreshSource = { rows }
        provider.refreshOnce()
        assertEquals("2", provider.currentRows().toMap()["req_seq"])

        // A collector tick that read before the call's req_seq bump must not win.
        rows = StatusRow(
            phase = CompilePhase.IDLE,
            activePkg = "",
            activeLabel = "",
            activeMode = "",
            activeStartedMs = 0L,
            queueWaiting = 0,
            last = null,
            self = SelfState.PENDING,
            version = "0.5.1",
            reqSeq = 1L,
        ).toWireMap()
        provider.refreshOnce()
        assertEquals("2", provider.currentRows().toMap()["req_seq"])
    }

    @Test fun serving_never_waits_for_the_source() = runTest {
        val provider = CompileStatusProvider()
        provider.refreshSource = { awaitCancellation() }
        // The serve path must not touch the (hung) collector source at all.
        val rows = withTimeout(5_000) { provider.currentRows() }
        assertEquals("idle", rows.toMap()["state"])
    }

    @Test fun call_rejects_non_shell_uid_before_dispatch() {
        for (uid in listOf(10042, 0)) {
            var handlerCalls = 0
            var refreshCalls = 0
            val provider = CompileStatusProvider().apply {
                callingUid = { uid }
                callHandler = { _, _, _ ->
                    handlerCalls++
                    RemoteCallResult(ok = true, queued = 1, reqSeq = 1L)
                }
                refreshSource = {
                    refreshCalls++
                    null
                }
            }

            val ex1 = assertThrows(SecurityException::class.java) {
                provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app", extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
            }
            assertEquals("Shell only", ex1.message)

            val ex2 = assertThrows(SecurityException::class.java) {
                provider.dispatchCall("anything", null)
            }
            assertEquals("Shell only", ex2.message)

            val ex3 = assertThrows(SecurityException::class.java) {
                provider.call(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app", null)
            }
            assertEquals("Shell only", ex3.message)
            assertEquals(0, handlerCalls)
            assertEquals(0, refreshCalls)
        }
    }

    @Test fun call_compile_package_validates_package_and_refreshes_cache() {
        val h = ProviderCallHarness()
        try {
            h.source.put("com.example.app")
            h.source.put("com.example.other")
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val invalid = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "../bad", extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
            assertFalse(invalid.ok)
            assertEquals("invalid_package", invalid.error)
            assertEquals(0, h.workerStarts)
            assertEquals("0", provider.currentRows().toMap()["req_seq"])

            val missing = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.missing", extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
            assertFalse(missing.ok)
            assertEquals("not_installed", missing.error)
            assertEquals(0, h.workerStarts)
            assertEquals("0", provider.currentRows().toMap()["req_seq"])

            val own = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, h.ownPackage, extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
            assertTrue(own.ok)
            assertEquals(0, own.queued)
            assertEquals(0L, own.reqSeq)
            assertEquals(0, h.workerStarts)

            val oneShot = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.other")
            assertEquals(RemoteCallResult(ok = true, queued = 1, reqSeq = 1L, error = null), oneShot)
            assertEquals(1, h.workerStarts)
            assertFalse("com.example.other" in h.store.maintainedFlow.value)
            assertEquals("1", provider.currentRows().toMap()["req_seq"])

            val valid = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app", extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
            assertEquals(RemoteCallResult(ok = true, queued = 1, reqSeq = 2L, error = null), valid)
            assertEquals(2, h.workerStarts)
            assertTrue("com.example.app" in h.store.maintainedFlow.value)
            // Cached snapshot was synchronously refreshed before dispatchCall returned.
            assertEquals("2", provider.currentRows().toMap()["req_seq"])
        } finally {
            h.close()
        }
    }

    @Test fun call_optimize_now_returns_queued_count_and_refreshes_cache() {
        val h = ProviderCallHarness()
        try {
            h.source.put("com.example.one")
            h.source.put("com.example.two")
            h.source.put("com.example.three")
            // Simulate a prior call so optimize_now bumps reqSeq from 1 -> 2.
            assertEquals(1L, h.status.bumpRequestSeq())

            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_OPTIMIZE_NOW, null)
            assertEquals(RemoteCallResult(ok = true, queued = 3, reqSeq = 2L, error = null), result)
            assertEquals(1, h.workerStarts)
            assertEquals("2", provider.currentRows().toMap()["req_seq"])
        } finally {
            h.close()
        }
    }

    @Test fun call_optimize_now_does_not_wake_worker_when_nothing_queued() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_OPTIMIZE_NOW, null)
            assertEquals(RemoteCallResult(ok = true, queued = 0, reqSeq = 1L, error = null), result)
            assertEquals(0, h.workerStarts)
            assertEquals("1", provider.currentRows().toMap()["req_seq"])
        } finally {
            h.close()
        }
    }

    @Test fun call_unknown_method_returns_error_without_touching_state() {
        var targetLookups = 0
        var refreshCalls = 0
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            callTarget = {
                targetLookups++
                null
            }
            refreshSource = {
                refreshCalls++
                null
            }
        }

        val before = provider.currentRows()
        val result = provider.dispatchCall("bogus", null)
        assertEquals(RemoteCallResult(ok = false, queued = 0, reqSeq = 0L, error = "unknown_method"), result)
        assertNull(result.error?.takeIf { it != "unknown_method" })
        assertEquals(0, targetLookups)
        assertEquals(0, refreshCalls)
        assertEquals(before, provider.currentRows())
    }

    @Test fun call_compile_package_returns_queued_zero_when_measuring_without_waking() {
        val h = ProviderCallHarness()
        try {
            h.source.put("com.example.app")
            h.measuring = "com.example.app"
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app")
            assertEquals(RemoteCallResult(ok = true, queued = 0, reqSeq = 0L, error = null), result)
            assertEquals(0, h.workerStarts)
        } finally {
            h.close()
        }
    }

    @Test fun resetPackageRefusedForNonShellUid() {
        for (uid in listOf(10042, 0)) {
            var handlerCalls = 0
            val provider = CompileStatusProvider().apply {
                callingUid = { uid }
                callHandler = { _, _, _ ->
                    handlerCalls++
                    RemoteCallResult(ok = true, queued = 0, reqSeq = 1L)
                }
            }

            val ex = assertThrows(SecurityException::class.java) {
                provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, "com.example.app")
            }
            assertEquals("Shell only", ex.message)
            assertEquals(0, handlerCalls)
        }
    }

    @Test fun resetPackageRunsReset() {
        val h = ProviderCallHarness()
        try {
            h.source.put("com.example.app")
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, "com.example.app")
            assertEquals(RemoteCallResult(ok = true, queued = 0, reqSeq = 0L, error = null), result)
            assertEquals(listOf("com.example.app"), h.resetRequests)
        } finally {
            h.close()
        }
    }

    @Test fun resetPackageRejectsInvalidPackage() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, "../bad")
            assertFalse(result.ok)
            assertEquals("invalid_package", result.error)
            assertTrue(h.resetRequests.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test fun resetPackageRefusesOwnPackage() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, h.ownPackage)
            assertFalse(result.ok)
            assertEquals("own_package", result.error)
            assertTrue(h.resetRequests.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test fun resetPackageReportsNotInstalled() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, "com.example.missing")
            assertFalse(result.ok)
            assertEquals("not_installed", result.error)
            assertTrue(h.resetRequests.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test fun resetPackageReportsFailure() {
        val h = ProviderCallHarness()
        try {
            h.source.put("com.example.app")
            h.resetOutcome = false
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }

            val result = provider.dispatchCall(CompileStatusProvider.METHOD_RESET_PACKAGE, "com.example.app")
            assertFalse(result.ok)
            assertEquals("reset_failed", result.error)
            assertEquals(listOf("com.example.app"), h.resetRequests)
        } finally {
            h.close()
        }
    }

    @Test fun addLaunchesRefusesNonShell() {
        for (uid in listOf(10042, 0)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            assertThrows(SecurityException::class.java) {
                provider.dispatchCall(CompileStatusProvider.METHOD_ADD_LAUNCHES, "1796187943402 a.b 736 1")
            }
        }
    }

    @Test fun addLaunchesRefusesBadTuple() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }
            val bad = listOf(
                "",
                "not a tuple",
                "1796187943402 a.b 736 1;garbage",
                "1796187943402 a.b 0 1",
                (1..51).joinToString(";") { "1796187943402 a.b 736 1" },
            )
            for (arg in bad) {
                val result = provider.dispatchCall(CompileStatusProvider.METHOD_ADD_LAUNCHES, arg)
                assertFalse(result.ok)
                assertEquals("invalid_launches", result.error)
            }
            assertTrue(h.addedLaunches.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test fun addLaunchesStoresValid() {
        val h = ProviderCallHarness()
        try {
            val provider = CompileStatusProvider().apply {
                callingUid = { CompileStatusProvider.SHELL_UID }
                callTarget = { h.target }
                refreshSource = { h.status.snapshot().toWireMap() }
            }
            val tuples = listOf(
                LaunchTuple(1_796_187_943_402L, "a.b", 736, true),
                LaunchTuple(1_796_187_943_500L, "a.b", 500, false),
            )
            val arg = tuples.joinToString(";") { "${it.epochMs} ${it.pkg} ${it.ms} ${if (it.cold) 1 else 0}" }
            val result = provider.dispatchCall(CompileStatusProvider.METHOD_ADD_LAUNCHES, arg)
            assertEquals(RemoteCallResult(ok = true, queued = 2, reqSeq = 0L, error = null), result)
            assertEquals(tuples, h.addedLaunches)
        } finally {
            h.close()
        }
    }

    @Test fun call_timeout_returns_error_without_refreshing_cache() {
        var refreshCalls = 0
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            callTimeoutMs = 25L
            callHandler = { _, _, _ ->
                delay(500L)
                RemoteCallResult(ok = true, queued = 1, reqSeq = 1L)
            }
            refreshSource = {
                refreshCalls++
                null
            }
        }

        val result = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app")
        assertEquals(RemoteCallResult(ok = false, queued = 0, reqSeq = 0L, error = "timeout"), result)
        assertEquals(0, refreshCalls)
    }

    @Test fun call_handler_seam_runs_on_shell_uid_and_refreshes_cache() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            callHandler = { method, arg, keep ->
                assertEquals(CompileStatusProvider.METHOD_COMPILE_PACKAGE, method)
                assertEquals("com.example.app", arg)
                assertTrue(keep)
                RemoteCallResult(ok = true, queued = 1, reqSeq = 7L)
            }
            refreshSource = {
                StatusRow(
                    phase = CompilePhase.IDLE,
                    activePkg = "",
                    activeLabel = "",
                    activeMode = "",
                    activeStartedMs = 0L,
                    queueWaiting = 1,
                    last = null,
                    self = SelfState.PENDING,
                    version = "0.8.0",
                    reqSeq = 7L,
                ).toWireMap()
            }
        }

        val result = provider.dispatchCall(CompileStatusProvider.METHOD_COMPILE_PACKAGE, "com.example.app", extras = mapOf(CompileStatusProvider.EXTRA_KEEP to true))
        assertEquals(RemoteCallResult(ok = true, queued = 1, reqSeq = 7L), result)
        assertEquals("7", provider.currentRows().toMap()["req_seq"])
    }

    private fun testCheckupSource(
        snapshot: Snapshot = Snapshot(
            freeBytes = 300_000_000L,
            totalBytes = 8_000_000_000L,
            optimizationLost = listOf("App A"),
            badgesReadable = true,
            gaveUpApps = emptyList(),
            restorePendingLabel = null,
            updateCount = 0,
            recoveryFailed = false,
        ),
        clean: suspend () -> CleanupRecord = { CleanupRecord(1L, 412_000_000L, null) },
        io: CoroutineDispatcher = Dispatchers.IO,
    ): CheckupSource = CheckupSource(
        gather = { snapshot },
        clean = clean,
        optimizeNow = { 1 },
        retry = {},
        gaveUpPackages = { emptySet() },
        restore = {},
        helperUp = { true },
        io = io,
    )

    @Test fun nowRowEndsWithApi() {
        val rows = CompileStatusProvider().currentRows()
        assertEquals(18, rows.size)
        assertEquals(RemoteWire.COL_API to RemoteWire.API_LEVEL.toString(), rows.last())
    }

    @Test fun topicQueryRefusesNonShell() {
        for (uid in listOf(10123, 0)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            for (topic in RemoteWire.TOPICS) {
                val ex = assertThrows(SecurityException::class.java) {
                    provider.dispatchQuery(topic)
                }
                assertEquals("Shell only", ex.message)
            }
        }
    }

    @Test fun queryRefusesUnexpectedParametersAndChecksUidFirst() {
        val provider = CompileStatusProvider().apply { callingUid = { CompileStatusProvider.SHELL_UID } }
        val variant = RemoteWire.QUERY_PARAM_VARIANT to "keep-cast"
        for (topic in (RemoteWire.TOPICS - RemoteWire.TOPIC_EXTRAS) + RemoteWire.PATH_NOW) {
            assertNull(provider.dispatchQuery(topic, listOf(variant)))
        }
        for (params in listOf(listOf(variant, variant), listOf("other" to "ok"), listOf("variant" to "../bad"))) {
            assertNull(provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS, params))
        }
        for (uid in listOf(0, 10123)) {
            provider.callingUid = { uid }
            assertThrows(SecurityException::class.java) {
                provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS, listOf(variant))
            }
        }
    }

    @Test fun callRefusesUnexpectedOrMistypedExtrasBeforeGettingTarget() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            callTarget = { error("legacy target read before validation") }
            remoteCalls = { error("remote target read before validation") }
        }
        val cases = mapOf(
            RemoteWire.METHOD_CLEANUP_NOW to mapOf("keep" to false),
            RemoteWire.METHOD_EXTRAS_OFF to mapOf("variant" to 1),
            RemoteWire.METHOD_EXTRAS_ON to mapOf("variant" to "default", "extra" to "bad"),
            CompileStatusProvider.METHOD_COMPILE_PACKAGE to mapOf("keep" to "true"),
            CompileStatusProvider.METHOD_RESET_PACKAGE to mapOf("keep" to false),
        )
        for ((method, extras) in cases) {
            val result = provider.dispatchCall(method, "com.example.app", extras = extras)
            assertEquals(method, RemoteWire.ERR_INVALID_ARG, result.error)
        }
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_SET, "abcdef123456",
                extras = mapOf(RemoteWire.EXTRA_PRERELEASE to true, "extra" to 1),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_ADD, "com.example.app",
                extras = mapOf(RemoteWire.EXTRA_URL to true),
            ).error,
        )
    }

    @Test fun sourceSetLetsAutoExtraThrough() {
        val provider = CompileStatusProvider().apply { callingUid = { CompileStatusProvider.SHELL_UID } }
        assertEquals(
            setOf(RemoteWire.EXTRA_PRERELEASE, RemoteWire.EXTRA_FILTER, RemoteWire.EXTRA_AUTO),
            provider.allowedCallKeys(RemoteWire.METHOD_SOURCE_SET),
        )
    }

    @Test fun nowQueryStillWorksForNonShell() {
        for (uid in listOf(10123, 0)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            for (segment in listOf(RemoteWire.PATH_NOW, "")) {
                val table = provider.dispatchQuery(segment)
                assertNotNull(table)
                assertEquals(18, table!!.columns.size)
                assertEquals(RemoteWire.COL_API, table.columns.last())
                assertEquals(RemoteWire.API_LEVEL.toString(), table.rows.single().last())
            }
        }
    }

    @Test fun unknownPathRefusesNonShellAndIsNullForShell() {
        for (uid in listOf(10123, 0)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            for (segment in listOf("unknown", "checkup/extra", null)) {
                val ex = assertThrows(SecurityException::class.java) {
                    provider.dispatchQuery(segment)
                }
                assertEquals("Shell only", ex.message)
            }
        }
        val shellProvider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
        }
        assertNull(shellProvider.dispatchQuery("unknown"))
        assertNull(shellProvider.dispatchQuery(null))
    }

    @Test fun toolsRefuseBadArgumentsBeforeLookingUpATarget() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { error("target read before validation") }
        }
        val invalid = mapOf(
            RemoteWire.METHOD_CLEANUP_NOW to "now",
            RemoteWire.METHOD_CLEANUP_THRESHOLD to "GB_1",
            RemoteWire.METHOD_ANIMATIONS_SET to "custom",
            RemoteWire.METHOD_ANIMATIONS_RESTORE to "normal",
            RemoteWire.METHOD_HOME_MAKE to "com.example.app/../Home",
            RemoteWire.METHOD_HOME_BACK to "stock",
            RemoteWire.METHOD_EXTRAS_OFF to "com.example.app",
            RemoteWire.METHOD_EXTRAS_ON to "com.example.app",
            RemoteWire.METHOD_EXTRAS_RESTORE_ALL to "everything",
            RemoteWire.METHOD_EXTRAS_SUGGESTION to "accept:../box",
            RemoteWire.METHOD_RECOVERY_ON to "true",
            RemoteWire.METHOD_RECOVERY_OFF to "false",
            RemoteWire.METHOD_SOURCE_ADD to "com.example.app",
            RemoteWire.METHOD_SOURCE_REMOVE to "../bad",
            RemoteWire.METHOD_SOURCE_CHECK to "../bad",
        )
        for ((method, arg) in invalid) {
            assertEquals(method, RemoteWire.ERR_INVALID_ARG, provider.dispatchCall(method, arg).error)
        }
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_SOURCE_SET, "abcdef123456").error,
        )
        val variant = mapOf(RemoteWire.EXTRA_VARIANT to "default")
        val batches = listOf("com.example.app;com.example.app", "com.example.app;", "../bad",
            (1..101).joinToString(";") { "com.example.app$it" })
        for (method in listOf(RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON)) {
            for (batch in batches) {
                assertEquals(method, RemoteWire.ERR_INVALID_ARG, provider.dispatchCall(method, batch, extras = variant).error)
            }
        }
    }

    @Test fun appQueryRejectsBadOrDuplicateParam() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteReads = { error("target read before validation") }
        }
        val pkg = RemoteWire.QUERY_PARAM_PKG to "com.example.app"
        for (params in listOf(
            listOf(pkg, pkg),
            listOf("other" to "com.example.app"),
            listOf(RemoteWire.QUERY_PARAM_VARIANT to "keep-cast"),
            listOf(RemoteWire.QUERY_PARAM_PKG to "not a package!"),
            listOf(RemoteWire.QUERY_PARAM_PKG to ""),
            listOf(RemoteWire.QUERY_PARAM_PKG to "com.example.app'; reboot; echo '"),
        )) {
            assertNull(params.toString(), provider.dispatchQuery(RemoteWire.TOPIC_APP, params))
        }
    }

    @Test fun appsQueryRefusesNonShellIncludingRoot() {
        for (uid in listOf(0, 1000)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            for (topic in listOf(
                RemoteWire.TOPIC_APPS, RemoteWire.TOPIC_HISTORY,
                RemoteWire.TOPIC_APP, RemoteWire.TOPIC_ABOUT,
            )) {
                val ex = assertThrows(SecurityException::class.java) {
                    provider.dispatchQuery(topic)
                }
                assertEquals(topic, "Shell only", ex.message)
            }
            val callEx = assertThrows(SecurityException::class.java) {
                provider.dispatchCall(RemoteWire.METHOD_KEEP_SET, "com.example.app")
            }
            assertEquals("Shell only", callEx.message)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun shellToolsCallsRouteJobsAndSynchronousActions() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val provider = toolsProvider(fixture)

        fun runJob(method: String, topic: String, arg: String? = null, extras: Map<String, Any?> = emptyMap()) {
            val response = provider.dispatchCall(method, arg, extras = extras)
            assertTrue(method, response.ok)
            assertEquals(method, topic, response.job)
            runCurrent()
            val slot = fixture.jobs.snapshot().single { it.topic == topic }
            assertFalse(method, slot.running)
            assertTrue(method, slot.code in setOf(
                RemoteWire.CODE_OK, RemoteWire.CODE_FREED, RemoteWire.CODE_NEEDS_LOCATION_SETTING,
            ))
        }

        val threshold = provider.dispatchCall(RemoteWire.METHOD_CLEANUP_THRESHOLD, RemoteWire.THRESHOLD_GB_2)
        assertTrue(threshold.ok)
        assertNull(threshold.job)
        assertEquals("gb_2", provider.dispatchQuery(RemoteWire.TOPIC_SPACE)!!.rows.single()[2])
        runJob(RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.TOPIC_SPACE)
        assertTrue("trim" in fixture.events)
        runJob(RemoteWire.METHOD_ANIMATIONS_SET, RemoteWire.TOPIC_ANIMATIONS, RemoteWire.ANIM_FASTER)
        assertTrue(fixture.scales.values.all { it == "0.5" })
        runJob(RemoteWire.METHOD_ANIMATIONS_RESTORE, RemoteWire.TOPIC_ANIMATIONS)
        assertTrue(fixture.scales.values.all { it == "1" })

        val excluded = "${fixture.ownPackage}/${fixture.ownPackage}.Home"
        val absent = "com.example.missing/com.example.missing.Home"
        for (component in listOf(excluded, absent)) {
            assertEquals(RemoteWire.ERR_INVALID_ARG, provider.dispatchCall(RemoteWire.METHOD_HOME_MAKE, component).error)
        }
        fixture.homeCompileBusy = true
        assertEquals(RemoteWire.ERR_BUSY, provider.dispatchCall(RemoteWire.METHOD_HOME_BACK, null).error)
        fixture.homeCompileBusy = false
        runJob(RemoteWire.METHOD_HOME_MAKE, RemoteWire.TOPIC_HOME, fixture.alternate.flattened)
        assertEquals(fixture.alternate, fixture.currentHome)
        runJob(RemoteWire.METHOD_HOME_BACK, RemoteWire.TOPIC_HOME)
        assertEquals(fixture.stock, fixture.currentHome)

        val valid = mapOf(RemoteWire.EXTRA_VARIANT to "keep-cast")
        val stale = mapOf(RemoteWire.EXTRA_VARIANT to "no-longer-listed")
        for (method in listOf(RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON)) {
            assertEquals(RemoteWire.ERR_NOT_SHOWING, provider.dispatchCall(method, fixture.optionalPkg, extras = stale).error)
        }
        val selection = listOf(RemoteWire.QUERY_PARAM_VARIANT to "keep-cast")
        provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS, selection)
        runCurrent()
        assertNotNull(provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS, selection))
        assertNull(provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS, stale.toList()))
        runJob(RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.TOPIC_EXTRAS, fixture.optionalPkg, valid)
        assertTrue(fixture.optionalPkg in fixture.disabled)
        runJob(RemoteWire.METHOD_EXTRAS_ON, RemoteWire.TOPIC_EXTRAS, fixture.optionalPkg, valid)
        assertFalse(fixture.optionalPkg in fixture.disabled)
        runJob(RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.TOPIC_EXTRAS, fixture.optionalPkg, valid)
        runJob(RemoteWire.METHOD_EXTRAS_RESTORE_ALL, RemoteWire.TOPIC_EXTRAS)
        assertTrue(fixture.disabled.isEmpty())

        runJob(RemoteWire.METHOD_RECOVERY_ON, RemoteWire.TOPIC_RECOVERY)
        assertTrue(fixture.enabled.value)
        val off = provider.dispatchCall(RemoteWire.METHOD_RECOVERY_OFF, null)
        assertTrue(off.ok)
        assertNull(off.job)
        assertFalse(fixture.enabled.value)
        assertEquals(RemoteWire.ACTION_RECOVERY_ON, fixture.jobs.snapshot().single { it.topic == RemoteWire.TOPIC_RECOVERY }.action)
    }

    @Test fun homeAndRecoveryMutationsRefuseFireOs() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope, fireOs = true)
        val provider = toolsProvider(fixture)
        val calls = mapOf(
            RemoteWire.METHOD_HOME_MAKE to fixture.alternate.flattened,
            RemoteWire.METHOD_HOME_BACK to null,
            RemoteWire.METHOD_RECOVERY_ON to null,
            RemoteWire.METHOD_RECOVERY_OFF to null,
        )
        for ((method, arg) in calls) {
            assertEquals(RemoteWire.CODE_FIRE_OS, provider.dispatchCall(method, arg).error)
        }
        assertTrue(fixture.jobs.snapshot().isEmpty())
        assertTrue(fixture.events.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun suggestionMustStillBeVisibleAndInvalidatesTheCachedMatch() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope, suggested = true)
        val provider = toolsProvider(fixture)
        fun match() = provider.dispatchQuery(RemoteWire.TOPIC_EXTRAS)!!.rows.first()[2]

        assertEquals(RemoteWire.STATE_LOADING, match())
        runCurrent()
        assertEquals(RemoteWire.EXTRAS_MATCH_SUGGESTED, match())
        val stale = provider.dispatchCall(RemoteWire.METHOD_EXTRAS_SUGGESTION, "accept:wrong")
        assertEquals(RemoteWire.ERR_NOT_SHOWING, stale.error)
        val accept = provider.dispatchCall(RemoteWire.METHOD_EXTRAS_SUGGESTION, "accept:box")
        assertTrue(accept.ok)
        assertNull(accept.job)
        assertEquals(RemoteWire.STATE_LOADING, match())
        runCurrent()
        assertEquals(RemoteWire.EXTRAS_MATCH_MATCHED, match())
        assertEquals(setOf("box"), fixture.toolsStore.extrasAcceptedSuggestions.first())
        val repeated = provider.dispatchCall(RemoteWire.METHOD_EXTRAS_SUGGESTION, "dismiss:box")
        assertEquals(RemoteWire.ERR_NOT_SHOWING, repeated.error)
    }

    private fun toolsProvider(fixture: RemoteToolsFixture) = CompileStatusProvider().apply {
        callingUid = { CompileStatusProvider.SHELL_UID }
        remoteCalls = { fixture.calls }
        remoteReads = { fixture.reads }
    }

    @Test fun sourceOfferQueryRejectsBadParams() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteReads = { error("target read before validation") }
        }
        val id = RemoteWire.QUERY_PARAM_ID to "abcdef123456"
        for (params in listOf(
            listOf(id, id),
            listOf("other" to "abcdef123456"),
            listOf(RemoteWire.QUERY_PARAM_PKG to "com.example.app"),
            listOf(RemoteWire.QUERY_PARAM_ID to "../bad"),
            listOf(RemoteWire.QUERY_PARAM_ID to ""),
        )) {
            assertNull(params.toString(), provider.dispatchQuery(RemoteWire.TOPIC_SOURCE_OFFER, params))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun sourceOfferQueryServesEmptyForUnknownId() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val provider = toolsProvider(fixture)
        assertNull(provider.dispatchQuery(RemoteWire.TOPIC_SOURCE_OFFER))
        fixture.reads.refreshSources()
        val table = provider.dispatchQuery(
            RemoteWire.TOPIC_SOURCE_OFFER,
            listOf(RemoteWire.QUERY_PARAM_ID to "abcdef123456"),
        )
        assertNotNull(table)
        assertEquals(RemoteWire.offerColumns, table!!.columns)
        assertTrue(table.rows.isEmpty())
    }

    @Test fun sourceLinkDispatchRefusesUnexpectedExtraKeys() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { error("remote target read before validation") }
        }
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_LINK, "abcdef123456",
                extras = mapOf(
                    RemoteWire.EXTRA_PKG to "com.example.one",
                    RemoteWire.EXTRA_VERSION_CODE to 7L,
                    "extra" to "bad",
                ),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                extras = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget", "extra" to "bad"),
            ).error,
        )
    }

    @Test fun checkupFixRefusesBadArg() = runTest {
        val checkup = testCheckupSource()
        checkup.refresh()
        val calls = RemoteCalls(checkup, RemoteJobs(backgroundScope))
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }
        val badArgs = listOf(
            RemoteWire.FIX_OPEN_MY_APPS,
            RemoteWire.FIX_OPEN_REBOOT_RECOVERY,
            "CLEAN_UP",
            "clean_up;x",
            "",
            null,
            "a".repeat(300),
        )
        for (bad in badArgs) {
            val res = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, bad)
            assertFalse("expected refusal for $bad", res.ok)
            assertEquals(RemoteWire.ERR_INVALID_ARG, res.error)
        }
    }

    @Test fun checkupFixRefusesWhenNotShowing() = runTest {
        val cold = testCheckupSource()
        val calls = RemoteCalls(cold, RemoteJobs(backgroundScope))
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }
        // Cold (result == null): not_showing.
        val coldRes = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.FIX_CLEAN_UP)
        assertFalse(coldRes.ok)
        assertEquals(RemoteWire.ERR_NOT_SHOWING, coldRes.error)

        // Refreshed with only storage_low + optimize_lost: restore_app is not showing.
        cold.refresh()
        val missingRes = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.FIX_RESTORE_APP)
        assertFalse(missingRes.ok)
        assertEquals(RemoteWire.ERR_NOT_SHOWING, missingRes.error)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun checkupFixStartsJob() = runTest {
        val checkup = testCheckupSource(io = StandardTestDispatcher(testScheduler))
        checkup.refresh()
        val jobs = RemoteJobs(backgroundScope, clock = { 5_000L })
        val calls = RemoteCalls(checkup, jobs)
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }

        val res = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.FIX_CLEAN_UP)
        assertTrue(res.ok)
        assertEquals(RemoteWire.TOPIC_CHECKUP, res.job)
        assertNull(res.error)

        runCurrent()
        val slot = jobs.snapshot().single()
        assertFalse(slot.running)
        assertEquals(RemoteWire.CODE_FREED, slot.code)
        assertEquals(412_000_000L, slot.bytes)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun secondFixWhileBusyIsRefused() = runTest {
        val gate = CompletableDeferred<Unit>()
        val checkup = testCheckupSource(
            clean = {
                gate.await()
                CleanupRecord(1L, 100L, null)
            },
        )
        checkup.refresh()
        val jobs = RemoteJobs(backgroundScope)
        val calls = RemoteCalls(checkup, jobs)
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }

        val first = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.FIX_CLEAN_UP)
        assertTrue(first.ok)
        assertEquals(RemoteWire.TOPIC_CHECKUP, first.job)

        val second = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.FIX_OPTIMIZE_NOW)
        assertFalse(second.ok)
        assertEquals(RemoteWire.ERR_BUSY, second.error)

        val refreshWhileBusy = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_REFRESH, null)
        assertFalse(refreshWhileBusy.ok)
        assertEquals(RemoteWire.ERR_BUSY, refreshWhileBusy.error)

        gate.complete(Unit)
        runCurrent()
    }

    @Test fun refreshRefusesArg() = runTest {
        val checkup = testCheckupSource()
        val calls = RemoteCalls(checkup, RemoteJobs(backgroundScope))
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }
        val res = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_REFRESH, "force")
        assertFalse(res.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, res.error)

        val fixAllBad = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX_ALL, "extra")
        assertFalse(fixAllBad.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixAllBad.error)
    }

    @Test fun remoteCallsRefuseNonShellBeforeArgumentAndExtrasValidation() {
        for (uid in listOf(0, 10123)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            for (method in RemoteWire.METHODS + "unknown") {
                val ex = assertThrows(SecurityException::class.java) {
                    provider.dispatchCall(method, "bad arg", extras = mapOf("unexpected" to 42))
                }
                assertEquals("Shell only", ex.message)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun checkupFixAllReportsEachFixAndFinishesOk() = runTest {
        val checkup = testCheckupSource(io = StandardTestDispatcher(testScheduler))
        val jobs = RemoteJobs(backgroundScope, clock = { 10_000L })
        val calls = RemoteCalls(checkup, jobs)
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }

        val res = provider.dispatchCall(RemoteWire.METHOD_CHECKUP_FIX_ALL, null)
        assertTrue(res.ok)
        assertEquals(RemoteWire.TOPIC_CHECKUP, res.job)

        runCurrent()
        val byAction = jobs.snapshot().associateBy { it.action }
        assertEquals(RemoteWire.CODE_OK, byAction[RemoteWire.ACTION_FIX_ALL]?.code)
        assertEquals(RemoteWire.CODE_FREED, byAction[RemoteWire.FIX_CLEAN_UP]?.code)
        assertEquals(412_000_000L, byAction[RemoteWire.FIX_CLEAN_UP]?.bytes)
        assertEquals(RemoteWire.CODE_QUEUED, byAction[RemoteWire.FIX_OPTIMIZE_NOW]?.code)
        assertEquals(1, byAction[RemoteWire.FIX_OPTIMIZE_NOW]?.count)
    }

    @Test fun appModeRefusesNonShellAndInvalidExtras() = runTest {
        for (uid in listOf(0, 10042)) {
            val provider = CompileStatusProvider().apply { callingUid = { uid } }
            val ex = assertThrows(SecurityException::class.java) {
                provider.dispatchCall(
                    RemoteWire.METHOD_APP_MODE,
                    "com.example.app",
                    extras = mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED),
                )
            }
            assertEquals("Shell only", ex.message)
        }

        val calls = RemoteCalls(testCheckupSource(), RemoteJobs(backgroundScope))
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { calls }
        }
        val wrongKey = provider.dispatchCall(
            RemoteWire.METHOD_APP_MODE,
            "com.example.app",
            extras = mapOf(RemoteWire.EXTRA_KEEP to true),
        )
        assertFalse(wrongKey.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, wrongKey.error)

        val extraKey = provider.dispatchCall(
            RemoteWire.METHOD_APP_MODE,
            "com.example.app",
            extras = mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED, "extra" to "x"),
        )
        assertFalse(extraKey.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, extraKey.error)

        val badMode = provider.dispatchCall(
            RemoteWire.METHOD_APP_MODE,
            "com.example.app",
            extras = mapOf(RemoteWire.EXTRA_MODE to "speed-profile"),
        )
        assertFalse(badMode.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, badMode.error)
    }

    @Test fun sourceAddNewAcceptsPkgExtra() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fixture = RemoteToolsFixture(scope)
            val provider = toolsProvider(fixture)
            assertEquals(
                setOf(RemoteWire.EXTRA_URL, RemoteWire.EXTRA_PKG),
                provider.allowedCallKeys(RemoteWire.METHOD_SOURCE_ADD_NEW),
            )
            // The pinned package reaches RemoteCalls: it is stored on the new source.
            val result = provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                extras = mapOf(
                    RemoteWire.EXTRA_URL to "github.com/acme/widget",
                    RemoteWire.EXTRA_PKG to "com.example.nine",
                ),
            )
            assertTrue(result.ok)
            assertEquals("com.example.nine", fixture.sourceList.value.single().packageName)
        } finally {
            scope.cancel()
        }
    }

    @Test fun sourceAddNewRefusesUnknownExtra() {
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
            remoteCalls = { error("remote target read before validation") }
        }
        assertEquals(
            setOf(RemoteWire.EXTRA_URL, RemoteWire.EXTRA_PKG),
            provider.allowedCallKeys(RemoteWire.METHOD_SOURCE_ADD_NEW),
        )
        // An unknown key never reaches RemoteCalls, like the other typed extras.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                extras = mapOf(
                    RemoteWire.EXTRA_URL to "github.com/acme/widget",
                    RemoteWire.EXTRA_PKG to "com.example.nine",
                    "extra" to "bad",
                ),
            ).error,
        )
    }

    @Test fun allowlistMatchesDocumentedTypedExtras() {
        // Mirrors the extras list in AGENTS.md section 5 (plus the legacy
        // compile_package keep extra): update both together so they can't drift.
        val expected = mapOf(
            CompileStatusProvider.METHOD_COMPILE_PACKAGE to setOf(CompileStatusProvider.EXTRA_KEEP),
            RemoteWire.METHOD_EXTRAS_OFF to setOf(RemoteWire.EXTRA_VARIANT),
            RemoteWire.METHOD_EXTRAS_ON to setOf(RemoteWire.EXTRA_VARIANT),
            RemoteWire.METHOD_KEEP_SET to setOf(RemoteWire.EXTRA_KEEP),
            RemoteWire.METHOD_LAUNCH_COMPILE_TIMED to setOf(RemoteWire.EXTRA_MODE),
            RemoteWire.METHOD_APP_MODE to setOf(RemoteWire.EXTRA_MODE),
            RemoteWire.METHOD_SOURCE_ADD to setOf(RemoteWire.EXTRA_URL),
            RemoteWire.METHOD_SOURCE_ADD_NEW to setOf(RemoteWire.EXTRA_URL, RemoteWire.EXTRA_PKG),
            RemoteWire.METHOD_SOURCE_LINK to setOf(RemoteWire.EXTRA_PKG, RemoteWire.EXTRA_VERSION_CODE),
            RemoteWire.METHOD_SOURCE_SET to setOf(
                RemoteWire.EXTRA_PRERELEASE, RemoteWire.EXTRA_FILTER, RemoteWire.EXTRA_AUTO,
            ),
        )
        val provider = CompileStatusProvider().apply {
            callingUid = { CompileStatusProvider.SHELL_UID }
        }
        for ((method, keys) in expected) {
            assertEquals(method, keys, provider.allowedCallKeys(method))
        }
        // Nothing else takes extras: every other known method refuses any key.
        val others = (RemoteWire.METHODS + setOf(
            CompileStatusProvider.METHOD_COMPILE_PACKAGE,
            CompileStatusProvider.METHOD_OPTIMIZE_NOW,
            CompileStatusProvider.METHOD_RESET_PACKAGE,
            CompileStatusProvider.METHOD_ADD_LAUNCHES,
        )) - expected.keys
        assertTrue(others.isNotEmpty())
        for (method in others) {
            assertEquals(method, emptySet<String>(), provider.allowedCallKeys(method))
        }
    }
}
