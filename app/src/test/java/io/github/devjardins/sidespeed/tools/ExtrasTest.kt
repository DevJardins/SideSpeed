package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.UiText
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val MATCH_ONN = DeviceMatch("onn", "onn 4K Pro Streaming Device", "jarvis2")
private val MATCH_OTHER = DeviceMatch("acme", "Acme TV", "acme1")

private val NO_PROTECTION = ProtectionFacts(emptySet(), emptySet())
private val TEST_IO = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

private fun sampleIndex() = ExtrasIndex(
    upstreamCommit = "abc1234567890",
    lists = listOf(
        ExtrasListMeta("onn-4k-pro-gen2", "default", "onn.json", "onn TV", "Google TV 14", "onn", MATCH_ONN),
        ExtrasListMeta("onn-4k-pro-gen2", "cast", "onn--cast.json", "onn TV", "Google TV 14", "onn", MATCH_ONN),
        ExtrasListMeta("acme-box", "default", "acme.json", "Acme", "ATV 11", "acme", MATCH_OTHER),
        ExtrasListMeta("inert", "default", "inert.json", "Inert", "ATV", "x", null),
    ),
)

private val ONN_ENTRIES = listOf(
    ExtrasEntry("com.example.bloat", "note", home = false, setup = false, optional = false),
    ExtrasEntry("com.example.optional", "", home = false, setup = false, optional = true),
    ExtrasEntry("com.example.launcher", "", home = true, setup = false, optional = false),
    ExtrasEntry("com.google.android.tungsten.setupwraith", "", home = false, setup = true, optional = false),
)

private class FakeExtrasQueries(
    val installed: MutableSet<String> = mutableSetOf(),
    val labels: Map<String, String> = emptyMap(),
    val settings: Set<String> = emptySet(),
    val tvInput: Set<String> = emptySet(),
    var settingsFails: Boolean = false,
    var tvInputFails: Boolean = false,
    val keyboard: String? = null,
    val webView: String? = null,
    val activeAccessibility: Set<String>? = emptySet(),
) : ExtrasQueries {
    var settingsCallCount = 0
    var tvInputCallCount = 0

    override fun labelOf(pkg: String): String? = labels[pkg]
    override fun isInstalled(pkg: String): Boolean = pkg in installed
    override fun activeKeyboardPackage(): String? = keyboard
    override fun activeWebViewPackage(): String? = webView
    override fun activeAccessibilityPackages(): Set<String>? = activeAccessibility
    override fun settingsHandlerPackages(): Set<String>? {
        settingsCallCount++
        return if (settingsFails) null else settings
    }
    override fun tvInputHardwarePackages(): Set<String>? {
        tvInputCallCount++
        return if (tvInputFails) null else tvInput
    }
}

private class FakeExtrasCommands : ExtrasDisableCommands {
    val disableCalls = mutableListOf<String>()
    val enableCalls = mutableListOf<String>()
    var disableResult: ToolResult<Unit> = ToolResult.Ok(Unit)
    val disableResults = mutableMapOf<String, ToolResult<Unit>>()
    var enableResult: ToolResult<Unit> = ToolResult.Ok(Unit)
    var disabledResult: ToolResult<Set<String>> = ToolResult.Ok(emptySet())
    var disabled: MutableSet<String> = mutableSetOf()

    override suspend fun disablePackage(pkg: String): ToolResult<Unit> {
        disableCalls += pkg
        return (disableResults[pkg] ?: disableResult).also { if (it is ToolResult.Ok) disabled += pkg }
    }

    override suspend fun enablePackage(pkg: String): ToolResult<Unit> {
        enableCalls += pkg
        return enableResult.also { if (it is ToolResult.Ok) disabled -= pkg }
    }

    override suspend fun disabledPackages(): ToolResult<Set<String>> =
        when (val r = disabledResult) {
            is ToolResult.Ok -> ToolResult.Ok(disabled.toSet())
            else -> r
        }
}

