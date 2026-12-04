package io.github.devjardins.sidespeed.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteJobsTest {
    @Test fun startRejectsSecondInSameTopic() = runTest {
        val gate = CompletableDeferred<Unit>()
        var now = 1_000L
        val jobs = RemoteJobs(backgroundScope, clock = { now })

        val first = jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.FIX_CLEAN_UP) {
            gate.await()
            JobSlot(
                topic = RemoteWire.TOPIC_CHECKUP,
                action = RemoteWire.FIX_CLEAN_UP,
                running = false,
                code = RemoteWire.CODE_FREED,
                bytes = 500L,
                startedMs = 1_000L,
                finishedMs = now,
            )
        }
        assertTrue(first)
        assertFalse(
            jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_REFRESH) {
                JobSlot(
                    topic = RemoteWire.TOPIC_CHECKUP,
                    action = RemoteWire.ACTION_REFRESH,
                    running = false,
                    code = RemoteWire.CODE_OK,
                    startedMs = now,
                    finishedMs = now,
                )
            },
        )

        now = 2_000L
        gate.complete(Unit)
        runCurrent()

        val done = jobs.snapshot().single()
        assertFalse(done.running)
        assertEquals(RemoteWire.CODE_FREED, done.code)
        assertEquals(500L, done.bytes)
        assertEquals(1_000L, done.startedMs)
        assertEquals(2_000L, done.finishedMs)
    }

    @Test fun finishedSlotDroppedAfterTenMinutes() = runTest {
        var now = 10_000L
        val jobs = RemoteJobs(backgroundScope, clock = { now })

        assertTrue(
            jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_REFRESH) {
                now = 12_000L
                JobSlot(
                    topic = RemoteWire.TOPIC_CHECKUP,
                    action = RemoteWire.ACTION_REFRESH,
                    running = false,
                    code = RemoteWire.CODE_OK,
                    startedMs = 10_000L,
                    finishedMs = 12_000L,
                )
            },
        )
        runCurrent()

        assertEquals(1, jobs.snapshot().size)

        now = 12_000L + 9 * 60_000L
        assertEquals(1, jobs.snapshot().size)

        now = 12_000L + 10 * 60_000L
        assertTrue(jobs.snapshot().isEmpty())
    }

    @Test fun anyRunningTracksJobs() = runTest {
        val gate = CompletableDeferred<Unit>()
        val jobs = RemoteJobs(backgroundScope, clock = { 1_000L })

        assertFalse(jobs.anyRunning.value)
        assertTrue(
            jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.FIX_RESTORE_APP) {
                gate.await()
                JobSlot(
                    topic = RemoteWire.TOPIC_CHECKUP,
                    action = RemoteWire.FIX_RESTORE_APP,
                    running = false,
                    code = RemoteWire.CODE_RESTORED,
                    startedMs = 1_000L,
                    finishedMs = 2_000L,
                )
            },
        )
        assertTrue(jobs.anyRunning.value)

        gate.complete(Unit)
        runCurrent()
        assertFalse(jobs.anyRunning.value)
    }
}
