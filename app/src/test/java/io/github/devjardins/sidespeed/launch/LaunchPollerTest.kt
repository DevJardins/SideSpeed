package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.adb.FakeAdbBackend
import io.github.devjardins.sidespeed.tools.ToolsCommands
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPollerTest {
    private class FakeStore : LaunchStore {
        private val _samples = MutableStateFlow(emptyList<LaunchSample>())
        override val samples: Flow<List<LaunchSample>> = _samples
        private val _lastRead = MutableStateFlow(0L)
        override val lastReadMs: Flow<Long> = _lastRead
        var adds = 0

        override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) {
            adds++
            _samples.value = _samples.value + new
            _lastRead.value = maxOf(_lastRead.value, readUpToMs)
        }

        fun seed(samples: List<LaunchSample>, lastRead: Long) {
            _samples.value = samples
            _lastRead.value = lastRead
        }
    }

    private class FakeReading : LaunchReadingStore {
        private val _off = MutableStateFlow(false)
        override val readingOff: Flow<Boolean> = _off
        private val _pending = MutableStateFlow(false)
        override val pendingLogRevoke: Flow<Boolean> = _pending

        override suspend fun setReadingOff(v: Boolean) { _off.value = v }
        override suspend fun setPendingLogRevoke(v: Boolean) { _pending.value = v }
    }

    private fun poller(
        fake: FakeAdbBackend,
        store: FakeStore,
        helperUp: Boolean = true,
        dump: List<String>? = listOf("[a.b]", "  status=speed-profile"),
        versionOf: (String) -> Long? = { if (it == "a.b") 7L else null },
        now: () -> Long = { 1_796_187_944_000L },
        reading: FakeReading = FakeReading(),
        appLog: AppLogReader? = null,
        canGrant: suspend () -> Boolean = { false },
        hasReadLogs: () -> Boolean = { true },
    ) = LaunchPoller(ToolsCommands(fake) { helperUp }, store, { dump }, versionOf, now, reading, appLog, canGrant, hasReadLogs)

    @Test fun pollTagsWithCurrentFilter() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(1, poller(fake, store).pollOnce())
        assertEquals(
            listOf(LaunchSample("a.b", 7L, "speed-profile", 1_796_187_943_402L, 736)),
            store.samples.first(),
        )
        assertEquals(1_796_187_943_402L, store.lastReadMs.first())
    }

    @Test fun concurrentPollsStoreEachLaunchOnce() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        val p = LaunchPoller(
            ToolsCommands(fake) { true },
            store,
            { yield(); listOf("[a.b]", "  status=speed-profile") },
            { 7L },
            { 1_796_187_944_000L },
            FakeReading(),
        )
        listOf(async { p.pollOnce() }, async { p.pollOnce() }).awaitAll()
        assertEquals(1, store.samples.first().size)
    }

    @Test fun pollDropsWarmLaunches() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 0") to 0 }
        assertEquals(0, poller(fake, store).pollOnce())
        assertTrue(store.samples.first().isEmpty())
    }

    @Test fun pollSkipsAlreadyReadLines() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        store.seed(emptyList(), 1_796_187_943_402L)
        fake.on("launch-log 1796187943") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(0, poller(fake, store).pollOnce())
        assertTrue(store.samples.first().isEmpty())
    }

    @Test fun pollDropsUninstalledApps() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796187943402 c.d 500 1") to 0 }
        assertEquals(0, poller(fake, store).pollOnce())
        assertTrue(store.samples.first().isEmpty())
        assertEquals(1_796_187_943_402L, store.lastReadMs.first())
    }

    @Test fun pollWithHelperDownChangesNothing() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        val prior = listOf(LaunchSample("a.b", 7L, "speed-profile", 1_000L, 100))
        store.seed(prior, 1_000L)
        assertEquals(0, poller(fake, store, helperUp = false).pollOnce())
        assertEquals(prior, store.samples.first())
        assertEquals(1_000L, store.lastReadMs.first())
        assertEquals(0, store.adds)
        assertTrue(fake.commands.isEmpty())
    }

    @Test fun pollAsksSinceLastRead() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        store.seed(emptyList(), 1_796_187_942_402L)
        fake.on("launch-log 1796187942") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(1, poller(fake, store).pollOnce())
        assertEquals(listOf("launch-log 1796187942"), fake.commands)
    }

    @Test fun appReaderUnusedWhenHelperUp() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        var execCalled = false
        val appLog = AppLogReader(exec = { execCalled = true; listOf("1796187943402 a.b 999 1") }, permitted = { true })
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(1, poller(fake, store, appLog = appLog).pollOnce())
        assertFalse(execCalled)
        assertEquals(
            listOf(LaunchSample("a.b", 7L, "speed-profile", 1_796_187_943_402L, 736)),
            store.samples.first(),
        )
    }

    @Test fun appReaderUnusedWhenNotPermitted() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        var execCalled = false
        val appLog = AppLogReader(exec = { execCalled = true; listOf("1796187943402 a.b 736 1") }, permitted = { false })
        assertEquals(0, poller(fake, store, helperUp = false, appLog = appLog).pollOnce())
        assertFalse(execCalled)
        assertTrue(store.samples.first().isEmpty())
        assertEquals(0L, store.lastReadMs.first())
        assertTrue(fake.commands.isEmpty())
    }

    @Test fun appReaderUsedWhenHelperDown() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        val appLog = AppLogReader(
            exec = {
                listOf(
                    "1796187942.684   514   546 I am_proc_start: [0,11819,10127,a.b,next-top-activity,{a.b/a.b.Main}]",
                    "1796187943.402   514   532 I wm_activity_launch_time: [0,85764727,a.b/a.b.Main,736]",
                    "1796187955.000   514   532 I wm_activity_launch_time: [0,85764727,a.b/a.b.Main,100]",
                )
            },
            permitted = { true },
        )
        // The log's newest line must be dated at or before now: a line from the
        // future is a clock jump, and the watermark must not advance over it.
        assertEquals(1, poller(fake, store, helperUp = false, appLog = appLog, now = { 1_796_187_956_000L }).pollOnce())
        assertEquals(
            listOf(LaunchSample("a.b", 7L, "speed-profile", 1_796_187_943_402L, 736)),
            store.samples.first(),
        )
        assertEquals(1_796_187_955_000L, store.lastReadMs.first())
        assertTrue(fake.commands.isEmpty())
    }

    @Test fun readingOffStopsPolling() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        val reading = FakeReading()
        reading.setReadingOff(true)
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(0, poller(fake, store, reading = reading).pollOnce())
        assertTrue(store.samples.first().isEmpty())
        assertEquals(0, store.adds)
        assertTrue(fake.commands.isEmpty())
    }

    @Test fun addExternalTagsLikeAPoll() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        store.seed(emptyList(), 1_796_187_943_400L)
        val p = poller(fake, store)
        val added = p.addExternal(
            listOf(
                LaunchTuple(1_796_187_943_399L, "a.b", 500, true),
                LaunchTuple(1_796_187_943_401L, "a.b", 100, false),
                LaunchTuple(1_796_187_943_401L, "c.d", 100, true),
                LaunchTuple(1_796_187_943_402L, "a.b", 736, true),
            ),
        )
        assertEquals(1, added)
        assertEquals(
            listOf(LaunchSample("a.b", 7L, "speed-profile", 1_796_187_943_402L, 736)),
            store.samples.first(),
        )
        assertEquals(1_796_187_943_402L, store.lastReadMs.first())
        assertTrue(fake.commands.isEmpty())
    }

    @Test fun addExternalRespectsReadingOff() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        val reading = FakeReading()
        reading.setReadingOff(true)
        val p = poller(fake, store, helperUp = false, reading = reading)
        assertEquals(0, p.addExternal(listOf(LaunchTuple(1_796_187_943_402L, "a.b", 736, true))))
        assertTrue(store.samples.first().isEmpty())
        assertEquals(0, store.adds)
    }

    @Test fun grantsReadLogsWhenHelperUpAndUngranted() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        fake.on("grant-read-logs") { emptyList<String>() to 0 }
        val p = poller(fake, store, canGrant = { true }, hasReadLogs = { false })
        assertEquals(1, p.pollOnce())
        assertEquals(listOf("launch-log 0", "grant-read-logs"), fake.commands)
        val p2 = poller(fake, store, canGrant = { true }, hasReadLogs = { true })
        assertEquals(0, p2.pollOnce())
        assertEquals(listOf("launch-log 0", "grant-read-logs", "launch-log 1796187943"), fake.commands)
    }

    @Test fun noGrantWhenHelperDownOrAlreadyGranted() = runTest {
        val down = FakeAdbBackend()
        val downStore = FakeStore()
        assertEquals(
            0,
            poller(down, downStore, helperUp = false, canGrant = { true }, hasReadLogs = { false }).pollOnce(),
        )
        assertTrue(down.commands.isEmpty())

        val granted = FakeAdbBackend()
        val grantedStore = FakeStore()
        granted.on("launch-log 0") { listOf("1796187943402 a.b 736 1") to 0 }
        assertEquals(1, poller(granted, grantedStore, canGrant = { true }, hasReadLogs = { true }).pollOnce())
        assertEquals(listOf("launch-log 0"), granted.commands)
    }

    @Test fun retryPendingRevokeWhenHelperUp() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        val reading = FakeReading()
        reading.setReadingOff(true)
        reading.setPendingLogRevoke(true)
        fake.on("revoke-read-logs") { emptyList<String>() to 0 }
        assertEquals(0, poller(fake, store, reading = reading).pollOnce())
        assertEquals(listOf("revoke-read-logs"), fake.commands)
        assertEquals(false, reading.pendingLogRevoke.first())
    }

    @Test fun futureTuplesDoNotPinWatermark() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        fake.on("launch-log 0") { listOf("1796191544000 a.b 736 1", "1796187943402 a.b 500 1") to 0 }
        assertEquals(1, poller(fake, store).pollOnce())
        assertEquals(
            listOf(LaunchSample("a.b", 7L, "speed-profile", 1_796_187_943_402L, 500)),
            store.samples.first(),
        )
        assertEquals(1_796_187_943_402L, store.lastReadMs.first())
    }

    @Test fun addExternalIgnoresFutureTuplesForWatermark() = runTest {
        val fake = FakeAdbBackend()
        val store = FakeStore()
        store.seed(emptyList(), 1_796_187_942_000L)
        val p = poller(fake, store)
        val added = p.addExternal(listOf(LaunchTuple(1_796_191_544_000L, "a.b", 736, true)))
        assertEquals(0, added)
        assertTrue(store.samples.first().isEmpty())
        assertEquals(1_796_187_942_000L, store.lastReadMs.first())
        assertEquals(0, store.adds)
    }
}
