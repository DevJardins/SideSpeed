package io.github.devjardins.sidespeed.ui

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.launch.CompileTargets
import io.github.devjardins.sidespeed.launch.LaunchSample
import io.github.devjardins.sidespeed.launch.LaunchStore
import io.github.devjardins.sidespeed.launch.LaunchSummaryStore
import io.github.devjardins.sidespeed.launch.ModelGroup
import io.github.devjardins.sidespeed.launch.RecommendationsStore
import io.github.devjardins.sidespeed.launch.RemoteRecommendation
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import io.github.devjardins.sidespeed.ui.apps.AppsViewModel
import io.github.devjardins.sidespeed.ui.apps.BadgePill
import io.github.devjardins.sidespeed.ui.apps.headerCaption
import io.github.devjardins.sidespeed.ui.apps.selfOptimizedPill
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.status.BadgeSource
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.apps.Pill
import io.github.devjardins.sidespeed.ui.apps.PillTone
import io.github.devjardins.sidespeed.ui.apps.pillFor
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class AppsViewModelTest {
    private val nuvio = AppEntry("com.nuvio.tv", "Nuvio", null, 1L)
    private val store = AppEntry("com.store.app", "Store", "com.android.vending", 2L)

    private class Source(val apps: List<AppEntry>) : AppSource {
        var listThread: String? = null
        override fun list(): List<AppEntry> { listThread = Thread.currentThread().name; return apps }
        override fun find(pkg: String): AppEntry? = apps.firstOrNull { it.packageName == pkg }
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private class Badges(
        val result: () -> Map<String, StatusBadge>,
        val gate: CompletableDeferred<Unit>? = null,
    ) : BadgeSource {
        val calls = mutableListOf<Collection<String>>()
        override suspend fun badges(pkgs: Collection<String>): Map<String, StatusBadge> {
            calls += pkgs.toList()
            gate?.await()
            return result()
        }
    }

    private fun vm(src: AppSource, badges: BadgeSource = Badges({ emptyMap() })) =
        AppsViewModel(src, badges, Dispatchers.Unconfined)

    @Test fun oneStatusCallFillsAllPills() {
        val gate = CompletableDeferred<Unit>()
        val badges = Badges(
            { mapOf("com.nuvio.tv" to StatusBadge.SPEED_OK, "com.store.app" to StatusBadge.NEEDS_RECOMPILE) },
            gate,
        )
        val v = vm(Source(listOf(nuvio, store)), badges)
        v.load()
        // "Checking…" until the single call returns.
        assertTrue(v.state.value.statusLoading)
        assertEquals(BadgePill(R.string.apps_pill_checking, PillTone.NEUTRAL), v.pill("com.nuvio.tv"))
        assertEquals(BadgePill(R.string.apps_pill_checking, PillTone.NEUTRAL), v.pill("com.store.app"))
        gate.complete(Unit)
        assertEquals(1, badges.calls.size)
        assertEquals(setOf("com.nuvio.tv", "com.store.app"), badges.calls.single().toSet())
        assertEquals(BadgePill(R.string.apps_pill_speed_ok, PillTone.OK), v.pill("com.nuvio.tv"))
        assertEquals(
            BadgePill(R.string.apps_pill_not_compiled, PillTone.WARN, icon = SsIconKind.WARNING),
            v.pill("com.store.app"),
        )
    }

    @Test fun statusFailureMeansNoPills() {
        val v = vm(Source(listOf(nuvio, store)), Badges({ throw java.io.IOException("helper gone") }))
        v.load()
        assertFalse(v.state.value.statusLoading)
        assertNull(v.pill("com.nuvio.tv"))
        assertNull(v.pill("com.store.app"))
        assertFalse(v.state.value.loading)
    }

    @Test fun pillLabels() {
        val speedOk = pillFor(false, StatusBadge.SPEED_OK)!!
        assertEquals(BadgePill(R.string.apps_pill_speed_ok, PillTone.OK), speedOk)
        assertEquals("speed ✓", UiText.Res(speedOk.label).english())

        val speedProfile = pillFor(false, StatusBadge.SPEED_PROFILE)!!
        assertEquals(BadgePill(R.string.apps_pill_speed_profile, PillTone.WARN), speedProfile)
        assertEquals("speed-profile", UiText.Res(speedProfile.label).english())
        assertEquals(null, speedProfile.icon)

        val notCompiled = pillFor(false, StatusBadge.NEEDS_RECOMPILE)!!
        assertEquals(
            BadgePill(R.string.apps_pill_not_compiled, PillTone.WARN, icon = SsIconKind.WARNING),
            notCompiled,
        )
        assertEquals("Not compiled", UiText.Res(notCompiled.label).english())

        assertNull(pillFor(false, StatusBadge.UNKNOWN))
        assertNull(pillFor(false, null))

        val checking = pillFor(true, null)!!
        assertEquals(BadgePill(R.string.apps_pill_checking, PillTone.NEUTRAL), checking)
        assertEquals("Checking…", UiText.Res(checking.label).english())

        // A reload keeps the known badge instead of flashing "Checking…".
        assertEquals(BadgePill(R.string.apps_pill_speed_ok, PillTone.OK), pillFor(true, StatusBadge.SPEED_OK))
    }

    @Test fun selfOptimizedPillStates() {
        // Matching record: SideSpeed itself is optimized.
        val ok = selfOptimizedPill(SelfCompile(42L, 100L), 42L, 100L, false)!!
        assertEquals(PillTone.OK, ok.tone)
        assertEquals("SideSpeed optimized", ok.label.english())
        // No record yet: optimizes itself when left.
        val uncompiled = selfOptimizedPill(null, 42L, 100L, false)!!
        assertEquals(PillTone.NEUTRAL, uncompiled.tone)
        assertEquals("SideSpeed optimizes itself when you leave", uncompiled.label.english())
        // Stale record from an older version.
        val staleVersion = selfOptimizedPill(SelfCompile(41L, 100L), 42L, 100L, false)!!
        assertEquals(PillTone.NEUTRAL, staleVersion.tone)
        assertEquals("SideSpeed optimizes itself when you leave", staleVersion.label.english())
        // Stale record from an older update of the same version.
        val staleTime = selfOptimizedPill(SelfCompile(42L, 99L), 42L, 100L, false)!!
        assertEquals(PillTone.NEUTRAL, staleTime.tone)
        assertEquals("SideSpeed optimizes itself when you leave", staleTime.label.english())
        // Debuggable builds show nothing: ART won't compile them.
        assertNull(selfOptimizedPill(SelfCompile(42L, 100L), 42L, 100L, true))
        assertNull(selfOptimizedPill(null, 42L, 100L, true))
    }

    @Test fun headerCaptionCombinations() {
        assertEquals(
            "This TV: 192.168.5.140 · 100.79.202.46 · Maintenance: 11 waiting",
            headerCaption(UiText.Raw("This TV: 192.168.5.140 · 100.79.202.46"), UiText.Raw("Maintenance: 11 waiting"))?.english(),
        )
        assertEquals(
            "This TV: 192.168.5.140",
            headerCaption(UiText.Raw("This TV: 192.168.5.140"), null)?.english(),
        )
        assertEquals(
            "Maintenance: 11 waiting",
            headerCaption(null, UiText.Raw("Maintenance: 11 waiting"))?.english(),
        )
        assertNull(headerCaption(null, null))
    }

    @Test fun findAppValidation() {
        val v = vm(Source(listOf(nuvio)))
        assertNull(v.findApp("com.foo; reboot"))
        assertNull(v.findApp("com.not.here"))
        assertEquals(nuvio, v.findApp(" com.nuvio.tv "))
    }

    @Test fun listRunsOnInjectedIoDispatcherNotMain() {
        val exec = Executors.newSingleThreadExecutor { Thread(it, "io-test") }
        try {
            val src = Source(listOf(store, nuvio))
            val v = AppsViewModel(src, Badges({ emptyMap() }), exec.asCoroutineDispatcher())
            v.load()
            runBlocking { withTimeout(10_000) { v.state.first { !it.loading } } }
            assertTrue(src.listThread!!.startsWith("io-test"))
            assertEquals(listOf(nuvio, store), v.state.value.apps)
            assertTrue(v.state.value.apps.first().isSideloaded)
        } finally {
            exec.shutdownNow()
        }
    }

    @Test fun learnedAvailableReactsToIncomingRecommendations() = runBlocking {
        val recs = MutableStateFlow<List<RemoteRecommendation>>(emptyList())
        val targets = CompileTargets(
            launches = object : LaunchStore {
                override val samples = MutableStateFlow<List<LaunchSample>>(emptyList())
                override val lastReadMs = MutableStateFlow(0L)
                override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) {}
            },
            summary = object : LaunchSummaryStore {
                override val groups = MutableStateFlow<List<ModelGroup>>(emptyList())
                override val fetchedAtMs = MutableStateFlow(0L)
                override suspend fun save(groups: List<ModelGroup>, atMs: Long) {}
            },
            maintenance = FakeMaintenanceStore(),
            recommendations = object : RecommendationsStore {
                override val items = recs
                override val fetchedAtMs = MutableStateFlow(0L)
                override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) {}
            },
        )
        val v = AppsViewModel(
            Source(listOf(nuvio)),
            Badges({ emptyMap() }),
            Dispatchers.Unconfined,
            maintenance = FakeMaintenanceStore(),
            targets = targets,
        )
        v.load()
        withTimeout(10_000) { v.state.first { !it.loading } }
        assertFalse(v.learnedAvailable.value)

        recs.value = listOf(
            RemoteRecommendation(nuvio.packageName, CompileMode.SPEED_PROFILE, confirmed = true, devices = 2, forModel = false),
        )
        withTimeout(10_000) { v.learnedAvailable.first { it } }
        assertTrue(v.learnedAvailable.value)

        recs.value = emptyList()
        withTimeout(10_000) { v.learnedAvailable.first { !it } }
        assertFalse(v.learnedAvailable.value)
    }
}
