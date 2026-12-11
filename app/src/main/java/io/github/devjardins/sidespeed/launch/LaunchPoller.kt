package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.status.DexoptParser
import io.github.devjardins.sidespeed.tools.ToolResult
import io.github.devjardins.sidespeed.tools.ToolsCommands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** Minutes between background polls while the helper runs. */
private const val POLL_MS = 15 * 60_000L

/**
 * Reads validated launch tuples through the helper and tags the cold ones with
 * the app's current compile filter and installed version. Warm launches are
 * dropped (never used for verdicts). When the helper is down the app reads the
 * log itself through [appLog] (only when permitted: granted and not stopped); when the helper is up the app reader is never used.
 * No app is ever opened: this only reads the log buffer.
 */
class LaunchPoller(
    private val tools: ToolsCommands,
    private val store: LaunchStore,
    private val dexoptDump: suspend () -> List<String>?,
    private val versionOf: (String) -> Long?,
    private val now: () -> Long,
    private val reading: LaunchReadingStore,
    private val appLog: AppLogReader? = null,
    /** True when the poller may ask the helper to grant READ_LOGS. */
    private val canGrant: suspend () -> Boolean = { false },
    private val hasReadLogs: () -> Boolean = { false },
) {
    /** The loop and a pre-compile poll can overlap; one at a time keeps each launch stored once. */
    private val mutex = Mutex()

    /** One poll; returns the samples added. While reading is off it stores nothing and returns 0. */
    suspend fun pollOnce(): Int = mutex.withLock { pollLocked() }

    /**
     * Stores validated tuples pushed from the Companion through the same locked,
     * filtered and tagged path as a poll. While reading is off it stores nothing.
     */
    suspend fun addExternal(tuples: List<LaunchTuple>): Int = mutex.withLock {
        if (reading.readingOff.first()) return@withLock 0
        processTuples(tuples, store.lastReadMs.first())
    }

    private suspend fun pollLocked(): Int {
        if (reading.readingOff.first()) {
            retryPendingRevoke()
            return 0
        }
        val lastRead = store.lastReadMs.first()
        val helperUp: Boolean
        val stored = when (val result = tools.launchLog(lastRead / 1000)) {
            is ToolResult.Ok -> {
                helperUp = true
                processTuples(result.value, lastRead)
            }
            is ToolResult.HelperDown -> {
                helperUp = false
                val tuples = appLog?.read(lastRead / 1000) ?: return 0
                processTuples(tuples, lastRead)
            }
            else -> return 0
        }
        // Keep the backup path ready for the next helper outage: one grant attempt per
        // poll while ungranted, stopping once granted (pm grants are sticky).
        if (helperUp && !hasReadLogs() && canGrant()) tools.grantReadLogs()
        return stored
    }

    /**
     * Retries a revoke the stop row could not deliver while the helper was down. Clears
     * on success or refusal (nothing left to try); a down or failed helper keeps it pending.
     */
    private suspend fun retryPendingRevoke() {
        if (!reading.pendingLogRevoke.first()) return
        when (tools.revokeReadLogs()) {
            is ToolResult.Ok, is ToolResult.Refused -> reading.setPendingLogRevoke(false)
            else -> {}
        }
    }

    private suspend fun processTuples(tuples: List<LaunchTuple>, lastRead: Long): Int {
        val nowMs = now()
        // A tuple dated after now comes from a clock jump, not a launch: reading
        // it would pin lastReadMs ahead and hide real lines, so it is ignored.
        val fresh = tuples.filter { it.cold && it.epochMs > lastRead && it.epochMs <= nowMs }
        val dump = if (fresh.isEmpty()) null else dexoptDump()
        val new = fresh.mapNotNull { t ->
            val version = versionOf(t.pkg) ?: return@mapNotNull null
            val filter = dump?.let { DexoptParser.parse(it, t.pkg).filter } ?: return@mapNotNull null
            LaunchSample(t.pkg, version, filter, t.epochMs, t.ms)
        }
        // Like `fresh` above, the watermark never advances over a tuple dated after
        // now: it comes from a clock jump, not a launch, and pinning lastReadMs ahead
        // would hide every real line until the clock catches up.
        val readUpTo = maxOf(lastRead, tuples.filter { it.epochMs <= nowMs }.maxOfOrNull { it.epochMs } ?: lastRead)
        if (new.isNotEmpty() || readUpTo != lastRead) store.add(new, readUpTo)
        return new.size
    }

    /** Polls now and every 15 minutes until cancelled; a failed poll never kills the loop. */
    fun run(scope: CoroutineScope): Job = scope.launch {
        while (true) {
            try {
                pollOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            delay(POLL_MS)
        }
    }
}
