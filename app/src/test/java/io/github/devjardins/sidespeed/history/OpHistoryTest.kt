package io.github.devjardins.sidespeed.history

import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.status.CompileState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class FakeOpHistory : OpHistoryStore {
    override val records = MutableStateFlow<List<OpRecord>>(emptyList())
    override suspend fun add(record: OpRecord) { records.value = appendOp(records.value, record) }
    override suspend fun clear(pkg: String?) {
        records.value = if (pkg == null) emptyList() else records.value.filter { it.pkg != pkg }
    }
}

class OpHistoryTest {
    private fun rec(pkg: String = "a.b", at: Long = 1L, result: OpResult = OpResult.OK, kind: OpKind = OpKind.COMPILE) =
        OpRecord(pkg, at, kind, "speed", result, 1000L, CompileState.VERIFIED_ONLY, CompileState.FULL, 2_000L, 1_500L)

    @Test fun encodeDecodeRoundTrip() {
        val list = listOf(
            rec(),
            OpRecord("c.d", 5L, OpKind.RESET, null, OpResult.UNCERTAIN, 0L, null, null, null, null),
        )
        assertEquals(list, decodeOps(encodeOps(list)))
    }

    @Test fun decodeSkipsBadLines() {
        val good = encodeOps(listOf(rec()))
        val raw = listOf(
            good,
            "garbage",
            good.replace("a.b", "not a pkg"),
            good.replace("|speed|", "|rm -rf|"),
            good.replace("COMPILE", "UNINSTALL"),
            good.replaceFirst("1|", "2|"),
        ).joinToString("\n")
        assertEquals(1, decodeOps(raw).size)
    }

    @Test fun freeDeltaIsAfterMinusBeforeOrNull() {
        assertEquals(-500L, rec().freeDelta)
        assertNull(rec().copy(freeAfter = null).freeDelta)
        assertNull(rec().copy(freeBefore = null).freeDelta)
    }

    @Test fun appendKeepsNewestFirstAndCaps() {
        var h = emptyList<OpRecord>()
        repeat(15) { h = appendOp(h, rec(at = it.toLong()), perApp = 10, total = 300) }
        assertEquals(10, h.size)
        assertEquals(14L, h.first().atMs)
        repeat(5) { h = appendOp(h, rec(pkg = "x.y", at = 100L + it), perApp = 10, total = 12) }
        assertEquals(12, h.size)
        assertEquals("x.y", h.first().pkg)
    }

    @Test fun resultFromFinished() {
        assertEquals(OpResult.OK, opResult(CompileEvent.Finished(true, false)))
        assertEquals(OpResult.FAILED, opResult(CompileEvent.Finished(false, true)))
        assertEquals(OpResult.UNCERTAIN, opResult(CompileEvent.Finished(false, false, CompileOutcome.ConnectionLost)))
        assertEquals(OpResult.UNCERTAIN, opResult(CompileEvent.Finished(false, false, CompileOutcome.Error("x"))))
        assertEquals(OpResult.UNCERTAIN, opResult(null))
    }

    @Test fun lastCompilesPicksNewestSuccessfulCompile() {
        val h = listOf(
            rec(at = 3L, result = OpResult.FAILED),
            rec(at = 2L),
            rec(at = 9L, kind = OpKind.RESET),
            rec(at = 1L),
        )
        assertEquals(2L, lastCompiles(h).getValue("a.b").atMs)
    }

    @Test fun recorderReadsStateBeforeAndAfter() = runTest {
        val store = FakeOpHistory()
        val states = ArrayDeque(listOf(CompileState.VERIFIED_ONLY, CompileState.FULL))
        val frees = ArrayDeque(listOf(3_000L, 2_600L))
        var now = 100L
        val recorder = OpRecorder(store, { states.removeFirst() }, { frees.removeFirst() }, { now.also { now += 50 } })
        val events = recorder.wrap(
            "a.b", OpKind.COMPILE, "speed",
            flowOf(CompileEvent.Attempt("pm compile"), CompileEvent.Finished(true, false)),
        ).toList()
        assertEquals(2, events.size)
        val r = store.records.value.single()
        assertEquals(OpResult.OK, r.result)
        assertEquals(CompileState.VERIFIED_ONLY, r.before)
        assertEquals(CompileState.FULL, r.after)
        assertEquals(-400L, r.freeDelta)
        assertEquals(50L, r.elapsedMs)
    }

    @Test fun successDoesNotEarnAStateWithoutTheReRead() = runTest {
        val store = FakeOpHistory()
        // The re-read fails after a "Success": the record keeps no state instead of assuming Full.
        var calls = 0
        val recorder = OpRecorder(store, { if (calls++ == 0) CompileState.VERIFIED_ONLY else throw IOException() }, { null })
        recorder.wrap("a.b", OpKind.COMPILE, "speed", flowOf(CompileEvent.Finished(true, false))).toList()
        val r = store.records.value.single()
        assertEquals(OpResult.OK, r.result)
        assertNull(r.after)
        assertNull(r.freeDelta)
    }

    @Test fun connectionLostIsUncertain() = runTest {
        val store = FakeOpHistory()
        val recorder = OpRecorder(store, { CompileState.UNKNOWN }, { 1L })
        recorder.wrap(
            "a.b", OpKind.COMPILE, "speed",
            flowOf(CompileEvent.Finished(false, false, CompileOutcome.ConnectionLost)),
        ).toList()
        assertEquals(OpResult.UNCERTAIN, store.records.value.single().result)
    }

    @Test fun thrownErrorIsRecordedUncertainAndRethrown() = runTest {
        val store = FakeOpHistory()
        val recorder = OpRecorder(store, { CompileState.UNKNOWN }, { 1L })
        try {
            recorder.wrap("a.b", OpKind.RESET, null, flow<CompileEvent> { throw IOException("gone") }).toList()
            fail("expected the error")
        } catch (_: IOException) {
        }
        val r = store.records.value.single()
        assertEquals(OpResult.UNCERTAIN, r.result)
        assertEquals(OpKind.RESET, r.kind)
    }

    @Test fun storeFailureNeverFailsTheRun() = runTest {
        val broken = object : OpHistoryStore {
            override val records = MutableStateFlow<List<OpRecord>>(emptyList())
            override suspend fun add(record: OpRecord) = throw IOException("disk")
            override suspend fun clear(pkg: String?) = Unit
        }
        val events = OpRecorder(broken, { CompileState.FULL }, { 1L })
            .wrap("a.b", OpKind.COMPILE, "speed", flowOf(CompileEvent.Finished(true, false))).toList()
        assertTrue(events.single() is CompileEvent.Finished)
    }
}
