package io.github.devjardins.sidespeed.history

import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.status.CompileState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Wraps a compile or reset so it lands in [OpHistoryStore]: Android's compile state and `/data`
 * free space are read before and after, and the result comes from the run's own Finished event.
 * The state after comes from re-reading Android's records, never from "Success".
 *
 * Recording never changes or fails the run: read and store errors leave a null field or no record.
 */
class OpRecorder(
    private val store: OpHistoryStore,
    private val readState: suspend (String) -> CompileState,
    private val freeBytes: () -> Long?,
    private val clock: () -> Long = System::currentTimeMillis,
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
            throw e
        } catch (e: Exception) {
            // Lost track mid-run: record it as uncertain, then let the caller handle the error.
            save(pkg, kind, mode, null, start, before, freeBefore)
            throw e
        }
        save(pkg, kind, mode, finished, start, before, freeBefore)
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
            store.add(OpRecord(pkg, start, kind, mode, opResult(finished), elapsed, before, after, freeBefore, freeAfter))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun state(pkg: String): CompileState? = try {
        readState(pkg)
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
