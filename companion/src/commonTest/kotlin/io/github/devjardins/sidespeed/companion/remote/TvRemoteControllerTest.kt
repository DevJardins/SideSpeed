package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.adb.AdbConnectionLost
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_freed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_protection_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_busy
import io.github.devjardins.sidespeed.companion.resources.tv_sources_add_refused
import io.github.devjardins.sidespeed.companion.resources.tv_sources_added
import io.github.devjardins.sidespeed.companion.resources.tv_sources_check_none
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_list_bad_file
import io.github.devjardins.sidespeed.companion.resources.tv_sources_link_refused
import io.github.devjardins.sidespeed.companion.resources.tv_page_cant_reach
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_lost_contact
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_grant_failed
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_location_off
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_need_wifi
import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.companion.tv.FakeTvSession
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvSession
import io.github.devjardins.sidespeed.companion.tv.TvUnreachable
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** A TV whose answer to one command waits on a gate, so a test can interleave two sessions. */
private class GatedSession(
    val outputs: Map<String, String>,
    val gateOn: String? = null,
    val gate: CompletableDeferred<Unit>? = null,
) : TvSession {
    override var tlsNegotiated: Boolean = true
    val sent = mutableListOf<String>()
    var closed = false
        private set

    override suspend fun run(command: String): String {
        if (closed) throw AdbConnectionLost("session closed")
        sent += command
        if (command == gateOn) gate?.await()
        return outputs[command] ?: throw AssertionError("Unscripted command sent to TV: $command")
    }

    override fun close() {
        closed = true
    }
}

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

    private fun jobsRow(
        action: String,
        running: Boolean,
        code: String = "",
        bytes: String = "",
        topic: String = "checkup",
        count: String = "",
        failed: String = "",
    ): String {
        var row = "Row: 0 v=1, kind=item, topic=$topic, action=$action, state=${if (running) "running" else "done"}, " +
            "code=$code, bytes=$bytes, count=$count, started_ms=100, finished_ms="
        if (failed.isNotEmpty()) row += ", failed_count=$failed"
        return row
    }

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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertEquals(UiText.Res(Res.string.tv_page_busy), state.notices[key])
        assertTrue(key !in state.running)
    }

    @Test fun fixPollsJobsUntilDone() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("clean_up", running = true), jobsRow("clean_up", running = false, code = "freed", bytes = "1200000000")),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertEquals(setOf(key), ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(setOf(key), ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertTrue(key !in state.running)
        val expected = UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(1_200_000_000L)))
        assertEquals(expected, state.notices[key])
        assertEquals("Freed 1.2 GB", state.notices[key]!!.english())
        // The done job re-reads both topics.
        assertTrue(fake.sent.count { it == TvCommands.QUERY_CHECKUP } >= 2)
        assertTrue(fake.sent.count { it == TvCommands.QUERY_HEALTH } >= 2)
    }

    @Test fun actionChecksTrustAgainAndStopsWhenLost() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        var allowed = true
        var checks = 0
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { checks++; allowed },
            open = { fake },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertNull(ctrl.state.value!!.error)
        // The page's reads share one check while the clock stands still.
        assertEquals(1, checks)
        allowed = false
        ctrl.fix("clean_up")
        runCurrent()
        // An action checks again even inside the read window, and nothing reaches the TV.
        assertEquals(2, checks)
        assertFalse(TvCommands.callCheckupFix("clean_up") in fake.sent)
        assertTrue(fake.closed)
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_cant_reach), state.error)
        assertTrue(state.running.isEmpty())
    }

    @Test fun pollingStopsWhenTrustIsLost() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(listOf(jobsRow("clean_up", running = true)))
        var allowed = true
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { allowed },
            open = { fake },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { testScheduler.currentTime },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        advanceTimeBy(3_001L)
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertEquals(setOf(key), ctrl.state.value!!.running)
        val jobReads = fake.sent.count { it == TvCommands.QUERY_JOBS }
        // The network changes while the job runs: the next poll checks again and stops.
        allowed = false
        advanceTimeBy(3_001L)
        runCurrent()
        assertEquals(jobReads, fake.sent.count { it == TvCommands.QUERY_JOBS })
        assertTrue(fake.closed)
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_cant_reach), state.error)
        assertTrue(state.running.isEmpty())
        // Nothing keeps polling a refused session.
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(jobReads, fake.sent.count { it == TvCommands.QUERY_JOBS })
    }

    @Test fun lostJobReadsRestarted() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("clean_up", running = true), ""),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertEquals(UiText.Res(Res.string.tv_page_restarted), state.notices[key])
        assertTrue(key !in state.running)
    }

    @Test fun pollingStopsAfterRepeatedReadFailures() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.loseConnectionOn = TvCommands.QUERY_JOBS
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertEquals(setOf(key), ctrl.state.value!!.running)
        advanceTimeBy(11 * 3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(UiText.Res(Res.string.tv_page_lost_contact), state.notices[key])
        assertTrue(key !in state.running)
        // Nothing keeps polling a dead session.
        val jobReads = fake.sent.count { it == TvCommands.QUERY_JOBS }
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(jobReads, fake.sent.count { it == TvCommands.QUERY_JOBS })
    }

    @Test fun pollingSurvivesAFewFailedReads() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        val badRow = "Row: 0 v=1, kind=item, topic=, action=clean_up, state=running, code=, bytes=, " +
            "count=, started_ms=100, finished_ms="
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(
                jobsRow("clean_up", running = true),
                badRow,
                jobsRow("clean_up", running = true),
                jobsRow("clean_up", running = false, code = "freed", bytes = "1200000000"),
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        advanceTimeBy(4 * 3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertTrue(key !in state.running)
        val expected = UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(1_200_000_000L)))
        assertEquals(expected, state.notices[key])
    }

    @Test fun hideClosesSession() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake()
        var closed = false
        fake.onClose = { closed = true }
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
            stillAllowed = { true },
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
            stillAllowed = { true },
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
            stillAllowed = { true },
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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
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

    private fun spaceRows(threshold: String = "gb_1") =
        "Row: 0 v=1, kind=head, threshold=$threshold, last_at_ms=1731000000000, " +
            "last_freed=500000000, last_skipped="

    private fun animationsRows(level: String = "faster") =
        "Row: 0 v=1, kind=head, level=$level, has_originals=1, fire_os=0"

    private fun homeOutput(state: String = "ready") =
        "Row: 0 v=1, kind=head, state=$state, " +
            "current=com.example.home/com.example.home.MainActivity, original=, drifted=0, component=, label=\n" +
            "Row: 1 v=1, kind=item, state=, current=, original=, drifted=, " +
            "component=com.example.home/com.example.home.MainActivity, label=My%20Home"

    private fun recoveryRows(enabled: String = "0", notice: String = "") =
        "Row: 0 v=1, kind=head, can_enable=1, enabled=$enabled, pending_revoke=0, fire_os=0, notice=$notice"

    private fun extrasMatchedOutput(variant: String = "abc123"): String =
        "Row: 0 v=1, kind=head, match=matched, folder=google-tv, variant=$variant, variants=$variant, " +
            "header=Apps%20for%20TV, commit=abc1234, suggested=, helper_block=, protection_failed=0, " +
            "recorded=1, current_home_label=, pkg=, label=, row_kind=, selectable=, optional=, " +
            "home_flag=, home_blocked=, failed=\n" +
            "Row: 1 v=1, kind=item, match=, folder=, variant=, variants=, header=, commit=, suggested=, " +
            "helper_block=, protection_failed=, recorded=, current_home_label=, pkg=com.example.one, " +
            "label=First%20App, row_kind=on, selectable=1, optional=0, home_flag=0, home_blocked=0, failed="

    private fun fullFakeApi2(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("2"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
        ) + extra,
    )

    private fun okExtrasJob() = "Bundle[{ok=true, job=extras, req_seq=0}]"

    @Test fun pollMatchesTopicAndAction() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2(mapOf(TvCommands.callCheckupFix("clean_up") to okJob()))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(
                // A same-action slot on another topic, old or new style, never satisfies this poll.
                jobsRow("off", running = true, topic = "extras", failed = "0") + "\n" +
                    jobsRow("clean_up", running = false, code = "freed", bytes = "1200000000"),
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.fix("clean_up")
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_CHECKUP, "clean_up")
        assertTrue(key !in state.running)
        val expected = UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(1_200_000_000L)))
        assertEquals(expected, state.notices[key])
    }

    @Test fun extrasDoneMapsFailedCount() = runTest(UnconfinedTestDispatcher()) {
        val variant = "abc123"
        val off = TvCommands.callExtrasOff(listOf("com.example.one"), variant)
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.queryExtras(null) to extrasMatchedOutput(),
                off to okExtrasJob(),
            ),
        )
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("off", running = false, code = "ok", topic = "extras", count = "3", failed = "1")),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showExtras()
        runCurrent()
        assertEquals(variant, ctrl.state.value!!.extras!!.variant)
        ctrl.extrasTurnOff(listOf("com.example.one"), variant)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_EXTRAS, "off")
        assertTrue(key !in state.running)
        assertEquals("Turned off 3. Failed 1.", state.notices[key]!!.english())
        // The Extras batch re-reads Extras and Home.
        assertTrue(fake.sent.count { it == TvCommands.queryExtras(null) } >= 2)
        assertTrue(fake.sent.count { it == TvCommands.QUERY_HOME } >= 2)
    }

    @Test fun malformedToolDoesNotHideCheckup() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.QUERY_SPACE to
                    "Row: 0 v=1, kind=head, threshold=bogus, last_at_ms=, last_freed=, last_skipped=",
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val state = ctrl.state.value!!
        assertNull(state.error)
        assertTrue(state.checkup is RemoteCheckup.Findings)
        assertTrue(state.health != null)
        assertNull(state.space)
        assertTrue(state.animations != null)
        assertTrue(state.home != null)
        assertTrue(state.recovery != null)
    }

    @Test fun backgroundClosesToolsSession() = runTest(UnconfinedTestDispatcher()) {
        val outputs = mapOf(
            TvCommands.STATUS_QUERY to statusRow("2"),
            TvCommands.QUERY_CHECKUP to checkupHead(),
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
        )
        val opened = mutableListOf<FakeTvSession>()
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { FakeTvSession(outputs).also { opened += it } },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(2, ctrl.state.value!!.api)
        assertTrue(opened.single().sent.contains(TvCommands.QUERY_SPACE))
        ctrl.setForeground(false)
        runCurrent()
        assertTrue(opened.single().closed)
        assertEquals("tv-1", ctrl.state.value!!.tvId)
        ctrl.setForeground(true)
        runCurrent()
        assertEquals(2, opened.size)
        assertTrue(opened[1].sent.contains(TvCommands.QUERY_SPACE))
        assertNull(ctrl.state.value!!.error)
    }

    @Test fun showExtrasOnApiOneSendsNothing() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFake()
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showExtras()
        runCurrent()
        ctrl.refreshExtras()
        runCurrent()
        assertFalse(TvCommands.QUERY_EXTRAS in fake.sent)
    }

    @Test fun invalidatedVariantRefreshesDefault() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.queryExtras(null) to extrasMatchedOutput(),
                TvCommands.queryExtras("zz9") to "",
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showExtras("zz9")
        runCurrent()
        val state = ctrl.state.value!!
        assertNull(state.selectedExtrasVariant)
        assertEquals("abc123", state.extras!!.variant)
        assertFalse(state.extrasLoading)
        assertTrue(TvCommands.queryExtras("zz9") in fake.sent)
        assertTrue(fake.sent.count { it == TvCommands.queryExtras(null) } >= 1)
    }

    @Test fun extrasNotShowingResetsViewWithoutRetrying() = runTest(UnconfinedTestDispatcher()) {
        val variant = "abc123"
        val off = TvCommands.callExtrasOff(listOf("com.example.one"), variant)
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.queryExtras(null) to extrasMatchedOutput(),
                TvCommands.queryExtras(variant) to extrasMatchedOutput(variant),
                off to "Bundle[{ok=false, error=not_showing}]",
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showExtras(variant)
        runCurrent()
        assertEquals(variant, ctrl.state.value!!.selectedExtrasVariant)
        ctrl.extrasTurnOff(listOf("com.example.one"), variant)
        runCurrent()
        val state = ctrl.state.value!!
        assertNull(state.selectedExtrasVariant)
        assertEquals("abc123", state.extras!!.variant)
        assertEquals(1, fake.sent.count { it == off })
    }

    @Test fun recoveryOnMapsFinishOnTvReason() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2(mapOf(TvCommands.CALL_RECOVERY_ON to "Bundle[{ok=true, job=recovery, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(
                jobsRow("on", running = true, topic = "recovery"),
                jobsRow("on", running = false, code = "needs_location_setting", topic = "recovery"),
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.recoveryOn()
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_RECOVERY, "on")
        assertTrue(key !in state.running)
        assertEquals(
            UiText.Res(Res.string.tv_reboot_location_off),
            state.notices[key],
        )
    }

    @Test fun recoveryOffRereadsStateAfterRestart() = runTest(UnconfinedTestDispatcher()) {
        val session1 = FakeTvSession(
            mapOf(
                TvCommands.STATUS_QUERY to statusRow("2"),
                TvCommands.QUERY_CHECKUP to checkupHead(),
                TvCommands.QUERY_HEALTH to healthRow(),
                TvCommands.QUERY_SPACE to spaceRows(),
                TvCommands.QUERY_ANIMATIONS to animationsRows(),
                TvCommands.QUERY_HOME to homeOutput(),
                TvCommands.QUERY_RECOVERY to recoveryRows(enabled = "1"),
                TvCommands.CALL_RECOVERY_OFF to "Bundle[{ok=true, req_seq=2}]",
            ),
        )
        val session2 = FakeTvSession(
            mapOf(
                TvCommands.QUERY_CHECKUP to checkupHead(),
                TvCommands.QUERY_HEALTH to healthRow(),
                TvCommands.QUERY_SPACE to spaceRows(),
                TvCommands.QUERY_ANIMATIONS to animationsRows(),
                TvCommands.QUERY_HOME to homeOutput(),
                TvCommands.QUERY_RECOVERY to recoveryRows(enabled = "0"),
            ),
        )
        var opens = 0
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = {
                opens++
                if (opens == 1) session1 else session2
            },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertTrue(ctrl.state.value!!.recovery!!.enabled)
        session1.loseConnectionOn = TvCommands.QUERY_CHECKUP
        ctrl.recoveryOff()
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(2, opens)
        assertEquals(false, state.recovery!!.enabled)
        val key = remoteJobKey(RemoteWire.TOPIC_RECOVERY, "off")
        assertTrue(key !in state.notices)
        assertFalse(state.notices.values.contains(UiText.Res(Res.string.tv_page_restarted)))
        assertNull(state.error)
        assertTrue(TvCommands.QUERY_RECOVERY in session2.sent)
    }

    @Test fun staleToolReplyDoesNotChangeSelectedTv() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val tv1 = GatedSession(
            mapOf(
                TvCommands.STATUS_QUERY to statusRow("2"),
                TvCommands.QUERY_CHECKUP to checkupHead(),
                TvCommands.QUERY_HEALTH to healthRow(),
                TvCommands.QUERY_SPACE to spaceRows("gb_1"),
                TvCommands.QUERY_ANIMATIONS to animationsRows(),
                TvCommands.QUERY_HOME to homeOutput(),
                TvCommands.QUERY_RECOVERY to recoveryRows(),
            ),
            gateOn = TvCommands.QUERY_SPACE,
            gate = gate,
        )
        val tv2 = GatedSession(
            mapOf(
                TvCommands.STATUS_QUERY to statusRow("2"),
                TvCommands.QUERY_CHECKUP to checkupHead(),
                TvCommands.QUERY_HEALTH to healthRow(),
                TvCommands.QUERY_SPACE to spaceRows("off"),
                TvCommands.QUERY_ANIMATIONS to animationsRows(),
                TvCommands.QUERY_HOME to homeOutput(),
                TvCommands.QUERY_RECOVERY to recoveryRows(),
            ),
        )
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { if (it == "tv-1") tv1 else tv2 },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "One")
        runCurrent()
        ctrl.show("tv-2", "Two")
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals("tv-2", state.tvId)
        assertEquals("off", state.space!!.threshold)
    }

    @Test fun extrasSuggestionRereadsPastLoading() = runTest(UnconfinedTestDispatcher()) {
        val suggested =
            "Row: 0 v=1, kind=head, match=suggested, folder=google-tv, variant=, variants=, header=, commit=, " +
                "suggested=Test%20TV, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                "pkg=, label=, row_kind=, selectable=, optional=, home_flag=, home_blocked=, failed="
        val loading =
            "Row: 0 v=1, kind=head, match=loading, folder=, variant=, variants=, header=, commit=, " +
                "suggested=, helper_block=, protection_failed=, recorded=, current_home_label=, " +
                "pkg=, label=, row_kind=, selectable=, optional=, home_flag=, home_blocked=, failed="
        val suggest = TvCommands.callExtrasSuggestion(true, "google-tv")
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.queryExtras(null) to extrasMatchedOutput(),
                suggest to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        fake.nextAnswers[TvCommands.queryExtras(null)] = ArrayDeque(listOf(suggested, loading))
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showExtras()
        runCurrent()
        assertEquals(RemoteWire.EXTRAS_MATCH_SUGGESTED, ctrl.state.value!!.extras!!.match)
        ctrl.extrasDecideSuggestion(true, "google-tv")
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(RemoteWire.EXTRAS_MATCH_MATCHED, ctrl.state.value!!.extras!!.match)
    }

    @Test fun refreshRetriesLoadingAnimationsAndHome() = runTest(UnconfinedTestDispatcher()) {
        val loadingHome =
            "Row: 0 v=1, kind=head, state=loading, current=, original=, drifted=0, component=, label="
        val fake = fullFakeApi2(mapOf(TvCommands.CALL_CHECKUP_REFRESH to okJob()))
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_REFRESH, running = false, code = RemoteWire.CODE_OK)),
        )
        fake.nextAnswers[TvCommands.QUERY_ANIMATIONS] = ArrayDeque(listOf(animationsRows(RemoteWire.ANIM_LOADING)))
        fake.nextAnswers[TvCommands.QUERY_HOME] = ArrayDeque(listOf(loadingHome))
        ctrl.refresh()
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(RemoteWire.ANIM_FASTER, state.animations!!.level)
        assertEquals(RemoteWire.HOME_STATE_READY, state.home!!.state)
    }

    @Test fun doneNoticeMapsRecoveryGrantFailedAndExtrasProtectionFailedAndGenericFailed() = runTest(UnconfinedTestDispatcher()) {
        val variant = "alt"
        val off = TvCommands.callExtrasOff(listOf("com.example.one"), variant)
        val setAnim = TvCommands.callAnimationsSet(RemoteWire.ANIM_FASTER)
        val fake = fullFakeApi2(
            mapOf(
                TvCommands.CALL_RECOVERY_ON to "Bundle[{ok=true, job=recovery, req_seq=0}]",
                off to okExtrasJob(),
                setAnim to "Bundle[{ok=true, job=animations, req_seq=0}]",
                TvCommands.queryExtras(null) to extrasMatchedOutput("abc123"),
                TvCommands.queryExtras(variant) to extrasMatchedOutput(variant),
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()

        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_RECOVERY_ON, running = false, code = RemoteWire.CODE_GRANT_FAILED, topic = RemoteWire.TOPIC_RECOVERY)),
        )
        ctrl.recoveryOn()
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(
            UiText.Res(Res.string.tv_reboot_grant_failed),
            ctrl.state.value!!.notices[remoteJobKey(RemoteWire.TOPIC_RECOVERY, RemoteWire.ACTION_RECOVERY_ON)],
        )

        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_RECOVERY_ON, running = false, code = RemoteWire.CODE_NO_WIFI_OR_OLD_ANDROID, topic = RemoteWire.TOPIC_RECOVERY)),
        )
        ctrl.recoveryOn()
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(
            UiText.Res(Res.string.tv_reboot_need_wifi),
            ctrl.state.value!!.notices[remoteJobKey(RemoteWire.TOPIC_RECOVERY, RemoteWire.ACTION_RECOVERY_ON)],
        )

        ctrl.showExtras(variant)
        runCurrent()
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_EXTRAS_OFF, running = false, code = RemoteWire.CODE_PROTECTION_FAILED, topic = RemoteWire.TOPIC_EXTRAS)),
        )
        ctrl.extrasTurnOff(listOf("com.example.one"), variant)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(
            UiText.Res(Res.string.tv_extras_protection_check_failed),
            ctrl.state.value!!.notices[remoteJobKey(RemoteWire.TOPIC_EXTRAS, RemoteWire.ACTION_EXTRAS_OFF)],
        )

        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_ANIMATIONS_SET, running = false, code = RemoteWire.CODE_FAILED, topic = RemoteWire.TOPIC_ANIMATIONS)),
        )
        ctrl.setAnimations(RemoteWire.ANIM_FASTER)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(
            UiText.Res(Res.string.tv_page_failed),
            ctrl.state.value!!.notices[remoteJobKey(RemoteWire.TOPIC_ANIMATIONS, RemoteWire.ACTION_ANIMATIONS_SET)],
        )

        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_EXTRAS_OFF, running = false, code = RemoteWire.ERR_NOT_SHOWING, topic = RemoteWire.TOPIC_EXTRAS)),
        )
        ctrl.extrasTurnOff(listOf("com.example.one"), variant)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertNull(ctrl.state.value!!.selectedExtrasVariant)
        assertEquals("abc123", ctrl.state.value!!.extras!!.variant)
    }

    @Test fun apiTwoNeverQueriesApps() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2()
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(2, ctrl.state.value!!.api)
        assertFalse(TvCommands.QUERY_APPS in fake.sent)
        assertFalse(TvCommands.QUERY_HISTORY in fake.sent)
        assertFalse(TvCommands.QUERY_ABOUT in fake.sent)
        assertTrue(fake.sent.none { it.startsWith("content query --uri 'content://io.github.devjardins.sidespeed.status/app?") })
    }

    @Test fun apiTwoKeepsToolsWorking() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi2(mapOf(TvCommands.CALL_CLEANUP_NOW to "Bundle[{ok=true, job=space, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow(RemoteWire.ACTION_CLEANUP_NOW, running = false, code = RemoteWire.CODE_FREED, topic = RemoteWire.TOPIC_SPACE)),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertTrue(ctrl.state.value!!.space != null)
        assertTrue(ctrl.state.value!!.animations != null)
        assertTrue(ctrl.state.value!!.home != null)
        ctrl.cleanupNow()
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_SPACE, RemoteWire.ACTION_CLEANUP_NOW)
        assertTrue(ctrl.state.value!!.notices[key] != null)
        assertFalse(TvCommands.QUERY_APPS in fake.sent)
        assertFalse(TvCommands.QUERY_HISTORY in fake.sent)
        assertFalse(TvCommands.QUERY_ABOUT in fake.sent)
    }

    private fun appsRows(mode: String = "selected", extraHead: String = "") =
        "Row: 0 v=1, kind=head, mode=$mode, pkg=, label=, sideloaded=, box=, phase=, last_ms=, last_mode=, badge=$extraHead\n" +
            "Row: 1 v=1, kind=item, mode=, pkg=com.example.one, label=One, sideloaded=1, box=1, " +
            "phase=waiting, last_ms=7000, last_mode=speed, badge=speed_ok"

    private fun historyRows() =
        "Row: 0 v=1, kind=item, pkg=com.example.one, label=One, ms=8000, ok=1, code=success"

    private fun aboutRows() =
        "Row: 0 v=1, kind=head, reading_off=0, share_launches=0"

    private fun appRows(pkg: String = "com.example.one", extraHead: String = "") =
        "Row: 0 v=1, kind=head, badge=speed_ok, kept=1, left_alone=0, before_ms=1200, after_ms=900, " +
            "runs=7, verdict=faster, gain_low=20, gain_high=30, before_filter=verify, after_filter=speed, " +
            "stale=0, launchable=1, home_section=0, share=ready$extraHead"

    private fun fullFakeApi3(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("3"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
            TvCommands.queryApp("com.example.one") to appRows(),
        ) + extra,
    )

    @Test fun keepToggleSendsOneCallAndRereads() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi3(mapOf(TvCommands.callKeepSet("com.example.one", true) to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(3, ctrl.state.value!!.api)
        assertTrue(ctrl.state.value!!.apps != null)
        val appsReads = fake.sent.count { it == TvCommands.QUERY_APPS }
        ctrl.keepToggle("com.example.one", true)
        runCurrent()
        assertEquals(1, fake.sent.count { it == TvCommands.callKeepSet("com.example.one", true) })
        assertTrue(fake.sent.count { it == TvCommands.QUERY_APPS } > appsReads)
        assertTrue(fake.sent.none { it.startsWith("content query --uri 'content://io.github.devjardins.sidespeed.status/app?") })
    }

    @Test fun measurePollsLaunchJobUntilDone() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi3(mapOf(TvCommands.callLaunchMeasure("com.example.one") to "Bundle[{ok=true, job=launch, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(
                jobsRow(RemoteWire.ACTION_LAUNCH_MEASURE, running = true, topic = RemoteWire.JOB_TOPIC_LAUNCH),
                jobsRow(RemoteWire.ACTION_LAUNCH_MEASURE, running = false, code = RemoteWire.CODE_OK, topic = RemoteWire.JOB_TOPIC_LAUNCH),
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val appsReads = fake.sent.count { it == TvCommands.QUERY_APPS }
        ctrl.measureLaunch("com.example.one")
        runCurrent()
        assertTrue(remoteJobKey(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_LAUNCH_MEASURE) in ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val key = remoteJobKey(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_LAUNCH_MEASURE)
        assertTrue(key !in ctrl.state.value!!.running)
        assertNull(ctrl.state.value!!.notices[key])
        assertTrue(fake.sent.count { it == TvCommands.QUERY_APPS } > appsReads)
    }

    @Test fun backgroundClosesAppsSession() = runTest(UnconfinedTestDispatcher()) {
        val opened = mutableListOf<FakeTvSession>()
        val outputs = mapOf(
            TvCommands.STATUS_QUERY to statusRow("3"),
            TvCommands.QUERY_CHECKUP to checkupHead(),
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
        )
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { FakeTvSession(outputs).also { opened += it } },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(3, ctrl.state.value!!.api)
        assertTrue(opened.single().sent.contains(TvCommands.QUERY_APPS))
        assertTrue(opened.single().sent.contains(TvCommands.QUERY_HISTORY))
        assertTrue(opened.single().sent.contains(TvCommands.QUERY_ABOUT))
        ctrl.setForeground(false)
        runCurrent()
        assertTrue(opened.single().closed)
        ctrl.setForeground(true)
        runCurrent()
        assertEquals(2, opened.size)
        assertTrue(opened[1].sent.contains(TvCommands.QUERY_APPS))
        assertNull(ctrl.state.value!!.error)
    }

    @Test fun setAppModeSendsCommandAndRereadsAppAndApps() = runTest(UnconfinedTestDispatcher()) {
        val callCmd = TvCommands.callAppMode("com.example.one", RemoteWire.APP_MODE_SPEED)
        val initialApp = appRows(
            extraHead = ", mode_override=auto, auto_mode=speed_profile, auto_reason=own, auto_tvs=0",
        )
        val updatedApp = appRows(
            extraHead = ", mode_override=speed, auto_mode=speed_profile, auto_reason=own, auto_tvs=0",
        )
        val fake = fullFakeApi3(
            mapOf(
                TvCommands.queryApp("com.example.one") to initialApp,
                callCmd to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { fake },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        ctrl.openApp("com.example.one")
        runCurrent()
        assertEquals(RemoteWire.APP_MODE_AUTO, ctrl.state.value!!.appDetail!!.modeOverride)

        val appsReadsBefore = fake.sent.count { it == TvCommands.QUERY_APPS }
        val appReadsBefore = fake.sent.count { it == TvCommands.queryApp("com.example.one") }
        fake.nextAnswers[TvCommands.queryApp("com.example.one")] = ArrayDeque(listOf(updatedApp))
        ctrl.setAppMode("com.example.one", RemoteWire.APP_MODE_SPEED)
        runCurrent()

        assertEquals(1, fake.sent.count { it == callCmd })
        assertTrue(fake.sent.count { it == TvCommands.QUERY_APPS } > appsReadsBefore)
        assertTrue(fake.sent.count { it == TvCommands.queryApp("com.example.one") } > appReadsBefore)
        assertEquals(RemoteWire.APP_MODE_SPEED, ctrl.state.value!!.appDetail!!.modeOverride)
    }

    @Test fun compileAppNeverPassesKeepTrue() = runTest(UnconfinedTestDispatcher()) {
        val compileNoKeep = TvCommands.callCompilePackage("com.example.one", keepOptimized = false)
        val compileKeep = TvCommands.callCompilePackage("com.example.one", keepOptimized = true)
        val fake = fullFakeApi3(mapOf(compileNoKeep to "Bundle[{ok=true, queued=1, req_seq=0}]"))
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { fake },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        ctrl.openApp("com.example.one")
        runCurrent()

        ctrl.compileApp("com.example.one")
        runCurrent()
        assertEquals(1, fake.sent.count { it == compileNoKeep })
        assertEquals(0, fake.sent.count { it == compileKeep })
    }

    private fun sourcesRow() =
        "Row: 0 v=1, kind=item, id=abcdef012345, source_kind=github, url=https://github.com/owner/repo, " +
            "pkg=com.example.app, state=ok, latest=, prerelease=0, filter=, last_check=, error="

    private fun sourcesRows2() =
        "Row: 0 v=1, kind=item, id=abcdef012345, source_kind=github, url=https://github.com/owner/repo, " +
            "pkg=com.example.app, state=ok, latest=, prerelease=0, filter=, last_check=, error=\n" +
        "Row: 1 v=1, kind=item, id=0123456789ab, source_kind=github, url=https://gitlab.com/owner/repo, " +
            "pkg=com.example.two, state=ok, latest=, prerelease=0, filter=, last_check=, error="

    private fun fullFakeApi4(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("4"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
            TvCommands.QUERY_SOURCES to sourcesRow(),
        ) + extra,
    )

    private fun TestScope.sourcesController(
        fake: FakeTvSession,
    ): TvRemoteController = TvRemoteController(
        this,
        stillAllowed = { true },
        open = { fake },
        io = UnconfinedTestDispatcher(testScheduler),
        clock = { 0L },
    )

    @Test fun showSourcesSkipsOldTv() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi3()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(3, ctrl.state.value!!.api)
        ctrl.showSources()
        runCurrent()
        ctrl.refreshSources()
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        ctrl.checkSource(null)
        runCurrent()
        assertFalse(TvCommands.QUERY_SOURCES in fake.sent)
        assertNull(ctrl.state.value!!.sources)
    }

    @Test fun showSourcesReadsRows() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertNull(ctrl.state.value!!.sources)
        ctrl.showSources()
        runCurrent()
        val sources = ctrl.state.value!!.sources!!
        assertEquals(1, sources.size)
        assertEquals("abcdef012345", sources[0].id)
        assertEquals("https://github.com/owner/repo", sources[0].url)
        assertEquals("com.example.app", sources[0].pkg)
    }

    @Test fun addSourceRefusedShowsReason() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAdd("com.example.app", "https://github.com/owner/repo", 34)
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to "34", add to "Bundle[{ok=false, error=invalid_arg}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD)
        assertTrue(key !in state.running)
        assertEquals(UiText.Res(Res.string.tv_sources_add_refused), state.notices[key])
        assertEquals(
            "Your TV couldn't add this source. It may already be in the list, or the list is full.",
            state.notices[key]!!.english(),
        )
        assertEquals(1, fake.sent.count { it == add })
        assertFalse(TvCommands.QUERY_SOURCES in fake.sent)
    }

    @Test fun addSourceRefusedDoesNotCount() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAdd("com.example.app", "https://github.com/owner/repo", 34)
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to "34", add to "Bundle[{ok=false, error=invalid_arg}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        assertEquals(0, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun addSourceUnstableUrlShowsRefusedWithoutSending() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        // Normalises to ".../app", so callSourceAdd refuses it; the controller must not throw.
        ctrl.addSource("com.example.app", "https://github.com/owner/app.git")
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD)
        assertEquals(UiText.Res(Res.string.tv_sources_add_refused), ctrl.state.value!!.notices[key])
        assertFalse(fake.sent.any { RemoteWire.METHOD_SOURCE_ADD in it })
    }

    @Test fun addSourceUnstableUrlDoesNotCount() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        // Normalises to ".../app", so callSourceAdd refuses it; the controller must not throw.
        ctrl.addSource("com.example.app", "https://github.com/owner/app.git")
        runCurrent()
        assertEquals(0, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun addSourceSendsTheFormForTheTvsAndroid() = runTest(UnconfinedTestDispatcher()) {
        val url = "https://github.com/owner/repo"
        val old = TvCommands.callSourceAdd("com.example.app", url, 28)
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to "28", old to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSource("com.example.app", url)
        runCurrent()
        assertEquals(1, fake.sent.count { it == old })
        assertTrue("url:s:https://github.com" in old)
    }

    @Test fun addSourceWithoutSdkFailsWithoutSending() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to ""))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD)
        assertEquals(UiText.Res(Res.string.tv_page_failed), ctrl.state.value!!.notices[key])
        assertTrue(key !in ctrl.state.value!!.running)
        assertFalse(fake.sent.any { RemoteWire.METHOD_SOURCE_ADD in it })
    }

    @Test fun refreshSourcesKeepsRowsOnProviderError() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        fake.nextAnswers[TvCommands.QUERY_SOURCES] =
            ArrayDeque(listOf("Error while accessing provider:io.github.devjardins.sidespeed.status"))
        ctrl.refreshSources()
        runCurrent()
        assertEquals(1, ctrl.state.value!!.sources!!.size)
    }

    @Test fun refreshSourcesEmptiesOnNoResult() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        fake.nextAnswers[TvCommands.QUERY_SOURCES] = ArrayDeque(listOf("No result found."))
        ctrl.refreshSources()
        runCurrent()
        assertEquals(emptyList(), ctrl.state.value!!.sources)
    }

    @Test fun showSourcesKeepsNullOnLoadingHead() = runTest(UnconfinedTestDispatcher()) {
        val loadingHead = "Row: 0 v=1, kind=head, state=loading, id=, source_kind=, url=, pkg=, " +
            "latest=, prerelease=, filter=, last_check=, error=, install="
        val fake = fullFakeApi4(mapOf(TvCommands.QUERY_SOURCES to loadingHead))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        // Loading head keeps sources null, so the page shows its loading state instead of empty.
        assertNull(ctrl.state.value!!.sources)
    }

    @Test fun showSourcesRetriesOnLoadingHead() = runTest(UnconfinedTestDispatcher()) {
        val loadingHead = "Row: 0 v=1, kind=head, state=loading, id=, source_kind=, url=, pkg=, " +
            "latest=, prerelease=, filter=, last_check=, error=, install="
        val fake = fullFakeApi4(mapOf(TvCommands.QUERY_SOURCES to loadingHead))
        // After the first read (loading head), a later read returns real rows.
        fake.nextAnswers[TvCommands.QUERY_SOURCES] = ArrayDeque(listOf(loadingHead, sourcesRow()))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        // First read: loading head, sources stays null.
        assertNull(ctrl.state.value!!.sources)
        // Retry loop re-reads and gets real rows.
        advanceTimeBy(3_000L)
        runCurrent()
        val sources = ctrl.state.value!!.sources!!
        assertEquals(1, sources.size)
        assertEquals("abcdef012345", sources[0].id)
    }

    @Test fun addSourceOkRereadsSources() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAdd("com.example.app", "https://github.com/owner/repo", 34)
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to "34", add to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD)
        assertTrue(key !in state.running)
        assertEquals(UiText.Res(Res.string.tv_sources_added), state.notices[key])
        assertEquals(1, fake.sent.count { it == add })
        assertTrue(fake.sent.count { it == TvCommands.QUERY_SOURCES } >= 2)
        assertEquals(1, state.sources!!.size)
    }

    @Test fun addSourceOkCountsAdded() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAdd("com.example.app", "https://github.com/owner/repo", 34)
        val fake = fullFakeApi4(mapOf(TvCommands.PROP_SDK to "34", add to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.addSource("com.example.app", "https://github.com/owner/repo")
        runCurrent()
        assertEquals(1, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun addSourceNewSkipsOldTv() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSourceNew("https://github.com/owner/repo")
        runCurrent()
        assertFalse(fake.sent.any { RemoteWire.METHOD_SOURCE_ADD_NEW in it })
        assertEquals(0, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun addSourceNewRefusedShowsReasonWithoutSending() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi5()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.addSourceNew("https://github.com/owner/app.git")
        runCurrent()
        val key = sourceJobKey(RemoteWire.METHOD_SOURCE_ADD_NEW, "new")
        assertEquals(UiText.Res(Res.string.tv_sources_add_refused), ctrl.state.value!!.notices[key])
        assertFalse(fake.sent.any { RemoteWire.METHOD_SOURCE_ADD_NEW in it })
        assertEquals(0, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun addSourceNewOkCountsAdded() = runTest(UnconfinedTestDispatcher()) {
        val url = "https://github.com/owner/repo"
        val add = TvCommands.callSourceAddNew(url, 34)
        val fake = fullFakeApi5(mapOf(TvCommands.PROP_SDK to "34", add to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.addSourceNew(url)
        runCurrent()
        val state = ctrl.state.value!!
        val key = sourceJobKey(RemoteWire.METHOD_SOURCE_ADD_NEW, "new")
        assertTrue(key !in state.running)
        assertEquals(UiText.Res(Res.string.tv_sources_added), state.notices[key])
        assertEquals(1, state.sourcesAdded)
        assertEquals(1, fake.sent.count { it == add })
    }

    private fun fullFakeApi5(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("5"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
            TvCommands.QUERY_SOURCES to sourcesRow(),
        ) + extra,
    )

    private fun fullFakeApi6(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("6"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
            TvCommands.QUERY_SOURCES to sourcesRow(),
        ) + extra,
    )

    private fun offerRow() =
        "Row: 0 v=1, kind=item, id=abcdef012345, version_name=1.5, version_code=42, " +
            "download_url=https://example.com/app.apk, sha256=${"ab12".repeat(16)}, size=123456, " +
            "signers=${"cd34".repeat(16)}, pkg=com.example.app"

    @Test fun sourceOfferReadsWithoutThePageSession() = runTest(UnconfinedTestDispatcher()) {
        // The install screen closes the TV page; the offer read uses the caller's own session.
        val fake = fullFakeApi5(mapOf(TvCommands.querySourceOffer("abcdef012345") to offerRow()))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.hide()
        val own = FakeTvSession(mapOf(TvCommands.querySourceOffer("abcdef012345") to offerRow()))
        assertEquals("abcdef012345", ctrl.sourceOffer(own, "abcdef012345")?.id)
    }

    @Test fun sourceOfferReadsParsedRow() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi5(mapOf(TvCommands.querySourceOffer("abcdef012345") to offerRow()))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val offer = ctrl.sourceOffer(fake, "abcdef012345")
        assertEquals("abcdef012345", offer?.id)
        assertEquals("https://example.com/app.apk", offer?.downloadUrl)
        assertEquals(42L, offer?.versionCode)
        assertEquals("com.example.app", offer?.pkg)
    }

    @Test fun sourceOfferNullOnNoResult() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi5(mapOf(TvCommands.querySourceOffer("abcdef012345") to "No result found."))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertNull(ctrl.sourceOffer(fake, "abcdef012345"))
    }

    @Test fun sourceOfferRetriesOnLoadingHead() = runTest(UnconfinedTestDispatcher()) {
        val loadingHead = "Row: 0 v=1, kind=head, id=, version_name=, version_code=, download_url=, " +
            "sha256=, size=, signers=, pkg=, state=loading"
        val fake = fullFakeApi5(mapOf(TvCommands.querySourceOffer("abcdef012345") to loadingHead))
        // A TV app still starting answers loading first, then the offer.
        fake.nextAnswers[TvCommands.querySourceOffer("abcdef012345")] = ArrayDeque(listOf(loadingHead, offerRow()))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val offer = async { ctrl.sourceOffer(fake, "abcdef012345") }
        runCurrent()
        assertFalse(offer.isCompleted)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals("abcdef012345", offer.await()?.id)
    }

    @Test fun sourceOfferGivesUpAfterLoadingRetries() = runTest(UnconfinedTestDispatcher()) {
        val loadingHead = "Row: 0 v=1, kind=head, id=, version_name=, version_code=, download_url=, " +
            "sha256=, size=, signers=, pkg=, state=loading"
        val fake = fullFakeApi5(mapOf(TvCommands.querySourceOffer("abcdef012345") to loadingHead))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        val offer = async { ctrl.sourceOffer(fake, "abcdef012345") }
        advanceTimeBy(60_000L)
        runCurrent()
        assertNull(offer.await())
        // The first read plus five retries.
        assertEquals(6, fake.sent.count { "source_offer" in it })
    }

    @Test fun linkSourceSkipsOldTv() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.linkSource("abcdef012345", "com.example.app", 42L)
        runCurrent()
        assertFalse(fake.sent.any { RemoteWire.METHOD_SOURCE_LINK in it })
    }

    @Test fun linkSourceSendsCallAndRereads() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink("abcdef012345", "com.example.app", 42L)
        val fake = fullFakeApi5(mapOf(link to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.linkSource("abcdef012345", "com.example.app", 42L)
        runCurrent()
        val key = sourceJobKey(RemoteWire.METHOD_SOURCE_LINK, "abcdef012345")
        assertTrue(key !in ctrl.state.value!!.running)
        assertNull(ctrl.state.value!!.notices[key])
        assertEquals(1, fake.sent.count { it == link })
        assertTrue(fake.sent.count { it == TvCommands.QUERY_SOURCES } >= 1)
    }

    @Test fun linkSourceRefusedShowsReason() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink("abcdef012345", "com.example.app", 42L)
        val fake = fullFakeApi5(mapOf(link to "Bundle[{ok=false, error=invalid_arg}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.linkSource("abcdef012345", "com.example.app", 42L)
        runCurrent()
        val key = sourceJobKey(RemoteWire.METHOD_SOURCE_LINK, "abcdef012345")
        assertEquals(UiText.Res(Res.string.tv_sources_link_refused), ctrl.state.value!!.notices[key])
    }

    @Test fun checkAllPollsAndShowsCount() = runTest(UnconfinedTestDispatcher()) {
        val check = TvCommands.callSourceCheck()
        val fake = fullFakeApi4(mapOf(check to "Bundle[{ok=true, job=sources, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("check", running = false, code = "ok", topic = "sources", count = "2")),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.checkSource(null)
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.ACTION_SOURCES_CHECK)
        assertEquals(setOf(key), ctrl.state.value!!.running)
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        assertTrue(key !in state.running)
        assertEquals("Checked 2 sources.", state.notices[key]!!.english())
        assertTrue(fake.sent.count { it == TvCommands.QUERY_SOURCES } >= 1)
    }

    @Test fun checkZeroSaysNothingChecked() = runTest(UnconfinedTestDispatcher()) {
        val check = TvCommands.callSourceCheck("abcdef012345")
        val fake = fullFakeApi4(mapOf(check to "Bundle[{ok=true, job=sources, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_JOBS] = ArrayDeque(
            listOf(jobsRow("check", running = false, code = "ok", topic = "sources")),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.checkSource("abcdef012345")
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        val state = ctrl.state.value!!
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.ACTION_SOURCES_CHECK)
        assertTrue(key !in state.running)
        assertEquals(UiText.Res(Res.string.tv_sources_check_none), state.notices[key])
    }

    @Test fun setOnOneSourceDoesNotBlockAnother() = runTest(UnconfinedTestDispatcher()) {
        val a = "abcdef012345"
        val b = "0123456789ab"
        val setA = TvCommands.callSourceSet(a, prerelease = true, filter = null)
        val setB = TvCommands.callSourceSet(b, prerelease = true, filter = null)
        val fake = fullFakeApi4(
            mapOf(
                TvCommands.QUERY_SOURCES to sourcesRows2(),
                setA to "Bundle[{ok=true, req_seq=0}]",
                setB to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val holdA = CompletableDeferred<Unit>()
        val holdB = CompletableDeferred<Unit>()
        fake.holds[setA] = holdA
        fake.holds[setB] = holdB
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.setSourcePrerelease(a, true)
        runCurrent()
        // A's call is held in flight; B's must still go out under its own key.
        ctrl.setSourcePrerelease(b, true)
        runCurrent()
        val state = ctrl.state.value!!
        assertTrue(setB in fake.sent)
        assertTrue(sourceJobKey(RemoteWire.METHOD_SOURCE_SET, a) in state.running)
        assertTrue(sourceJobKey(RemoteWire.METHOD_SOURCE_SET, b) in state.running)
        holdA.complete(Unit)
        holdB.complete(Unit)
        runCurrent()
    }

    @Test fun failedSetNoticeIsKeyedBySource() = runTest(UnconfinedTestDispatcher()) {
        val a = "abcdef012345"
        val b = "0123456789ab"
        val setB = TvCommands.callSourceSet(b, prerelease = true, filter = null)
        val fake = fullFakeApi4(
            mapOf(
                TvCommands.QUERY_SOURCES to sourcesRows2(),
                setB to "Bundle[{ok=false, error=invalid_arg}]",
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.setSourcePrerelease(b, true)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(
            UiText.Res(Res.string.tv_page_failed),
            state.notices[sourceJobKey(RemoteWire.METHOD_SOURCE_SET, b)],
        )
        assertNull(state.notices[sourceJobKey(RemoteWire.METHOD_SOURCE_SET, a)])
        assertNull(state.notices[remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_SET)])
    }

    @Test fun removeUsesSourceKey() = runTest(UnconfinedTestDispatcher()) {
        val a = "abcdef012345"
        val b = "0123456789ab"
        val removeA = TvCommands.callSourceRemove(a)
        val fake = fullFakeApi4(
            mapOf(
                TvCommands.QUERY_SOURCES to sourcesRows2(),
                removeA to "Bundle[{ok=false, error=invalid_arg}]",
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.removeSource(a)
        runCurrent()
        val state = ctrl.state.value!!
        assertEquals(
            UiText.Res(Res.string.tv_page_failed),
            state.notices[sourceJobKey(RemoteWire.METHOD_SOURCE_REMOVE, a)],
        )
        assertNull(state.notices[sourceJobKey(RemoteWire.METHOD_SOURCE_REMOVE, b)])
        assertNull(state.notices[remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_REMOVE)])
    }

    @Test fun sameSourceSetWhileRunningIsIgnored() = runTest(UnconfinedTestDispatcher()) {
        val a = "abcdef012345"
        val setAOn = TvCommands.callSourceSet(a, prerelease = true, filter = null)
        val setAOff = TvCommands.callSourceSet(a, prerelease = false, filter = null)
        val fake = fullFakeApi4(
            mapOf(
                TvCommands.QUERY_SOURCES to sourcesRows2(),
                setAOn to "Bundle[{ok=true, req_seq=0}]",
                setAOff to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val hold = CompletableDeferred<Unit>()
        fake.holds[setAOn] = hold
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.setSourcePrerelease(a, true)
        runCurrent()
        // The same source's second set is ignored while the first is in flight.
        ctrl.setSourcePrerelease(a, false)
        runCurrent()
        assertEquals(1, fake.sent.count { it == setAOn })
        assertFalse(setAOff in fake.sent)
        hold.complete(Unit)
        runCurrent()
    }

    private fun importBytes(vararg apps: String): ByteArray =
        ("[" + apps.joinToString(",") + "]").encodeToByteArray()

    private fun importApp(
        id: String,
        url: String,
        prerelease: Boolean = false,
    ): String = "{\"id\":\"$id\",\"url\":\"$url\",\"author\":\"o\",\"name\":\"N\"," +
        "\"additionalSettings\":\"{\\\"includePrereleases\\\":$prerelease}\"}"

    private fun sourceItemRow(index: Int, id: String, url: String, pkg: String = "com.example.app") =
        "Row: $index v=1, kind=item, id=$id, source_kind=github, url=$url, " +
            "pkg=$pkg, state=ok, latest=, prerelease=0, filter=, last_check=, error="

    private fun fullFakeImport(extra: Map<String, String> = emptyMap()) = FakeTvSession(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("5"),
            TvCommands.QUERY_CHECKUP to "${checkupHead("findings")}\n${checkupStorageItem()}",
            TvCommands.QUERY_HEALTH to healthRow(),
            TvCommands.QUERY_SPACE to spaceRows(),
            TvCommands.QUERY_ANIMATIONS to animationsRows(),
            TvCommands.QUERY_HOME to homeOutput(),
            TvCommands.QUERY_RECOVERY to recoveryRows(),
            TvCommands.QUERY_APPS to appsRows(),
            TvCommands.QUERY_HISTORY to historyRows(),
            TvCommands.QUERY_ABOUT to aboutRows(),
            TvCommands.QUERY_SOURCES to "",
            TvCommands.PROP_SDK to "34",
        ) + extra,
    )

    @Test fun importForAnotherTvSendsNoCalls() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAddNew("https://github.com/other/app", 34, "com.other")
        val fake = fullFakeImport(mapOf(add to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-2", "Bedroom")
        runCurrent()
        val before = fake.sent.toList()

        ctrl.importSourceList("tv-1", importBytes(importApp("com.other", "https://github.com/other/app")))
        runCurrent()

        assertEquals(before, fake.sent)
        assertEquals(null, ctrl.state.value!!.sourcesImport)
    }

    @Test fun sourceListPickerResultsForAnotherTvAreIgnored() = runTest(UnconfinedTestDispatcher()) {
        val ctrl = sourcesController(fullFakeImport())
        ctrl.show("tv-2", "Bedroom")
        runCurrent()
        val before = ctrl.state.value!!.notices

        ctrl.sourceListFileTooBig("tv-1")
        ctrl.sourceListSaved("tv-1", saved = 1, skipped = 2)
        ctrl.sourceListSaveFailed("tv-1")

        assertEquals(before, ctrl.state.value!!.notices)
    }

    @Test fun importAddsInstalledSideloadedWithSourceAddAndOthersWithSourceAddNew() = runTest(UnconfinedTestDispatcher()) {
        val add = TvCommands.callSourceAdd("com.example.one", "https://github.com/owner/repo", 34)
        val addNew = TvCommands.callSourceAddNew("https://github.com/other/app", 34, "com.other")
        val fake = fullFakeImport(mapOf(add to "Bundle[{ok=true, req_seq=0}]", addNew to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList(
            "tv-1",
            importBytes(
                importApp("com.example.one", "https://github.com/owner/repo"),
                importApp("com.other", "https://github.com/other/app"),
            ),
        )
        runCurrent()
        assertEquals(1, fake.sent.count { it == add })
        assertEquals(1, fake.sent.count { it == addNew })
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(2, summary.added)
        assertEquals(0, summary.alreadyFollowed)
        assertEquals(0, summary.skipped)
        assertEquals(2, ctrl.state.value!!.sourcesAdded)
    }

    @Test fun importSkipsStoreAppsAndAlreadyFollowed() = runTest(UnconfinedTestDispatcher()) {
        val storeApps = "Row: 0 v=1, kind=head, mode=selected, pkg=, label=, sideloaded=, box=, phase=, last_ms=, last_mode=, badge=\n" +
            "Row: 1 v=1, kind=item, mode=, pkg=com.example.store, label=Store, sideloaded=0, box=0, " +
            "phase=waiting, last_ms=, last_mode=, badge="
        val fake = fullFakeImport(
            mapOf(
                TvCommands.QUERY_APPS to storeApps,
                TvCommands.QUERY_SOURCES to sourceItemRow(0, "abcdef012345", "https://github.com/owner/repo"),
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList(
            "tv-1",
            importBytes(
                importApp("com.example.any", "https://github.com/owner/repo"),
                importApp("com.example.store", "https://github.com/store/app"),
            ),
        )
        runCurrent()
        assertTrue(fake.sent.none { RemoteWire.METHOD_SOURCE_ADD in it })
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(0, summary.added)
        assertEquals(1, summary.alreadyFollowed)
        assertEquals(1, summary.skipped)
    }

    @Test fun importKeepsPackageForAppNotOnTv() = runTest(UnconfinedTestDispatcher()) {
        val addNew = TvCommands.callSourceAddNew("https://github.com/other/app", 34, "com.other")
        val fake = fullFakeImport(mapOf(addNew to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", importBytes(importApp("com.other", "https://github.com/other/app")))
        runCurrent()
        // The entry's package travels as the expected package, so a later
        // release that ships another app is refused instead of linked.
        assertEquals(1, fake.sent.count { it == addNew })
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(1, summary.added)
        assertEquals(0, summary.skipped)
    }

    @Test fun importSetsPrereleaseAfterAdding() = runTest(UnconfinedTestDispatcher()) {
        val addNew = TvCommands.callSourceAddNew("https://github.com/other/app", 34, "com.other")
        val set = TvCommands.callSourceSet("abcdef012345", prerelease = true, filter = null)
        val fake = fullFakeImport(mapOf(addNew to "Bundle[{ok=true, req_seq=0}]", set to "Bundle[{ok=true, req_seq=0}]"))
        fake.nextAnswers[TvCommands.QUERY_SOURCES] = ArrayDeque(
            listOf(
                "",
                sourceItemRow(0, "abcdef012345", "https://github.com/other/app", pkg = "com.other"),
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", importBytes(importApp("com.other", "https://github.com/other/app", prerelease = true)))
        runCurrent()
        assertEquals(1, fake.sent.count { it == set })
        assertEquals(1, ctrl.state.value!!.sourcesImport!!.added)
    }

    @Test fun importFollowsSecondFdroidAppFromSameRepo() = runTest(UnconfinedTestDispatcher()) {
        val fp = "ab12".repeat(16)
        val repo = "https://f-droid.org/repo?fingerprint=$fp"
        val followedRow =
            "Row: 0 v=1, kind=item, id=abcdef012345, source_kind=fdroid_repo, url=$repo, " +
                "pkg=com.followed, state=ok, latest=, prerelease=0, filter=, last_check=, error="
        val addNew = TvCommands.callSourceAddNew(repo, 34, "com.added")
        val fake = fullFakeImport(mapOf(TvCommands.QUERY_SOURCES to followedRow, addNew to "Bundle[{ok=true, req_seq=0}]"))
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", importBytes(importApp("com.followed", repo), importApp("com.added", repo)))
        runCurrent()
        // The first entry is already followed; the same repo with another package is new.
        assertEquals(1, fake.sent.count { it == addNew })
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(1, summary.added)
        assertEquals(1, summary.alreadyFollowed)
        assertEquals(0, summary.skipped)
    }

    @Test fun prereleaseAppliedToTheMatchingFdroidRowOnly() = runTest(UnconfinedTestDispatcher()) {
        val fp = "ab12".repeat(16)
        val repo = "https://f-droid.org/repo?fingerprint=$fp"
        val addA = TvCommands.callSourceAddNew(repo, 34, "com.a")
        val addB = TvCommands.callSourceAddNew(repo, 34, "com.b")
        val setB = TvCommands.callSourceSet("0123456789ab", prerelease = true, filter = null)
        val fake = fullFakeImport(
            mapOf(addA to "Bundle[{ok=true, req_seq=0}]", addB to "Bundle[{ok=true, req_seq=0}]", setB to "Bundle[{ok=true, req_seq=0}]"),
        )
        fake.nextAnswers[TvCommands.QUERY_SOURCES] = ArrayDeque(
            listOf(
                "",
                "Row: 0 v=1, kind=item, id=abcdef012345, source_kind=fdroid_repo, url=$repo, " +
                    "pkg=com.a, state=ok, latest=, prerelease=0, filter=, last_check=, error=\n" +
                    "Row: 1 v=1, kind=item, id=0123456789ab, source_kind=fdroid_repo, url=$repo, " +
                    "pkg=com.b, state=ok, latest=, prerelease=0, filter=, last_check=, error=",
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", importBytes(importApp("com.a", repo), importApp("com.b", repo, prerelease = true)))
        runCurrent()
        // Only the row for the entry that asked for pre-releases gets the setting.
        assertEquals(1, fake.sent.count { it == setB })
        val setA = TvCommands.callSourceSet("abcdef012345", prerelease = true, filter = null)
        assertTrue(fake.sent.none { it == setA })
        assertEquals(2, ctrl.state.value!!.sourcesImport!!.added)
    }

    @Test fun importCountsTvRefusalsAsSkipped() = runTest(UnconfinedTestDispatcher()) {
        val bad = TvCommands.callSourceAddNew("https://github.com/bad/app", 34, "com.bad")
        val good = TvCommands.callSourceAddNew("https://github.com/other/app", 34, "com.other")
        val fake = fullFakeImport(
            mapOf(bad to "Bundle[{ok=false, error=invalid_arg}]", good to "Bundle[{ok=true, req_seq=0}]"),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList(
            "tv-1",
            importBytes(
                importApp("com.bad", "https://github.com/bad/app"),
                importApp("com.other", "https://github.com/other/app"),
            ),
        )
        runCurrent()
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(1, summary.added)
        assertEquals(1, summary.skipped)
    }

    @Test fun importBelowApiFiveSkipsNotInstalledEntries() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi4(
            mapOf(
                TvCommands.QUERY_APPS to appsRows(),
                TvCommands.QUERY_SOURCES to "",
                TvCommands.PROP_SDK to "34",
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", importBytes(importApp("com.other", "https://github.com/other/app")))
        runCurrent()
        assertTrue(fake.sent.none { RemoteWire.METHOD_SOURCE_ADD_NEW in it })
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(0, summary.added)
        assertEquals(1, summary.skipped)
    }

    @Test fun importStopsWhenListWouldBeFull() = runTest(UnconfinedTestDispatcher()) {
        val rows = (0 until 199).joinToString("\n") { i ->
            sourceItemRow(i, "%012x".format(i), "https://github.com/owner/repo$i")
        }
        val pkgs = listOf("com.a", "com.b", "com.c")
        val adds = (0 until 3).associate { i ->
            TvCommands.callSourceAddNew("https://github.com/new/app$i", 34, pkgs[i]) to "Bundle[{ok=true, req_seq=0}]"
        }
        val fake = fullFakeImport(mapOf(TvCommands.QUERY_SOURCES to rows) + adds)
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList(
            "tv-1",
            importBytes(
                importApp("com.a", "https://github.com/new/app0"),
                importApp("com.b", "https://github.com/new/app1"),
                importApp("com.c", "https://github.com/new/app2"),
            ),
        )
        runCurrent()
        val summary = ctrl.state.value!!.sourcesImport!!
        assertEquals(1, summary.added)
        assertEquals(2, summary.skipped)
    }

    @Test fun importBadFileShowsNotice() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeImport()
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.importSourceList("tv-1", "{".encodeToByteArray())
        runCurrent()
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, "import")
        assertEquals(UiText.Res(Res.string.tv_sources_import_list_bad_file), ctrl.state.value!!.notices[key])
        assertTrue(fake.sent.none { RemoteWire.METHOD_SOURCE_ADD in it })
    }

    @Test fun setSourceAutoGatedOnApiSix() = runTest(UnconfinedTestDispatcher()) {
        val a = "abcdef012345"
        val setOn = TvCommands.callSourceSet(a, prerelease = null, filter = null, auto = true)
        // Below api 6 nothing is sent.
        val old = fullFakeApi5()
        val oldCtrl = sourcesController(old)
        oldCtrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(5, oldCtrl.state.value!!.api)
        oldCtrl.setSourceAuto(a, true)
        runCurrent()
        assertFalse(setOn in old.sent)
        // On api 6 the call goes out under the source's set key.
        val fake = fullFakeApi6(
            mapOf(
                TvCommands.QUERY_SOURCES to sourcesRows2(),
                setOn to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val ctrl = sourcesController(fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.showSources()
        runCurrent()
        ctrl.setSourceAuto(a, true)
        runCurrent()
        assertTrue(setOn in fake.sent)
        assertTrue(sourceJobKey(RemoteWire.METHOD_SOURCE_SET, a) !in ctrl.state.value!!.running)
    }

    @Test fun setAutoLearnedWorksEvenWhenLearnedAvailableIsNo() = runTest(UnconfinedTestDispatcher()) {
        val offCmd = TvCommands.callAutoLearned(false)
        val fake = fullFakeApi3(
            mapOf(
                TvCommands.QUERY_APPS to appsRows(extraHead = ", learned=on, learned_available=no"),
                offCmd to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val ctrl = TvRemoteController(
            this,
            stillAllowed = { true },
            open = { fake },
            io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals(true, ctrl.state.value!!.apps!!.learned)
        assertEquals(false, ctrl.state.value!!.apps!!.learnedAvailable)

        fake.nextAnswers[TvCommands.QUERY_APPS] = ArrayDeque(
            listOf(appsRows(extraHead = ", learned=off, learned_available=no")),
        )
        ctrl.setAutoLearned(false)
        runCurrent()

        assertEquals(1, fake.sent.count { it == offCmd })
        assertEquals(false, ctrl.state.value!!.apps!!.learned)
    }

    @Test fun setCompileFloorSendsOneCallAndRereads() = runTest(UnconfinedTestDispatcher()) {
        val floorCmd = TvCommands.callCompileFloor(RemoteWire.FLOOR_GB_1)
        val fake = fullFakeApi3(
            mapOf(
                TvCommands.QUERY_APPS to appsRows(extraHead = ", compile_floor=mb_500"),
                floorCmd to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        val ctrl = TvRemoteController(this, stillAllowed = { true },
            open = { fake }, io = UnconfinedTestDispatcher(testScheduler),
            clock = { 0L },
        )
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        assertEquals("mb_500", ctrl.state.value!!.apps!!.floor)
        fake.nextAnswers[TvCommands.QUERY_APPS] = ArrayDeque(
            listOf(appsRows(extraHead = ", compile_floor=gb_1")),
        )
        ctrl.setCompileFloor(RemoteWire.FLOOR_GB_1)
        runCurrent()
        assertEquals(1, fake.sent.count { it == floorCmd })
        assertEquals("gb_1", ctrl.state.value!!.apps!!.floor)
    }

    private fun storageOk() =
        "Row: 0 v=1, kind=head, free_bytes=100, total_bytes=1000, state=ok, tier=full, usage_page=1, " +
            "pkg=, name=, sideloaded=, kept=, app_bytes=, data_bytes=, cache_bytes=\n" +
            "Row: 1 v=1, kind=item, free_bytes=, total_bytes=, state=, tier=, usage_page=, " +
            "pkg=com.example.one, name=One, sideloaded=1, kept=1, app_bytes=10, data_bytes=, cache_bytes=4"

    private fun fullFakeApi7(extra: Map<String, String> = emptyMap()) = fullFakeApi6(
        mapOf(
            TvCommands.STATUS_QUERY to statusRow("7"),
            TvCommands.queryApp("com.example.one") to appRows(extraHead = ", compile_state=, state_read_ms="),
            TvCommands.queryOps("com.example.one") to
                "Row: 0 v=1, kind=item, at_ms=1000, op=compile, mode=speed, result=ok, elapsed_ms=1500, " +
                "before=verified_only, after=full, free_before=100, free_after=80",
            TvCommands.callStateRefresh("com.example.one") to "Bundle[{ok=true, req_seq=0}]",
            TvCommands.callOpsClear("com.example.one") to "Bundle[{ok=true, req_seq=0}]",
            TvCommands.QUERY_STORAGE to storageOk(),
        ) + extra,
    )

    private fun storageController(scope: TestScope, fake: FakeTvSession) = TvRemoteController(
        scope,
        stillAllowed = { true },
        open = { fake },
        io = UnconfinedTestDispatcher(scope.testScheduler),
        clock = { 0L },
    )

    @Test fun storageCommandsAreNotSentBelowApi7() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi6(mapOf(TvCommands.queryApp("com.example.one") to appRows()))
        val ctrl = storageController(this, fake)
        ctrl.show("tv-1", "Living Room")
        ctrl.openApp("com.example.one")
        ctrl.refreshState("com.example.one")
        ctrl.loadOps("com.example.one")
        ctrl.clearOps("com.example.one")
        ctrl.loadStorage()
        runCurrent()
        assertFalse(fake.sent.any { RemoteWire.METHOD_STATE_REFRESH in it })
        assertFalse(fake.sent.any { RemoteWire.METHOD_OPS_CLEAR in it })
        assertFalse(fake.sent.any { TvCommands.queryOps("com.example.one") == it })
        assertFalse(TvCommands.QUERY_STORAGE in fake.sent)
    }

    @Test fun openingAnAppRefreshesStateOnceAndLoadsOps() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi7()
        val ctrl = storageController(this, fake)
        ctrl.show("tv-1", "Living Room")
        ctrl.openApp("com.example.one")
        runCurrent()
        assertEquals(1, fake.sent.count { it == TvCommands.callStateRefresh("com.example.one") })
        assertTrue(fake.sent.any { it == TvCommands.queryOps("com.example.one") })
        assertEquals(1, ctrl.state.value!!.ops!!.size)
        assertEquals(RemoteWire.OP_COMPILE, ctrl.state.value!!.ops!!.single().op)
        assertNull(ctrl.state.value!!.appDetail!!.compileState)
    }

    @Test fun clearOpsRereadsOps() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi7()
        val ctrl = storageController(this, fake)
        ctrl.show("tv-1", "Living Room")
        ctrl.openApp("com.example.one")
        runCurrent()
        val before = fake.sent.count { it == TvCommands.queryOps("com.example.one") }
        fake.nextAnswers[TvCommands.queryOps("com.example.one")] = ArrayDeque(listOf("No result found."))
        ctrl.clearOps("com.example.one")
        runCurrent()
        assertEquals(1, fake.sent.count { it == TvCommands.callOpsClear("com.example.one") })
        assertTrue(fake.sent.count { it == TvCommands.queryOps("com.example.one") } > before)
        assertEquals(emptyList(), ctrl.state.value!!.ops)
    }

    @Test fun storageLoadingKeepsPreviousRows() = runTest(UnconfinedTestDispatcher()) {
        val fake = fullFakeApi7()
        val ctrl = storageController(this, fake)
        ctrl.show("tv-1", "Living Room")
        runCurrent()
        ctrl.loadStorage()
        runCurrent()
        assertEquals("com.example.one", ctrl.state.value!!.storage!!.rows.single().pkg)
        val loading = "Row: 0 v=1, kind=head, free_bytes=, total_bytes=, state=loading, tier=, usage_page=, " +
            "pkg=, name=, sideloaded=, kept=, app_bytes=, data_bytes=, cache_bytes="
        fake.nextAnswers[TvCommands.QUERY_STORAGE] = ArrayDeque(listOf(loading))
        ctrl.loadStorage()
        runCurrent()
        assertEquals("com.example.one", ctrl.state.value!!.storage!!.rows.single().pkg)
        assertEquals(10L, ctrl.state.value!!.storage!!.rows.single().appBytes)
    }
}
