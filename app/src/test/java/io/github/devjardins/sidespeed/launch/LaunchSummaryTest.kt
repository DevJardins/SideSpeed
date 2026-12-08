package io.github.devjardins.sidespeed.launch

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchSummaryTest {
    private class FakeSummaryStore(
        groups: List<ModelGroup> = emptyList(),
        fetchedAt: Long = 0L,
    ) : LaunchSummaryStore {
        val groupsFlow = MutableStateFlow(groups)
        val fetchedAtFlow = MutableStateFlow(fetchedAt)
        override val groups = groupsFlow
        override val fetchedAtMs = fetchedAtFlow
        override suspend fun save(groups: List<ModelGroup>, atMs: Long) {
            groupsFlow.value = groups
            fetchedAtFlow.value = atMs
        }
    }

    private fun body(vararg groups: String) = """{"updated_at":"2026-01-01T00:00:00Z","groups":[${groups.joinToString(",")}]}"""

    private fun group(model: String, pkg: String, filter: String, tvs: Int, median: Int) =
        """{"tv_model":"$model","package":"$pkg","filter":"$filter","tvs":$tvs,"median_ms":$median}"""

    @Test fun summaryKeepsOnlyThisModel() {
        val raw = body(
            group("Model X", "com.a.b", "speed", 8, 1000),
            group("Other", "com.a.b", "speed", 9, 1100),
        )
        assertEquals(
            listOf(ModelGroup("com.a.b", "speed", 8, 1000)),
            parseSummary(raw, "Model X"),
        )
    }

    @Test fun summaryDropsBadGroups() {
        val model = "Model X"
        assertEquals(
            listOf(ModelGroup("com.a.b", "speed", 1, 1000)),
            parseSummary(body(group(model, "com.a.b", "speed", 1, 1000)), model),
        )
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "com.a.b", "speed", 0, 1000)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "com.a.b", "speed", -1, 1000)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "com.a.b", "verify", 8, 1000)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "bad..pkg", "speed", 8, 1000)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "com.a.b", "speed", 8, 0)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary(body(group(model, "com.a.b", "speed", 8, 70000)), model))
        assertEquals(emptyList<ModelGroup>(), parseSummary("not json", model))
    }

    @Test fun fetchesAtMostDaily() = runTest {
        val store = FakeSummaryStore()
        var calls = 0
        val client = LaunchSummaryClient(
            store = store,
            now = { 1_000_000L },
            tvModel = { "Model X" },
            get = { calls++; body(group("Model X", "com.a.b", "speed", 8, 1000)) },
        )
        assertTrue(client.maybeFetch())
        assertFalse(client.maybeFetch())
        assertEquals(1, calls)
        val nextDay = LaunchSummaryClient(
            store = store,
            now = { 1_000_000L + 25 * 3_600_000L },
            tvModel = { "Model X" },
            get = { calls++; body(group("Model X", "com.a.b", "speed", 8, 1000)) },
        )
        assertTrue(nextDay.maybeFetch())
        assertEquals(2, calls)
        assertEquals(1_000_000L + 25 * 3_600_000L, store.fetchedAtMs.first())
    }

    @Test fun fetchSendsNoModel() = runTest {
        val store = FakeSummaryStore()
        val seen = mutableListOf<String>()
        val client = LaunchSummaryClient(
            store = store,
            now = { 1_000_000L },
            tvModel = { "Model X" },
            get = { url -> seen += url; """{"groups":[]}""" },
            url = "https://example.invalid/summary",
        )
        client.maybeFetch()
        assertEquals(listOf("https://example.invalid/summary"), seen)
    }

    @Test fun failedFetchSavesNothing() = runTest {
        val store = FakeSummaryStore()
        val client = LaunchSummaryClient(
            store = store,
            now = { 1_000_000L },
            tvModel = { "Model X" },
            get = { null },
        )
        assertFalse(client.maybeFetch())
        assertEquals(emptyList<ModelGroup>(), store.groups.first())
        assertEquals(0L, store.fetchedAtMs.first())
    }
}
