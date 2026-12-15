package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.adb.CommandRunner
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.compile.AppCompile
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.launch.CompileTargets
import io.github.devjardins.sidespeed.launch.LaunchReadingStore
import io.github.devjardins.sidespeed.launch.LaunchSample
import io.github.devjardins.sidespeed.launch.LaunchShareStore
import io.github.devjardins.sidespeed.launch.LaunchStore
import io.github.devjardins.sidespeed.launch.LaunchSummaryStore
import io.github.devjardins.sidespeed.launch.ModelGroup
import io.github.devjardins.sidespeed.launch.RecommendationsStore
import io.github.devjardins.sidespeed.launch.RemoteRecommendation
import io.github.devjardins.sidespeed.launch.mayGrantReadLogs
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.BssidState
import io.github.devjardins.sidespeed.maintenance.CompileFloor
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.maintenance.MaintenanceState
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.sources.AddResult
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.MAX_SOURCES
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.ResolveOutcome
import io.github.devjardins.sidespeed.sources.SourceActions
import io.github.devjardins.sidespeed.sources.SourceCheck
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceResolver
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.sources.SourceStore
import io.github.devjardins.sidespeed.sources.SOURCE_CHECK_INTERVAL_MS
import io.github.devjardins.sidespeed.status.BadgeSource
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.tools.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

