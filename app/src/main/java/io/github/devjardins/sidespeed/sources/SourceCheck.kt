package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Sources are rechecked at most once a day; a dead source is not hammered. */
const val SOURCE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

/** Unauthenticated GitHub calls allowed per rolling hour, including 304 responses. */
const val GITHUB_CALLS_PER_HOUR = 40

private const val HOUR_MS = 3_600_000L

/** What one forced check did. */
enum class SourceCheckResult {
    /** A check ran and its result was stored. */
    CHECKED,
    /** The last completed check is newer than the asked minimum age: nothing ran. */
    FRESH,
    /** Nothing was stored: unknown or removed source, no resolver, or a spent GitHub budget. */
    SKIPPED,
}

/**
 * Runs due source checks, oldest first. Serialised with a [Mutex], so no two
 * checks ever run at once. GitHub calls are capped at [GITHUB_CALLS_PER_HOUR]
 * attempts per rolling hour. The budget persists across restarts.
 */
class SourceCheck(
    private val resolvers: Map<SourceKind, SourceResolver>,
    private val store: SourceStore,
    private val clock: () -> Long,
) {
    private val mutex = Mutex()

    /** Checks every source whose last check is at least 24 h old, oldest first. */
    suspend fun checkDue(): Int = mutex.withLock {
        val now = clock()
        val states = store.states.first()
        val due = store.sources.first()
            .filter { (states[it.id]?.lastCheckMs ?: 0L) <= now - SOURCE_CHECK_INTERVAL_MS }
            .sortedBy { states[it.id]?.lastCheckMs ?: 0L }
        var checked = 0
        for (source in due) {
            currentCoroutineContext().ensureActive()
            if (checkOne(source, states[source.id])) checked++
        }
        checked
    }

    /** Checks one source now, ignoring the 24 h rule but not the GitHub budget. */
    suspend fun checkNow(id: String): Boolean = checkOneNow(id, minAgeMs = 0L) == SourceCheckResult.CHECKED

    /**
     * Checks one source now unless its last completed check is younger than
     * [minAgeMs]. Freshness is judged under the same lock that runs checks, so
     * a request queued behind a check of the same source sees its result.
     */
    suspend fun checkOneNow(id: String, minAgeMs: Long): SourceCheckResult = mutex.withLock {
        val source = store.sources.first().find { it.id == id } ?: return SourceCheckResult.SKIPPED
        val old = store.states.first()[id]
        val last = old?.lastCheckMs ?: 0L
        if (minAgeMs > 0L && last > 0L && clock() - last < minAgeMs) return SourceCheckResult.FRESH
        // The store drops results for a source removed while it was being checked.
        if (checkOne(source, old)) SourceCheckResult.CHECKED else SourceCheckResult.SKIPPED
    }

    /** True only when a result was stored for [source]. */
    private suspend fun checkOne(source: AppSource, old: SourceState?): Boolean {
        val resolver = resolvers[source.kind] ?: return false
        // A cancelled caller never starts a new request; only one already sent finishes.
        currentCoroutineContext().ensureActive()
        val now = clock()
        val isGithub = source.kind == SourceKind.GITHUB
        if (isGithub && !reserveGithubCall(now)) return false
        // Once a request is out, finish it even if the caller is cancelled, so a
        // rate-limit answer still sets the shared GitHub back-off.
        return withContext(NonCancellable) { resolveAndStore(resolver, source, old, isGithub) }
    }

    private suspend fun resolveAndStore(
        resolver: SourceResolver,
        source: AppSource,
        old: SourceState?,
        isGithub: Boolean,
    ): Boolean {
        val outcome = try {
            resolver.resolve(source, old?.etag)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ResolveOutcome.Failed(ResolveError.NETWORK)
        }
        if (isGithub && outcome is ResolveOutcome.Failed && outcome.error == ResolveError.RATE_LIMITED) {
            val blockedUntil = clock() + HOUR_MS
            store.updateGithubBudget { it.copy(blockedUntilMs = maxOf(it.blockedUntilMs, blockedUntil)) }
        }
        val done = clock() // Freshness counts from when the check finished.
        val next = when (outcome) {
            is ResolveOutcome.Releases ->
                SourceState(source.id, outcome.etag, done, null, outcome.releases.take(10))
            ResolveOutcome.NotModified ->
                SourceState(source.id, old?.etag, done, null, old?.releases ?: emptyList())
            is ResolveOutcome.Failed ->
                SourceState(source.id, old?.etag, done, outcome.error, old?.releases ?: emptyList())
        }
        return store.putState(next)
    }

    private suspend fun reserveGithubCall(now: Long): Boolean {
        var reserved = false
        store.updateGithubBudget { budget ->
            val recent = budget.requestTimes.filter { it > now - HOUR_MS }
            val blockedUntil = budget.blockedUntilMs.takeIf { it > now } ?: 0L
            reserved = blockedUntil == 0L && recent.size < GITHUB_CALLS_PER_HOUR
            GithubBudget(if (reserved) recent + now else recent, blockedUntil)
        }
        return reserved
    }
}
