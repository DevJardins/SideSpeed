package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Sources are rechecked at most once a day; a dead source is not hammered. */
const val SOURCE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

/** Unauthenticated GitHub calls allowed per rolling hour, including 304 responses. */
const val GITHUB_CALLS_PER_HOUR = 40

private const val HOUR_MS = 3_600_000L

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
            if (checkOne(source, states[source.id])) checked++
        }
        checked
    }

    /** Checks one source now, ignoring the 24 h rule but not the GitHub budget. */
    suspend fun checkNow(id: String): Boolean = mutex.withLock {
        val source = store.sources.first().find { it.id == id } ?: return false
        checkOne(source, store.states.first()[id])
    }

    private suspend fun checkOne(source: AppSource, old: SourceState?): Boolean {
        val resolver = resolvers[source.kind] ?: return false
        val now = clock()
        val isGithub = source.kind == SourceKind.GITHUB
        if (isGithub && !reserveGithubCall(now)) return false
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
        val next = when (outcome) {
            is ResolveOutcome.Releases ->
                SourceState(source.id, outcome.etag, now, null, outcome.releases.take(10))
            ResolveOutcome.NotModified ->
                SourceState(source.id, old?.etag, now, null, old?.releases ?: emptyList())
            is ResolveOutcome.Failed ->
                SourceState(source.id, old?.etag, now, outcome.error, old?.releases ?: emptyList())
        }
        store.putState(next)
        return true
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
