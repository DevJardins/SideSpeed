package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.testing.english
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val STOCK = HomeComponent("com.example.stock", "com.example.stock.MainActivity")
private val OTHER = HomeComponent("com.example.other", "com.example.other.HomeActivity")
private val THIRD = HomeComponent("com.example.third", "com.example.third.HomeActivity")

private class FakeHomeQueries(
    var current: HomeComponent?,
    var all: List<Launcher>,
    val disabled: MutableSet<String> = mutableSetOf(),
) : HomeQueries {
    override fun currentHome(): HomeComponent? = current
    override fun homeLaunchers(): List<Launcher> = all
    override fun isPackageDisabled(pkg: String): Boolean = pkg in disabled
}

private class FakeHomeCommands(private val queries: FakeHomeQueries) : HomeCommands {
    val calls = mutableListOf<String>()
    var setHomeResult: ToolResult<Unit> = ToolResult.Ok(Unit)
    var enableResult: ToolResult<Unit> = ToolResult.Ok(Unit)
    var flipOnSetHome: Boolean = true
    /** When true, a successful set-home leaves resolve ambiguous (current stays null) and moves only the role holder. */
    var stayAmbiguousOnSetHome: Boolean = false
    var roleHolder: String? = null
    var roleHolderResult: ToolResult<String?>? = null

    override suspend fun setHome(pkg: String, cls: String): ToolResult<Unit> {
        calls += "set-home $pkg $cls"
        if (setHomeResult is ToolResult.Ok && flipOnSetHome) {
            roleHolder = pkg
            if (stayAmbiguousOnSetHome) queries.current = null else queries.current = HomeComponent(pkg, cls)
        }
        return setHomeResult
    }

    override suspend fun homeRoleHolder(): ToolResult<String?> =
        roleHolderResult ?: ToolResult.Ok(roleHolder)

    override suspend fun enablePackage(pkg: String): ToolResult<Unit> {
        calls += "pm enable $pkg"
        if (enableResult is ToolResult.Ok) queries.disabled -= pkg
        return enableResult
    }
}

private class FakeHomeStore : ToolsStore {
    val original = MutableStateFlow<String?>(null)
    override val cleanupThreshold: Flow<CleanupThreshold> = MutableStateFlow(CleanupThreshold.OFF)
    override suspend fun setCleanupThreshold(t: CleanupThreshold) {}
    override val lastCleanup: Flow<CleanupRecord?> = MutableStateFlow(null)
    override suspend fun setLastCleanup(r: CleanupRecord) {}
    override fun launchResult(pkg: String): Flow<LaunchResult?> = MutableStateFlow(null)
    override fun launchResults(): Flow<Map<String, LaunchResult>> = MutableStateFlow(emptyMap())
    override suspend fun setLaunchResult(r: LaunchResult) {}
    override val animationOriginals: Flow<AnimationOriginals?> = MutableStateFlow(null)
    override suspend fun setAnimationOriginals(o: AnimationOriginals?) {}
    override val restorePending: Flow<RestorePending?> = MutableStateFlow(null)
    override suspend fun setRestorePending(r: RestorePending?) {}
    override val homeCompilePending: Flow<HomeCompilePending?> = MutableStateFlow(null)
    override suspend fun setHomeCompilePending(r: HomeCompilePending?) {}
    override val updateDismissedVersion: Flow<String?> = MutableStateFlow(null)
    override suspend fun setUpdateDismissedVersion(v: String) {}
    override suspend fun clearUpdateDismissedVersion() {}
    override val updateLastCheckMs: Flow<Long> = MutableStateFlow(0L)
    override val updateLatestVersion: Flow<String?> = MutableStateFlow(null)
    override suspend fun setUpdateCheck(atMs: Long, latest: String?) {}
    override val originalHome: Flow<String?> = original
    override suspend fun setOriginalHome(v: String?) { original.value = v }
    override val extrasDisabled: Flow<List<DisabledRecord>> = MutableStateFlow(emptyList())
    override suspend fun addExtrasDisabled(record: DisabledRecord) {}
    override suspend fun removeExtrasDisabled(pkg: String) {}
    override val extrasDismissedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
    override suspend fun addExtrasDismissedSuggestion(folderId: String) {}
    override val extrasAcceptedSuggestions: Flow<Set<String>> = MutableStateFlow(emptySet())
    override suspend fun addExtrasAcceptedSuggestion(folderId: String) {}

