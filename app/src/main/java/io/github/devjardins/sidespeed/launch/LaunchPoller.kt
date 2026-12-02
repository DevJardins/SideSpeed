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
 * dropped (never used for verdicts); a down helper skips quietly. No app is
 * ever opened: this only reads the log buffer.
 */
class LaunchPoller(
    private val tools: ToolsCommands,
    private val store: LaunchStore,
    private val dexoptDump: suspend () -> List<String>?,
    private val versionOf: (String) -> Long?,
    private val now: () -> Long,
) {
    /** The loop and a pre-compile poll can overlap; one at a time keeps each launch stored once. */
    private val mutex = Mutex()

    /** One poll; returns the samples added. */
    suspend fun pollOnce(): Int = mutex.withLock { pollLocked() }

    private suspend fun pollLocked(): Int {
        val lastRead = store.lastReadMs.first()
        val tuples = when (val result = tools.launchLog(lastRead / 1000)) {
            is ToolResult.Ok -> result.value
            else -> return 0
        }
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
        val readUpTo = maxOf(lastRead, tuples.maxOfOrNull { it.epochMs } ?: lastRead)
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