private class FakeExtrasStore : ToolsStore {
    val disabled = MutableStateFlow<List<DisabledRecord>>(emptyList())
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
    override val originalHome: Flow<String?> = MutableStateFlow(null)
    override suspend fun setOriginalHome(v: String?) {}
    override val extrasDisabled: Flow<List<DisabledRecord>> = disabled
    override suspend fun addExtrasDisabled(record: DisabledRecord) {
        disabled.value = disabled.value.filterNot { it.pkg == record.pkg } + record
    }
    override suspend fun removeExtrasDisabled(pkg: String) {
        disabled.value = disabled.value.filterNot { it.pkg == pkg }
    }
    val dismissedSuggestions = MutableStateFlow<Set<String>>(emptySet())
    override val extrasDismissedSuggestions: Flow<Set<String>> = dismissedSuggestions
    override suspend fun addExtrasDismissedSuggestion(folderId: String) {
        dismissedSuggestions.value = dismissedSuggestions.value + folderId
    }
    val acceptedSuggestions = MutableStateFlow<Set<String>>(emptySet())
    override val extrasAcceptedSuggestions: Flow<Set<String>> = acceptedSuggestions
    override suspend fun addExtrasAcceptedSuggestion(folderId: String) {
        acceptedSuggestions.value = acceptedSuggestions.value + folderId
    }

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

private fun extras(
    index: ExtrasIndex = sampleIndex(),
    entries: (ExtrasListMeta) -> List<ExtrasEntry> = { ONN_ENTRIES },
    queries: FakeExtrasQueries = FakeExtrasQueries(ONN_ENTRIES.map { it.pkg }.toMutableSet()),
    commands: FakeExtrasCommands = FakeExtrasCommands(),
    store: FakeExtrasStore = FakeExtrasStore(),
    home: HomeComponent? = HomeComponent("com.example.home", "com.example.home.Main"),
    forced: String? = null,
): Extras = Extras(
    index = index,
    loadEntries = entries,
    queries = queries,
    commands = commands,
    store = store,
    homeCurrent = { home },
    ownPackage = "io.github.devjardins.sidespeed",
    forcedFolderId = forced,
    nowMs = { 1000L },
    ioDispatcher = TEST_IO,
)

class ExtrasTest {
    @Test fun extrasRejectsStaleVariantAndIneligibleBatchAtomically() = runTest {
        val commands = FakeExtrasCommands()
        val e = extras(commands = commands, entries = { meta ->
            if (meta.variant == "cast") ONN_ENTRIES.drop(1) else ONN_ENTRIES
        })
        val bloat = ONN_ENTRIES[0].pkg
        val setup = ONN_ENTRIES.last().pkg
        assertEquals(ExtrasActionResult.InvalidSelection, e.tryTurnOff("old", listOf(bloat), MATCH_ONN))
        assertEquals(ExtrasActionResult.InvalidSelection, e.tryTurnOff("cast", listOf(bloat), MATCH_ONN))
        assertEquals(ExtrasActionResult.InvalidSelection, e.tryTurnOff("default", listOf(bloat, setup), MATCH_ONN))
        assertEquals(ExtrasActionResult.InvalidSelection, e.tryTurnOff("default", listOf(bloat, bloat), MATCH_ONN))
        assertTrue(commands.disableCalls.isEmpty())

        commands.disabled += bloat
        assertEquals(ExtrasActionResult.InvalidSelection, e.tryTurnOn("default", listOf(bloat, setup), MATCH_ONN))
        assertTrue(commands.enableCalls.isEmpty())
    }

    @Test fun extrasRestoreUsesRecordedState() = runTest {
        val store = FakeExtrasStore()
        val commands = FakeExtrasCommands()
        val e = extras(commands = commands, store = store)
        val recorded = "com.previous.list"
        store.addExtrasDisabled(DisabledRecord(recorded, 12L))
        commands.disabled += setOf(recorded, ONN_ENTRIES[0].pkg)
        assertEquals(ExtrasActionResult.Done(1, 0, emptyMap(), null), e.tryRestoreEverything())
        assertEquals(listOf(recorded), commands.enableCalls)
        assertEquals(0, e.recordedCount())
    }

    @Test fun extrasSuggestionMustStillBeVisible() = runTest {
        val e = extras(index = shippedHeadersIndex())
        val folder = "onn-4k-pro-gen2"
        assertEquals(false, e.tryDecideSuggestion(true, "other", MATCH_ONN))
        assertEquals(true, e.tryDecideSuggestion(true, folder, MATCH_ONN))
        assertEquals(false, e.tryDecideSuggestion(false, folder, MATCH_ONN))
        assertEquals(setOf(folder), e.acceptedSuggestions())
        assertTrue(e.dismissedSuggestions().isEmpty())
        assertEquals(
            ExtrasActionResult.Done(1, 0, emptyMap(), null),
            e.tryTurnOff("default", listOf(ONN_ENTRIES[0].pkg), MATCH_ONN),
        )

        val dismissed = extras(index = shippedHeadersIndex())
        assertEquals(true, dismissed.tryDecideSuggestion(false, folder, MATCH_ONN))
        assertEquals(false, dismissed.tryDecideSuggestion(true, folder, MATCH_ONN))
        assertEquals(
            ExtrasActionResult.InvalidSelection,
            dismissed.tryTurnOff("default", listOf(ONN_ENTRIES[0].pkg), MATCH_ONN),
        )
    }

    @Test fun extrasReportsPartialSuccess() = runTest {
        val commands = FakeExtrasCommands()
        val e = extras(commands = commands)
        val bloat = ONN_ENTRIES[0].pkg
        val optional = ONN_ENTRIES[1].pkg
        commands.disableResults[optional] = ToolResult.Refused
        val result = e.tryTurnOff("default", listOf(bloat, optional), MATCH_ONN) as ExtrasActionResult.Done
        assertEquals(1, result.succeeded)
        assertEquals(1, result.failed)
        assertEquals(setOf(optional), result.failedByPkg.keys)
        assertEquals(listOf(bloat, optional), commands.disableCalls)
        assertEquals(1, e.recordedCount())
    }

    @Test fun matchExactTriple() {
        val e = extras()
        val r = e.match("onn", "onn 4K Pro Streaming Device", "jarvis2")
        assertTrue(r is ExtrasMatchResult.Matched)
        assertEquals(2, (r as ExtrasMatchResult.Matched).variants.size)
    }

