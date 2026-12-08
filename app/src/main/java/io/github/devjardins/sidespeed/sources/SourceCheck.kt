package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Sources are rechecked at most once a day; a dead source is not hammered. */
const val SOURCE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

/** Counted GitHub calls allowed per rolling hour (ETag 304s don't count). */
const val GITHUB_CALLS_PER_HOUR = 40

private const val HOUR_MS = 3_600_000L

/**
 * Runs due source checks, oldest first. Serialised with a [Mutex], so no two
 * checks ever run at once. GitHub calls are capped at [GITHUB_CALLS_PER_HOUR]
 * counted outcomes per rolling hour; other kinds have no budget.
 */
class SourceCheck(
    private val resolvers: Map<SourceKind, SourceResolver>,
    private val store: SourceStore,
    private val clock: () -> Long,
) {
    private val mutex = Mutex()
    private val githubCallTimes = mutableListOf<Long>()
    private var githubBlockedUntilMs = 0L

    /** Checks every source whose last check is at least 24 h old, oldest first. */
    suspend fun checkDue(): Int = mutex.withLock {
        val now = clock()
        val states = store.states.first()
        val due = store.sources.first()
            .filter { (states[it.id]?.lastCheckMs ?: 0L) <= now - SOURCE_CHECK_INTERVAL_MS }
            .sortedBy { states[it.id]?.lastCheckMs ?: 0L }
        var checked = 0
        for (source in due) {
            if (checkOne(source, states[source.id], now)) checked++
        }
        checked
    }

    /** Checks one source now, ignoring the 24 h rule but not the GitHub budget. */
    suspend fun checkNow(id: String): Boolean = mutex.withLock {
        val now = clock()
        val source = store.sources.first().find { it.id == id } ?: return false
        checkOne(source, store.states.first()[id], now)
    }

    private suspend fun checkOne(source: AppSource, old: SourceState?, now: Long): Boolean {
        val resolver = resolvers[source.kind] ?: return false
        if (source.kind == SourceKind.GITHUB && !takeGithubSlot(now)) return false
        val outcome = try {
            resolver.resolve(source, old?.etag)
        } catch (_: Exception) {
            ResolveOutcome.Failed(ResolveError.NETWORK)
        }
        if (source.kind == SourceKind.GITHUB) spendGithubSlot(outcome, now)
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

    private fun takeGithubSlot(now: Long): Boolean {
        if (now < githubBlockedUntilMs) return false
        githubCallTimes.removeAll { it <= now - HOUR_MS }
        if (githubCallTimes.size >= GITHUB_CALLS_PER_HOUR) return false
        return true
    }

    private fun spendGithubSlot(outcome: ResolveOutcome, now: Long) {
        if (outcome is ResolveOutcome.NotModified) return
        githubCallTimes += now
        if (outcome is ResolveOutcome.Failed && outcome.error == ResolveError.RATE_LIMITED) {
            githubBlockedUntilMs = now + HOUR_MS
        }
    }
}
