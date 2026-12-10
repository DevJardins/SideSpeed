package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemStore : SourceStore {
    val list = MutableStateFlow<List<AppSource>>(emptyList())
    override val sources = list
    override val states = MutableStateFlow<Map<String, SourceState>>(emptyMap())
    var updateCalls = 0
    private var n = 0
    override suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult {
        if (list.value.any { it.kind == kind && it.url == url }) return AddResult.Duplicate
        if (list.value.size >= MAX_SOURCES) return AddResult.Full
        val s = AppSource("%012x".format(n++), kind, url, packageName, addedAtMs = nowMs)
        list.value = list.value + s
        return AddResult.Added(s)
    }
    var failRemove = false
    override suspend fun remove(id: String): Boolean {
        if (failRemove) throw java.io.IOException("disk full")
        val before = list.value.size
        list.value = list.value.filterNot { it.id == id }
        return list.value.size != before
    }
    override suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource? {
        updateCalls++
        val old = list.value.find { it.id == id } ?: return null
        val new = change(old).copy(id = old.id, kind = old.kind, url = old.url)
        list.value = list.value.map { if (it.id == id) new else it }
        return new
    }
    override suspend fun putState(state: SourceState): Boolean = true
    private var budget = GithubBudget()

    override suspend fun updateGithubBudget(change: (GithubBudget) -> GithubBudget) {
        budget = change(budget)
    }

}

private fun testActions(
    store: MemStore,
    now: () -> Long = { 7L },
    awaited: MutableList<String> = mutableListOf(),
    scope: CoroutineScope = CoroutineScope(StandardTestDispatcher()),
    result: SourceCheckResult = SourceCheckResult.CHECKED,
    gate: CompletableDeferred<Unit>? = null,
    installed: (pkg: String) -> Boolean = { false },
) = SourceActions(
    store,
    checkNow = { id, minAgeMs ->
        // Same freshness rule as SourceCheck.checkOneNow.
        val last = store.states.value[id]?.lastCheckMs ?: 0L
        if (minAgeMs > 0L && last > 0L && now() - last < minAgeMs) {
            SourceCheckResult.FRESH
        } else {
            awaited += id
            gate?.await()
            result
        }
    },
    scope = scope,
    eligible = { it == "org.example.app" },
    installed = installed,
    ownPackage = "io.github.devjardins.sidespeed",
    clock = now,
)

class SourceActionsTest {
    private val fp = "a".repeat(64)
    private val store = MemStore()
    private val awaited = mutableListOf<String>()
    private val bg = TestScope()
    private val actions = testActions(store, awaited = awaited, scope = bg)

    @Test fun addsAndChecksSoonAtOnce() = runTest {
        val out = actions.add("github.com/acme/widget", "org.example.app")
        val source = (out as SourceAddOutcome.Added).source
        assertEquals("https://github.com/acme/widget", source.url)
        assertEquals("org.example.app", source.packageName)
        assertEquals(setOf(source.id), actions.pendingIds())
        bg.advanceUntilIdle()
        assertEquals(listOf(source.id), awaited)
        assertTrue(actions.pendingIds().isEmpty())
    }

    @Test fun badUrlIsInvalid() = runTest {
        assertEquals(SourceAddOutcome.Invalid(SourceUrlProblem.NOT_HTTPS), actions.add("http://github.com/a/b", "org.example.app"))
        bg.advanceUntilIdle()
        assertTrue(awaited.isEmpty())
    }

    @Test fun ineligibleAppRefused() = runTest {
        assertEquals(SourceAddOutcome.NotEligible, actions.add("github.com/a/b", "com.other"))
        assertEquals(SourceAddOutcome.NotEligible, actions.add("github.com/a/b", "io.github.devjardins.sidespeed"))
    }

    @Test fun addRefusesSideSpeedDebugPackage() = runTest {
        val debugStore = MemStore()
        val debugActions = SourceActions(
            debugStore,
            checkNow = { _, _ -> SourceCheckResult.CHECKED },
            scope = bg,
            eligible = { it == SideSpeedPackages.DEBUG },
            ownPackage = SideSpeedPackages.RELEASE,
            clock = { 7L },
        )
        assertEquals(
            SourceAddOutcome.NotEligible,
            debugActions.add("github.com/a/b", SideSpeedPackages.DEBUG),
        )
        assertTrue(debugStore.list.value.isEmpty())
    }

