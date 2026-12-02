package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.tools.ShareOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchUploaderTest {
    private class FakeLaunchStore(samples: List<LaunchSample>) : LaunchStore {
        override val samples = MutableStateFlow(samples)
        override val lastReadMs = MutableStateFlow(0L)
        override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) = Unit
    }

    private class FakeShareStore(
        share: Boolean = true,
        notice: Boolean = false,
        last: Long = 0L,
    ) : LaunchShareStore {
        override val shareLaunches = MutableStateFlow(share)
        override val launchNoticeShown = MutableStateFlow(notice)
        override val lastLaunchUploadMs = MutableStateFlow(last)
        override suspend fun setShareLaunches(v: Boolean) { shareLaunches.value = v }
        override suspend fun setLaunchNoticeShown(v: Boolean) { launchNoticeShown.value = v }
        override suspend fun setLastLaunchUploadMs(v: Long) { lastLaunchUploadMs.value = v }
    }

    private fun samples() = listOf(
        LaunchSample("a.b", 1L, "speed", 1_000L, 500),
        LaunchSample("a.b", 1L, "speed", 2_000L, 520),
        LaunchSample("a.b", 1L, "speed", 3_000L, 510),
    )

    private fun client(
        outcome: ShareOutcome,
        sent: MutableList<Int>? = null,
        bodies: MutableList<String>? = null,
    ) = BenchmarkClient(
        baseUrl = "https://example.invalid",
        launchesUrl = "https://example.invalid/launches",
        http = { _, _, body ->
            val b = body!!
            sent?.add(org.json.JSONObject(b).getJSONArray("rows").length())
            bodies?.add(b)
            if (outcome == ShareOutcome.Sent) 201 else 500
        },
    )

    private fun uploader(
        store: LaunchStore,
        settings: LaunchShareStore,
        outcome: ShareOutcome = ShareOutcome.Sent,
        removalCalls: MutableList<Unit>? = null,
        now: Long = 1_000_000L,
        sent: MutableList<Int>? = null,
        bodies: MutableList<String>? = null,
        id: String = "0".repeat(32),
    ) = LaunchUploader(
        store = store,
        settings = settings,
        client = client(outcome, sent, bodies),
        removalId = {
            removalCalls?.add(Unit)
            id
        },
        now = { now },
        tvModel = { "Example TV" },
        api = 34,
        appVersion = "0.9.0",
    )

    @Test fun uploaderSendsOncePerDay() = runTest {
        val settings = FakeShareStore()
        val sent = mutableListOf<Int>()
        val first = uploader(FakeLaunchStore(samples()), settings, sent = sent)
        assertTrue(first.maybeUpload())
        assertEquals(listOf(1), sent)
        assertEquals(1_000_000L, settings.lastLaunchUploadMs.first())
        val second = uploader(FakeLaunchStore(samples()), settings, now = 1_000_000L + 3_600_000L, sent = sent)
        assertFalse(second.maybeUpload())
        assertEquals(listOf(1), sent)
        val nextDay = uploader(FakeLaunchStore(samples()), settings, now = 1_000_000L + 24 * 3_600_000L, sent = sent)
        assertTrue(nextDay.maybeUpload())
        assertEquals(listOf(1, 1), sent)
    }

    @Test fun uploaderSendsNothingWhenOff() = runTest {
        val settings = FakeShareStore(share = false)
        val sent = mutableListOf<Int>()
        val removalCalls = mutableListOf<Unit>()
        val u = uploader(FakeLaunchStore(samples()), settings, sent = sent, removalCalls = removalCalls)
        assertFalse(u.maybeUpload())
        assertTrue(sent.isEmpty())
        assertTrue(removalCalls.isEmpty())
        assertEquals(0L, settings.lastLaunchUploadMs.first())
    }

    @Test fun uploaderRetriesNextDayAfterFailure() = runTest {
        val settings = FakeShareStore()
        val failing = uploader(FakeLaunchStore(samples()), settings, outcome = ShareOutcome.Failed)
        assertFalse(failing.maybeUpload())
        assertEquals(0L, settings.lastLaunchUploadMs.first())
        val sent = mutableListOf<Int>()
        val retry = uploader(FakeLaunchStore(samples()), settings, sent = sent, now = 1_000_000L + 3_600_000L)
        assertTrue(retry.maybeUpload())
        assertEquals(listOf(1), sent)
    }

    @Test fun sentRowsCarryTheRealRemovalId() = runTest {
        val settings = FakeShareStore()
        val bodies = mutableListOf<String>()
        val u = uploader(FakeLaunchStore(samples()), settings, bodies = bodies, id = "abc123")
        assertTrue(u.maybeUpload())
        assertEquals(1, bodies.size)
        val rows = org.json.JSONObject(bodies.single()).getJSONArray("rows")
        for (i in 0 until rows.length()) {
            assertEquals("abc123", rows.getJSONObject(i).getString("removal_id"))
        }
    }

    @Test fun uploaderNoRowsNoRemovalId() = runTest {
        val settings = FakeShareStore()
        val removalCalls = mutableListOf<Unit>()
        val sent = mutableListOf<Int>()
        val u = uploader(FakeLaunchStore(emptyList()), settings, sent = sent, removalCalls = removalCalls)
        assertFalse(u.maybeUpload())
        assertTrue(sent.isEmpty())
        assertTrue(removalCalls.isEmpty())
    }

    @Test fun noticeShownOnce() = runTest {
        val settings = FakeShareStore(notice = false)
        assertFalse(settings.launchNoticeShown.first())
        settings.setLaunchNoticeShown(true)
        assertTrue(settings.launchNoticeShown.first())
    }

    @Test fun turnOffStopsSharing() = runTest {
        val settings = FakeShareStore(share = true)
        settings.setLaunchNoticeShown(true)
        settings.setShareLaunches(false)
        assertFalse(settings.shareLaunches.first())
        val sent = mutableListOf<Int>()
        val u = uploader(FakeLaunchStore(samples()), settings, sent = sent)
        assertFalse(u.maybeUpload())
        assertTrue(sent.isEmpty())
    }
}
