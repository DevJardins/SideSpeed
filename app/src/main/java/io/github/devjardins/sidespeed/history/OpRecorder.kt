package io.github.devjardins.sidespeed.history

import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.status.CompileState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A state read that takes longer than this is recorded as unknown and does not hold up the run. */
const val STATE_READ_TIMEOUT_MS = 10_000L

/**
 * Wraps a compile or reset so it lands in [OpHistoryStore]: Android's compile state and `/data`
 * free space are read before and after, and the result comes from the run's own Finished event.
 * The state after comes from re-reading Android's records, never from "Success".
 *
 * The wrapped flow completes as soon as the run does. The "after" read and the store write run
 * in [scope], so a slow read cannot delay the compile or reset. A read that exceeds
 * [STATE_READ_TIMEOUT_MS] is unknown. Recording never changes or fails the run: read and store
 * errors leave a null field or no record.
 */
class OpRecorder(
    private val store: OpHistoryStore,
    private val readState: suspend (String) -> CompileState,
    private val freeBytes: () -> Long?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope,
) {
    /** [source] with recording around it. Emits exactly what [source] emits. */
    fun wrap(pkg: String, kind: OpKind, mode: String?, source: Flow<CompileEvent>): Flow<CompileEvent> = flow {
        val freeBefore = free()
        val before = state(pkg)
        val start = clock()
        var finished: CompileEvent.Finished? = null
        try {
            source.collect { e ->
                if (e is CompileEvent.Finished) finished = e
                emit(e)
            }
        } catch (e: CancellationException) {
            // The helper may still finish the op, so a missing Finished is UNCERTAIN.
            scheduleSave(pkg, kind, mode, finished, start, before, freeBefore)
            throw e
        } catch (e: Exception) {
            // Lost track mid-run, or the collector failed after a Finished event. Keep that event.
            scheduleSave(pkg, kind, mode, finished, start, before, freeBefore)
            throw e
        }
        scheduleSave(pkg, kind, mode, finished, start, before, freeBefore)
    }

    private fun scheduleSave(
        pkg: String,
        kind: OpKind,
        mode: String?,
        finished: CompileEvent.Finished?,
        start: Long,
        before: CompileState?,
        freeBefore: Long?,
    ) {
        scope.launch { save(pkg, kind, mode, finished, start, before, freeBefore) }
    }

    private suspend fun save(
        pkg: String,
        kind: OpKind,
        mode: String?,
        finished: CompileEvent.Finished?,
        start: Long,
        before: CompileState?,
        freeBefore: Long?,
    ) {
        val elapsed = (clock() - start).coerceAtLeast(0)
        val after = state(pkg)
        val freeAfter = free()
        try {
            store.add(
                OpRecord(
                    pkg, start, kind, mode, recordedResult(kind, mode, finished, after),
                    elapsed, before, after, freeBefore, freeAfter,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun state(pkg: String): CompileState? = try {
        // withTimeoutOrNull swallows the timeout. A real cancellation still leaves this function.
        withTimeoutOrNull(STATE_READ_TIMEOUT_MS) { readState(pkg) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun free(): Long? = try {
        freeBytes()
    } catch (_: Exception) {
        null
    }
}
