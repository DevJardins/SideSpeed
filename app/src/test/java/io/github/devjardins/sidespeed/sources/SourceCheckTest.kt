package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.ResolveOutcome
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.SourceKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** In-memory [SourceStore] for check-scheduler tests. */
class FakeSourceStore : SourceStore {
    val sourceFlow = MutableStateFlow<List<AppSource>>(emptyList())
    val stateFlow = MutableStateFlow<Map<String, SourceState>>(emptyMap())
    override val sources: Flow<List<AppSource>> = sourceFlow
    override val states: Flow<Map<String, SourceState>> = stateFlow

    private var nextId = 0

    override suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult {
        val source = AppSource(
            id = "f%011d".format(nextId++),
            kind = kind,
            url = url,
            packageName = packageName,
            addedAtMs = nowMs,
        )
        sourceFlow.value += source
        return AddResult.Added(source)
    }

    override suspend fun remove(id: String): Boolean {
        if (sourceFlow.value.none { it.id == id }) return false
        sourceFlow.value = sourceFlow.value.filterNot { it.id == id }
        stateFlow.value -= id
        return true
    }

    override suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource? {
        val old = sourceFlow.value.find { it.id == id } ?: return null
        val fixed = change(old).copy(id = old.id, kind = old.kind, url = old.url)
        sourceFlow.value = sourceFlow.value.map { if (it.id == id) fixed else it }
        return fixed
    }

    /** Runs after a stored write, before putState returns (race tests). */
    var afterPut: (suspend () -> Unit)? = null

    override suspend fun putState(state: SourceState): Boolean {
        if (sourceFlow.value.none { it.id == state.id }) return false
        stateFlow.value += (state.id to state)
        afterPut?.invoke()
        return true
    }
    var githubBudget = GithubBudget()
        private set

    override suspend fun updateGithubBudget(change: (GithubBudget) -> GithubBudget) {
        githubBudget = change(githubBudget)
    }

}

class FakeResolver(
    override val kind: SourceKind,
    var handler: suspend (AppSource, String?) -> ResolveOutcome = { _, _ -> ResolveOutcome.NotModified },
) : SourceResolver {
    val calls = mutableListOf<Pair<String, String?>>()
    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        synchronized(calls) { calls += source.id to etag }
        return handler(source, etag)
    }
}

class SourceCheckTest {
    private val asset = ResolvedAsset(
        name = "app.apk",
        url = "https://github.com/example/app/releases/download/v1/app.apk",
        size = 1_000L,
        sha256 = "e".repeat(64),
    )

    private fun release(version: String) = ResolvedRelease(
        versionName = version,
        versionCode = null,
        prerelease = false,
        assets = listOf(asset),
        page = "https://github.com/example/app/releases/tag/$version",
    )

    private fun githubSource(id: String) = AppSource(
        id = id,
        kind = SourceKind.GITHUB,
        url = "https://github.com/example/$id",
        addedAtMs = 0L,
    )

    private suspend fun seed(store: FakeSourceStore, vararg pairs: Pair<AppSource, SourceState?>) {
        store.sourceFlow.value = pairs.map { it.first }
        store.stateFlow.value = pairs.mapNotNull { (source, state) -> state?.let { source.id to it } }.toMap()
    }

    private fun check(
        store: FakeSourceStore,
        resolvers: Map<SourceKind, SourceResolver>,
        now: Long,
    ) = SourceCheck(resolvers, store, clock = { now })

    @Test fun intervalIs24Hours() {
        assertEquals(24 * 60 * 60 * 1000L, SOURCE_CHECK_INTERVAL_MS)
    }

    @Test fun githubBudgetIs40PerHour() {
        assertEquals(40, GITHUB_CALLS_PER_HOUR)
    }

    @Test fun checksOnlyDueSourcesOldestFirst() = runTest {
        val store = FakeSourceStore()
        val now = 10 * SOURCE_CHECK_INTERVAL_MS
        val old = githubSource("aa0000000001")
        val newer = githubSource("aa0000000002")
        val fresh = githubSource("aa0000000003")
        seed(
            store,
            old to SourceState(old.id, lastCheckMs = 0L),
            newer to SourceState(newer.id, lastCheckMs = now - SOURCE_CHECK_INTERVAL_MS - 1_000L),
            fresh to SourceState(fresh.id, lastCheckMs = now - 1_000L),
        )
        val resolver = FakeResolver(SourceKind.GITHUB)
        val checked = check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue()
        assertEquals(2, checked)
        assertEquals(listOf(old.id, newer.id), resolver.calls.map { it.first })
    }