    @Test fun matchOneFieldDifferentIsNoList() {
        val e = extras()
        assertEquals(ExtrasMatchResult.NoList, e.match("onn", "wrong", "jarvis2"))
    }

    @Test fun twoFoldersAmbiguous() {
        val lists = sampleIndex().lists + ExtrasListMeta(
            "dupe", "default", "d.json", "T", "O", "b",
            DeviceMatch("onn", "onn 4K Pro Streaming Device", "jarvis2"),
        )
        val e = extras(index = ExtrasIndex("x", lists))
        assertEquals(ExtrasMatchResult.Ambiguous, e.match("onn", "onn 4K Pro Streaming Device", "jarvis2"))
    }

    @Test fun forcedListInDebug() {
        val e = extras(forced = "inert")
        val r = e.match("any", "thing", "here")
        assertTrue(r is ExtrasMatchResult.Matched)
        assertEquals("inert", (r as ExtrasMatchResult.Matched).folderId)
    }

    @Test fun rowStatesAndDefaults() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val rows = e.rows(meta, disabled = setOf("com.example.bloat"), NO_PROTECTION)
        val bloat = rows.first { it.entry.pkg == "com.example.bloat" }
        assertEquals(ExtrasRowKind.Off, bloat.kind)
        assertFalse(bloat.checked)
        val on = rows.first { it.entry.pkg == "com.example.optional" }
        assertFalse(on.checked)
        val fresh = e.rows(meta, emptySet(), NO_PROTECTION).first { it.entry.pkg == "com.example.bloat" }
        assertFalse(fresh.checked)
    }

    @Test fun protectedReasons() = runTest {
        val q = FakeExtrasQueries(
            installed = mutableSetOf("com.android.settings", "com.tv.input", "com.example.bloat"),
            settings = setOf("com.android.settings"),
            tvInput = setOf("com.tv.input"),
        )
        val facts = ProtectionFacts(q.settings, q.tvInput)
        val e = extras(queries = q)
        val meta = sampleIndex().lists.first()
        val rows = e.rows(meta, emptySet(), facts)
        assertEquals(ExtrasRowKind.Protected, rows.first { it.entry.pkg == "com.google.android.tungsten.setupwraith" }.kind)
        assertTrue(e.isProtected("com.tv.input", setupFlag = false, homePkg = null, facts = facts))
    }

    @Test fun activeKeyboardIsProtected() = runTest {
        val q = FakeExtrasQueries(keyboard = "com.example.keyboard")
        val e = extras(queries = q)
        val facts = e.loadProtectionFacts()!!
        assertTrue(e.isProtected("com.example.keyboard", setupFlag = false, homePkg = null, facts = facts))
        assertFalse(e.isProtected("com.example.otherkeyboard", setupFlag = false, homePkg = null, facts = facts))
    }

    @Test fun webViewIsCore() {
        assertTrue(ExtrasSafety.isCore("com.android.webview"))
        assertTrue(ExtrasSafety.isCore("com.google.android.webview"))
        assertTrue(ExtrasSafety.isCore("com.google.android.trichromelibrary"))
    }

    @Test fun activeOemWebView_isProtectedInRowsAndWhenTurningOff() = runTest {
        val pkg = "com.tcl.android.webview"
        val entry = ExtrasEntry(pkg, "", home = false, setup = false, optional = false)
        val other = ONN_ENTRIES.first()
        val queries = FakeExtrasQueries(installed = mutableSetOf(pkg, other.pkg), webView = pkg)
        val commands = FakeExtrasCommands()
        val entries = listOf(entry, other)
        val extras = extras(queries = queries, commands = commands, entries = { entries })
        val rows = extras.refresh(sampleIndex().lists.first()).rows.associateBy { it.entry.pkg }
        val facts = extras.loadProtectionFacts()!!
        extras.turnOffSelected(rows.keys, entries, emptySet(), homePkgHomeInList = false, facts = facts)

        assertEquals(ExtrasRowKind.Protected, rows.getValue(pkg).kind)
        assertFalse(rows.getValue(pkg).selectable)
        assertEquals(listOf(other.pkg), commands.disableCalls)
    }