internal class RemoteToolsFixture(
    scope: CoroutineScope,
    val fireOs: Boolean = false,
    suggested: Boolean = false,
    refreshIntervalMs: Long = RemoteReads.HEALTH_REFRESH_MS,
    private val storageSdk: Int = 34,
) {
    val ownPackage = "com.example.sidespeed"
    val stock = HomeComponent("com.example.stock", "com.example.stock.Home")
    val alternate = HomeComponent("com.example.alt", "com.example.alt.Home\$Nested")
    var currentHome = stock
    var confirmHome = true
    var homeCompileBusy = false
    val launchers = mutableListOf(Launcher(stock, "Stock, TV"), Launcher(alternate, "Other; Home"))
    val scales = mutableMapOf<AnimationKey, String?>()
    val events = mutableListOf<String>()
    val refusedPkg = "com.example.refused"
    val optionalPkg = "com.example.optional"
    val disabled = mutableSetOf<String>()
    private val recorded = MutableStateFlow<List<DisabledRecord>>(emptyList())
    private val original = MutableStateFlow<String?>(null)
    private val accepted = MutableStateFlow(emptySet<String>())
    private val dismissed = MutableStateFlow(emptySet<String>())
    val toolsStore = object : ToolsStore by FakeUpdateStore() {
        override val originalHome = original
        override suspend fun setOriginalHome(v: String?) { original.value = v }
        override val extrasDisabled = recorded
        override suspend fun addExtrasDisabled(record: DisabledRecord) {
            recorded.value = recorded.value.filterNot { it.pkg == record.pkg } + record
        }
        override suspend fun removeExtrasDisabled(pkg: String) {
            recorded.value = recorded.value.filterNot { it.pkg == pkg }
        }
        override val extrasAcceptedSuggestions = accepted
        override val extrasDismissedSuggestions = dismissed
        override suspend fun addExtrasAcceptedSuggestion(folderId: String) { accepted.value += folderId }
        override suspend fun addExtrasDismissedSuggestion(folderId: String) { dismissed.value += folderId }
    }

    private val commands = ToolsCommands(
        runner = object : CommandRunner {
            override fun shell(command: String) = flow {
                when {
                    command.startsWith("settings get global ") -> {
                        val key = AnimationKey.entries.single { it.key == command.substringAfterLast(' ') }
                        emit(ShellEvent.Line(scales[key] ?: "null"))
                    }
                    command.startsWith("settings put global ") -> {
                        val key = AnimationKey.entries.single { it.key == command.split(' ')[3] }
                        scales[key] = command.substringAfterLast(' ')
                    }
                    command.startsWith("pm trim-caches ") -> events += "trim"
                    else -> error("Unexpected command: $command")
                }
                emit(ShellEvent.Exit(0))
            }
        },
        helperUp = { true },
    )

    private val home = HomeSwitcher(
        queries = object : HomeQueries {
            override fun currentHome() = this@RemoteToolsFixture.currentHome
            override fun homeLaunchers() = launchers.toList()
            override fun isPackageDisabled(pkg: String) = false
        },
        commands = object : HomeCommands {
            override suspend fun setHome(pkg: String, cls: String): ToolResult<Unit> {
                events += "home"
                if (confirmHome) currentHome = HomeComponent(pkg, cls)
                return ToolResult.Ok(Unit)
            }
            override suspend fun enablePackage(pkg: String) = ToolResult.Ok(Unit)
            override suspend fun homeRoleHolder() = ToolResult.Ok(currentHome.pkg)
        },
        store = toolsStore,
        ownPackage = ownPackage,
        isFireOs = fireOs,
    )

    private val device = if (suggested) DeviceMatch("other", "Box", "TV") else DeviceMatch("vendor", "model", "device")
    private val entries = listOf(
        ExtrasEntry(refusedPkg, "private note", home = false, setup = false, optional = false),
        ExtrasEntry(optionalPkg, "", home = false, setup = false, optional = true),
        ExtrasEntry(stock.pkg, "", home = true, setup = false, optional = false),
        ExtrasEntry(alternate.pkg, "", home = true, setup = false, optional = false),
    )
    private val index = ExtrasIndex(
        "abcdef123456",
        listOf("default", "keep-cast").map {
            ExtrasListMeta("box", it, "list.json", "Box, TV (long)", "Android=14", "vendor", if (suggested) null else device)
        },
    )
    val extras = Extras(
        index = index,
        loadEntries = { entries },
        queries = object : ExtrasQueries {
            override fun labelOf(pkg: String) = "Label; $pkg"
            override fun isInstalled(pkg: String) = true
            override fun settingsHandlerPackages() = emptySet<String>()
            override fun tvInputHardwarePackages() = emptySet<String>()
            override fun activeKeyboardPackage() = "com.example.keyboard"
            override fun activeWebViewPackage() = "com.example.webview"
            override fun activeAccessibilityPackages() = emptySet<String>()
        },
        commands = object : ExtrasDisableCommands {
            override suspend fun disablePackage(pkg: String): ToolResult<Unit> {
                events += "disable $pkg"
                if (pkg == refusedPkg) return ToolResult.Refused
                disabled += pkg
                return ToolResult.Ok(Unit)
            }
            override suspend fun enablePackage(pkg: String): ToolResult<Unit> {
                events += "enable $pkg"
                if (pkg == refusedPkg) return ToolResult.Refused
                disabled -= pkg
                return ToolResult.Ok(Unit)
            }
            override suspend fun disabledPackages() = ToolResult.Ok(disabled.toSet())
        },
        store = toolsStore,
        homeCurrent = home::currentWithFallback,
        ownPackage = ownPackage,
        ioDispatcher = Dispatchers.Unconfined,
    )

    val enabled = MutableStateFlow(false)
    val pending = MutableStateFlow(false)
    val hashes = MutableStateFlow(emptySet<String>())
    var bssid: BssidState = BssidState.LocationOff
    var secureGranted = false
    var hasWifi = true
    val recoveryStore: RebootRecoveryStore = object : RebootRecoveryStore {
        override val enabled = this@RemoteToolsFixture.enabled
        override val pendingRevokes = pending
        override val allowedBssidHashes = hashes
        override val lastRecovery = MutableStateFlow<RecoveryOutcome?>(null)
        override val dailyRefreshFailed = MutableStateFlow(false)
        override suspend fun setEnabled(v: Boolean) { enabled.value = v }
        override suspend fun setPendingRevokes(v: Boolean) { pending.value = v }
        override suspend fun replaceAllowedBssidHashes(hashes: Set<String>) { this@RemoteToolsFixture.hashes.value = hashes }
        override suspend fun clearAllowedBssidHashes() { hashes.value = emptySet() }
        override suspend fun setLastRecovery(v: RecoveryOutcome?) { lastRecovery.value = v }
        override suspend fun setDailyRefreshFailed(v: Boolean) { dailyRefreshFailed.value = v }
    }
    val recovery = RebootRecoveryController(
        commands = object : RebootRecoveryCommands {
            override suspend fun grantRebootRecovery(): ToolResult<Unit> {
                secureGranted = true
                return ToolResult.Ok(Unit)
            }
            override suspend fun revokeSecureSettings(): ToolResult<Unit> {
                assertFalse(enabled.value)
                assertTrue(pending.value)
                assertTrue(hashes.value.isEmpty())
                assertTrue("cancel recovery" in events)
                secureGranted = false
                return ToolResult.Ok(Unit)
            }
            override suspend fun revokeRebootRecovery() = error("Unexpected process-killing revoke")
            override suspend fun adbTrustedNetworks() = ToolResult.Ok(emptyList<String>())
        },
        store = recoveryStore,
        prefs = object : Prefs {
            override val lanWarningAcked = MutableStateFlow(true)
            override val pairedTls = MutableStateFlow(true)
            override val onBoxAdbRefusedBuild = MutableStateFlow<String?>(null)
            override val selfCompile = MutableStateFlow<SelfCompile?>(null)
            override fun lastCompile(pkg: String) = MutableStateFlow<LastCompile?>(null)
            override fun lastCompiles() = MutableStateFlow(emptyMap<String, LastCompile>())
            override suspend fun setLanWarningAcked(v: Boolean) {}
            override suspend fun setPairedTls(v: Boolean) {}
            override suspend fun setOnBoxAdbRefusedBuild(build: String?) {}
            override suspend fun setSelfCompile(v: SelfCompile) {}
            override suspend fun setLastCompile(pkg: String, value: LastCompile) {}
            override suspend fun clearLastCompile(pkg: String) {}
        },
        bssidReader = { bssid },
        settings = { 1 },
        secureWriter = { error("Pairing already done") },
        permissions = object : RecoveryPermissions {
            override fun hasAll() = secureGranted
            override fun hasAny() = true
            override fun hasSecureSettings() = secureGranted
            override fun revokeLocationOnKill() {}
        },
        jobs = object : RecoveryJobScheduler {
            override fun scheduleDaily() {}
            override fun cancelAll() { events += "cancel recovery" }
        },
        isFireOs = fireOs,
        sdkInt = 34,
        isWifiConnected = { hasWifi },
    )
    private val info = object : DeviceInfo {
        override fun storage() = StorageInfo(100L, 1_000L)
        override fun memory() = MemoryInfo(100L, 1_000L)
        override fun summary() = DeviceSummary("Box", "14", 34)
    }
    val jobs = RemoteJobs(scope)
    private val cleanup = Cleanup(commands, info, toolsStore)
    private val animations = Animations(commands, toolsStore, fireOs)

    // Phase 3 (Apps) fakes: the same list, filters and stores the TV's My Apps screens use.
    val appEntries = mutableListOf(
        AppEntry("com.example.one", "One; 1", installer = null, lastUpdateTime = 1000L, versionCode = 7L),
        AppEntry("com.example.two", "Two", installer = "com.android.vending", lastUpdateTime = 2000L, versionCode = 7L),
        AppEntry(stock.pkg, "Stock", installer = null, lastUpdateTime = 3000L),
        AppEntry(alternate.pkg, "Other; Home", installer = null, lastUpdateTime = 4000L),
    )
    val maintStore = FakeMaintenanceStore()
    val maintState = MutableStateFlow(MaintenanceState())
    var learnedDataAvailable = false
    val lastCompiles = MutableStateFlow<Map<String, LastCompile>>(emptyMap())
    val launchPrefs = object : Prefs by fakePrefs() {
        override fun lastCompile(pkg: String) = MutableStateFlow(lastCompiles.value[pkg])
        override suspend fun setLastCompile(pkg: String, value: LastCompile) {
            lastCompiles.value += pkg to value
        }
        override suspend fun clearLastCompile(pkg: String) {
            lastCompiles.value -= pkg
        }
    }
    private fun fakePrefs(): Prefs = object : Prefs {
        override val lanWarningAcked = MutableStateFlow(true)
        override suspend fun setLanWarningAcked(v: Boolean) {}
        override val pairedTls = MutableStateFlow(false)
        override suspend fun setPairedTls(v: Boolean) {}
        override val onBoxAdbRefusedBuild = MutableStateFlow<String?>(null)
        override suspend fun setOnBoxAdbRefusedBuild(build: String?) {}
        override val selfCompile = MutableStateFlow<SelfCompile?>(null)
        override suspend fun setSelfCompile(v: SelfCompile) {}
        override fun lastCompile(pkg: String) = MutableStateFlow<LastCompile?>(null)
        override fun lastCompiles() = MutableStateFlow(emptyMap<String, LastCompile>())
        override suspend fun setLastCompile(pkg: String, value: LastCompile) {}
        override suspend fun clearLastCompile(pkg: String) {}
    }
    val badges = mutableMapOf<String, StatusBadge>()
    private val badgeSource = BadgeSource { pkgs -> badges.filterKeys { it in pkgs } }
    val readingOff = MutableStateFlow(false)
    val shareOn = MutableStateFlow(false)
    private val readingStore: LaunchReadingStore = object : LaunchReadingStore {
        override val readingOff: Flow<Boolean> = this@RemoteToolsFixture.readingOff
        override suspend fun setReadingOff(v: Boolean) { this@RemoteToolsFixture.readingOff.value = v }
        override val pendingLogRevoke: Flow<Boolean> = MutableStateFlow(false)
        override suspend fun setPendingLogRevoke(v: Boolean) {}
    }
    private val shareSettings: LaunchShareStore = object : LaunchShareStore {
        override val shareLaunches: Flow<Boolean> = this@RemoteToolsFixture.shareOn
        override suspend fun setShareLaunches(v: Boolean) { shareOn.value = v }
        override val launchNoticeShown: Flow<Boolean> = MutableStateFlow(false)
        override suspend fun setLaunchNoticeShown(v: Boolean) {}
        override val lastLaunchUploadMs: Flow<Long> = MutableStateFlow(0L)
        override suspend fun setLastLaunchUploadMs(v: Long) {}
    }
    val shares = BenchmarkShareRepository(toolsStore, BenchmarkClient(http = { _, _, _ -> 201 }))

    // Update sources: an in-memory store, a resolver with one stable and one
    // pre-release, and the same actions the TV's Sources screen applies.
    val sourceList = MutableStateFlow<List<AppSource>>(emptyList())
    val sourceStates = MutableStateFlow<Map<String, SourceState>>(emptyMap())
    private var sourceSeq = 0L
    var failSourceUpdates = false
    var sourceStatesReadGate: CompletableDeferred<Unit>? = null
    val memSourceStore = object : SourceStore {
        override val sources = sourceList
        override val states = sourceStates.onEach {
            val gate = sourceStatesReadGate
            sourceStatesReadGate = null
            gate?.await()
        }
        private var budget = io.github.devjardins.sidespeed.sources.GithubBudget()
        override suspend fun updateGithubBudget(
            change: (io.github.devjardins.sidespeed.sources.GithubBudget) -> io.github.devjardins.sidespeed.sources.GithubBudget,
        ) {
            budget = change(budget)
        }
        override suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult {
            if (sourceList.value.any { it.kind == kind && it.url == url }) return AddResult.Duplicate
            if (sourceList.value.size >= MAX_SOURCES) return AddResult.Full
            val s = AppSource("%012x".format(sourceSeq++), kind, url, packageName, addedAtMs = nowMs)
            sourceList.value += s
            return AddResult.Added(s)
        }
        override suspend fun remove(id: String): Boolean {
            val before = sourceList.value.size
            sourceList.value = sourceList.value.filterNot { it.id == id }
            return sourceList.value.size != before
        }
        override suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource? {
            if (failSourceUpdates) return null
            val old = sourceList.value.find { it.id == id } ?: return null
            val fixed = change(old).copy(id = old.id, kind = old.kind, url = old.url)
            sourceList.value = sourceList.value.map { if (it.id == id) fixed else it }
            return fixed
        }
        override suspend fun putState(state: SourceState): Boolean {
            sourceStates.value += state.id to state
            return true
        }
    }
    var sourceNow = 200_000L
    var sourceActionsNow = 200_000L
    var sourceCheckGate: CompletableDeferred<Unit>? = null
    private val fakeResolver = object : SourceResolver {
        override val kind = SourceKind.GITHUB
        override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
            sourceCheckGate?.await()
            return ResolveOutcome.Releases(
                listOf(
                    ResolvedRelease(
                        versionName = "3.0-beta", prerelease = true,
                        assets = listOf(ResolvedAsset("widget-3.0-beta.apk", "https://example.com/w.apk", 9L, null)),
                        page = "https://github.com/acme/widget/releases/tag/v3.0-beta",
                    ),
                    ResolvedRelease(
                        versionName = "2.0", versionCode = 20L,
                        assets = listOf(ResolvedAsset("widget-2.0.apk", "https://example.com/w.apk", 10L, null)),
                        page = "https://github.com/acme/widget/releases/tag/v2.0",
                    ),
                ),
                etag,
            )
        }
    }
    val sourceCheck = SourceCheck(mapOf(SourceKind.GITHUB to fakeResolver), memSourceStore) { sourceNow }
    val installedVersions = mutableMapOf<String, Long>()
    val installedSignerSets = mutableMapOf<String, Set<String>>()
    val sourceActions = SourceActions(
        memSourceStore,
        checkNow = { id, minAgeMs -> sourceCheck.checkOneNow(id, minAgeMs) },
        scope = scope,
        eligible = { pkg -> appEntries.any { it.packageName == pkg && it.isSideloaded } },
        installed = { pkg -> appEntries.any { it.packageName == pkg } },
        ownPackage = ownPackage,
        clock = { sourceActionsNow },
        installedVersionCode = { installedVersions[it] },
        installedSigners = { installedSignerSets[it] ?: emptySet() },
        supportedAbis = listOf("arm64-v8a"),
    )
    val scriptCommands = mutableListOf<String>()
    val hangingLaunches = mutableSetOf<String>()
    private val scriptRunner = object : CommandRunner {
        override fun shell(command: String) = flow {
            scriptCommands += command
            when {
                command.startsWith("pm compile -m ") -> emit(ShellEvent.Line("Success"))
                command.startsWith("force-stop ") || command == "bring-back" -> Unit
                command.startsWith("launch-time ") -> {
                    if (command in hangingLaunches) awaitCancellation()
                    emit(ShellEvent.Line("Starting: Intent { cmp=x }"))
                    emit(ShellEvent.Line("Status: ok"))
                    emit(ShellEvent.Line("TotalTime: 1200"))
                }
                else -> error("Unexpected command: $command")
            }
            emit(ShellEvent.Exit(0))
        }
    }
    private val launchCommands = ToolsCommands(scriptRunner) { true }
    val launchSamples = MutableStateFlow<List<LaunchSample>>(emptyList())
    private val launchSampleStore = object : LaunchStore {
        override val samples = launchSamples
        override val lastReadMs = MutableStateFlow(0L)
        override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) {}
    }
    val summaryGroups = MutableStateFlow<List<ModelGroup>>(emptyList())
    private val summaryStore = object : LaunchSummaryStore {
        override val groups = summaryGroups
        override val fetchedAtMs = MutableStateFlow(0L)
        override suspend fun save(groups: List<ModelGroup>, atMs: Long) {}
    }
    val recommendationItems = MutableStateFlow<List<RemoteRecommendation>>(emptyList())
    private val recommendationsStore = object : RecommendationsStore {
        override val items = recommendationItems
        override val fetchedAtMs = MutableStateFlow(0L)
        override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) {}
    }
    val compileTargets = CompileTargets(
        launches = launchSampleStore,
        summary = summaryStore,
        maintenance = maintStore,
        recommendations = recommendationsStore,
    )
    val appCompile = AppCompile(
        CompileRunner(scriptRunner), launchPrefs, maintStore,
        status = null, helperUp = { true }, clock = { 9_000L },
        recordChoice = { pkg, mode -> compileTargets.setManualOverride(pkg, mode) },
    )
    val launchRunner = LaunchRunner(
        commands = launchCommands, store = toolsStore, prefs = launchPrefs,
        compile = CompileRunner(scriptRunner), scope = scope,
        awaitEngineIdle = {}, awaitSelfIdle = {},
        launchActivityOf = { pkg -> appEntries.find { it.packageName == pkg }?.let { "Main" } },
        versionOf = { pkg ->
            appEntries.find { it.packageName == pkg }?.let { PkgVersion(it.versionCode, it.lastUpdateTime) }
        },
        runs = 1, warmups = 0,
    )
    val homeCompileRunner = HomeCompileRunner(
        commands = launchCommands, home = home, placeholder = object : HomePlaceholder {
            override val component = HomeComponent("com.example.sidespeed", "com.example.sidespeed.Placeholder")
            override fun setEnabled(on: Boolean) {}
            override fun isEnabled() = false
        },
        store = toolsStore, prefs = launchPrefs, compile = CompileRunner(scriptRunner),
        checker = StatusChecker(scriptRunner), scope = scope,
        awaitEngineIdle = {}, awaitSelfIdle = {},
        versionOf = { pkg ->
            appEntries.find { it.packageName == pkg }?.let { PkgVersion(it.versionCode, it.lastUpdateTime) }
        },
        runs = 1, warmups = 0,
    )
    val checkup = CheckupSource(
        gather = {
            Snapshot(
                freeBytes = 100L, totalBytes = 1_000L, badgesReadable = true,
                gaveUpApps = emptyList(), optimizationLost = emptyList(),
                restorePendingLabel = null, updateCount = 0, recoveryFailed = false,
            )
        },
        clean = cleanup::tryCleanNow,
        optimizeNow = { 0 },
        retry = {},
        gaveUpPackages = { emptySet() },
        restore = {},
        helperUp = { true },
        io = Dispatchers.Unconfined,
    )
    var readCompileState: (suspend (String) -> io.github.devjardins.sidespeed.status.CompileState)? = null
    var stateClockMs: Long = 1_700_000_000_000L
    val opRecords = MutableStateFlow<List<io.github.devjardins.sidespeed.history.OpRecord>>(emptyList())
    val opStore: io.github.devjardins.sidespeed.history.OpHistoryStore =
        object : io.github.devjardins.sidespeed.history.OpHistoryStore {
            override val records = opRecords
            override suspend fun add(record: io.github.devjardins.sidespeed.history.OpRecord) {
                opRecords.value = io.github.devjardins.sidespeed.history.appendOp(opRecords.value, record)
            }
            override suspend fun clear(pkg: String?) {
                opRecords.value = if (pkg == null) emptyList() else opRecords.value.filter { it.pkg != pkg }
            }
        }
    var storageList: (() -> List<io.github.devjardins.sidespeed.apps.AppEntry>)? = null
    var storageSizes: io.github.devjardins.sidespeed.storage.AppSizeSource? = null

    val reads = RemoteReads(
        checkup, jobs, info, "vendor", { "Box" }, { true }, enabled,
        recoveryStore.lastRecovery, recoveryStore.dailyRefreshFailed, scope,
        toolsStore = toolsStore, animations = animations, homeSwitcher = home, extras = { extras },
        extrasIndex = { index }, device = device, recovery = recovery, recoveryStore = recoveryStore,
        io = Dispatchers.Unconfined,
        refreshIntervalMs = refreshIntervalMs,
        appEntries = { appEntries.toList() },
        maintenanceStore = maintStore,
        maintenanceState = maintState,
        hasLearnedData = { learnedDataAvailable },
        lastCompiles = lastCompiles,
        badgeSource = badgeSource,
        launchActivityOf = { pkg -> appEntries.find { it.packageName == pkg }?.let { "Main" } },
        appVersionOf = { pkg ->
            appEntries.find { it.packageName == pkg }?.let { PkgVersion(it.versionCode, it.lastUpdateTime) }
        },
        readingStore = readingStore,
        shareSettings = shareSettings,
        benchmarkShares = shares,
        tvModel = "Box",
        androidApi = 34,
        appVersion = "1.0",
        compileTargets = compileTargets,
        sourceStore = memSourceStore,
        isInstalled = { pkg -> appEntries.any { it.packageName == pkg } },
        supportedAbis = listOf("arm64-v8a"),
        opHistory = opStore,
        allApps = { storageList?.invoke() ?: appEntries.toList() },
        appSizes = object : io.github.devjardins.sidespeed.storage.AppSizeSource {
            override fun usageAccessGranted() = storageSizes?.usageAccessGranted() ?: false
            override fun usageAccessPageExists() = storageSizes?.usageAccessPageExists() ?: false
            override fun sizes(
                pkgs: Collection<String>,
                tier: io.github.devjardins.sidespeed.storage.SizeTier,
            ) = storageSizes?.sizes(pkgs, tier) ?: error("no sizes")
        },
        storageSdk = storageSdk,
    )
    val calls = RemoteCalls(
        checkup, jobs, reads, cleanup, animations, home, { homeCompileBusy || homeCompileRunner.isBusy() }, { extras },
        recovery, device, toolsStore::setCleanupThreshold, ownPackage,
        setKeep = { pkg, on ->
            maintStore.setMaintained(pkg, on)
            events += "service"
        },
        setAutoMode = { mode ->
            maintStore.setMode(mode)
            events += "service"
        },
        setLearnedPicks = { on ->
            maintStore.setLearnedPicks(on)
            events += "service"
        },
        setCompileFloor = { floor ->
            maintStore.setCompileFloor(floor)
        },
        setAppMode = { pkg, mode ->
            compileTargets.setManualOverride(pkg, mode)
            events += "service"
        },
        launchRunner = launchRunner,
        homeCompileRunner = homeCompileRunner,
        appCompile = appCompile,
        appEntries = { appEntries.toList() },
        appVersionOf = { pkg ->
            appEntries.find { it.packageName == pkg }?.let { PkgVersion(it.versionCode, it.lastUpdateTime) }
        },
        launchActivityOf = { pkg -> appEntries.find { it.packageName == pkg }?.let { "Main" } },
        appLabelOf = { pkg -> appEntries.find { it.packageName == pkg }?.label },
        benchmarkShares = shares,
        toolsStore = toolsStore,
        shareSettings = shareSettings,
        setLaunchReading = { on -> readingOff.value = !on },
        tvModel = "Box",
        androidApi = 34,
        appVersion = "1.0",
        sourceActions = sourceActions,
        sourceCheck = sourceCheck,
        sourceStore = memSourceStore,
        readCompileState = { pkg ->
            readCompileState?.invoke(pkg) ?: error("no state reader")
        },
        opHistory = opStore,
        clock = { stateClockMs },
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCallsTest {
    @Test fun failedHomeSwitchDistinguishesGoogleTvStockHome() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope).apply { confirmHome = false }
        val cases = listOf(
            fixture.stock.pkg to RemoteWire.CODE_COULDNT_CHANGE,
            GoogleTvStockLauncherPkgs.first() to RemoteWire.CODE_COULDNT_CHANGE_GOOGLE_TV,
        )
        for ((pkg, code) in cases) {
            fixture.currentHome = HomeComponent(pkg, "$pkg.Home")
            assertEquals(RemoteWire.TOPIC_HOME, fixture.calls.call(RemoteWire.METHOD_HOME_MAKE, fixture.alternate.flattened).job)
            runCurrent()
            assertEquals(code, fixture.jobs.snapshot().single().code)
        }
    }

    @Test fun extrasActionsReportPartialCountsAndSafeRowFailures() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val args = "${fixture.optionalPkg};${fixture.refusedPkg}"
        for (method in listOf(RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON, RemoteWire.METHOD_EXTRAS_RESTORE_ALL)) {
            if (method != RemoteWire.METHOD_EXTRAS_OFF) {
                for (pkg in args.split(';')) {
                    fixture.disabled += pkg
                    fixture.toolsStore.addExtrasDisabled(DisabledRecord(pkg, 0L))
                }
            }
            val result = if (method == RemoteWire.METHOD_EXTRAS_RESTORE_ALL) {
                fixture.calls.call(method, null)
            } else {
                fixture.calls.call(method, args, mapOf(RemoteWire.EXTRA_VARIANT to "keep-cast"))
            }
            assertEquals(method, RemoteWire.TOPIC_EXTRAS, result.job)
            runCurrent()
            val done = fixture.jobs.snapshot().single()
            assertEquals(method, 1, done.count)
            assertEquals(method, 1, done.failedCount)
            val rows = fixture.reads.extrasRows(
                if (method == RemoteWire.METHOD_EXTRAS_RESTORE_ALL) null else "keep-cast",
            )!!
            val refused = rows.single { it[RemoteWire.extrasColumns.indexOf(RemoteWire.COL_PKG)] == fixture.refusedPkg }
            assertEquals(RemoteWire.CODE_REFUSED, refused[RemoteWire.extrasColumns.indexOf(RemoteWire.COL_FAILED)])
            assertEquals("1", fixture.reads.jobsRows().single()[RemoteWire.jobsColumns.indexOf(RemoteWire.COL_FAILED_COUNT)])
        }
    }

    @Test fun recoveryOffAcknowledgesPersistedIntentEvenAfterEligibilityLoss() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.enabled.value = true
        fixture.secureGranted = true
        fixture.hasWifi = false
        fixture.hashes.value = setOf("hash")

        val result = fixture.calls.call(RemoteWire.METHOD_RECOVERY_OFF, null)
        assertTrue(result.ok)
        assertNull(result.job)
        assertTrue(fixture.jobs.snapshot().isEmpty())
        assertFalse(fixture.recoveryStore.enabled.first())
        assertTrue(fixture.recoveryStore.pendingRevokes.first())
        assertTrue(fixture.hashes.value.isEmpty())
    }

    @Test fun keepSetMatchesTvKeepBox() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val result = fixture.calls.call(
            RemoteWire.METHOD_KEEP_SET,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_KEEP to true),
        )
        assertTrue(result.ok)
        assertNull(result.job)
        assertTrue("com.example.one" in fixture.maintStore.maintained.first())
        assertTrue("service" in fixture.events)
        val off = fixture.calls.call(
            RemoteWire.METHOD_KEEP_SET,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_KEEP to false),
        )
        assertTrue(off.ok)
        assertFalse("com.example.one" in fixture.maintStore.maintained.first())
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(
            RemoteWire.METHOD_KEEP_SET,
            fixture.ownPackage,
            mapOf(RemoteWire.EXTRA_KEEP to true),
        ).error)
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(
            RemoteWire.METHOD_KEEP_SET,
            "com.example.unknown",
            mapOf(RemoteWire.EXTRA_KEEP to true),
        ).error)
    }

    @Test fun autoModeRefusesUnknownToken() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val bad = fixture.calls.call(RemoteWire.METHOD_AUTO_MODE, "everything")
        assertFalse(bad.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, bad.error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
        val ok = fixture.calls.call(RemoteWire.METHOD_AUTO_MODE, RemoteWire.APPS_MODE_SIDELOADED)
        assertTrue(ok.ok)
        assertNull(ok.job)
        assertEquals(AutoOptimizeMode.SIDELOADED, fixture.maintStore.mode.first())
        assertTrue("service" in fixture.events)
    }

    @Test fun compileFloorSetsStoreAndRefusesBadTokens() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        for (bad in listOf(null, "", "MB_500", " mb_500", "mb_512", "gb_3")) {
            val refused = fixture.calls.call(RemoteWire.METHOD_COMPILE_FLOOR, bad)
            assertFalse(refused.ok)
            assertEquals(RemoteWire.ERR_INVALID_ARG, refused.error)
        }
        assertTrue(fixture.jobs.snapshot().isEmpty())
        assertEquals(CompileFloor.DEFAULT, fixture.maintStore.compileFloor.first())
        for ((token, floor) in listOf(
            RemoteWire.FLOOR_MB_500 to CompileFloor.MB_500,
            RemoteWire.FLOOR_GB_1 to CompileFloor.GB_1,
            RemoteWire.FLOOR_GB_2 to CompileFloor.GB_2,
        )) {
            val ok = fixture.calls.call(RemoteWire.METHOD_COMPILE_FLOOR, token)
            assertTrue(ok.ok)
            assertNull(ok.job)
            assertEquals(floor, fixture.maintStore.compileFloor.first())
        }
    }

    @Test fun autoLearnedRejectsBadArg() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val bad = fixture.calls.call(RemoteWire.METHOD_AUTO_LEARNED, "maybe")
        assertFalse(bad.ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, bad.error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun autoLearnedAllowedWithoutData() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.learnedDataAvailable = false
        val off = fixture.calls.call(RemoteWire.METHOD_AUTO_LEARNED, RemoteWire.AUTO_LEARNED_OFF)
        assertTrue(off.ok)
        assertNull(off.job)
        assertFalse(fixture.maintStore.learnedPicks.first())
        assertTrue("service" in fixture.events)
        val on = fixture.calls.call(RemoteWire.METHOD_AUTO_LEARNED, RemoteWire.AUTO_LEARNED_ON)
        assertTrue(on.ok)
        assertTrue(fixture.maintStore.learnedPicks.first())
    }

    @Test fun appModeValidatesAndPersistsOverride() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_APP_MODE,
                fixture.ownPackage,
                mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_APP_MODE,
                "com.example.unknown",
                mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_APP_MODE,
                "not a package!",
                mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_APP_MODE,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_MODE to "speed-profile"),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_APP_MODE, "com.example.one").error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_APP_MODE,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED, "extra" to true),
            ).error,
        )

        val setSpeed = fixture.calls.call(
            RemoteWire.METHOD_APP_MODE,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED),
        )
        assertTrue(setSpeed.ok)
        assertNull(setSpeed.job)
        assertEquals(CompileMode.SPEED, fixture.compileTargets.manualOverride("com.example.one"))

        val setProfile = fixture.calls.call(
            RemoteWire.METHOD_APP_MODE,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_SPEED_PROFILE),
        )
        assertTrue(setProfile.ok)
        assertEquals(CompileMode.SPEED_PROFILE, fixture.compileTargets.manualOverride("com.example.one"))

        val setAuto = fixture.calls.call(
            RemoteWire.METHOD_APP_MODE,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_MODE to RemoteWire.APP_MODE_AUTO),
        )
        assertTrue(setAuto.ok)
        assertNull(fixture.compileTargets.manualOverride("com.example.one"))
        assertTrue("service" in fixture.events)
    }

    @Test fun launchMeasureDoesNotPinManualOverrideWhileTimedCompileDoes() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val measure = fixture.calls.call(RemoteWire.METHOD_LAUNCH_MEASURE, "com.example.one")
        assertTrue(measure.ok)
        runCurrent()
        assertTrue("pm compile -m speed -f com.example.one" in fixture.scriptCommands)
        assertNull(fixture.compileTargets.manualOverride("com.example.one"))

        val timed = fixture.calls.call(
            RemoteWire.METHOD_LAUNCH_COMPILE_TIMED,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_MODE to RemoteWire.TIMED_MODE_SPEED_PROFILE),
        )
        assertTrue(timed.ok)
        runCurrent()
        assertTrue("pm compile -m speed-profile -f com.example.one" in fixture.scriptCommands)
        assertEquals(CompileMode.SPEED_PROFILE, fixture.compileTargets.manualOverride("com.example.one"))
    }

    @Test fun autoLearnedSetsStore() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.learnedDataAvailable = true
        val off = fixture.calls.call(RemoteWire.METHOD_AUTO_LEARNED, RemoteWire.AUTO_LEARNED_OFF)
        assertTrue(off.ok)
        assertNull(off.job)
        assertFalse(fixture.maintStore.learnedPicks.first())
        assertTrue("service" in fixture.events)
        val on = fixture.calls.call(RemoteWire.METHOD_AUTO_LEARNED, RemoteWire.AUTO_LEARNED_ON)
        assertTrue(on.ok)
        assertTrue(fixture.maintStore.learnedPicks.first())
    }

    @Test fun launchMeasureRefusesOwnAndUnknownPackage() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_LAUNCH_MEASURE, fixture.ownPackage).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_LAUNCH_MEASURE, "com.example.unknown").error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_LAUNCH_MEASURE, "not a package!").error,
        )
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun launchMeasureBusyWhileTvMeasures() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.hangingLaunches += "launch-time com.example.one Main"
        val pkg = PackageName.parse("com.example.one")!!
        val tvJob = fixture.launchRunner.measure(pkg) { _, _ -> error("unreached") }
        assertNotNull(tvJob)
        runCurrent()
        assertTrue(fixture.launchRunner.isBusy())
        val result = fixture.calls.call(RemoteWire.METHOD_LAUNCH_MEASURE, "com.example.one")
        assertFalse(result.ok)
        assertEquals(RemoteWire.ERR_BUSY, result.error)
        tvJob?.cancel()
    }

    @Test fun trySpeedRefusedUnlessCurrentHome() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val notHome = fixture.calls.call(RemoteWire.METHOD_TRY_SPEED, "com.example.one")
        assertFalse(notHome.ok)
        assertEquals(RemoteWire.ERR_NOT_SHOWING, notHome.error)
        val own = fixture.calls.call(RemoteWire.METHOD_TRY_SPEED, fixture.ownPackage)
        assertEquals(RemoteWire.ERR_INVALID_ARG, own.error)
        val fireOs = RemoteToolsFixture(backgroundScope, fireOs = true)
        val fire = fireOs.calls.call(RemoteWire.METHOD_TRY_SPEED, fireOs.currentHome.pkg)
        assertFalse(fire.ok)
        assertEquals(RemoteWire.CODE_FIRE_OS, fire.error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun trySpeedCannotRaceHomeSwitch() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val gate = CompletableDeferred<JobSlot>()
        assertTrue(
            fixture.jobs.start(
                RemoteWire.JOB_TOPIC_LAUNCH,
                RemoteWire.ACTION_TRY_SPEED,
                setOf(RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.TOPIC_HOME),
            ) {
                gate.await()
            },
        )
        runCurrent()
        val homeResult = fixture.calls.call(RemoteWire.METHOD_HOME_MAKE, fixture.alternate.flattened)
        assertFalse(homeResult.ok)
        assertEquals(RemoteWire.ERR_BUSY, homeResult.error)
        gate.complete(
            JobSlot(
                RemoteWire.JOB_TOPIC_LAUNCH, RemoteWire.ACTION_TRY_SPEED,
                running = false, code = RemoteWire.CODE_OK, startedMs = 0L,
            ),
        )
        runCurrent()
        val homeGate = CompletableDeferred<JobSlot>()
        assertTrue(
            fixture.jobs.start(RemoteWire.TOPIC_HOME, RemoteWire.ACTION_HOME_MAKE, setOf(RemoteWire.TOPIC_HOME)) {
                homeGate.await()
            },
        )
        runCurrent()
        val tryResult = fixture.calls.call(RemoteWire.METHOD_TRY_SPEED, fixture.currentHome.pkg)
        assertFalse(tryResult.ok)
        assertEquals(RemoteWire.ERR_BUSY, tryResult.error)
        homeGate.complete(
            JobSlot(
                RemoteWire.TOPIC_HOME, RemoteWire.ACTION_HOME_MAKE,
                running = false, code = RemoteWire.CODE_OK, startedMs = 0L,
            ),
        )
        runCurrent()
    }

    @Test fun shareLaunchRefusedWhenNothingReady() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val none = fixture.calls.call(RemoteWire.METHOD_SHARE_LAUNCH, "com.example.one")
        assertFalse(none.ok)
        assertEquals(RemoteWire.ERR_NOT_SHOWING, none.error)
        fixture.toolsStore.setLaunchResult(
            LaunchResult(
                pkg = "com.example.one", versionCode = 6L, lastUpdateTime = 1000L,
                beforeMs = 1200L, afterMs = 900L, atMs = 5_000L,
                benchmarkMode = CompileMode.SPEED, verdict = Verdict.FASTER,
                gainLowPct = 20, gainHighPct = 30, launchesEach = 1,
            ),
        )
        val stale = fixture.calls.call(RemoteWire.METHOD_SHARE_LAUNCH, "com.example.one")
        assertEquals(RemoteWire.ERR_NOT_SHOWING, stale.error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun shareLaunchSendsReadyResult() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.toolsStore.setLaunchResult(
            LaunchResult(
                pkg = "com.example.one", versionCode = 7L, lastUpdateTime = 1000L,
                beforeMs = 1200L, afterMs = 900L, atMs = 5_000L,
                benchmarkMode = CompileMode.SPEED, verdict = Verdict.FASTER,
                gainLowPct = 20, gainHighPct = 30, launchesEach = 1,
                beforeFilter = "verify", afterFilter = "speed",
            ),
        )
        val result = fixture.calls.call(RemoteWire.METHOD_SHARE_LAUNCH, "com.example.one")
        assertTrue(result.ok)
        assertEquals(RemoteWire.JOB_TOPIC_SHARE, result.job)
        runCurrent()
        val done = fixture.jobs.snapshot().single()
        assertEquals(RemoteWire.CODE_OK, done.code)
        assertEquals(5_000L, fixture.toolsStore.benchmarkSharedAt("com.example.one").first())
        // The same result sent again has nothing new to send.
        val again = fixture.calls.call(RemoteWire.METHOD_SHARE_LAUNCH, "com.example.one")
        assertEquals(RemoteWire.ERR_NOT_SHOWING, again.error)
    }

    @Test fun sourceAddServesRowWithStableLatest() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val result = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_ADD,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
        )
        assertTrue(result.ok)
        assertNull(result.job)
        // The add only fires the check; it lands when the scope runs it.
        runCurrent()
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        val row = fixture.reads.sourcesRows().single()
        assertEquals(RemoteWire.WIRE_VERSION, row[cols.indexOf(RemoteWire.COL_V)])
        assertEquals(RemoteWire.KIND_ITEM, row[cols.indexOf(RemoteWire.COL_KIND)])
        assertTrue(RemoteWire.isValidSourceId(row[cols.indexOf(RemoteWire.COL_ID)]))
        assertEquals("github", row[cols.indexOf(RemoteWire.COL_SOURCE_KIND)])
        assertEquals(
            "https://github.com/acme/widget",
            RemoteWire.decodeText(row[cols.indexOf(RemoteWire.COL_URL)]),
        )
        assertEquals("com.example.one", row[cols.indexOf(RemoteWire.COL_PKG)])
        assertEquals(RemoteWire.SOURCE_OK, row[cols.indexOf(RemoteWire.COL_STATE)])
        assertEquals("2.0", RemoteWire.decodeText(row[cols.indexOf(RemoteWire.COL_LATEST)]))
        assertEquals("0", row[cols.indexOf(RemoteWire.COL_PRERELEASE)])
        assertEquals("", row[cols.indexOf(RemoteWire.COL_FILTER)])
        assertEquals("200000", row[cols.indexOf(RemoteWire.COL_LAST_CHECK)])
        assertEquals("", row[cols.indexOf(RemoteWire.COL_ERROR)])
    }

    @Test fun sourceAddRefusesBadUrlsPackagesAndExtras() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val pkg = "com.example.one"
        val good = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget")
        // Missing, non-https, overlong and non-ASCII URLs never reach the store.
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg).error)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "http://github.com/acme/widget"),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "https://github.com/acme/" + "w".repeat(2048)),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "https://github.com/acmé/widget"),
            ).error,
        )
        // Unknown, own and store-bought packages are refused at the effect.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, "com.example.unknown", good).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, fixture.ownPackage, good).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, "com.example.two", good).error,
        )
        // An F-Droid repo naming another app than the one picked is refused.
        val fp = "aa".repeat(32)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "https://fdroid.example.com/repo?fingerprint=$fp&pkg=com.example.two"),
            ).error,
        )
        // Wrongly typed and unexpected extras are refused.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg, mapOf(RemoteWire.EXTRA_URL to true)).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg, good + ("extra" to 1)).error,
        )
        // A duplicate of the one good add is refused too.
        assertTrue(fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg, good).ok)
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg, good).error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun sourceRemoveValidatesIdSyntaxAndExistence() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val add = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_ADD,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
        )
        assertTrue(add.ok)
        val id = fixture.sourceList.value.single().id
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, "../bad").error)
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, "").error)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, id, mapOf("extra" to 1)).error,
        )
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, "abcdef123456").error)
        assertTrue(fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, id).ok)
        assertTrue(fixture.reads.sourcesRows().isEmpty())
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_REMOVE, id).error)
    }

    @Test fun sourceSetChangesPrereleaseAndFilter() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val add = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_ADD,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
        )
        assertTrue(add.ok)
        runCurrent()
        fixture.reads.refreshSources()
        val id = fixture.sourceList.value.single().id
        val cols = RemoteWire.sourcesColumns
        fun row() = fixture.reads.sourcesRows().single()
        // No extras, an invalid glob, a wrongly typed extra, an unexpected extra,
        // a bad id and an unknown id are all refused.
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_SET, id).error)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_FILTER to "bad/filter")).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_PRERELEASE to "yes"),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id,
                mapOf(RemoteWire.EXTRA_PRERELEASE to true, "extra" to 1),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, "../bad", mapOf(RemoteWire.EXTRA_PRERELEASE to true),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, "abcdef123456", mapOf(RemoteWire.EXTRA_PRERELEASE to true),
            ).error,
        )
        // Including pre-releases moves the row's latest to the pre-release.
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_PRERELEASE to true),
            ).ok,
        )
        assertEquals("1", row()[cols.indexOf(RemoteWire.COL_PRERELEASE)])
        assertEquals("3.0-beta", RemoteWire.decodeText(row()[cols.indexOf(RemoteWire.COL_LATEST)]))
        // A filter is stored, then cleared with the empty string, with the other flag at once.
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_FILTER to "*.apk"),
            ).ok,
        )
        assertEquals("*.apk", row()[cols.indexOf(RemoteWire.COL_FILTER)])
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id,
                mapOf(RemoteWire.EXTRA_PRERELEASE to false, RemoteWire.EXTRA_FILTER to ""),
            ).ok,
        )
        assertEquals("0", row()[cols.indexOf(RemoteWire.COL_PRERELEASE)])
        assertEquals("", row()[cols.indexOf(RemoteWire.COL_FILTER)])
        assertEquals("2.0", RemoteWire.decodeText(row()[cols.indexOf(RemoteWire.COL_LATEST)]))
    }

    @Test fun sourceCheckRunsDueAndSingle() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val add = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_ADD,
            "com.example.one",
            mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
        )
        assertTrue(add.ok)
        // Let the add's own check land before moving the clock past the daily rule.
        runCurrent()
        val id = fixture.sourceList.value.single().id
        // A bad id is refused before any job; nothing has run yet.
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, "../bad").error)
        assertTrue(fixture.jobs.snapshot().isEmpty())
        // Past the daily interval the source is due again.
        fixture.sourceNow = 200_000L + SOURCE_CHECK_INTERVAL_MS + 1L
        val due = fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, null)
        assertTrue(due.ok)
        assertEquals(RemoteWire.TOPIC_SOURCES, due.job)
        runCurrent()
        val done = fixture.jobs.snapshot().single()
        assertEquals(RemoteWire.ACTION_SOURCES_CHECK, done.action)
        assertEquals(RemoteWire.CODE_OK, done.code)
        assertEquals(1, done.count)
        // One source by id, checked moments ago: the cooldown answers with no new result.
        val one = fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, id)
        assertTrue(one.ok)
        runCurrent()
        val fresh = fixture.jobs.snapshot().single()
        assertEquals(RemoteWire.CODE_OK, fresh.code)
        assertEquals(0, fresh.count)
        // A well-formed but unknown id fails inside the job.
        val unknown = fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, "abcdef123456")
        assertTrue(unknown.ok)
        runCurrent()
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.jobs.snapshot().single().code)
    }

    @Test fun sourceCheckBusyWhenSourcesLockHeld() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val gate = CompletableDeferred<JobSlot>()
        assertTrue(
            fixture.jobs.start(
                RemoteWire.TOPIC_SOURCES,
                RemoteWire.ACTION_SOURCES_CHECK,
                setOf(RemoteWire.TOPIC_SOURCES),
            ) {
                gate.await()
            },
        )
        runCurrent()
        assertEquals(RemoteWire.ERR_BUSY, fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, null).error)
        gate.complete(
            JobSlot(
                RemoteWire.TOPIC_SOURCES, RemoteWire.ACTION_SOURCES_CHECK,
                running = false, code = RemoteWire.CODE_OK, startedMs = 0L,
            ),
        )
        runCurrent()
    }

    @Test fun sourceCheckSingleHoldsLockUntilCheckCompletes() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        // Past the forced-check cooldown so the check really runs the network.
        fixture.sourceNow += 61_000L
        fixture.sourceActionsNow = fixture.sourceNow
        fixture.sourceCheckGate = CompletableDeferred()
        val one = fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, id)
        assertTrue(one.ok)
        assertEquals(RemoteWire.TOPIC_SOURCES, one.job)
        runCurrent()
        // The check is still running: every sources call reports busy.
        assertEquals(RemoteWire.ERR_BUSY, fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, id).error)
        assertEquals(RemoteWire.ERR_BUSY, fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, null).error)
        fixture.sourceCheckGate?.complete(Unit)
        runCurrent()
        val done = fixture.jobs.snapshot().single()
        assertEquals(RemoteWire.ACTION_SOURCES_CHECK, done.action)
        assertEquals(RemoteWire.CODE_OK, done.code)
        assertEquals(1, done.count)
        // The job refreshed the snapshot once the check landed.
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        val row = fixture.reads.sourcesRows().single()
        assertEquals(RemoteWire.SOURCE_OK, row[cols.indexOf(RemoteWire.COL_STATE)])
        assertEquals("2.0", RemoteWire.decodeText(row[cols.indexOf(RemoteWire.COL_LATEST)]))
    }

    @Test fun sourceAddRefusesRawUrlShapesAndPackageArgs() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val pkg = "com.example.one"
        val good = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget")
        // Whitespace-padded URLs are refused as-is: no trimming leniency.
        for (raw in listOf(
            " github.com/acme/widget",
            "github.com/acme/widget ",
            "https://github.com/acme/widget\n",
            "\tgithub.com/acme/widget",
        )) {
            assertEquals(
                RemoteWire.ERR_INVALID_ARG,
                fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, pkg, mapOf(RemoteWire.EXTRA_URL to raw)).error,
            )
        }
        // Non-ASCII and oversized raw URLs never reach the parser.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "https://github.com/acmé/widget"),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD, pkg,
                mapOf(RemoteWire.EXTRA_URL to "https://github.com/acme/widget" + " ".repeat(2048)),
            ).error,
        )
        // A missing or malformed package arg with a valid URL is refused.
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, null, good).error)
        for (badPkg in listOf("", "../bad", "not a pkg")) {
            assertEquals(
                RemoteWire.ERR_INVALID_ARG,
                fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD, badPkg, good).error,
            )
        }
        assertTrue(fixture.jobs.snapshot().isEmpty())
        assertTrue(fixture.sourceList.value.isEmpty())
    }

    @Test fun sourceAddRefusesFullStore() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        repeat(MAX_SOURCES) { i ->
            val added = fixture.memSourceStore.add(
                SourceKind.GITHUB, "https://github.com/acme/widget$i", "com.example.one", 1L,
            )
            assertTrue(added is AddResult.Added)
        }
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/other"),
            ).error,
        )
    }

    @Test fun sourceAddNewAcceptsHttpsGithubUrlWithNoArg() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val good = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget")
        assertTrue(fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD_NEW, null, good).ok)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, "",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/other"),
            ).ok,
        )
        assertEquals(2, fixture.sourceList.value.size)
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun sourceAddNewRefusesArgKeysTypesShapesAndLength() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val good = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget")
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD_NEW, "com.example.one", good).error,
        )
        assertEquals(RemoteWire.ERR_INVALID_ARG, fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD_NEW, null).error)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD_NEW, null, good + ("extra" to 1)).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_ADD_NEW, null, mapOf(RemoteWire.EXTRA_URL to 42)).error,
        )
        for (raw in listOf(
            " github.com/acme/widget",
            "github.com/acme/widget ",
            "https://github.com/acmé/widget",
            "https://github.com/acme/widget\n",
            "https://github.com/acme/" + "w".repeat(2048),
        )) {
            assertEquals(
                raw,
                RemoteWire.ERR_INVALID_ARG,
                fixture.calls.call(
                    RemoteWire.METHOD_SOURCE_ADD_NEW, null, mapOf(RemoteWire.EXTRA_URL to raw),
                ).error,
            )
        }
        assertTrue(fixture.sourceList.value.isEmpty())
    }

    @Test fun addNewRefusesWrongTypeOrNullPkg() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val good = mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget")
        // A present pkg extra keeps its exact type: wrongly typed or explicit
        // null is refused, like the other typed extras.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null, good + (RemoteWire.EXTRA_PKG to 42),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null, good + (RemoteWire.EXTRA_PKG to null),
            ).error,
        )
        // An invalid package name and one that differs from the F-Droid
        // address are refused too.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null, good + (RemoteWire.EXTRA_PKG to "not a pkg"),
            ).error,
        )
        val fp = "aa".repeat(32)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(
                    RemoteWire.EXTRA_URL to "https://fdroid.example.com/repo?fingerprint=$fp&pkg=com.example.one",
                    RemoteWire.EXTRA_PKG to "com.example.two",
                ),
            ).error,
        )
        assertTrue(fixture.sourceList.value.isEmpty())
        // A valid expected package is stored on the new source, so the offer
        // pkg column, the wrong-app check and source_link enforce it.
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                good + (RemoteWire.EXTRA_PKG to "com.example.nine"),
            ).ok,
        )
        assertEquals("com.example.nine", fixture.sourceList.value.single().packageName)
    }

    @Test fun sourceAddNewRefusesFdroidUrlWithoutPkg() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val fp = "aa".repeat(32)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "https://fdroid.example.com/repo?fingerprint=$fp"),
            ).error,
        )
        assertTrue(fixture.sourceList.value.isEmpty())
    }

    @Test fun sourceAddNewAddsNotInstalledSourceAndRefreshesSources() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val result = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_ADD_NEW, null,
            mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
        )
        assertTrue(result.ok)
        assertNull(result.job)
        runCurrent()
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        val row = fixture.reads.sourcesRows().single()
        assertEquals("", row[cols.indexOf(RemoteWire.COL_PKG)])
        assertEquals(RemoteWire.SOURCE_OK, row[cols.indexOf(RemoteWire.COL_STATE)])
        assertEquals(RemoteWire.INSTALL_READY, row[cols.indexOf(RemoteWire.COL_INSTALL)])
    }

    @Test fun sourceAddNewMapsAlreadyInstalledAndNeedsPackageToInvalidArg() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val fp = "aa".repeat(32)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "https://fdroid.example.com/repo?fingerprint=$fp&pkg=com.example.one"),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "https://fdroid.example.com/repo?fingerprint=$fp"),
            ).error,
        )
        assertTrue(fixture.sourceList.value.isEmpty())
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun sourceLinkValidatesExtrasTypesAndValues() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        suspend fun link(arg: String?, extras: Map<String, Any?>) =
            fixture.calls.call(RemoteWire.METHOD_SOURCE_LINK, arg, extras).error
        val good = mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to 7L)
        assertEquals(RemoteWire.ERR_INVALID_ARG, link(id, emptyMap()))
        assertEquals(RemoteWire.ERR_INVALID_ARG, link(id, mapOf(RemoteWire.EXTRA_VERSION_CODE to 7L)))
        assertEquals(RemoteWire.ERR_INVALID_ARG, link(id, mapOf(RemoteWire.EXTRA_PKG to "com.example.one")))
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            link(id, mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to 7)),
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            link(id, mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to null)),
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            link(id, mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to 0L)),
        )
        assertEquals(RemoteWire.ERR_INVALID_ARG, link("../bad", good))
        assertEquals(RemoteWire.ERR_INVALID_ARG, link(null, good))
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            link(id, mapOf(RemoteWire.EXTRA_PKG to "not a pkg", RemoteWire.EXTRA_VERSION_CODE to 7L)),
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            link(id, good + ("extra" to 1)),
        )
        assertTrue(fixture.jobs.snapshot().isEmpty())
        assertEquals(null, fixture.sourceList.value.single().packageName)
    }

    @Test fun sourceLinkLinksAndPinsInstalledSigners() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD_NEW, null,
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        fixture.installedVersions["com.example.one"] = 7L
        fixture.installedSignerSets["com.example.one"] = setOf("ab".repeat(32))
        val result = fixture.calls.call(
            RemoteWire.METHOD_SOURCE_LINK, id,
            mapOf(RemoteWire.EXTRA_PKG to "com.example.one", RemoteWire.EXTRA_VERSION_CODE to 7L),
        )
        assertTrue(result.ok)
        assertNull(result.job)
        fixture.reads.refreshSources()
        val source = fixture.sourceList.value.single()
        assertEquals("com.example.one", source.packageName)
        assertEquals(setOf("ab".repeat(32)), source.pinnedSigners)
        val cols = RemoteWire.sourcesColumns
        val row = fixture.reads.sourcesRows().single()
        assertEquals("com.example.one", row[cols.indexOf(RemoteWire.COL_PKG)])
        assertEquals("", row[cols.indexOf(RemoteWire.COL_INSTALL)])
    }

    @Test fun sourceSetRefusesNullWrongTypeAndLostRow() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        // An explicit null for either extra is refused, not read as absent.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id,
                mapOf(RemoteWire.EXTRA_FILTER to null, RemoteWire.EXTRA_PRERELEASE to true),
            ).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id,
                mapOf(RemoteWire.EXTRA_PRERELEASE to null, RemoteWire.EXTRA_FILTER to "*.apk"),
            ).error,
        )
        // A wrongly typed filter is refused.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_FILTER to 123),
            ).error,
        )
        // A row lost between the existence check and the write is refused too.
        fixture.failSourceUpdates = true
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_PRERELEASE to true),
            ).error,
        )
        fixture.failSourceUpdates = false
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_PRERELEASE to true),
            ).ok,
        )
    }

    @Test fun sourceSetAutoOkAndRefused() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        runCurrent()
        fixture.reads.refreshSources()
        val cols = RemoteWire.sourcesColumns
        fun auto() = fixture.reads.sourcesRows().single()[cols.indexOf(RemoteWire.COL_AUTO)]
        // Auto-update starts off on the wire.
        assertEquals("0", auto())
        // A wrongly typed or explicitly null auto extra is refused, like prerelease and filter.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to "yes")).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to null)).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id,
                mapOf(RemoteWire.EXTRA_AUTO to true, "extra" to 1),
            ).error,
        )
        // Switching on works for the installed sideloaded app.
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to true),
            ).ok,
        )
        fixture.reads.refreshSources()
        assertEquals("1", auto())
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to false),
            ).ok,
        )
        fixture.reads.refreshSources()
        assertEquals("0", auto())
        // A store app can never switch on: the refusal reads as invalid_arg, like a missing row.
        // (The TV screen refuses the add too, so the row is seeded straight into the store.)
        fixture.memSourceStore.add(SourceKind.GITHUB, "https://github.com/acme/store", "com.example.two", 1L)
        runCurrent()
        val storeId = fixture.sourceList.value.single { it.packageName == "com.example.two" }.id
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, storeId, mapOf(RemoteWire.EXTRA_AUTO to true),
            ).error,
        )
    }

    @Test fun autoUpdateRefusedForDirectLink() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.memSourceStore.add(
            SourceKind.DIRECT_URL, "https://example.com/app.apk", "com.example.one", 1L,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        // The runner never auto-updates a direct file link, even for an installed app.
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to true),
            ).error,
        )
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_SET, id, mapOf(RemoteWire.EXTRA_AUTO to false),
            ).ok,
        )
    }

    @Test fun sourceCheckRefusesUnexpectedExtra() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(RemoteWire.METHOD_SOURCE_CHECK, null, mapOf("extra" to 1)).error,
        )
        assertTrue(
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_ADD,
                "com.example.one",
                mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).ok,
        )
        runCurrent()
        val id = fixture.sourceList.value.single().id
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            fixture.calls.call(
                RemoteWire.METHOD_SOURCE_CHECK, id, mapOf(RemoteWire.EXTRA_URL to "github.com/acme/widget"),
            ).error,
        )
        assertTrue(fixture.jobs.snapshot().isEmpty())
    }

    @Test fun launchReadingOnSurvivesGrantRestart() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val off = fixture.calls.call(RemoteWire.METHOD_LAUNCH_READING, RemoteWire.ARG_OFF)
        assertTrue(off.ok)
        assertNull(off.job)
        assertTrue(fixture.readingOff.value)
        // The first read starts the background collectors; the second sees the stored value.
        fixture.reads.aboutRows()
        runCurrent()
        val offRow = fixture.reads.aboutRows()!!.single()
        assertEquals("1", offRow[RemoteWire.aboutColumns.indexOf(RemoteWire.COL_READING_OFF)])
        val on = fixture.calls.call(RemoteWire.METHOD_LAUNCH_READING, RemoteWire.ARG_ON)
        assertTrue(on.ok)
        assertFalse(fixture.readingOff.value)
        runCurrent()
        val onRow = fixture.reads.aboutRows()!!.single()
        assertEquals("0", onRow[RemoteWire.aboutColumns.indexOf(RemoteWire.COL_READING_OFF)])
        // The Phase 1 grant rule still holds: no grant lands while a remote job runs,
        // so the restart after `on` never loses a job result.
        val gate = CompletableDeferred<JobSlot>()
        assertTrue(
            fixture.jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_REFRESH, setOf(RemoteWire.TOPIC_CHECKUP)) {
                gate.await()
            },
        )
        runCurrent()
        assertTrue(fixture.jobs.anyRunning.value)
        assertFalse(mayGrantReadLogs(0, null, remoteRunning = fixture.jobs.anyRunning.value))
        assertTrue(mayGrantReadLogs(0, null, remoteRunning = false))
        gate.complete(
            JobSlot(
                RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_REFRESH,
                running = false, code = RemoteWire.CODE_OK, startedMs = 0L,
            ),
        )
        runCurrent()
    }

    @Test fun stateRefreshAndOpsClearAllowListedPackagesAndRefuseTheRest() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        fixture.readCompileState = { io.github.devjardins.sidespeed.status.CompileState.FULL }
        fixture.reads.refreshApps()
        val provider = io.github.devjardins.sidespeed.status.CompileStatusProvider().apply {
            callingUid = { io.github.devjardins.sidespeed.status.CompileStatusProvider.SHELL_UID }
            remoteCalls = { fixture.calls }
        }
        val allowed = provider.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, "com.example.one")
        assertTrue(allowed.ok)
        assertEquals(RemoteWire.stateRefreshTopic("com.example.one"), allowed.job)
        runCurrent()
        val slot = fixture.jobs.snapshot().single { it.topic == RemoteWire.stateRefreshTopic("com.example.one") }
        assertEquals(RemoteWire.CODE_OK, slot.code)
        assertEquals(1, slot.count)
        assertEquals(
            io.github.devjardins.sidespeed.status.CompileState.FULL,
            fixture.reads.compileReading("com.example.one")?.first,
        )

        val own = provider.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, fixture.ownPackage)
        assertTrue(own.ok)
        runCurrent()

        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, null).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, "com.example.missing").error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, "com.example.one", mapOf("extra" to "1")).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, null).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, "com.example.missing").error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, "com.example.one", mapOf("extra" to true)).error,
        )
        assertEquals(
            RemoteWire.ERR_INVALID_ARG,
            provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, fixture.ownPackage).error,
        )

        for (uid in listOf(0, 10042)) {
            var calls = 0
            val blocked = io.github.devjardins.sidespeed.status.CompileStatusProvider().apply {
                callingUid = { uid }
                remoteCalls = {
                    calls++
                    fixture.calls
                }
            }
            val stateEx = assertThrows(SecurityException::class.java) {
                blocked.dispatchCall(RemoteWire.METHOD_STATE_REFRESH, "com.example.one")
            }
            val clearEx = assertThrows(SecurityException::class.java) {
                blocked.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, "com.example.one")
            }
            assertEquals("Shell only", stateEx.message)
            assertEquals("Shell only", clearEx.message)
            assertEquals(0, calls)
        }

        fixture.opRecords.value = listOf(
            io.github.devjardins.sidespeed.history.OpRecord(
                "com.example.one", 2L, io.github.devjardins.sidespeed.history.OpKind.COMPILE, "speed",
                io.github.devjardins.sidespeed.history.OpResult.OK, 10L, null, null, null, null,
            ),
            io.github.devjardins.sidespeed.history.OpRecord(
                "com.example.two", 1L, io.github.devjardins.sidespeed.history.OpKind.RESET, null,
                io.github.devjardins.sidespeed.history.OpResult.FAILED, 10L, null, null, null, null,
            ),
        )
        fixture.reads.opsRows("com.example.one")
        runCurrent()
        assertTrue(provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, "com.example.one").ok)
        assertEquals(null, provider.dispatchCall(RemoteWire.METHOD_OPS_CLEAR, "com.example.one").job)
        runCurrent()
        assertEquals(0, fixture.reads.opsRows("com.example.one")!!.size)
        assertEquals(1, fixture.reads.opsRows("com.example.two")!!.size)
    }

    @Test fun stateRefreshIsOnePendingPerPackageAndTimeoutStoresUnknown() = runTest {
        val fixture = RemoteToolsFixture(backgroundScope)
        val hang = CompletableDeferred<io.github.devjardins.sidespeed.status.CompileState>()
        // The pending read hangs on the fixture's own package on purpose. listed() hops to
        // Dispatchers.IO for every other package, and while a call is suspended there
        // runTest may skip virtual time past the read's 10s timeout, completing the job
        // and freeing the busy lock before the second call below. ownPackage skips
        // listed(), so both calls run without suspension and the busy assertion is
        // deterministic. The listed-package allow-list is covered by
        // stateRefreshAndOpsClearAllowListedPackagesAndRefuseTheRest.
        fixture.readCompileState = { pkg ->
            if (pkg == fixture.ownPackage) hang.await() else io.github.devjardins.sidespeed.status.CompileState.FULL
        }
        val first = fixture.calls.call(RemoteWire.METHOD_STATE_REFRESH, fixture.ownPackage)
        assertTrue(first.ok)
        val second = fixture.calls.call(RemoteWire.METHOD_STATE_REFRESH, fixture.ownPackage)
        assertEquals(RemoteWire.ERR_BUSY, second.error)
        val other = fixture.calls.call(RemoteWire.METHOD_STATE_REFRESH, "com.example.two")
        assertTrue(other.ok)
        runCurrent()
        assertEquals(
            io.github.devjardins.sidespeed.status.CompileState.FULL,
            fixture.reads.compileReading("com.example.two")?.first,
        )
        advanceTimeBy(io.github.devjardins.sidespeed.history.STATE_READ_TIMEOUT_MS + 1)
        runCurrent()
        assertEquals(
            io.github.devjardins.sidespeed.status.CompileState.UNKNOWN,
            fixture.reads.compileReading(fixture.ownPackage)?.first,
        )
        val timedOut = fixture.jobs.snapshot().single { it.topic == RemoteWire.stateRefreshTopic(fixture.ownPackage) }
        assertEquals(RemoteWire.COMPILE_STATE_UNKNOWN, timedOut.code)
        assertEquals(false, timedOut.running)
        hang.cancel()
    }
}
