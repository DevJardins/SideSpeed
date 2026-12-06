package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.compile.CompileMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsTest {
    private class FakeRecommendationsStore(
        items: List<RemoteRecommendation> = emptyList(),
        fetchedAt: Long = 0L,
    ) : RecommendationsStore {
        val itemsFlow = MutableStateFlow(items)
        val fetchedAtFlow = MutableStateFlow(fetchedAt)
        override val items = itemsFlow
        override val fetchedAtMs = fetchedAtFlow
        override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) {
            itemsFlow.value = items
            fetchedAtFlow.value = atMs
        }
    }

    @Test fun parsesByTvOverGlobalAndRequiresConfirmedForGlobal() {
        val raw = """
            {
              "updated_at": "2026-12-06T00:00:00Z",
              "global": {
                "com.example.both": {"mode": "speed", "confidence": "confirmed", "devices": 10},
                "com.example.globalconfirmed": {"mode": "speed-profile", "confidence": "confirmed", "devices": 4},
                "com.example.globalearly": {"mode": "speed-profile", "confidence": "early", "devices": 1},
                "com.example.keepdefault": {"mode": "keep-default", "confidence": "confirmed", "devices": 6}
              },
              "by_tv": {
                "Model X": {
                  "com.example.both": {"mode": "speed-profile", "confidence": "early", "devices": 1},
                  "com.example.modelonly": {"mode": "speed", "confidence": "early", "devices": 2},
                  "bad..pkg": {"mode": "speed", "confidence": "confirmed", "devices": 3}
                },
                "Other TV": {
                  "com.example.other": {"mode": "speed", "confidence": "confirmed", "devices": 5}
                }
              }
            }
        """.trimIndent()

        val parsed = parseRecommendations(raw, "Model X")
        assertEquals(
            listOf(
                RemoteRecommendation("com.example.both", CompileMode.SPEED_PROFILE, confirmed = false, devices = 1, forModel = true),
                RemoteRecommendation("com.example.globalconfirmed", CompileMode.SPEED_PROFILE, confirmed = true, devices = 4, forModel = false),
                RemoteRecommendation("com.example.modelonly", CompileMode.SPEED, confirmed = false, devices = 2, forModel = true),
            ),
            parsed,
        )
    }

    @Test fun roundTripsStoredRecommendationsAndDropsMalformedJson() {
        val items = listOf(
            RemoteRecommendation("com.a.one", CompileMode.SPEED_PROFILE, confirmed = false, devices = 2, forModel = true),
            RemoteRecommendation("com.b.two", CompileMode.SPEED, confirmed = true, devices = 5, forModel = false),
        )
        assertEquals(items, parseStoredRecommendations(encodeRecommendations(items)))
        assertEquals(emptyList<RemoteRecommendation>(), parseRecommendations("not json", "Model X"))
        assertEquals(emptyList<RemoteRecommendation>(), parseStoredRecommendations("not json"))
    }

    @Test fun fetchesAtMostDailyAndSendsNoModel() = runTest {
        val store = FakeRecommendationsStore()
        val urls = mutableListOf<String>()
        val payload = """{"global":{"com.a.b":{"mode":"speed-profile","confidence":"confirmed","devices":4}},"by_tv":{}}"""
        val client = RecommendationsClient(
            store = store,
            now = { 1_000_000L },
            tvModel = { "Model X" },
            get = { url -> urls += url; payload },
            url = "https://example.invalid/recommendations",
        )
        assertTrue(client.maybeFetch())
        assertFalse(client.maybeFetch())
        assertEquals(listOf("https://example.invalid/recommendations"), urls)
        assertEquals(1, store.items.first().size)

        val nextDay = RecommendationsClient(
            store = store,
            now = { 1_000_000L + 25 * 3_600_000L },
            tvModel = { "Model X" },
            get = { url -> urls += url; payload },
            url = "https://example.invalid/recommendations",
        )
        assertTrue(nextDay.maybeFetch())
        assertEquals(2, urls.size)
    }

    @Test fun failedFetchSavesNothing() = runTest {
        val store = FakeRecommendationsStore()
        val client = RecommendationsClient(
            store = store,
            now = { 1_000_000L },
            tvModel = { "Model X" },
            get = { null },
        )
        assertFalse(client.maybeFetch())
        assertEquals(emptyList<RemoteRecommendation>(), store.items.first())
        assertEquals(0L, store.fetchedAtMs.first())
    }

    @Test fun pickTargetUsesRecommendationFallbackWithCorrectPrecedence() {
        val pkg = "com.example.app"
        val modelRec = RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = false, devices = 2, forModel = true)
        val globalRec = RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = true, devices = 5, forModel = false)
        val unconfirmedGlobal = RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = false, devices = 1, forModel = false)

        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 2),
            pickTarget(null, emptyList(), 1L, emptyList(), modelRec),
        )
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.GLOBAL, tvs = 5),
            pickTarget(null, emptyList(), 1L, emptyList(), globalRec),
        )
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, emptyList(), 1L, emptyList(), unconfirmedGlobal),
        )
        // Manual choice still wins over recommendation.
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.MANUAL),
            pickTarget(CompileMode.SPEED, emptyList(), 1L, emptyList(), globalRec),
        )
    }
}
