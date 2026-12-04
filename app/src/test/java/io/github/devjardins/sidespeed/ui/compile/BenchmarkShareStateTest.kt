package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.adb.CommandRunner
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.tools.AnimationOriginals
import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.tools.BenchmarkField
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.CleanupThreshold as ToolsCleanupThreshold
import io.github.devjardins.sidespeed.tools.DisabledRecord
import io.github.devjardins.sidespeed.tools.LaunchResult
import io.github.devjardins.sidespeed.tools.LaunchRunner
import io.github.devjardins.sidespeed.tools.HomeCompilePending
import io.github.devjardins.sidespeed.tools.RestorePending
import io.github.devjardins.sidespeed.tools.ToolsCommands
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.tools.UpdateCheck
import io.github.devjardins.sidespeed.tools.newRemovalId
import io.github.devjardins.sidespeed.ui.about.AboutViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class BenchmarkShareStateTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private class FakePrefs : Prefs {
        override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setLanWarningAcked(v: Boolean) {}
        override val pairedTls: Flow<Boolean> = MutableStateFlow(false)
        override suspend fun setPairedTls(v: Boolean) {}
        override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOnBoxAdbRefusedBuild(v: String?) {}
        override fun lastCompile(pkg: String): Flow<LastCompile?> = MutableStateFlow(null)
        override suspend fun setLastCompile(pkg: String, value: LastCompile) {}
        override suspend fun clearLastCompile(pkg: String) {}
        override fun lastCompiles(): Flow<Map<String, LastCompile>> = MutableStateFlow(emptyMap())
        override val selfCompile: Flow<SelfCompile?> = MutableStateFlow(null)
        override suspend fun setSelfCompile(v: SelfCompile) {}
    }

    private class FakeShareStore : ToolsStore {
        override val cleanupThreshold: Flow<ToolsCleanupThreshold> =
            MutableStateFlow(ToolsCleanupThreshold.OFF)
        override suspend fun setCleanupThreshold(t: ToolsCleanupThreshold) {}
        override val lastCleanup: Flow<CleanupRecord?> = MutableStateFlow(null)
        override suspend fun setLastCleanup(r: CleanupRecord) {}
        private val launches = MutableStateFlow<Map<String, LaunchResult>>(emptyMap())
        fun seed(r: LaunchResult) { launches.value = launches.value + (r.pkg to r) }
        override fun launchResult(pkg: String): Flow<LaunchResult?> = launches.map { it[pkg] }
        override fun launchResults(): Flow<Map<String, LaunchResult>> = launches
        override suspend fun setLaunchResult(r: LaunchResult) {
            launches.value = launches.value + (r.pkg to r)
        }
        override val animationOriginals: Flow<AnimationOriginals?> = MutableStateFlow(null)
        override suspend fun setAnimationOriginals(o: AnimationOriginals?) {}
        private val pending = MutableStateFlow<RestorePending?>(null)
        override val restorePending: Flow<RestorePending?> = pending
        override suspend fun setRestorePending(r: RestorePending?) { pending.value = r }
        override val homeCompilePending: Flow<HomeCompilePending?> = MutableStateFlow(null)
        override suspend fun setHomeCompilePending(r: HomeCompilePending?) {}
        override val updateDismissedVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateDismissedVersion(v: String) {}
        override suspend fun clearUpdateDismissedVersion() {}
        override val updateLastCheckMs: Flow<Long> = MutableStateFlow(0L)
        override val updateLatestVersion: Flow<String?> = MutableStateFlow(null)
        override suspend fun setUpdateCheck(atMs: Long, latest: String?) {}
        override val originalHome: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOriginalHome(v: String?) {}
        override val extrasDisabled: Flow<List<DisabledRecord>> = MutableStateFlow(emptyList())
        override suspend fun addExtrasDisabled(record: DisabledRecord) {}
        override suspend fun removeExtrasDisabled(pkg: String) {}
        override val extrasDismissedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun addExtrasDismissedSuggestion(folderId: String) {}
        override val extrasAcceptedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun addExtrasAcceptedSuggestion(folderId: String) {}
        private val removalId = MutableStateFlow<String?>(null)
        private val sharedAt = MutableStateFlow<Map<String, Long>>(emptyMap())
        private val pointerDone = MutableStateFlow(false)
        override val benchmarkRemovalId: Flow<String?> = removalId
        override suspend fun ensureBenchmarkRemovalId(): String =
            removalId.value ?: newRemovalId().also { removalId.value = it }
        override suspend fun setBenchmarkRemovalId(id: String) { removalId.value = id }
        override suspend fun clearBenchmarkRemovalId() {
            removalId.value = null
            sharedAt.value = emptyMap()
        }
        override fun benchmarkSharedAt(pkg: String): Flow<Long?> = sharedAt.map { it[pkg] }
        override suspend fun setBenchmarkSharedAt(pkg: String, atMs: Long) { sharedAt.value += pkg to atMs }
        override val benchmarkPointerDone: Flow<Boolean> = pointerDone
        override suspend fun setBenchmarkPointerDone() { pointerDone.value = true }
    }

    private class ScriptRunner : CommandRunner {
        override fun shell(command: String): Flow<ShellEvent> = flow {}
    }

    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private fun result(atMs: Long = 1L) = LaunchResult(
        pkg = "com.nuvio.tv",
        versionCode = 7,
        lastUpdateTime = 100,
        beforeMs = 1900,
        afterMs = 1100,
        atMs = atMs,
        benchmarkMode = CompileMode.SPEED,
        beforeFilter = "verify",
        afterFilter = "speed",
    )

    private val posts = mutableListOf<Triple<String, String, String?>>()
    private var status = 201

    private fun client() = BenchmarkClient(
        baseUrl = "https://example.invalid",
        http = { method, url, body -> posts += Triple(method, url, body); status },
    )

    private fun vm(
        store: FakeShareStore,
        scope: kotlinx.coroutines.CoroutineScope,
        benchmarkShares: BenchmarkShareRepository = BenchmarkShareRepository(store, client()),
    ) = CompileViewModel(
        runner = CompileRunner(ScriptRunner()),
        checker = StatusChecker(ScriptRunner()),
        prefs = FakePrefs(),
        dispatcher = dispatcher,
        launches = LaunchRunner(
            commands = ToolsCommands(ScriptRunner()) { true },
            store = store,
            prefs = FakePrefs(),
            compile = CompileRunner(ScriptRunner()),
            scope = scope,
            awaitEngineIdle = {},
            launchActivityOf = { "com.nuvio.tv.Main" },
            versionOf = { PkgVersion(7, 100) },
        ),
        benchmarkShares = benchmarkShares,
        tvModel = "Example TV",
        androidApi = 34,
        appVersion = "0.9.0",
    )

    private suspend fun kotlinx.coroutines.test.TestScope.settle() {
        advanceUntilIdle()
        dispatcher.scheduler.advanceUntilIdle()
        advanceUntilIdle()
    }

    @Test fun share_readyAfterCompleteCurrentResult() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Ready, v.share.value)
    }

    @Test fun share_hiddenWhenStale() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result().copy(versionCode = 6))
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Hidden, v.share.value)
    }

    @Test fun share_hiddenWhenNoBeforeOrMode() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result().copy(benchmarkMode = null))
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Hidden, v.share.value)
        store.seed(result().copy(beforeMs = null))
        settle()
        assertEquals(ShareState.Hidden, v.share.value)
    }

    @Test fun share_confirmShowsSameIdThatIsSent() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.onShare(); settle()
        val shown = (v.share.value as ShareState.Confirming).sub
        v.onSendShare(); settle()
        val body = JSONObject(posts.single().third!!)
        assertEquals(shown.removalId, body.getString("removal_id"))
        assertEquals(shown.removalId, store.benchmarkRemovalId.first())
    }

    @Test fun send_success_marksSharedAt_andShowsShared() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.onShare(); settle()
        v.onSendShare(); settle()
        assertEquals(1L, store.benchmarkSharedAt("com.nuvio.tv").first())
        assertEquals(ShareState.Sent, v.share.value)
    }

    @Test fun confirmation_showsExactPostedLaunchTimes() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result().copy(beforeMs = 1949, afterMs = 9))
        val v = vm(store, backgroundScope)
        v.loadLaunch(pkg.value); settle()
        v.onShare(); settle()
        val shown = (v.share.value as ShareState.Confirming).sub
        v.onSendShare(); settle()
        val body = JSONObject(posts.single().third!!)

        assertEquals("1.949 s", fieldValue(BenchmarkField.BEFORE, shown).english())
        assertEquals("0.009 s", fieldValue(BenchmarkField.AFTER, shown).english())
        assertEquals(1949L, body.getLong("before_ms"))
        assertEquals(9L, body.getLong("after_ms"))
    }

    @Test fun remove_waitsForInFlightShareAndDeletesItsRow() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val finishPost = CompletableDeferred<Unit>()
        val rows = mutableSetOf<String>()
        val client = BenchmarkClient(baseUrl = "https://example.invalid", http = { method, url, body ->
            if (method == "POST") {
                finishPost.await()
                rows += JSONObject(body!!).getString("removal_id")
                201
            } else {
                rows.remove(url.substringAfterLast('/'))
                204
            }
        })
        val shares = BenchmarkShareRepository(store, client)
        val compile = vm(store, backgroundScope, shares)
        val about = AboutViewModel(
            check = UpdateCheck({ "" }, store, { 0L }, "0.9.0"),
            startUpdate = {},
            ioDispatcher = dispatcher,
            benchmarkShares = shares,
        )
        compile.loadLaunch(pkg.value); settle()
        compile.onShare(); settle()
        compile.onSendShare(); settle()
        assertEquals(ShareState.Sending, compile.share.value)
        about.onRemoveShared()
        assertTrue(about.state.value.confirmingRemoval)
        about.onConfirmRemove(); settle()
        val removedBeforePostFinished = about.state.value.removalDone
        finishPost.complete(Unit)
        settle()

        assertFalse(removedBeforePostFinished)
        assertTrue(about.state.value.removalDone)
        assertTrue(rows.isEmpty())
        assertNull(store.benchmarkRemovalId.first())
        assertNull(store.benchmarkSharedAt(pkg.value).first())
    }

    @Test fun send_failure_keepsSendAvailable() = runTest(timeout = 10.seconds) {
        status = 500
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.onShare(); settle()
        v.onSendShare(); settle()
        assertTrue(v.share.value is ShareState.Failed)
        // Send stays available: pressing it retries with the same shown ID.
        val shown = (v.share.value as ShareState.Failed).sub
        v.onSendShare(); settle()
        assertEquals(2, posts.size)
        assertEquals(shown.removalId, JSONObject(posts.last().third!!).getString("removal_id"))
    }

    @Test fun share_hiddenAfterShared_untilNewMeasurement() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result(atMs = 1L))
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.onShare(); settle()
        v.onSendShare(); settle()
        assertEquals(ShareState.Sent, v.share.value)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Hidden, v.share.value)
        store.seed(result(atMs = 2L)); settle()
        assertEquals(ShareState.Ready, v.share.value)
    }

    @Test fun cancel_returnsToReady_noNetworkCall() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        v.onShare(); settle()
        assertTrue(v.share.value is ShareState.Confirming)
        v.onCancelShare(); settle()
        assertEquals(ShareState.Ready, v.share.value)
        assertTrue(posts.isEmpty())
    }

    @Test fun share_hiddenWhenMissingFiltersOrSameFilter() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result().copy(beforeFilter = null))
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Hidden, v.share.value)

        store.seed(result().copy(afterFilter = null)); settle()
        assertEquals(ShareState.Hidden, v.share.value)

        store.seed(result().copy(beforeFilter = "speed", afterFilter = "speed")); settle()
        assertEquals(ShareState.Hidden, v.share.value)
    }

    @Test fun confirmation_showsBeforeAndAfterFilters() = runTest(timeout = 10.seconds) {
        val store = FakeShareStore()
        store.seed(result())
        val v = vm(store, backgroundScope)
        v.loadLaunch(pkg.value); settle()
        v.onShare(); settle()
        val shown = (v.share.value as ShareState.Confirming).sub
        v.onSendShare(); settle()
        val body = JSONObject(posts.single().third!!)

        assertEquals("verify", fieldValue(BenchmarkField.BEFORE_FILTER, shown).english())
        assertEquals("speed", fieldValue(BenchmarkField.AFTER_FILTER, shown).english())
        assertEquals(2, body.getInt("v"))
        assertEquals("verify", body.getString("before_filter"))
        assertEquals("speed", body.getString("after_filter"))
    }

    @Test fun share_readyAfterHomeCompileReverted_andHomeUiStateShowsReverted() = runTest(timeout = 10.seconds) {
        val reverted = result().copy(
            homeCompile = true,
            benchmarkMode = CompileMode.SPEED,
            verdict = Verdict.CANT_TELL,
            beforeFilter = "speed-profile",
            afterFilter = "speed",
        )
        val homeUi = HomeUiState(visible = true, stored = reverted, stale = false)
        assertTrue(homeUi.reverted)
        assertFalse(homeUi.kept)

        val store = FakeShareStore()
        store.seed(reverted)
        val v = vm(store, backgroundScope)
        v.loadLaunch("com.nuvio.tv"); settle()
        assertEquals(ShareState.Ready, v.share.value)
    }
}