    private val removalId = MutableStateFlow<String?>(null)
    private val sharedAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val pointerDone = MutableStateFlow(false)
    override val benchmarkRemovalId: Flow<String?> = removalId
    override suspend fun ensureBenchmarkRemovalId(): String =
        removalId.value ?: newRemovalId().also { removalId.value = it }
    override suspend fun setBenchmarkRemovalId(id: String) { removalId.value = id }
    override suspend fun clearBenchmarkRemovalId() {
        removalId.value = null
        sharedAt.value = emptyMap()
    }
    override fun benchmarkSharedAt(pkg: String): Flow<Long?> = sharedAt.map { it[pkg] }
    override suspend fun setBenchmarkSharedAt(pkg: String, atMs: Long) { sharedAt.value += pkg to atMs }
    override val benchmarkPointerDone: Flow<Boolean> = pointerDone
    override suspend fun setBenchmarkPointerDone() { pointerDone.value = true }
}

private fun launchers(vararg c: HomeComponent): List<Launcher> =
    c.map { Launcher(it, it.pkg) }

private fun switcher(
    queries: FakeHomeQueries,
    commands: FakeHomeCommands,
    store: FakeHomeStore,
    isFireOs: Boolean = false,
    sideSpeedDisabled: Set<String> = emptySet(),
) = HomeSwitcher(
    queries = queries,
    commands = commands,
    store = store,
    ownPackage = "io.github.devjardins.sidespeed",
    isFireOs = isFireOs,
    sideSpeedDisabled = { sideSpeedDisabled },
)

class HomeScreenTest {
    @Test fun homeComponentRoundTrip() {
        assertEquals(STOCK, parseHomeComponent(encodeHomeComponent(STOCK)))
        assertEquals("com.example.stock/com.example.stock.MainActivity", encodeHomeComponent(STOCK))
        assertNull(parseHomeComponent(null))
        assertNull(parseHomeComponent(""))
        assertNull(parseHomeComponent("nodots"))
        assertNull(parseHomeComponent("com.example.stock/"))
        assertNull(parseHomeComponent("/com.example.stock.MainActivity"))
        assertNull(parseHomeComponent("com.example\$stock/com.example.stock.MainActivity"))
        assertNull(parseHomeComponent("com.example.stock/com.example.stock.MainActivity/extra"))
    }