    @Test fun homeRowSelectableRules() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras(home = HomeComponent("com.example.home", "com.example.home.Main"))
        val rows = e.rows(meta, emptySet(), NO_PROTECTION)
        val homeRow = rows.first { it.entry.home }
        assertTrue(homeRow.selectable)
        val blocked = extras(
            home = HomeComponent("com.google.android.apps.tv.launcherx", "x"),
            entries = { ONN_ENTRIES + ExtrasEntry("com.google.android.apps.tv.launcherx", "", home = true, setup = false, optional = false) },
        )
        val blockedRow = blocked.rows(meta, emptySet(), NO_PROTECTION).first { it.entry.pkg == "com.example.launcher" }
        assertFalse(blockedRow.selectable)
    }

    @Test fun protectionQueriesCalledOncePerRefresh() = runTest {
        val many = (1..100).map { ExtrasEntry("com.example.p$it", "", home = false, setup = false, optional = false) }
        val q = FakeExtrasQueries(installed = many.map { it.pkg }.toMutableSet())
        val e = extras(entries = { many }, queries = q)
        val meta = sampleIndex().lists.first()
        val facts = e.loadProtectionFacts()
        assertEquals(1, q.settingsCallCount)
        assertEquals(1, q.tvInputCallCount)
        e.rows(meta, emptySet(), facts!!)
        assertEquals(1, q.settingsCallCount)
        assertEquals(1, q.tvInputCallCount)
    }

    @Test fun protectionQueryFailureMakesRowsNonSelectable() = runTest {
        val q = FakeExtrasQueries(
            installed = mutableSetOf("com.example.bloat"),
            settingsFails = true,
        )
        val e = extras(queries = q)
        val meta = sampleIndex().lists.first()
        val result = e.refresh(meta)
        assertTrue(result.protectionCheckFailed)
        assertNull(result.helperMessage)
        val onRow = result.rows.first { it.entry.pkg == "com.example.bloat" }
        assertFalse(onRow.selectable)
    }

    @Test fun accessibilityReadFailureBlocksDisables() = runTest {
        val pkg = ONN_ENTRIES[0].pkg
        val q = FakeExtrasQueries(
            installed = ONN_ENTRIES.map { it.pkg }.toMutableSet(),
            activeAccessibility = null,
        )
        val commands = FakeExtrasCommands()
        val e = extras(queries = q, commands = commands)
        assertNull(e.loadProtectionFacts())
        val result = e.refresh(sampleIndex().lists.first())
        assertTrue(result.protectionCheckFailed)
        assertNull(result.helperMessage)
        assertFalse(result.rows.first { it.entry.pkg == pkg }.selectable)
        assertEquals(
            ExtrasActionResult.ProtectionCheckFailed,
            e.tryTurnOff("default", listOf(pkg), MATCH_ONN),
        )
        assertTrue(commands.disableCalls.isEmpty())
    }

    @Test fun accessibilityGenuineEmptySetDoesNotFailProtection() = runTest {
        val pkg = ONN_ENTRIES[0].pkg
        val q = FakeExtrasQueries(
            installed = ONN_ENTRIES.map { it.pkg }.toMutableSet(),
            activeAccessibility = emptySet(),
        )
        val e = extras(queries = q)
        val facts = e.loadProtectionFacts()
        assertTrue(facts != null)
        assertEquals(emptySet<String>(), facts!!.activeAccessibility)
        val result = e.refresh(sampleIndex().lists.first())
        assertFalse(result.protectionCheckFailed)
        assertTrue(result.rows.first { it.entry.pkg == pkg }.selectable)
    }

    @Test fun refreshHelperDownShowsMessageNotRows() = runTest {
        val commands = FakeExtrasCommands().apply { disabledResult = ToolResult.HelperDown }
        val e = extras(commands = commands)
        val meta = sampleIndex().lists.first()
        val result = e.refresh(meta)
        assertEquals("Helper not running. Start the helper, then try again.", result.helperMessage?.english())
        assertTrue(result.rows.isEmpty())
    }

    @Test fun refreshHelperOutdatedShowsMessage() = runTest {
        val commands = FakeExtrasCommands().apply { disabledResult = ToolResult.HelperOutdated }
        val e = extras(commands = commands)
        val result = e.refresh(sampleIndex().lists.first())
        assertEquals("Restart the helper to use this.", result.helperMessage?.english())
    }

    @Test fun runRecordsAfterEachSuccess() = runTest {
        val commands = FakeExtrasCommands()
        val store = FakeExtrasStore()
        val e = extras(commands = commands, store = store)
        val selected = setOf("com.example.bloat")
        val (outcome, stop) = e.turnOffSelected(selected, ONN_ENTRIES, emptySet(), homePkgHomeInList = false, NO_PROTECTION)
        assertEquals(null, stop)
        assertEquals(1, outcome.turnedOff)
        assertEquals(listOf("com.example.bloat"), commands.disableCalls)
        assertEquals(listOf("com.example.bloat"), store.disabled.first().map { it.pkg })
    }

    @Test fun runFailedRowReturnedInOutcome() = runTest {
        val commands = FakeExtrasCommands().apply {
            disableResult = ToolResult.Failed("Cannot disable a protected package\nmore detail")
        }
        val e = extras(commands = commands)
        val (outcome, _) = e.turnOffSelected(setOf("com.example.bloat"), ONN_ENTRIES, emptySet(), false, NO_PROTECTION)
        assertEquals(1, outcome.failed)
        assertEquals("Cannot disable a protected package", outcome.failedByPkg["com.example.bloat"]?.english())
    }

    @Test fun failedRowsShownUntilNextRun() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val failures = mapOf("com.example.bloat" to UiText.Raw("oops"))
        val rows = e.rows(meta, emptySet(), NO_PROTECTION, failures)
        assertEquals("oops", rows.first { it.entry.pkg == "com.example.bloat" }.failedLine?.english())
    }

    @Test fun helperDownStopsRun() = runTest {
        val commands = FakeExtrasCommands().apply { disableResult = ToolResult.HelperDown }
        val e = extras(commands = commands)
        val (_, stop) = e.turnOffSelected(setOf("com.example.bloat"), ONN_ENTRIES, emptySet(), false, NO_PROTECTION)
        assertEquals(ExtrasRunStop.HelperDown, stop)
    }

    @Test fun restoreNewestFirst() = runTest {
        val commands = FakeExtrasCommands()
        val store = FakeExtrasStore()
        store.disabled.value = listOf(
            DisabledRecord("com.a", 1),
            DisabledRecord("com.b", 2),
        )
        val e = extras(commands = commands, store = store, entries = { emptyList() })
        val (outcome, stop) = e.restoreEverything()
        assertEquals(null, stop)
        assertEquals(2, outcome.restored)
        assertEquals(listOf("com.b", "com.a"), commands.enableCalls)
        assertTrue(store.disabled.first().isEmpty())
    }

    @Test fun restoreReportsFailures() = runTest {
        val commands = FakeExtrasCommands().apply {
            enableResult = ToolResult.Failed("package missing")
        }
        val store = FakeExtrasStore()
        store.disabled.value = listOf(DisabledRecord("com.a", 1))
        val e = extras(commands = commands, store = store, entries = { emptyList() })
        val (outcome, _) = e.restoreEverything()
        assertEquals(0, outcome.restored)
        assertEquals(1, outcome.failed)
        assertEquals("package missing", outcome.failedByPkg["com.a"]?.english())
        assertEquals("Turned back on 0. Failed 1.", formatRestoreOutcome(outcome).english())
        assertEquals(listOf("com.a"), store.disabled.first().map { it.pkg })
    }

    @Test fun runOutcomeOmitsAlreadyOff() = runTest {
        val commands = FakeExtrasCommands()
        val e = extras(commands = commands)
        val (outcome, _) = e.turnOffSelected(
            setOf("com.example.bloat"),
            ONN_ENTRIES,
            disabledBefore = setOf("com.example.bloat"),
            homePkgHomeInList = false,
            facts = NO_PROTECTION,
        )
        assertEquals(0, outcome.turnedOff)
        assertTrue(commands.disableCalls.isEmpty())
        assertEquals("Turned off 0.", formatRunOutcome(outcome).english())
    }

    @Test fun homeCouldntChangeMessage() {
        assertTrue(homeCouldntChangeMessage("com.google.android.apps.tv.launcherx").english().contains("Turn off extras"))
        assertEquals("Couldn't change Home", homeCouldntChangeMessage("com.example.other").english())
    }

    @Test fun displayLabelFallsBackToPackage() {
        assertEquals("a.b", displayLabel(null, "a.b"))
        assertEquals("a.b", displayLabel("  ", "a.b"))
        assertEquals(
            "com.android.ondevicepersonalization.services",
            displayLabel(
                "com.android.ondevicepersonalization.services.OnDevicePersonalizationApplication",
                "com.android.ondevicepersonalization.services",
            ),
        )
    }

    @Test fun displayLabelKeepsHumanReadableNames() {
        assertEquals("Print Spooler", displayLabel("Print Spooler", "com.android.printspooler"))
        assertEquals("YouTube", displayLabel("YouTube", "com.google.android.youtube.tv"))
        assertEquals("Ver. 2 Agent", displayLabel("Ver. 2 Agent", "x.y"))
    }

    @Test fun offRowSelectableWhenDisabledByAnyone() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val row = e.rows(meta, disabled = setOf("com.example.bloat"), NO_PROTECTION)
            .first { it.entry.pkg == "com.example.bloat" }
        assertEquals(ExtrasRowKind.Off, row.kind)
        assertTrue(row.selectable)
        assertFalse(row.checked)
        val locked = e.rows(
            meta,
            disabled = setOf("com.example.bloat"),
            NO_PROTECTION,
            forceNonSelectable = true,
        ).first { it.entry.pkg == "com.example.bloat" }
        assertEquals(ExtrasRowKind.Off, locked.kind)
        assertFalse(locked.selectable)
    }

    @Test fun offSetupAndCoreRowsStayProtected() = runTest {
        val corePkg = "com.android.systemui"
        val entries = listOf(
            ExtrasEntry("com.example.setupoff", "", home = false, setup = true, optional = false),
            ExtrasEntry(corePkg, "", home = false, setup = false, optional = false),
        )
        val q = FakeExtrasQueries(installed = mutableSetOf("com.example.setupoff", corePkg))
        val e = extras(queries = q, entries = { entries })
        val rows = e.rows(
            sampleIndex().lists.first(),
            disabled = setOf("com.example.setupoff", corePkg),
            NO_PROTECTION,
        )
        val setupRow = rows.first { it.entry.pkg == "com.example.setupoff" }
        assertEquals(ExtrasRowKind.Protected, setupRow.kind)
        assertFalse(setupRow.selectable)
        val coreRow = rows.first { it.entry.pkg == corePkg }
        assertEquals(ExtrasRowKind.Protected, coreRow.kind)
        assertFalse(coreRow.selectable)
    }

    @Test fun offHomeRowSelectableWithCaption() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val row = e.rows(meta, disabled = setOf("com.example.launcher"), NO_PROTECTION)
            .first { it.entry.pkg == "com.example.launcher" }
        assertEquals(ExtrasRowKind.Off, row.kind)
        assertTrue(row.selectable)
        assertEquals("This is a home screen app.", row.caption?.english())
    }

    @Test fun rowsStartUnticked() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val rows = e.rows(meta, emptySet(), NO_PROTECTION)
        assertTrue(rows.isNotEmpty())
        rows.forEach { assertFalse(it.checked) }
        val offRows = e.rows(meta, disabled = setOf("com.example.bloat"), NO_PROTECTION)
        offRows.forEach { assertFalse(it.checked) }
    }

    @Test fun captionsPerKind() = runTest {
        val meta = sampleIndex().lists.first()
        val e = extras()
        val rows = e.rows(meta, emptySet(), NO_PROTECTION)
        assertEquals("Safe to turn off", rows.first { it.entry.pkg == "com.example.bloat" }.caption?.english())
        assertEquals("Optional", rows.first { it.entry.pkg == "com.example.optional" }.caption?.english())
        assertEquals("This is a home screen app.", rows.first { it.entry.home }.caption?.english())
        val offRows = e.rows(meta, disabled = setOf("com.example.bloat", "com.example.optional"), NO_PROTECTION)
        assertEquals("Safe to turn off", offRows.first { it.entry.pkg == "com.example.bloat" }.caption?.english())
        assertEquals("Optional", offRows.first { it.entry.pkg == "com.example.optional" }.caption?.english())
    }

    @Test fun activeAccessibilityServiceIsProtected() = runTest {
        val pkg = "com.google.android.marvin.talkback"
        val q = FakeExtrasQueries(
            installed = mutableSetOf(pkg),
            activeAccessibility = setOf(pkg),
        )
        val e = extras(queries = q)
        val facts = e.loadProtectionFacts()!!
        assertTrue(e.isProtected(pkg, setupFlag = false, homePkg = null, facts = facts))
        val row = e.rows(
            sampleIndex().lists.first(),
            emptySet(),
            facts,
        )
        // Verify with explicit TalkBack entry
        val entries = listOf(ExtrasEntry(pkg, "re-enable if you need the screen reader", home = false, setup = false, optional = false))
        val e2 = extras(entries = { entries }, queries = q)
        val talkBackRow = e2.rows(sampleIndex().lists.first(), emptySet(), facts).single()
        assertEquals(ExtrasRowKind.Protected, talkBackRow.kind)
        assertFalse(talkBackRow.selectable)
        assertEquals(null, talkBackRow.caption)
        assertTrue(row.isNotEmpty())
    }

    @Test fun talkBackCautionNoteGetsOptionalCaption() = runTest {
        val pkg = "com.google.android.marvin.talkback"
        val entries = listOf(
            ExtrasEntry(pkg, "re-enable if you need the screen reader", home = false, setup = false, optional = false),
        )
        val e = extras(entries = { entries }, queries = FakeExtrasQueries(installed = mutableSetOf(pkg)))
        val row = e.rows(sampleIndex().lists.first(), emptySet(), NO_PROTECTION).single()
        assertEquals(ExtrasRowKind.On, row.kind)
        assertEquals("Optional", row.caption?.english())
    }

    @Test fun turnOnSelectedEnablesOnlyTickedOffRows() = runTest {
        val commands = FakeExtrasCommands()
        val store = FakeExtrasStore()
        store.disabled.value = listOf(DisabledRecord("com.example.bloat", 1))
        val e = extras(commands = commands, store = store)
        val entries = ONN_ENTRIES + ExtrasEntry("com.example.missing", "", home = false, setup = false, optional = true)
        val (outcome, stop) = e.turnOnSelected(
            setOf(
                "com.example.bloat",
                "com.example.optional",
                "com.google.android.tungsten.setupwraith",
                "com.example.missing",
                "com.example.notinlist",
            ),
            entries,
            disabledBefore = setOf("com.example.bloat", "com.google.android.tungsten.setupwraith"),
            NO_PROTECTION,
        )
        assertEquals(null, stop)
        assertEquals(1, outcome.turnedOn)
        assertEquals(0, outcome.failed)
        assertEquals(listOf("com.example.bloat"), commands.enableCalls)
        assertTrue(store.disabled.first().isEmpty())
    }

    @Test fun turnOnSelectedLeavesRecordAloneWhenNotRecorded() = runTest {
        val commands = FakeExtrasCommands()
        val store = FakeExtrasStore()
        store.disabled.value = listOf(DisabledRecord("com.example.other", 5))
        val e = extras(commands = commands, store = store)
        val (outcome, stop) = e.turnOnSelected(
            setOf("com.example.bloat"),
            ONN_ENTRIES,
            disabledBefore = setOf("com.example.bloat"),
            NO_PROTECTION,
        )
        assertEquals(null, stop)
        assertEquals(1, outcome.turnedOn)
        assertEquals(listOf("com.example.bloat"), commands.enableCalls)
        assertEquals(listOf("com.example.other"), store.disabled.first().map { it.pkg })
    }

    @Test fun turnOnFailedContinuesAndIsReported() = runTest {
        val commands = FakeExtrasCommands().apply {
            enableResult = ToolResult.Failed("Cannot enable package\nmore detail")
        }
        val e = extras(commands = commands)
        val entries = ONN_ENTRIES + ExtrasEntry("com.example.second", "", home = false, setup = false, optional = true)
        val (outcome, stop) = e.turnOnSelected(
            setOf("com.example.bloat", "com.example.second"),
            entries,
            disabledBefore = setOf("com.example.bloat", "com.example.second"),
            NO_PROTECTION,
        )
        assertEquals(null, stop)
        assertEquals(0, outcome.turnedOn)
        assertEquals(2, outcome.failed)
        assertEquals("Cannot enable package", outcome.failedByPkg["com.example.bloat"]?.english())
        assertEquals("Cannot enable package", outcome.failedByPkg["com.example.second"]?.english())
        assertEquals(setOf("com.example.bloat", "com.example.second"), commands.enableCalls.toSet())
    }

    @Test fun turnOnRefusedIsReported() = runTest {
        val commands = FakeExtrasCommands().apply { enableResult = ToolResult.Refused }
        val e = extras(commands = commands)
        val (outcome, _) = e.turnOnSelected(
            setOf("com.example.bloat"),
            ONN_ENTRIES,
            disabledBefore = setOf("com.example.bloat"),
            NO_PROTECTION,
        )
        assertEquals(0, outcome.turnedOn)
        assertEquals(1, outcome.failed)
        assertEquals("refused", outcome.failedByPkg["com.example.bloat"]?.english())
    }

    @Test fun turnOnHelperDownStops() = runTest {
        val commands = FakeExtrasCommands().apply { enableResult = ToolResult.HelperDown }
        val e = extras(commands = commands)
        val (_, stop) = e.turnOnSelected(
            setOf("com.example.bloat"),
            ONN_ENTRIES,
            disabledBefore = setOf("com.example.bloat"),
            NO_PROTECTION,
        )
        assertEquals(ExtrasRunStop.HelperDown, stop)
    }

    @Test fun formatTurnOnOutcomeTexts() {
        assertEquals("Turned on 0.", formatTurnOnOutcome(ExtrasTurnOnOutcome(0, 0)).english())
        assertEquals("Turned on 1.", formatTurnOnOutcome(ExtrasTurnOnOutcome(1, 0)).english())
        assertEquals("Turned on 2.", formatTurnOnOutcome(ExtrasTurnOnOutcome(2, 0)).english())
        assertEquals("Turned on 1. Failed 1.", formatTurnOnOutcome(ExtrasTurnOnOutcome(1, 1)).english())
        assertEquals("Turned on 1. Failed 2.", formatTurnOnOutcome(ExtrasTurnOnOutcome(1, 2)).english())
    }

    @Test fun formatRunAndRestoreOutcomePluralCounts() {
        assertEquals("Turned off 0.", formatRunOutcome(ExtrasRunOutcome(0, 0)).english())
        assertEquals("Turned off 1.", formatRunOutcome(ExtrasRunOutcome(1, 0)).english())
        assertEquals("Turned off 2.", formatRunOutcome(ExtrasRunOutcome(2, 0)).english())
        assertEquals("Turned off 2. Failed 1.", formatRunOutcome(ExtrasRunOutcome(2, 1)).english())
        assertEquals("Turned off 2. Failed 2.", formatRunOutcome(ExtrasRunOutcome(2, 2)).english())

        assertEquals("Turned back on 0.", formatRestoreOutcome(ExtrasRestoreOutcome(0, 0)).english())
        assertEquals("Turned back on 1.", formatRestoreOutcome(ExtrasRestoreOutcome(1, 0)).english())
        assertEquals("Turned back on 2.", formatRestoreOutcome(ExtrasRestoreOutcome(2, 0)).english())
        assertEquals("Turned back on 1. Failed 1.", formatRestoreOutcome(ExtrasRestoreOutcome(1, 1)).english())
        assertEquals("Turned back on 1. Failed 2.", formatRestoreOutcome(ExtrasRestoreOutcome(1, 2)).english())
    }

    // Verbatim `tv` headers copied from app/src/main/assets/extras/index.json.
    private fun shippedHeadersIndex() = ExtrasIndex(
        upstreamCommit = "shipped",
        lists = listOf(
            ExtrasListMeta(
                "onn-4k-pro-gen2", "default", "onn-4k-pro-gen2.json",
                "onn 4K Pro Streaming Device (Gen 2, Walmart; jarvis2, Amlogic S905X5M), US",
                "Google TV 14", "onn", null,
            ),
            ExtrasListMeta(
                "amazon-fire-tv-aftdec012e", "default", "amazon-fire-tv-aftdec012e.json",
                "Amazon Fire TV, AFTDEC012E (ginza), Android 11",
                "Fire OS", "Amazon", null,
            ),
            ExtrasListMeta(
                "amazon-fire-tv-stick-4k-2018", "default", "amazon-fire-tv-stick-4k-2018.json",
                "Amazon Fire TV Stick 4K, 1st gen 2018 (AFTMM, mantis)",
                "Fire OS", "Amazon", null,
            ),
            ExtrasListMeta(
                "kogan-gtvu65kg", "default", "kogan-gtvu65kg.json",
                "Kogan Google TV (Changhong CHiQ AI PONT, GTVU65KG, dangni, MediaTek mt5867), Australia",
                "Google TV", "Kogan", null,
            ),
            ExtrasListMeta(
                "chiq-gtvu65", "default", "chiq-gtvu65.json",
                "CHiQ AI PONT (Changhong GTVU65, dangni, MediaTek mt5867); also CHiQ L32FM10V",
                "Google TV", "CHiQ", null,
            ),
        ),
    )

    @Test fun suggestedOnnWithoutExactMatch() {
        val e = extras(index = shippedHeadersIndex())
        val r = e.match("onn", "onn 4K Pro Streaming Device", "jarvis2")
        assertTrue(r is ExtrasMatchResult.Suggested)
        r as ExtrasMatchResult.Suggested
        assertEquals("onn-4k-pro-gen2", r.folderId)
        assertEquals(
            "onn 4K Pro Streaming Device (Gen 2, Walmart; jarvis2, Amlogic S905X5M), US",
            r.tvHeader,
        )
        assertEquals(listOf("onn-4k-pro-gen2"), r.variants.map { it.id })
    }

    @Test fun suggestedGroupsVariantsById() {
        val lists = shippedHeadersIndex().lists + ExtrasListMeta(
            "onn-4k-pro-gen2", "cast", "onn--cast.json",
            "onn 4K Pro Streaming Device (Gen 2, Walmart; jarvis2, Amlogic S905X5M), US",
            "Google TV 14", "onn", null,
        )
        val e = extras(index = ExtrasIndex("x", lists))
        val r = e.match("onn", "onn 4K Pro Streaming Device", "jarvis2")
        assertTrue(r is ExtrasMatchResult.Suggested)
        assertEquals(listOf("cast", "default"), (r as ExtrasMatchResult.Suggested).variants.map { it.variant })
    }

    @Test fun exactMatchBeatsSuggestion() {
        val e = extras()
        val r = e.match("onn", "onn 4K Pro Streaming Device", "jarvis2")
        assertTrue(r is ExtrasMatchResult.Matched)
    }

    @Test fun modelAloneOrCodenameAloneIsNoList() {
        val e = extras(index = shippedHeadersIndex())
        assertEquals(
            ExtrasMatchResult.NoList,
            e.match("other", "onn 4K Pro Streaming Device", "other-device"),
        )
        assertEquals(
            ExtrasMatchResult.NoList,
            e.match("onn", "something else", "jarvis2"),
        )
    }

    @Test fun blankModelOrDeviceNeverSuggests() {
        val e = extras(index = shippedHeadersIndex())
        assertEquals(ExtrasMatchResult.NoList, e.match("onn", "", "jarvis2"))
        assertEquals(ExtrasMatchResult.NoList, e.match("onn", "onn 4K Pro Streaming Device", ""))
        assertEquals(ExtrasMatchResult.NoList, e.match("onn", "   ", "jarvis2"))
    }

    @Test fun fireTvStickIsNoList() {
        val e = extras(index = shippedHeadersIndex())
        assertEquals(ExtrasMatchResult.NoList, e.match("Amazon", "AFTGAZL", "gazelle"))
    }

    @Test fun emulatorIsNoList() {
        val e = extras(index = shippedHeadersIndex())
        assertEquals(
            ExtrasMatchResult.NoList,
            e.match("Google", "sdk_google_atv64_arm64", "generic_arm64"),
        )
    }

    @Test fun partialWordIsNoMatch() {
        val e = extras(index = shippedHeadersIndex())
        // "GTVU65" is only a prefix of the "GTVU65KG" token in the Kogan header.
        assertEquals(ExtrasMatchResult.NoList, e.match("Kogan", "GTVU65", "Australia"))
        // The full token still suggests.
        val r = e.match("Kogan", "GTVU65KG", "Australia")
        assertTrue(r is ExtrasMatchResult.Suggested)
        assertEquals("kogan-gtvu65kg", (r as ExtrasMatchResult.Suggested).folderId)
    }

    @Test fun twoSuggestedIdsIsNoList() {
        val tv = "Widget TV (ModelX thingy, DeviceY, board), test"
        val lists = listOf(
            ExtrasListMeta("widget-a", "default", "a.json", tv, "O", "b", null),
            ExtrasListMeta("widget-b", "default", "b.json", tv, "O", "b", null),
        )
        val e = extras(index = ExtrasIndex("x", lists))
        assertEquals(ExtrasMatchResult.NoList, e.match("b", "ModelX thingy", "DeviceY"))
    }

    @Test fun suggestionRoundTripsThroughStore() = runTest {
        val store = FakeExtrasStore()
        val e = extras(store = store)
        e.dismissSuggestion("onn-4k-pro-gen2")
        assertEquals(setOf("onn-4k-pro-gen2"), e.dismissedSuggestions())
        e.acceptSuggestion("kogan-gtvu65kg")
        assertEquals(setOf("kogan-gtvu65kg"), e.acceptedSuggestions())
    }

    @Test fun rowLabelUsesDisplayLabelForClassName() = runTest {
        val pkg = "com.android.ondevicepersonalization.services"
        val classLabel = "$pkg.OnDevicePersonalizationApplication"
        val q = FakeExtrasQueries(
            installed = mutableSetOf(pkg),
            labels = mapOf(pkg to classLabel),
        )
        val entries = listOf(ExtrasEntry(pkg, "", home = false, setup = false, optional = true))
        val e = extras(queries = q, entries = { entries })
        val row = e.rows(sampleIndex().lists.first(), emptySet(), NO_PROTECTION).single()
        assertEquals(pkg, row.label)
    }
}