    @Test fun releasesStored() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("aa0000000001")
        seed(store, source to null)
        val releases = listOf(release("v2"), release("v1"))
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> ResolveOutcome.Releases(releases, "etag-9") }
        val now = SOURCE_CHECK_INTERVAL_MS
        assertEquals(1, check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue())
        val state = store.states.first().getValue(source.id)
        assertEquals(releases, state.releases)
        assertEquals("etag-9", state.etag)
        assertNull(state.lastError)
        assertEquals(now, state.lastCheckMs)
    }

    @Test fun releasesCappedAt10() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("aa0000000001")
        seed(store, source to null)
        val releases = (1..15).map { release("v$it") }
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> ResolveOutcome.Releases(releases, null) }
        check(store, mapOf(SourceKind.GITHUB to resolver), SOURCE_CHECK_INTERVAL_MS).checkDue()
        assertEquals(10, store.states.first().getValue(source.id).releases.size)
    }

    @Test fun notModifiedKeepsReleases() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("aa0000000001")
        val old = listOf(release("v1"))
        seed(store, source to SourceState(source.id, etag = "etag-1", releases = old))
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> ResolveOutcome.NotModified }
        val now = 2 * SOURCE_CHECK_INTERVAL_MS
        check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue()
        val state = store.states.first().getValue(source.id)
        assertEquals(old, state.releases)
        assertEquals("etag-1", state.etag)
        assertNull(state.lastError)
        assertEquals(now, state.lastCheckMs)
        assertEquals("etag-1", resolver.calls.single().second)
    }

    @Test fun failureKeepsReleasesAndRecordsError() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("aa0000000001")
        val old = listOf(release("v1"))
        seed(store, source to SourceState(source.id, etag = "etag-1", releases = old))
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> ResolveOutcome.Failed(ResolveError.NOT_FOUND) }
        val now = 2 * SOURCE_CHECK_INTERVAL_MS
        check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue()
        val state = store.states.first().getValue(source.id)
        assertEquals(old, state.releases)
        assertEquals("etag-1", state.etag)
        assertEquals(ResolveError.NOT_FOUND, state.lastError)
        assertEquals(now, state.lastCheckMs)
    }

    @Test fun exceptionCountsAsNetwork() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("aa0000000001")
        seed(store, source to null)
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> throw java.io.IOException("offline") }
        val now = SOURCE_CHECK_INTERVAL_MS
        assertEquals(1, check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue())
        val state = store.states.first().getValue(source.id)
        assertEquals(ResolveError.NETWORK, state.lastError)
        assertEquals(now, state.lastCheckMs)
    }

    @Test fun githubBudgetStopsAt40() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val sources = (0 until 41).map { githubSource("aa%010d".format(it)) }
        store.sourceFlow.value = sources
        val resolver = FakeResolver(SourceKind.GITHUB) { source, _ ->
            ResolveOutcome.Releases(listOf(release("v1-${source.id}")), null)
        }
        val checked = check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue()
        assertEquals(40, checked)
        assertEquals(40, resolver.calls.size)
        // The skipped source keeps no state, so it stays due.
        assertFalse(store.states.first().containsKey(sources.last().id))
    }

    @Test fun unauthenticatedNotModifiedSpendsBudget() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val sources = (0 until 41).map { githubSource("ab%010d".format(it)) }
        store.sourceFlow.value = sources
        var releasesCalls = 0
        val resolver = FakeResolver(SourceKind.GITHUB) { source, _ ->
            if (source == sources.last()) {
                releasesCalls++
                ResolveOutcome.Releases(listOf(release("v9")), null)
            } else {
                ResolveOutcome.NotModified
            }
        }
        val checked = check(store, mapOf(SourceKind.GITHUB to resolver), now).checkDue()
        assertEquals(40, checked)
        assertEquals(0, releasesCalls)
    }

    @Test fun budgetFreesAfterAnHour() = runTest {
        val store = FakeSourceStore()
        val t0 = SOURCE_CHECK_INTERVAL_MS
        val sources = (0 until 41).map { githubSource("ac%010d".format(it)) }
        store.sourceFlow.value = sources
        val resolver = FakeResolver(SourceKind.GITHUB) { source, _ ->
            ResolveOutcome.Releases(listOf(release("v1-${source.id}")), null)
        }
        val first = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { t0 })
        assertEquals(40, first.checkDue())
        val later = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { t0 + 3_600_001L })
        // Only the one skipped source is still due.
        assertEquals(1, later.checkDue())
        assertEquals(41, resolver.calls.size)
    }

    @Test fun rateLimitedBlocksGithubForAnHour() = runTest {
        val store = FakeSourceStore()
        val t0 = 2 * SOURCE_CHECK_INTERVAL_MS
        val limited = githubSource("ad0000000001")
        val direct = AppSource("ad0000000003", SourceKind.DIRECT_URL, "https://example.com/app.apk", addedAtMs = 0L)
        seed(store, limited to null, direct to null)
        val github = FakeResolver(SourceKind.GITHUB) { _, _ -> ResolveOutcome.Failed(ResolveError.RATE_LIMITED) }
        val directResolver = FakeResolver(SourceKind.DIRECT_URL)
        val resolvers = mapOf(SourceKind.GITHUB to github, SourceKind.DIRECT_URL to directResolver)
        var now = t0
        val checker = SourceCheck(resolvers, store, clock = { now })
        assertEquals(2, checker.checkDue())
        // A fresh due github source is skipped while the block lasts.
        val fresh = githubSource("ad0000000004")
        store.sourceFlow.value += fresh
        now = t0 + 1_000L
        assertFalse(SourceCheck(resolvers, store, clock = { now }).checkNow(fresh.id))
        // The direct kind is unaffected.
        assertTrue(checker.checkNow(direct.id))
        // After an hour the block lifts.
        now = t0 + 3_600_001L
        assertTrue(checker.checkNow(fresh.id))
    }

    @Test fun nonGithubIgnoresBudget() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val github = (0 until 40).map { githubSource("ae%010d".format(it)) }
        val gitlab = AppSource("ae0000000040", SourceKind.GITLAB, "https://gitlab.com/example/app", addedAtMs = 0L)
        store.sourceFlow.value = github + gitlab
        val githubResolver = FakeResolver(SourceKind.GITHUB) { source, _ ->
            ResolveOutcome.Releases(listOf(release("v1")), null)
        }
        val gitlabResolver = FakeResolver(SourceKind.GITLAB)
        val resolvers = mapOf(SourceKind.GITHUB to githubResolver, SourceKind.GITLAB to gitlabResolver)
        assertEquals(41, check(store, resolvers, now).checkDue())
        assertEquals(1, gitlabResolver.calls.size)
    }

    @Test fun checkNowIgnoresInterval() = runTest {
        val store = FakeSourceStore()
        val now = 2 * SOURCE_CHECK_INTERVAL_MS
        val source = githubSource("af0000000001")
        seed(store, source to SourceState(source.id, lastCheckMs = now - 1_000L))
        val resolver = FakeResolver(SourceKind.GITHUB)
        assertTrue(check(store, mapOf(SourceKind.GITHUB to resolver), now).checkNow(source.id))
        assertEquals(1, resolver.calls.size)
    }

    @Test fun checkNowUnknownIdFalse() = runTest {
        val store = FakeSourceStore()
        val resolver = FakeResolver(SourceKind.GITHUB)
        assertFalse(check(store, mapOf(SourceKind.GITHUB to resolver), SOURCE_CHECK_INTERVAL_MS).checkNow("ff0000000000"))
        assertTrue(resolver.calls.isEmpty())
    }

    @Test fun checkNowWithoutResolverFalse() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("af0000000002")
        seed(store, source to null)
        assertFalse(check(store, emptyMap(), SOURCE_CHECK_INTERVAL_MS).checkNow(source.id))
    }

    @Test fun checksNeverOverlap() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val active = AtomicInteger(0)
        var maxActive = 0
        val resolver = FakeResolver(SourceKind.DIRECT_URL) { _, _ ->
            val current = active.incrementAndGet()
            synchronized(this) { maxActive = maxOf(maxActive, current) }
            delay(20)
            active.decrementAndGet()
            ResolveOutcome.NotModified
        }
        store.sourceFlow.value = (0 until 4).map {
            AppSource("b0%010d".format(it), SourceKind.DIRECT_URL, "https://example.com/$it.apk", addedAtMs = 0L)
        }
        val checker = SourceCheck(mapOf(SourceKind.DIRECT_URL to resolver), store, clock = { now })
        val first = async { checker.checkDue() }
        val second = async { checker.checkDue() }
        first.await()
        second.await()
        assertEquals(1, maxActive)
    }

    @Test fun restartingDoesNotResetTheGithubBudget() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        store.sourceFlow.value = (0..40).map { githubSource("b1%010d".format(it)) }
        val resolver = FakeResolver(SourceKind.GITHUB)
        val resolvers = mapOf(SourceKind.GITHUB to resolver)
        assertEquals(40, check(store, resolvers, now).checkDue())
        assertEquals(0, check(store, resolvers, now + 1_000).checkDue())
        assertEquals(40, resolver.calls.size)
    }

    @Test fun eachGithubCheckUsesItsOwnStartTime() = runTest {
        val store = FakeSourceStore()
        var now = SOURCE_CHECK_INTERVAL_MS
        val started = now
        val first = githubSource("b20000000001")
        val second = githubSource("b20000000002")
        seed(store, first to null, second to null)
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ ->
            now += 2_000
            ResolveOutcome.NotModified
        }
        val checker = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { now })
        assertEquals(2, checker.checkDue())
        // The budget records each request when it starts...
        assertEquals(listOf(started, started + 2_000), store.githubBudget.requestTimes)
        // ...and freshness counts from when each check finished.
        val states = store.states.first()
        assertEquals(started + 2_000, states.getValue(first.id).lastCheckMs)
        assertEquals(started + 4_000, states.getValue(second.id).lastCheckMs)
    }

    @Test fun forcedCheckCooldownCountsFromCompletion() = runTest {
        val store = FakeSourceStore()
        var now = SOURCE_CHECK_INTERVAL_MS
        val source = githubSource("b20000000003")
        seed(store, source to null)
        var calls = 0
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> calls++; ResolveOutcome.NotModified }
        val checker = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { now })
        assertEquals(SourceCheckResult.CHECKED, checker.checkOneNow(source.id, FORCED_CHECK_COOLDOWN_MS))
        now += 1_000
        assertEquals(SourceCheckResult.FRESH, checker.checkOneNow(source.id, FORCED_CHECK_COOLDOWN_MS))
        assertEquals(1, calls)
        now += FORCED_CHECK_COOLDOWN_MS
        assertEquals(SourceCheckResult.CHECKED, checker.checkOneNow(source.id, FORCED_CHECK_COOLDOWN_MS))
        assertEquals(2, calls)
    }

    @Test fun queuedForcedCheckSeesTheCheckItWaitedFor() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val source = githubSource("b20000000005")
        seed(store, source to null)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ -> calls++; gate.await(); ResolveOutcome.NotModified }
        val checker = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { now })
        val first = async { checker.checkOneNow(source.id, FORCED_CHECK_COOLDOWN_MS) }
        testScheduler.runCurrent()
        // The second request queues on the check lock while the first is in flight.
        val second = async { checker.checkOneNow(source.id, FORCED_CHECK_COOLDOWN_MS) }
        testScheduler.runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit)
        assertEquals(SourceCheckResult.CHECKED, first.await())
        assertEquals(SourceCheckResult.FRESH, second.await())
        assertEquals(1, calls)
    }

    @Test fun removedAfterStoredWriteStillCounts() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("b20000000006")
        seed(store, source to null)
        store.afterPut = { store.remove(source.id) }
        val checker = SourceCheck(
            mapOf(SourceKind.GITHUB to FakeResolver(SourceKind.GITHUB)), store, clock = { SOURCE_CHECK_INTERVAL_MS },
        )
        assertEquals(SourceCheckResult.CHECKED, checker.checkOneNow(source.id, 0L))
    }

    @Test fun cancelledBatchStartsNoNewRequest() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS + 1L
        val a = AppSource("c00000000001", SourceKind.DIRECT_URL, "https://example.com/a.apk", addedAtMs = 0L)
        val b = AppSource("c00000000002", SourceKind.DIRECT_URL, "https://example.com/b.apk", addedAtMs = 0L)
        seed(store, a to null, b to null)
        val gate = CompletableDeferred<Unit>()
        val resolver = FakeResolver(SourceKind.DIRECT_URL) { _, _ -> gate.await(); ResolveOutcome.NotModified }
        val checker = SourceCheck(mapOf(SourceKind.DIRECT_URL to resolver), store, clock = { now })
        val job = launch { checker.checkDue() }
        testScheduler.runCurrent()
        job.cancel()
        gate.complete(Unit)
        job.join()
        // The request already sent finished; the second source was never asked.
        assertEquals(1, resolver.calls.size)
        // The lock is free again for the next caller.
        assertEquals(SourceCheckResult.CHECKED, checker.checkOneNow(b.id, 0L))
    }

    @Test fun cancelledCallerStillRecordsRateLimit() = runTest {
        val store = FakeSourceStore()
        val now = SOURCE_CHECK_INTERVAL_MS
        val source = githubSource("b20000000007")
        seed(store, source to null)
        val gate = CompletableDeferred<Unit>()
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ ->
            gate.await()
            ResolveOutcome.Failed(ResolveError.RATE_LIMITED)
        }
        val checker = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { now })
        val job = launch { checker.checkOneNow(source.id, 0L) }
        testScheduler.runCurrent()
        job.cancel()
        gate.complete(Unit)
        job.join()
        assertEquals(now + 60 * 60_000L, store.githubBudget.blockedUntilMs)
    }

    @Test fun removedDuringCheckIsSkipped() = runTest {
        val store = FakeSourceStore()
        val source = githubSource("b20000000004")
        seed(store, source to null)
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ ->
            store.remove(source.id)
            ResolveOutcome.NotModified
        }
        val checker = SourceCheck(mapOf(SourceKind.GITHUB to resolver), store, clock = { SOURCE_CHECK_INTERVAL_MS })
        assertEquals(SourceCheckResult.SKIPPED, checker.checkOneNow(source.id, 0L))
    }
}
