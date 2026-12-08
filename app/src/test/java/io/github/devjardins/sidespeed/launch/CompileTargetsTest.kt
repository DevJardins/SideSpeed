package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompileTargetsTest {
    private class FakeLaunchStore(initial: List<LaunchSample>) : LaunchStore {
        override val samples = MutableStateFlow(initial)
        override val lastReadMs = MutableStateFlow(0L)
        override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) = Unit
    }

    private class FakeSummaryStore(initial: List<ModelGroup>) : LaunchSummaryStore {
        override val groups = MutableStateFlow(initial)
        override val fetchedAtMs = MutableStateFlow(0L)
        override suspend fun save(groups: List<ModelGroup>, atMs: Long) = Unit
    }

    private class FakeRecommendationsStore(initial: List<RemoteRecommendation>) : RecommendationsStore {
        override val items = MutableStateFlow(initial)
        override val fetchedAtMs = MutableStateFlow(0L)
        override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) = Unit
    }

    private val pkg = "com.example.game"

    private fun targets(
        store: FakeMaintenanceStore,
        samples: List<LaunchSample> = emptyList(),
        groups: List<ModelGroup> = emptyList(),
        recommendations: List<RemoteRecommendation> = emptyList(),
    ) = CompileTargets(
        launches = FakeLaunchStore(samples),
        summary = FakeSummaryStore(groups),
        maintenance = store,
        recommendations = FakeRecommendationsStore(recommendations),
    )

    @Test fun choosingSpeedPinsManualEvenWhenAutoMatches() = runTest {
        val store = FakeMaintenanceStore()
        val recs = MutableStateFlow<List<RemoteRecommendation>>(emptyList())
        val t = CompileTargets(
            launches = FakeLaunchStore(emptyList()),
            summary = FakeSummaryStore(emptyList()),
            maintenance = store,
            recommendations = object : RecommendationsStore {
                override val items = recs
                override val fetchedAtMs = MutableStateFlow(0L)
                override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) = Unit
            },
        )
        t.recordChoice(pkg, 1L, CompileMode.SPEED)
        assertEquals(CompileMode.SPEED, store.manualModes.first()[pkg])

        recs.value = listOf(RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = true, devices = 5, forModel = true))
        assertEquals(Pick(CompileMode.SPEED, PickReason.MANUAL), t.current(pkg, 1L))
    }

    @Test fun clearingManualOverrideReturnsToAuto() = runTest {
        val store = FakeMaintenanceStore()
        val recs = listOf(
            RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = true, devices = 5, forModel = true),
        )
        val t = targets(store, recommendations = recs)
        t.setManualOverride(pkg, CompileMode.SPEED)
        assertEquals(Pick(CompileMode.SPEED, PickReason.MANUAL), t.current(pkg, 1L))
        t.setManualOverride(pkg, null)
        assertNull(store.manualModes.first()[pkg])
        assertEquals(Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 5), t.current(pkg, 1L))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun learnedDataChangesEmitsWhenAnySourceUpdates() = runTest(UnconfinedTestDispatcher()) {
        val samples = MutableStateFlow<List<LaunchSample>>(emptyList())
        val groups = MutableStateFlow<List<ModelGroup>>(emptyList())
        val recs = MutableStateFlow<List<RemoteRecommendation>>(emptyList())
        val t = CompileTargets(
            launches = object : LaunchStore {
                override val samples = samples
                override val lastReadMs = MutableStateFlow(0L)
                override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) = Unit
            },
            summary = object : LaunchSummaryStore {
                override val groups = groups
                override val fetchedAtMs = MutableStateFlow(0L)
                override suspend fun save(groups: List<ModelGroup>, atMs: Long) = Unit
            },
            maintenance = FakeMaintenanceStore(),
            recommendations = object : RecommendationsStore {
                override val items = recs
                override val fetchedAtMs = MutableStateFlow(0L)
                override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) = Unit
            },
        )
        var emissions = 0
        val job = backgroundScope.launch { t.learnedDataChanges.collect { emissions++ } }
        assertEquals(1, emissions)

        samples.value = listOf(LaunchSample(pkg, 1L, "speed", 10L, 500))
        assertEquals(2, emissions)

        groups.value = listOf(ModelGroup(pkg, "speed", 1, 500))
        assertEquals(3, emissions)

        recs.value = listOf(RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = true, devices = 2, forModel = false))
        assertEquals(4, emissions)
        job.cancel()
    }

    @Test fun choosingOtherModeSetsManual() = runTest {
        val store = FakeMaintenanceStore()
        targets(store).recordChoice(pkg, 1L, CompileMode.SPEED_PROFILE)
        assertEquals(CompileMode.SPEED_PROFILE, store.manualModes.first()[pkg])
    }

    @Test fun seedKeepsOnlySpeedProfileOnce() = runTest {
        val store = FakeMaintenanceStore()
        store.seedManualModes(mapOf("a.b" to CompileMode.SPEED_PROFILE, "c.d" to CompileMode.SPEED))
        assertEquals(mapOf("a.b" to CompileMode.SPEED_PROFILE), store.manualModes.first())
        assertTrue(store.manualModesSeeded.first())
        store.seedManualModes(mapOf("e.f" to CompileMode.SPEED_PROFILE))
        assertEquals(mapOf("a.b" to CompileMode.SPEED_PROFILE), store.manualModes.first())
    }

    @Test fun currentSeedsBeforeFirstPick() = runTest {
        val store = FakeMaintenanceStore()
        val t = CompileTargets(
            launches = FakeLaunchStore(emptyList()),
            summary = FakeSummaryStore(emptyList()),
            maintenance = store,
            lastCompiles = { mapOf(pkg to CompileMode.SPEED_PROFILE) },
        )
        assertEquals(Pick(CompileMode.SPEED_PROFILE, PickReason.MANUAL), t.current(pkg, 1L))
    }

    @Test fun learnedOffUsesDefaultUnlessManual() = runTest {
        val groups = listOf(
            ModelGroup(pkg, "speed", 1, 120),
            ModelGroup(pkg, "speed-profile", 1, 100),
        )
        val store = FakeMaintenanceStore()
        store.setLearnedPicks(false)
        assertEquals(Pick(CompileMode.SPEED, PickReason.DEFAULT), targets(store, groups = groups).current(pkg, 1L))
        store.setManualMode(pkg, CompileMode.SPEED_PROFILE)
        assertEquals(Pick(CompileMode.SPEED_PROFILE, PickReason.MANUAL), targets(store, groups = groups).current(pkg, 1L))
    }

    @Test fun hasLearnedIgnoresSwitch() = runTest {
        val groups = listOf(
            ModelGroup(pkg, "speed", 1, 120),
            ModelGroup(pkg, "speed-profile", 1, 100),
        )
        val store = FakeMaintenanceStore()
        store.setLearnedPicks(false)
        assertTrue(targets(store, groups = groups).hasLearned(pkg, 1L))
        assertFalse(targets(FakeMaintenanceStore()).hasLearned(pkg, 1L))
    }

    @Test fun globalRecommendationAppliesWhenLearnedOnAndRespectsSwitch() = runTest {
        val recs = listOf(
            RemoteRecommendation(pkg, CompileMode.SPEED_PROFILE, confirmed = true, devices = 4, forModel = false),
        )
        val store = FakeMaintenanceStore()
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.GLOBAL, tvs = 4),
            targets(store, recommendations = recs).current(pkg, 1L),
        )
        assertTrue(targets(store, recommendations = recs).hasLearned(pkg, 1L))
        store.setLearnedPicks(false)
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            targets(store, recommendations = recs).current(pkg, 1L),
        )
        assertTrue(targets(store, recommendations = recs).hasLearned(pkg, 1L))
    }

    @Test fun recordChoiceSurvivesLaterSeed() = runTest {
        val store = FakeMaintenanceStore()
        val t = CompileTargets(
            launches = FakeLaunchStore(emptyList()),
            summary = FakeSummaryStore(emptyList()),
            maintenance = store,
            lastCompiles = { mapOf("a.b" to CompileMode.SPEED_PROFILE) },
        )
        t.recordChoice(pkg, 1L, CompileMode.SPEED_PROFILE)
        t.current(pkg, 1L)
        assertEquals(
            mapOf("a.b" to CompileMode.SPEED_PROFILE, pkg to CompileMode.SPEED_PROFILE),
            store.manualModes.first(),
        )
    }
}
