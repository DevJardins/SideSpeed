package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    private val pkg = "com.example.game"

    private fun targets(store: FakeMaintenanceStore) = CompileTargets(
        launches = FakeLaunchStore(emptyList()),
        summary = FakeSummaryStore(emptyList()),
        maintenance = store,
    )

    @Test fun choosingTheAutoPickClearsManual() = runTest {
        val store = FakeMaintenanceStore()
        store.setManualMode(pkg, CompileMode.SPEED_PROFILE)
        targets(store).recordChoice(pkg, 1L, CompileMode.SPEED)
        assertNull(store.manualModes.first()[pkg])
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
