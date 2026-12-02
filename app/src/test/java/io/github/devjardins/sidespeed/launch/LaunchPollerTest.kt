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

    private fun poller(
        fake: FakeAdbBackend,
        store: FakeStore,
        helperUp: Boolean = true,
        dump: List<String>? = listOf("[a.b]", "  status=speed-profile"),
        versionOf: (String) -> Long? = { if (it == "a.b") 7L else null },
        now: () -> Long = { 1_796_187_944_000L },
    ) = LaunchPoller(ToolsCommands(fake) { helperUp }, store, { dump }, versionOf, now)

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
}