    @Test fun recordsOriginalOnce() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER, THIRD))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertEquals(encodeHomeComponent(STOCK), store.originalHome.first())
        assertEquals(HomeResult.Ok(THIRD), s.makeHome(THIRD))
        assertEquals(encodeHomeComponent(STOCK), store.originalHome.first())
    }

    @Test fun successOnlyWhenReResolveMatches() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply { flipOnSetHome = false }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.CouldntChange, s.makeHome(OTHER))
        assertNull(store.originalHome.first())
    }

    @Test fun helperFailureRecordsNothing() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply { setHomeResult = ToolResult.Failed("boom") }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        val result = s.makeHome(OTHER)
        assertTrue(result is HomeResult.Failed)
        assertEquals("boom", (result as HomeResult.Failed).message.english())
        assertNull(store.originalHome.first())
    }

    @Test fun helperDownAndRefusedMapThrough() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply { setHomeResult = ToolResult.HelperDown }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.HelperDown, s.makeHome(OTHER))
        commands.setHomeResult = ToolResult.Refused
        assertEquals(HomeResult.Refused, s.makeHome(OTHER))
        assertNull(store.originalHome.first())
    }

    @Test fun alreadyHomeRecordsNothingAndCallsNothing() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(STOCK), s.makeHome(STOCK))
        assertTrue(commands.calls.isEmpty())
        assertNull(store.originalHome.first())
    }

    @Test fun targetNotOfferedIsRefusedLocally() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        val result = s.makeHome(OTHER)
        assertTrue(result is HomeResult.Failed)
        assertEquals("That app isn't a home screen app.", (result as HomeResult.Failed).message.english())
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun backToStockSetsOriginalAndClears() = runTest {
        val queries = FakeHomeQueries(OTHER, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore().apply { setOriginalHome(encodeHomeComponent(STOCK)) }
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(STOCK), s.backToStock())
        assertEquals(listOf("set-home ${STOCK.pkg} ${STOCK.cls}"), commands.calls)
        assertNull(store.originalHome.first())
    }

    @Test fun backToStockWithoutRecord() = runTest {
        val queries = FakeHomeQueries(OTHER, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val s = switcher(queries, commands, FakeHomeStore())
        assertEquals(HomeResult.NoOriginal, s.backToStock())
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun backToStockWhenAlreadyStockClearsRecord() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore().apply { setOriginalHome(encodeHomeComponent(STOCK)) }
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(STOCK), s.backToStock())
        assertTrue(commands.calls.isEmpty())
        assertNull(store.originalHome.first())
    }

    @Test fun stockDisabledBySideSpeedEnablesThenSets() = runTest {
        val queries = FakeHomeQueries(OTHER, launchers(STOCK, OTHER), mutableSetOf(STOCK.pkg))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore().apply { setOriginalHome(encodeHomeComponent(STOCK)) }
        val s = switcher(queries, commands, store, sideSpeedDisabled = setOf(STOCK.pkg))
        assertEquals(HomeResult.Ok(STOCK), s.backToStock())
        assertEquals(
            listOf("pm enable ${STOCK.pkg}", "set-home ${STOCK.pkg} ${STOCK.cls}"),
            commands.calls,
        )
        assertNull(store.originalHome.first())
    }

    @Test fun stockDisabledElsewhereStops() = runTest {
        val queries = FakeHomeQueries(OTHER, launchers(STOCK, OTHER), mutableSetOf(STOCK.pkg))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore().apply { setOriginalHome(encodeHomeComponent(STOCK)) }
        val s = switcher(queries, commands, store, sideSpeedDisabled = emptySet())
        assertEquals(HomeResult.StockDisabledElsewhere, s.backToStock())
        assertTrue(commands.calls.isEmpty())
        assertEquals(encodeHomeComponent(STOCK), store.originalHome.first())
    }

    @Test fun fireOsBlocksSwitching() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store, isFireOs = true)
        assertEquals(HomeResult.FireOs, s.makeHome(OTHER))
        assertEquals(HomeResult.FireOs, s.backToStock())
        assertTrue(commands.calls.isEmpty())
        assertEquals(HomeCardState.FireOs, s.cardState())
    }

    @Test fun launchersExcludeSideSpeedSetupAndFallback() {
        val own = HomeComponent("io.github.devjardins.sidespeed", "io.github.devjardins.sidespeed.MainActivity")
        val recovery = HomeComponent(
            "com.google.android.tungsten.setupwraith",
            "com.google.android.tungsten.setupwraith.RecoveryActivity",
        )
        val fallback = HomeComponent("com.android.settings", "com.android.settings.FallbackHome")
        val tvFallback = HomeComponent("com.android.tv.settings", "com.android.tv.settings.system.FallbackHome")
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER, own, recovery, fallback, tvFallback))
        val commands = FakeHomeCommands(queries)
        val s = switcher(queries, commands, FakeHomeStore())
        // Sorted by label (the package name in these fakes).
        assertEquals(listOf(OTHER, STOCK), s.launchers().map { it.component })
    }

    @Test fun noOtherLauncherState() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK))
        val commands = FakeHomeCommands(queries)
        val s = switcher(queries, commands, FakeHomeStore())
        assertEquals(HomeCardState.NoOtherLauncher(STOCK), s.cardState())
    }

    @Test fun ambiguousResolveFallsBackToRoleHolderForCurrent() = runTest {
        val queries = FakeHomeQueries(null, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply { roleHolder = STOCK.pkg }
        val s = switcher(queries, commands, FakeHomeStore())
        val state = s.cardState()
        assertTrue(state is HomeCardState.Ready && state.current == STOCK)
    }

    @Test fun ambiguousResolveRecordsOriginalAndBackToStockWorks() = runTest {
        val queries = FakeHomeQueries(null, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply {
            roleHolder = STOCK.pkg
            stayAmbiguousOnSetHome = true
        }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertEquals(encodeHomeComponent(STOCK), store.originalHome.first())
        assertEquals(HomeResult.Ok(STOCK), s.backToStock())
        assertNull(store.originalHome.first())
        assertEquals(
            listOf(
                "set-home ${OTHER.pkg} ${OTHER.cls}",
                "set-home ${STOCK.pkg} ${STOCK.cls}",
            ),
            commands.calls,
        )
    }

    @Test fun roleHolderWithoutMatchingLauncherRecordsNothing() = runTest {
        val queries = FakeHomeQueries(null, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply {
            roleHolder = "com.example.ghost"
            stayAmbiguousOnSetHome = true
        }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertNull(store.originalHome.first())
    }

    @Test fun roleHolderWithMultipleLaunchersRecordsNothing() = runTest {
        val alt = HomeComponent(STOCK.pkg, "com.example.stock.AltActivity")
        val queries = FakeHomeQueries(null, launchers(STOCK, alt, OTHER))
        val commands = FakeHomeCommands(queries).apply {
            roleHolder = STOCK.pkg
            stayAmbiguousOnSetHome = true
        }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertNull(store.originalHome.first())
    }

    @Test fun helperDownDuringRoleReadBehavesAsBefore() = runTest {
        val queries = FakeHomeQueries(null, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries).apply {
            roleHolderResult = ToolResult.HelperDown
        }
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        // Role read fails, but the change itself still goes through the normal path:
        // set-home flips resolve to the target, so it succeeds with nothing recorded.
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertNull(store.originalHome.first())
    }

    @Test fun driftDetectedWhenHomeReturnsToOriginal() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(OTHER), s.makeHome(OTHER))
        assertEquals(false, s.hasDrifted())
        queries.current = STOCK
        assertEquals(true, s.hasDrifted())
        val state = s.cardState()
        assertTrue(state is HomeCardState.Ready && state.drifted)
    }

    @Test fun makePlaceholderHomeSetsOnlyThePlaceholder() = runTest {
        val placeholder = HomeComponent(
            "io.github.devjardins.sidespeed",
            "io.github.devjardins.sidespeed.home.HomePlaceholderActivity",
        )
        val queries = FakeHomeQueries(STOCK, launchers(STOCK))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(placeholder), s.makePlaceholderHome(placeholder))
        assertEquals(listOf("set-home ${placeholder.pkg} ${placeholder.cls}"), commands.calls)
    }

    @Test fun makePlaceholderHomeRecordsNoOriginal() = runTest {
        val placeholder = HomeComponent(
            "io.github.devjardins.sidespeed",
            "io.github.devjardins.sidespeed.home.HomePlaceholderActivity",
        )
        val queries = FakeHomeQueries(STOCK, launchers(STOCK))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        assertEquals(HomeResult.Ok(placeholder), s.makePlaceholderHome(placeholder))
        assertNull(store.originalHome.first())
    }

    @Test fun makePlaceholderHomeRefusesOtherPackage() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        val result = s.makePlaceholderHome(OTHER)
        assertTrue(result is HomeResult.Failed)
        assertEquals("That app can't be the home screen.", (result as HomeResult.Failed).message.english())
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun makePlaceholderHomeOnFireOsReturnsFireOs() = runTest {
        val placeholder = HomeComponent(
            "io.github.devjardins.sidespeed",
            "io.github.devjardins.sidespeed.home.HomePlaceholderActivity",
        )
        val queries = FakeHomeQueries(STOCK, launchers(STOCK))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store, isFireOs = true)
        assertEquals(HomeResult.FireOs, s.makePlaceholderHome(placeholder))
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun remoteHomeRejectsUnknownOrExcludedComponent() = runTest {
        val placeholder = HomeComponent(
            "io.github.devjardins.sidespeed",
            "io.github.devjardins.sidespeed.home.HomePlaceholderActivity",
        )
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER, placeholder))
        val commands = FakeHomeCommands(queries)
        val s = switcher(queries, commands, FakeHomeStore())
        assertTrue(s.tryMakeHome(OTHER.copy(cls = OTHER.cls + "Unknown")) is HomeResult.Failed)
        assertTrue(s.tryMakeHome(placeholder) is HomeResult.Failed)
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun fireOsRefusesHomeChanges() = runTest {
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, OTHER))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        store.setOriginalHome(STOCK.flattened)
        val s = switcher(queries, commands, store, isFireOs = true)
        assertEquals(HomeResult.FireOs, s.tryMakeHome(OTHER))
        assertEquals(HomeResult.FireOs, s.tryBackToStock())
        assertEquals(STOCK.flattened, store.originalHome.first())
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun makeHomeStillRefusesOwnPackage() = runTest {
        val placeholder = HomeComponent(
            "io.github.devjardins.sidespeed",
            "io.github.devjardins.sidespeed.home.HomePlaceholderActivity",
        )
        val queries = FakeHomeQueries(STOCK, launchers(STOCK, placeholder))
        val commands = FakeHomeCommands(queries)
        val store = FakeHomeStore()
        val s = switcher(queries, commands, store)
        val result = s.makeHome(placeholder)
        assertTrue(result is HomeResult.Failed)
        assertEquals("That app can't be the home screen.", (result as HomeResult.Failed).message.english())
        assertTrue(commands.calls.isEmpty())
    }
}
