package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_freed
import io.github.devjardins.sidespeed.companion.resources.tv_page_busy
import io.github.devjardins.sidespeed.companion.resources.tv_page_cant_reach
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.companion.tv.FakeTvSession
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvUnreachable
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class TvRemoteControllerTest {
    private fun statusRow(api: String? = "1"): String = buildString {
        append(
            "Row: 0 v=1, state=idle, pkg=, label=, mode=, started_ms=0, queue=0, " +
                "last_pkg=, last_label=, last_result=, last_ms=0, self=pending, version=1.0",
        )
        if (api != null) append(", api=$api")
    }

    private fun checkupHead(state: String = "all_good") =
        "Row: 0 v=1, kind=head, state=$state, checked_ms=1731000000000, incomplete=0, " +
            "id=, severity=, fix=, safe_for_all=, free_bytes=, total_bytes=, count=, labels=, more="

    private fun checkupStorageItem() =
        "Row: 1 v=1, kind=item, state=, checked_ms=, incomplete=, id=storage_low, severity=needs_action, " +
            "fix=clean_up, safe_for_all=1, free_bytes=1200000000, total_bytes=8000000000, count=, labels=, more="

    private fun healthRow() =
        "Row: 0 v=1, kind=head, free_bytes=1200000000, total_bytes=8000000000, " +
            "avail_mem=900000000, total_mem=4000000000, name=Living%20Room, manufacturer=Amazon, " +
            "model=Fire%20TV%20Cube, android=14, sdk=34, helper=up, " +
            "recovery_on=1, recovery_last=started_again, recovery_refresh_failed=0, " +
            "state=, checked_ms=, incomplete=, id=, severity=, fix=, safe_for_all=, count=, labels=, more="

    private fun jobsRow(action: String, running: Boolean, code: String = "", bytes: String = "") =
        "Row: 0 v=1, kind=item, topic=checkup, action=$action, state=${if (running) "running" else "done"}, " +
            "code=$code, bytes=$bytes, count=, started_ms=100, finished_ms="

    private fun fullFake(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow(),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
        ) + extra,
    )

    private fun okJob() = "Bundle[{ok=true, job=checkup, req_seq=0}]"

    @Test fun oldTvShowsUpdateLine() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTvSession(mapOf(TvCommands.STATUS_QUERY to statusRow(api = null)))
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_needs_update), state.error)
        assertEquals(0, state.api)
        assertFalse(TvCommands.QUERY_CHECKUP in fake.sent)
        assertFalse(TvCommands.QUERY_HEALTH in fake.sent)
    }

    @Test fun unknownMethodMapsToNeedsUpdate() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to "Bundle[{ok=false, error=unknown_method}]"))
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        assertEquals(UiText.Res(Res.string.tv_page_needs_update), ctrl.state.value!!.error)
    }

    @Test fun busyShowsAlreadyRunning() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to "Bundle[{ok=false, error=busy}]"))
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_busy), state.notices["clean_up"])
        assertTrue("clean_up" !in state.running)
    }

    @Test fun fixPollsJobsUntilDone() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("clean_up", running = true), jobsRow("clean_up", running = false, code = "freed", bytes = "1200000000")),
        )
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        assertEquals(setOf("clean_up"), ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(setOf("clean_up"), ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertTrue("clean_up" !in state.running)
        val expected = UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(1_200_000_000L)))
        assertEquals(expected, state.notices["clean_up"])
        assertEquals("Freed 1.2 GB", state.notices["clean_up"]!!.english())
        // The done job re-reads both topics.
        assertTrue(fake.sent.count { it == TvCommands.QUERY_CHECKUP } >= 2)
        assertTrue(fake.sent.count { it == TvCommands.QUERY_HEALTH } >= 2)
    }

    @Test fun lostJobReadsRestarted() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("clean_up", running = true), ""),
        )
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_restarted), state.notices["clean_up"])
        assertTrue("clean_up" !in state.running)
    }

    @Test fun hideClosesSession() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake()
        var closed = false
        fake.onClose = { closed = true }
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.hide()
        runCurrent()
        assertTrue(closed)
        assertNull(ctrl.state.value)
    }

    @Test fun loadingRetriesThenStops() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTvSession(
            mapOf(
                TvCommands.STATUS_QUERY to statusRow(),
                TvCommands.QUERY_CHECKUP to checkupHead("loading"),
                TvCommands.QUERY_HEALTH to healthRow(),
            ),
        )
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(1, fake.sent.count { it == TvCommands.QUERY_CHECKUP })
        repeat(5) {
            advanceTimeBy(3_000L)
            runCurrent()
        }
        assertEquals(6, fake.sent.count { it == TvCommands.QUERY_CHECKUP })
        assertEquals(RemoteCheckup.Loading, ctrl.state.value!!.checkup)
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(6, fake.sent.count { it == TvCommands.QUERY_CHECKUP })
    }

    @Test fun sessionFailureReopensOnce() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake()
        var opens = 0
        val ctrl = TvRemoteController(
            this,
            open = {
                opens++
                if (opens == 1) throw TvUnreachable(null)
                fake
            },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(2, opens)
        assertNull(ctrl.state.value!!.error)
        assertEquals(1, (ctrl.state.value!!.checkup as RemoteCheckup.Findings).items.size)
    }

    @Test fun doubleSessionFailureShowsCantReach() = runTest(UnconfinedTestDispatcher()) {
        val ctrl = TvRemoteController(
            this,
            open = { throw TvUnreachable(null) },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(UiText.Res(Res.string.tv_page_cant_reach), ctrl.state.value!!.error)
    }

    @Test fun untrustedTvShowsCantReach() = runTest(UnconfinedTestDispatcher()) {
        val ctrl = TvRemoteController(
            this,
            open = { null },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(UiText.Res(Res.string.tv_page_cant_reach), ctrl.state.value!!.error)
    }

    @Test fun phaseOneTvRetainsCheckupAndHealth() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake()
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val state = ctrl.state.value!!
        assertNull(state.error)
        assertEquals(1, state.api)
        assertTrue(state.checkup is RemoteCheckup.Findings)
        assertTrue(state.health != null)
        assertFalse(TvCommands.QUERY_SPACE in fake.sent)
        assertFalse(TvCommands.QUERY_ANIMATIONS in fake.sent)
        assertFalse(TvCommands.QUERY_HOME in fake.sent)
        assertFalse(TvCommands.QUERY_EXTRAS in fake.sent)
        assertFalse(TvCommands.QUERY_RECOVERY in fake.sent)
    }

    @Test fun coldHealthRetriesBeforeCantReach() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTvSession(
            mapOf(
                TvCommands.STATUS_QUERY to statusRow(),
                TvCommands.QUERY_CHECKUP to checkupHead(),
                TvCommands.QUERY_HEALTH to "No result found.",
            ),
        )
        val ctrl = TvRemoteController(this, open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(1, fake.sent.count { it == TvCommands.QUERY_HEALTH })
        assertEquals(null, ctrl.state.value!!.error)
        repeat(5) {
            advanceTimeBy(3_000L)
            runCurrent()
        }
        assertEquals(6, fake.sent.count { it == TvCommands.QUERY_HEALTH })
        assertTrue(ctrl.state.value!!.error != null)
    }
}