    @Test fun fdroidRepoForAnotherAppRefused() = runTest {
        assertEquals(
            SourceAddOutcome.WrongPackage,
            actions.add("https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=com.other", "org.example.app"),
        )
    }

    @Test fun duplicateRefused() = runTest {
        actions.add("github.com/a/b", "org.example.app")
        assertEquals(SourceAddOutcome.Duplicate, actions.add("https://github.com/a/b/releases", "org.example.app"))
    }

    @Test fun invalidFilterRefusedAndNullClears() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertFalse(actions.setAssetFilter(id, "[x]"))
        assertTrue(actions.setAssetFilter(id, "*arm64*.apk"))
        assertEquals("*arm64*.apk", store.list.value.single().assetFilter)
        assertTrue(actions.setAssetFilter(id, null))
        assertEquals(null, store.list.value.single().assetFilter)
    }

    @Test fun prereleaseToggle() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(actions.setIncludePrereleases(id, true))
        assertTrue(store.list.value.single().includePrereleases)
        assertFalse(actions.setIncludePrereleases("ffffffffffff", true))
    }

    @Test fun autoOnForInstalledSideloadedApp() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg, installed = { it == "org.example.app" })
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(local.setAutoUpdate(id, true))
        assertTrue(store.list.value.single().autoUpdate)
    }

    @Test fun autoOnRefusedWithoutInstalledEligiblePackage() = runTest {
        // Not installed: the app list does not name it.
        val missing = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertFalse(actions.setAutoUpdate(missing, true))
        // No package at all (added for an app the TV doesn't have yet).
        val noPkg = (actions.addNew("https://github.com/owner/app") as SourceAddOutcome.Added).source.id
        assertFalse(actions.setAutoUpdate(noPkg, true))
        // A store app is installed but never eligible.
        store.add(SourceKind.GITHUB, "https://github.com/store/app", "com.example.store", 7L)
        val storeId = store.list.value.single { it.packageName == "com.example.store" }.id
        val installedStore = testActions(store, awaited = awaited, scope = bg, installed = { true })
        assertFalse(installedStore.setAutoUpdate(storeId, true))
        // SideSpeed itself is refused even when installed.
        store.add(SourceKind.GITHUB, "https://github.com/self/app", "io.github.devjardins.sidespeed", 7L)
        val ownId = store.list.value.single { it.packageName == "io.github.devjardins.sidespeed" }.id
        assertFalse(installedStore.setAutoUpdate(ownId, true))
        assertTrue(store.list.value.none { it.autoUpdate })
    }

    @Test fun autoUpdateRefusedForDirectLink() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg, installed = { it == "org.example.app" })
        store.add(SourceKind.DIRECT_URL, "https://example.com/app.apk", "org.example.app", 7L)
        val id = store.list.value.single().id
        // Turning Auto-update on is refused for a direct file link, even for an installed app.
        assertFalse(local.setAutoUpdate(id, true))
        assertFalse(local.applySettings(id, prerelease = null, filter = null, setFilter = false, auto = true))
        assertFalse(store.list.value.single().autoUpdate)
        // Turning it off is still allowed.
        assertTrue(local.setAutoUpdate(id, false))
    }

    @Test fun autoOffAlwaysAllowed() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg, installed = { it == "org.example.app" })
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(local.setAutoUpdate(id, true))
        assertTrue(local.setAutoUpdate(id, false))
        assertFalse(store.list.value.single().autoUpdate)
        // Off is allowed wherever a row exists: an ineligible app still switches off.
        store.add(SourceKind.GITHUB, "https://github.com/store/app", "com.example.store", 7L)
        val storeId = store.list.value.single { it.packageName == "com.example.store" }.id
        val installedStore = testActions(store, awaited = awaited, scope = bg, installed = { true })
        assertTrue(installedStore.setAutoUpdate(storeId, false))
        // A missing row changes nothing.
        assertFalse(actions.setAutoUpdate("ffffffffffff", false))
    }

    @Test fun applySettingsWritesOnce() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        val before = store.updateCalls
        assertTrue(actions.applySettings(id, prerelease = true, filter = "*.apk", setFilter = true))
        assertEquals(before + 1, store.updateCalls)
        val row = store.list.value.single()
        assertTrue(row.includePrereleases)
        assertEquals("*.apk", row.assetFilter)
    }

    @Test fun applySettingsKeepsUnsetFields() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(actions.setAssetFilter(id, "*.apk"))
        assertTrue(actions.applySettings(id, prerelease = true, filter = null, setFilter = false))
        val row = store.list.value.single()
        assertTrue(row.includePrereleases)
        assertEquals("*.apk", row.assetFilter)
        assertTrue(actions.applySettings(id, prerelease = null, filter = null, setFilter = true))
        assertEquals(null, store.list.value.single().assetFilter)
    }

    @Test fun applySettingsRefusesBadGlobWithoutWriting() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        val before = store.updateCalls
        assertFalse(actions.applySettings(id, prerelease = null, filter = "[x]", setFilter = true))
        assertEquals(before, store.updateCalls)
        assertEquals(null, store.list.value.single().assetFilter)
    }

    @Test fun applySettingsRefusesMissingRow() = runTest {
        assertFalse(actions.applySettings("ffffffffffff", prerelease = true, filter = null, setFilter = false))
    }

    @Test fun forcedCheckSkipsFreshStateWithoutNetwork() = runTest {
        val now = 1_000_000L
        val checking = mutableListOf<String>()
        val local = testActions(store, now = { now }, awaited = checking, scope = bg)
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        store.states.value = mapOf(id to SourceState(id, lastCheckMs = now - 1_000L))
        assertEquals(SourceCheckResult.FRESH, local.checkNow(id))
        assertTrue(checking.isEmpty())
    }

    @Test fun forcedCheckRunsAfterCooldown() = runTest {
        val now = 1_000_000L
        val checking = mutableListOf<String>()
        val local = testActions(store, now = { now }, awaited = checking, scope = bg)
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        store.states.value = mapOf(id to SourceState(id, lastCheckMs = now - FORCED_CHECK_COOLDOWN_MS - 1L))
        assertEquals(SourceCheckResult.CHECKED, local.checkNow(id))
        assertEquals(listOf(id), checking)
    }

    @Test fun forcedCheckRunsWhenNeverChecked() = runTest {
        val checking = mutableListOf<String>()
        val local = testActions(store, now = { 7L }, awaited = checking, scope = bg)
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(store.states.first()[id] == null)
        assertEquals(SourceCheckResult.CHECKED, local.checkNow(id))
        assertEquals(listOf(id), checking)
    }

    @Test fun checkSoonCoalescesPerIdAndClearsWhenDone() = runTest {
        val checking = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val local = testActions(store, awaited = checking, scope = bg, gate = gate)
        local.checkSoon("000000000001")
        local.checkSoon("000000000001")
        local.checkSoon("000000000002")
        bg.advanceUntilIdle()
        assertEquals(listOf("000000000001", "000000000002"), checking)
        assertEquals(setOf("000000000001", "000000000002"), local.pendingIds())
        gate.complete(Unit)
        bg.advanceUntilIdle()
        assertTrue(local.pendingIds().isEmpty())
        local.checkSoon("000000000001")
        bg.advanceUntilIdle()
        assertEquals(listOf("000000000001", "000000000002", "000000000001"), checking)
    }

    @Test fun failedBackgroundCheckClearsItsEntry() = runTest {
        val local = SourceActions(
            store,
            checkNow = { _, _ -> error("network down") },
            scope = bg,
            eligible = { true },
            ownPackage = "io.github.devjardins.sidespeed",
            clock = { 7L },
        )
        local.checkSoon("000000000001")
        bg.advanceUntilIdle()
        assertTrue(local.pendingIds().isEmpty())
    }

    @Test fun removeCancelsThatSourcesPendingInstall() = runTest {
        val cancelled = mutableListOf<String>()
        val local = SourceActions(
            store,
            checkNow = { _, _ -> SourceCheckResult.CHECKED },
            scope = bg,
            eligible = { it == "org.example.app" },
            ownPackage = "io.github.devjardins.sidespeed",
            clock = { 7L },
            onSourceRemoved = { cancelled += it },
        )
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        bg.advanceUntilIdle()
        assertTrue(local.remove(id))
        assertEquals(listOf(id), cancelled)
        // Removing nothing cancels nothing.
        assertFalse(local.remove("000000000099"))
        assertEquals(listOf(id), cancelled)
    }

    @Test fun removeCancelsPendingCheck() = runTest {
        val checking = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val local = testActions(store, awaited = checking, scope = bg, gate = gate)
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        bg.advanceUntilIdle()
        assertEquals(setOf(id), local.pendingIds())
        assertTrue(local.remove(id))
        assertTrue(local.pendingIds().isEmpty())
        bg.advanceUntilIdle()
        assertTrue(local.pendingIds().isEmpty())
    }

    @Test fun addRemoveChurnNeverGrowsPending() = runTest {
        val local = testActions(store, scope = bg, gate = CompletableDeferred())
        repeat(500) {
            val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
            local.remove(id)
        }
        bg.advanceUntilIdle()
        assertTrue(local.pendingIds().isEmpty())
    }

    @Test fun forcedCheckDoesNotClearPendingEntry() = runTest {
        val gate = CompletableDeferred<Unit>()
        val local = testActions(store, scope = bg, gate = gate)
        local.checkSoon("000000000001")
        bg.advanceUntilIdle()
        // A forced check of the same id runs and finishes while the background one waits.
        val forced = bg.async { local.checkNow("000000000001") }
        bg.advanceUntilIdle()
        gate.complete(Unit)
        bg.advanceUntilIdle()
        assertEquals(SourceCheckResult.CHECKED, forced.await())
        assertTrue(local.pendingIds().isEmpty())
    }

    @Test fun forcedCheckFinishingFirstLeavesBackgroundEntry() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        // Only the first check (the background one) waits on the gate.
        val local = SourceActions(
            store,
            checkNow = { _, _ -> if (calls++ == 0) gate.await(); SourceCheckResult.CHECKED },
            scope = bg,
            eligible = { true },
            ownPackage = "io.github.devjardins.sidespeed",
            clock = { 7L },
        )
        local.checkSoon("000000000001")
        bg.advanceUntilIdle()
        assertEquals(SourceCheckResult.CHECKED, local.checkNow("000000000001"))
        // The same instance's forced check finished first; the background entry stays.
        assertEquals(setOf("000000000001"), local.pendingIds())
        gate.complete(Unit)
        bg.advanceUntilIdle()
        assertTrue(local.pendingIds().isEmpty())
        assertEquals(2, calls)
    }

    @Test fun concurrentCheckSoonStartsOneJob() {
        val gate = CompletableDeferred<Unit>()
        val started = java.util.concurrent.atomic.AtomicInteger()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        val scope = CoroutineScope(pool.asCoroutineDispatcher())
        try {
            val local = SourceActions(
                store,
                checkNow = { _, _ -> started.incrementAndGet(); gate.await(); SourceCheckResult.CHECKED },
                scope = scope,
                eligible = { true },
                ownPackage = "io.github.devjardins.sidespeed",
                clock = { 7L },
            )
            repeat(200) { round ->
                val id = "%012x".format(round)
                val ready = java.util.concurrent.CountDownLatch(1)
                val callers = (1..8).map { pool.submit { ready.await(); local.checkSoon(id) } }
                ready.countDown()
                callers.forEach { it.get() }
            }
            Thread.sleep(200)
            // One job per id, however many threads asked at once.
            assertEquals(200, started.get())
            assertEquals(200, local.pendingIds().size)
        } finally {
            gate.complete(Unit)
            pool.shutdownNow()
        }
    }

    @Test fun cancelBeforeStartClearsEntry() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg)
        local.checkSoon("000000000001")
        assertEquals(setOf("000000000001"), local.pendingIds())
        // The scope dies before the job body is ever dispatched.
        bg.coroutineContext[Job]!!.cancelChildren()
        bg.advanceUntilIdle()
        assertTrue(awaited.isEmpty())
        assertTrue(local.pendingIds().isEmpty())
    }

    @Test fun startedButUndispatchedJobStillCoalesces() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg)
        local.checkSoon("000000000001")
        local.checkSoon("000000000001")
        bg.advanceUntilIdle()
        assertEquals(listOf("000000000001"), awaited)
    }

    @Test fun failedRemoveKeepsPendingCheck() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg)
        val id = (local.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        store.failRemove = true
        assertTrue(runCatching { local.remove(id) }.isFailure)
        assertEquals(setOf(id), local.pendingIds())
        bg.advanceUntilIdle()
        assertEquals(listOf(id), awaited)
    }

    @Test fun addNewForgeKeepsNoPackage() = runTest {
        val out = actions.addNew("https://github.com/owner/app")
        val source = (out as SourceAddOutcome.Added).source
        assertEquals(null, source.packageName)
        assertEquals(setOf(source.id), actions.pendingIds())
        bg.advanceUntilIdle()
        assertEquals(listOf(source.id), awaited)
    }

    @Test fun addNewFdroidWithoutPkgNeedsPackage() = runTest {
        val out = actions.addNew("https://repo.example.com/fdroid/repo?fingerprint=$fp")
        assertEquals(SourceAddOutcome.NeedsPackage, out)
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun addNewFdroidWithPkgKeepsPackage() = runTest {
        val out = actions.addNew("https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=com.example.app")
        val source = (out as SourceAddOutcome.Added).source
        assertEquals("com.example.app", source.packageName)
    }

    @Test fun addNewWithPkgStoresExpectedPackage() = runTest {
        val out = actions.addNew("https://github.com/owner/app", "org.example.app")
        val source = (out as SourceAddOutcome.Added).source
        assertEquals("org.example.app", source.packageName)
        bg.advanceUntilIdle()
        assertEquals(listOf(source.id), awaited)
    }

    @Test fun addNewRefusesInstalledPkg() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg, installed = { it == "org.example.app" })
        assertEquals(
            SourceAddOutcome.AlreadyInstalled,
            local.addNew("https://github.com/owner/app", "org.example.app"),
        )
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun addNewRefusesInvalidPkg() = runTest {
        assertEquals(
            SourceAddOutcome.Invalid(SourceUrlProblem.BAD_PACKAGE),
            actions.addNew("https://github.com/owner/app", "not a pkg"),
        )
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun addNewRefusesPkgThatDiffersFromFdroidAddress() = runTest {
        val out = actions.addNew(
            "https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=com.example.app",
            "org.example.app",
        )
        assertEquals(SourceAddOutcome.WrongPackage, out)
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun addNewInstalledPackageRefused() = runTest {
        val local = testActions(store, awaited = awaited, scope = bg, installed = { it == "com.example.app" })
        val out = local.addNew("https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=com.example.app")
        assertEquals(SourceAddOutcome.AlreadyInstalled, out)
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun addNewOwnPackageRefused() = runTest {
        val out = actions.addNew("https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=io.github.devjardins.sidespeed")
        assertEquals(SourceAddOutcome.NotEligible, out)
    }

    @Test fun addNewInvalidUrl() = runTest {
        assertEquals(SourceAddOutcome.Invalid(SourceUrlProblem.NOT_HTTPS), actions.addNew("http://github.com/owner/app"))
    }

    @Test fun addNewDuplicate() = runTest {
        actions.addNew("https://github.com/owner/app")
        assertEquals(SourceAddOutcome.Duplicate, actions.addNew("https://github.com/owner/app"))
    }

    private fun linkActions(
        store: MemStore,
        versions: Map<String, Long> = mapOf("org.example.app" to 7L),
        signers: Map<String, Set<String>> = mapOf("org.example.app" to setOf("ab".repeat(32))),
        abis: List<String> = listOf("arm64-v8a"),
    ) = SourceActions(
        store,
        checkNow = { _, _ -> SourceCheckResult.CHECKED },
        scope = bg,
        eligible = { it == "org.example.app" },
        ownPackage = "io.github.devjardins.sidespeed",
        clock = { 7L },
        installedVersionCode = { versions[it] },
        installedSigners = { signers[it] ?: emptySet() },
        supportedAbis = abis,
    )

    private suspend fun addLinkable(store: MemStore, url: String = "https://github.com/owner/app"): String {
        val out = linkActions(store).addNew(url)
        val source = (out as SourceAddOutcome.Added).source
        bg.advanceUntilIdle()
        return source.id
    }

    @Test fun linkUnknownIdRefuses() = runTest {
        val store = MemStore()
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link("ffffffffffff", "org.example.app", 7L))
        assertTrue(store.list.value.isEmpty())
    }

    @Test fun linkPinnedSourceRefuses() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        store.list.value = store.list.value.map { it.copy(id = id, pinnedSigners = setOf("ab".repeat(32))) }
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link(id, "org.example.app", 7L))
        assertEquals(null, store.list.value.single().packageName)
    }

    @Test fun linkPackageMismatchRefuses() = runTest {
        val store = MemStore()
        store.add(SourceKind.GITHUB, "https://github.com/owner/app", "com.other", 7L)
        val id = store.list.value.single().id
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link(id, "org.example.app", 7L))
        assertEquals("com.other", store.list.value.single().packageName)
    }

    @Test fun linkIneligiblePackageRefuses() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        val local = linkActions(store)
        assertEquals(SourceLinkOutcome.Refused, local.link(id, "io.github.devjardins.sidespeed", 7L))
        assertEquals(SourceLinkOutcome.Refused, local.link(id, "io.github.devjardins.sidespeed.debug", 7L))
        assertEquals(SourceLinkOutcome.Refused, local.link(id, "com.other", 7L))
        assertEquals(null, store.list.value.single().packageName)
    }

    @Test fun linkVersionMismatchRefuses() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link(id, "org.example.app", 8L))
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link(id, "com.unknown", 7L))
        assertEquals(null, store.list.value.single().packageName)
    }

    @Test fun linkEmptySignersRefuses() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        val local = linkActions(store, signers = emptyMap())
        assertEquals(SourceLinkOutcome.Refused, local.link(id, "org.example.app", 7L))
        assertEquals(null, store.list.value.single().packageName)
    }

    @Test fun linkOfferSignerMismatchRefuses() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        store.states.value += id to SourceState(
            id = id,
            lastCheckMs = 7L,
            releases = listOf(
                ResolvedRelease(
                    versionName = "2.0",
                    versionCode = 20L,
                    assets = listOf(
                        ResolvedAsset("app.apk", "https://example.com/a.apk", 10L, signers = setOf("cc".repeat(32))),
                    ),
                    page = "https://github.com/owner/app/releases/tag/v2.0",
                ),
            ),
        )
        assertEquals(SourceLinkOutcome.Refused, linkActions(store).link(id, "org.example.app", 7L))
        assertEquals(null, store.list.value.single().packageName)
    }

    @Test fun linkSetsPackageAndPinsSigners() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        assertEquals(SourceLinkOutcome.Linked, linkActions(store).link(id, "org.example.app", 7L))
        val source = store.list.value.single()
        assertEquals("org.example.app", source.packageName)
        assertEquals(setOf("ab".repeat(32)), source.pinnedSigners)
    }

    @Test fun linkMatchesOfferSigners() = runTest {
        val store = MemStore()
        val id = addLinkable(store)
        val offered = setOf("cc".repeat(32))
        store.states.value += id to SourceState(
            id = id,
            lastCheckMs = 7L,
            releases = listOf(
                ResolvedRelease(
                    versionName = "2.0",
                    versionCode = 20L,
                    assets = listOf(
                        ResolvedAsset("app.apk", "https://example.com/a.apk", 10L, signers = offered),
                    ),
                    page = "https://github.com/owner/app/releases/tag/v2.0",
                ),
            ),
        )
        val local = linkActions(store, signers = mapOf("org.example.app" to offered))
        assertEquals(SourceLinkOutcome.Linked, local.link(id, "org.example.app", 7L))
        val source = store.list.value.single()
        assertEquals("org.example.app", source.packageName)
        assertEquals(offered, source.pinnedSigners)
    }
}
