package io.github.devjardins.sidespeed

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import io.github.devjardins.sidespeed.adb.AdbBackend
import io.github.devjardins.sidespeed.adb.ConnectionStrategy
import io.github.devjardins.sidespeed.adb.HelperProbe
import io.github.devjardins.sidespeed.adb.LibAdbBackend
import io.github.devjardins.sidespeed.adb.ShellEvent
import io.github.devjardins.sidespeed.launch.AppLogReader
import io.github.devjardins.sidespeed.launch.CompileTargets
import io.github.devjardins.sidespeed.launch.DataStoreLaunchReadingStore
import io.github.devjardins.sidespeed.launch.DataStoreLaunchShareStore
import io.github.devjardins.sidespeed.launch.DataStoreLaunchStore
import io.github.devjardins.sidespeed.launch.DataStoreLaunchSummaryStore
import io.github.devjardins.sidespeed.launch.DataStoreRecommendationsStore
import io.github.devjardins.sidespeed.launch.LaunchPoller
import io.github.devjardins.sidespeed.launch.LaunchReadingStore
import io.github.devjardins.sidespeed.launch.LaunchShareStore
import io.github.devjardins.sidespeed.launch.LaunchStore
import io.github.devjardins.sidespeed.launch.LaunchSummaryClient
import io.github.devjardins.sidespeed.launch.LaunchSummaryStore
import io.github.devjardins.sidespeed.launch.LaunchUploader
import io.github.devjardins.sidespeed.launch.OnScreenTracker
import io.github.devjardins.sidespeed.launch.RecommendationsClient
import io.github.devjardins.sidespeed.launch.RecommendationsStore
import io.github.devjardins.sidespeed.launch.mayGrantReadLogs
import io.github.devjardins.sidespeed.launch.summaryHttpGet
import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.launch.runLaunchLogcat
import kotlin.coroutines.cancellation.CancellationException
import io.github.devjardins.sidespeed.data.DataStorePrefs
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.helper.InstallOutcome
import io.github.devjardins.sidespeed.helper.HelperClient
import io.github.devjardins.sidespeed.helper.HelperPaths
import java.io.File
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppIcons
import io.github.devjardins.sidespeed.apps.InstalledApps
import io.github.devjardins.sidespeed.apps.packageChanges
import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.tools.readBenchmarkConditions
import io.github.devjardins.sidespeed.tools.readRamGb
import io.github.devjardins.sidespeed.tools.readSocModel
import io.github.devjardins.sidespeed.tools.AndroidDeviceInfo
import io.github.devjardins.sidespeed.tools.AndroidExtrasQueries
import io.github.devjardins.sidespeed.tools.AndroidRecoveryJobScheduler
import io.github.devjardins.sidespeed.tools.AndroidRecoveryPermissions
import io.github.devjardins.sidespeed.tools.Extras
import io.github.devjardins.sidespeed.tools.RebootRecoveryController
import io.github.devjardins.sidespeed.tools.loadExtrasIndex
import io.github.devjardins.sidespeed.tools.loadExtrasList
import io.github.devjardins.sidespeed.tools.Animations
import io.github.devjardins.sidespeed.tools.Cleanup
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
import io.github.devjardins.sidespeed.tools.DataStoreToolsStore
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.DeviceMatch
import io.github.devjardins.sidespeed.tools.HomeCompileRunner
import io.github.devjardins.sidespeed.tools.LaunchRunner
import io.github.devjardins.sidespeed.maintenance.JobPhase
import io.github.devjardins.sidespeed.update.FallbackInstallOutcome
import io.github.devjardins.sidespeed.update.FallbackInstaller
import io.github.devjardins.sidespeed.tools.ToolResult
import io.github.devjardins.sidespeed.tools.ToolsCommands
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.update.SelfUpdater
import io.github.devjardins.sidespeed.update.UpdateDownload
import io.github.devjardins.sidespeed.update.installedSignerSha256
import io.github.devjardins.sidespeed.update.readApkFacts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import io.github.devjardins.sidespeed.ui.setup.SettingsReader
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.CompileRunner
import io.github.devjardins.sidespeed.compile.resetAfterNoGain
import io.github.devjardins.sidespeed.compile.resetApp
import io.github.devjardins.sidespeed.status.DexoptParser
import io.github.devjardins.sidespeed.status.StatusChecker
import io.github.devjardins.sidespeed.compile.AppCompile
import io.github.devjardins.sidespeed.maintenance.AndroidBssidReader
import io.github.devjardins.sidespeed.maintenance.AndroidPlaybackProbe
import io.github.devjardins.sidespeed.maintenance.AndroidSecureSettingsWriter
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.DataStoreMaintenanceStore
import io.github.devjardins.sidespeed.maintenance.DataStoreRebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.MaintenanceEngine
import io.github.devjardins.sidespeed.maintenance.MaintenanceService
import io.github.devjardins.sidespeed.maintenance.isServiceNeeded
import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import io.github.devjardins.sidespeed.maintenance.PlaybackProbe
import io.github.devjardins.sidespeed.maintenance.RebootRecovery
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.maintenance.RemoteCompileJob
import io.github.devjardins.sidespeed.maintenance.maintainedApps
import io.github.devjardins.sidespeed.maintenance.notAppliedPackages
import io.github.devjardins.sidespeed.remote.RemoteCalls
import io.github.devjardins.sidespeed.remote.RemoteJobs
import io.github.devjardins.sidespeed.remote.RemoteReads
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.Snapshot
import io.github.devjardins.sidespeed.tools.lostOptimization
import io.github.devjardins.sidespeed.updates.myAppsUpdatesCount
import io.github.devjardins.sidespeed.maintenance.SelfCompiler
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.DataStoreCompileStatusStore
import io.github.devjardins.sidespeed.ui.text.stringLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import io.github.devjardins.sidespeed.status.TvAddress
import io.github.devjardins.sidespeed.updates.AppUpdateCheck
import io.github.devjardins.sidespeed.updates.AppUpdateStore
import io.github.devjardins.sidespeed.updates.AppUpdater
import io.github.devjardins.sidespeed.updates.DataStoreAppUpdateStore
import io.github.devjardins.sidespeed.updates.UpdateEntry
import io.github.devjardins.sidespeed.updates.httpAppUpdateFetch
import io.github.devjardins.sidespeed.updates.parseAppUpdates
import io.github.devjardins.sidespeed.net.LanCandidate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import io.github.devjardins.sidespeed.net.pickLanIpv4
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/** SideSpeed's own install identity, read once from the PackageManager. */
data class SelfBuild(val versionCode: Long, val lastUpdateTime: Long, val debuggable: Boolean, val versionName: String)

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val ownPackage: String = appContext.packageName

    /** SideSpeed's started activities; registered by [SideSpeedApp]. */
    val onScreen = OnScreenTracker()

    val adb: AdbBackend = LibAdbBackend(appContext, appContext.filesDir)

    /** Serializes all libadb operations (connect, pair, daily refresh) since AbsAdbConnectionManager is not thread-safe. */
    val adbMutex: Mutex = Mutex()

    /** The single shared helper client: the helper writes one ack file, so two clients could fail each other's nonce check. */
    val helper: HelperClient = HelperPaths.of(ownPackage).let { paths ->
        HelperClient(portFile = File(paths.portFile), ackDir = File(paths.ackDir))
    }

    val prefs: Prefs = DataStorePrefs(appContext)

    val installedApps = InstalledApps(appContext)

    val appIcons = AppIcons(appContext)

    val settings: SettingsReader = SettingsReader.of(appContext.contentResolver)

    /** Only use after Setup reports the helper ready. */
    val compileRunner: CompileRunner by lazy { CompileRunner(helper) }

    val toolsStore: ToolsStore by lazy { DataStoreToolsStore(appContext) }
    val benchmarkShares by lazy { BenchmarkShareRepository(toolsStore) }

    /** Only use after Setup reports the helper ready. */
    val toolsCommands: ToolsCommands by lazy { ToolsCommands(helper) { helper.ping() != null } }

    /** Free-up-space actions; automatic cleanup runs from [MaintenanceService]. */
    val playbackProbe: PlaybackProbe by lazy { AndroidPlaybackProbe(appContext) }
    val cleanup: Cleanup by lazy { Cleanup(toolsCommands, deviceInfo, toolsStore, playing = playbackProbe::isPlaying) }

    val animations: Animations by lazy { Animations(toolsCommands, toolsStore, isFireOs = isFireOs) }

    suspend fun startServiceIfNeeded() {
        val measuring = launchRunner.measuring.value != null ||
            homeCompileRunner.measuring.value != null || remoteJobs.anyRunning.value
        if (isServiceNeeded(maintenanceStore, toolsStore, measuring = measuring)) {
            MaintenanceService.start(appContext)
        }
    }

    suspend fun setCleanupThreshold(threshold: CleanupThreshold) {
        toolsStore.setCleanupThreshold(threshold)
        startServiceIfNeeded()
    }

    /** Ticks or unticks one keep box, then starts the service like the TV's My Apps row. */
    suspend fun setKeepAndStart(pkg: String, on: Boolean) {
        maintenanceStore.setMaintained(pkg, on)
        startServiceIfNeeded()
    }

    /** Sets the Auto-optimize mode, then starts the service like the TV's Auto-optimize screen. */
    suspend fun setAutoModeAndStart(mode: AutoOptimizeMode) {
        maintenanceStore.setMode(mode)
        startServiceIfNeeded()
    }

    /** Turns learned compile picks on or off, then starts the service like the TV's Auto-optimize switch. */
    suspend fun setLearnedPicksAndStart(on: Boolean) {
        maintenanceStore.setLearnedPicks(on)
        startServiceIfNeeded()
    }

    /** Sets or clears one app's manual compile-mode override (`null` = Auto), then starts the service if needed. */
    suspend fun setAppModeOverride(pkg: String, mode: CompileMode?) {
        compileTargets.setManualOverride(pkg, mode)
        startServiceIfNeeded()
    }

    /** True when any listed app has learned data, using each app's installed version. */
    suspend fun hasLearnedData(): Boolean = withContext(Dispatchers.IO) {
        installedApps.list().any { app ->
            compileTargets.hasLearned(app.packageName, app.versionCode)
        }
    }

    /** Turns the daily launch-time sharing on or off, like the TV's About switch. */
    suspend fun setShareLaunches(on: Boolean) {
        launchShareStore.setShareLaunches(on)
    }

    /** The compile pipeline the Compile screen and remote runs share. */
    val appCompile: AppCompile by lazy {
        AppCompile(
            runner = compileRunner,
            prefs = prefs,
            store = maintenanceStore,
            status = compileStatus,
            helperUp = { helper.ping() != null },
            beforeCompile = beforeCompilePoll,
            recordChoice = { pkg, mode -> compileTargets.setManualOverride(pkg, mode) },
            recorder = opRecorder,
        )
    }

    /** Per-app History of compiles and resets, kept only on this TV. */
    val opHistory: io.github.devjardins.sidespeed.history.OpHistoryStore by lazy {
        io.github.devjardins.sidespeed.history.DataStoreOpHistory(appContext)
    }

    /**
     * The same history flow for every My Apps composition. A new flow on each recomposition
     * would make the list collect again.
     */
    val compileRecords: kotlinx.coroutines.flow.Flow<List<io.github.devjardins.sidespeed.history.OpRecord>> by lazy {
        opHistory.records
    }

    /** Records compiles and resets: states re-read from Android, free space before and after. */
    val opRecorder: io.github.devjardins.sidespeed.history.OpRecorder by lazy {
        io.github.devjardins.sidespeed.history.OpRecorder(
            store = opHistory,
            readState = { pkg -> statusChecker.state(pkg) },
            freeBytes = { deviceInfo.storage().freeBytes },
            scope = appScope,
        )
    }

    /** The device check-up: one snapshot gather plus one-press fixes over existing actions. */
    val checkup: CheckupSource by lazy {
        CheckupSource(
            gather = { gatherCheckupSnapshot() },
            clean = { cleanup.tryCleanNow() },
            optimizeNow = { maintenance.requestOptimizeNow() },
            retry = { maintenance.retry(it) },
            gaveUpPackages = { maintenance.state.value.gaveUp },
            restore = {
                launchRunner.restorePending()
                homeCompileRunner.restorePending()
            },
            helperUp = { helper.ping() != null },
        )
    }

    private suspend fun gatherCheckupSnapshot(): Snapshot {
        val mode = maintenanceStore.mode.first()
        val apps = installedApps.list()
        val appsByPkg = apps.associateBy { it.packageName }
        val tickedApps = maintenanceStore.maintained.first().mapNotNull { appsByPkg[it] }
        val state = maintenance.state.value
        val measuringPkg = launchRunner.measuring.value ?: homeCompileRunner.measuring.value
        val maintained = maintainedApps(mode, tickedApps, apps, ownPackage, measuringPkg, maintenanceStore.leftAlone.first())
        val notApplied = notAppliedPackages(maintenanceStore.history.first(), appsByPkg)
        val excluded = state.phases.keys + state.gaveUp + state.lowStorage + notApplied
        val badges = if (maintained.isEmpty()) {
            emptyMap()
        } else {
            runCatching { statusChecker.badges(maintained.map { it.packageName }) }.getOrNull()
        }
        val lost = if (badges == null) {
            emptyList()
        } else {
            maintained.filter { app ->
                app.packageName !in excluded &&
                    lostOptimization(app, prefs.lastCompile(app.packageName).first(), badges[app.packageName])
            }.map { it.label }
        }
        val storage = runCatching { deviceInfo.storage() }.getOrNull()
        val restoreLabel = toolsStore.restorePending.first()?.let { pending ->
            installedApps.find(pending.pkg)?.label ?: pending.pkg
        }
        val recoveryFailed = rebootRecoveryStore.enabled.first() &&
            (rebootRecoveryStore.lastRecovery.first() is RecoveryOutcome.Failed ||
                rebootRecoveryStore.dailyRefreshFailed.first())
        return Snapshot(
            freeBytes = storage?.freeBytes,
            totalBytes = storage?.totalBytes,
            optimizationLost = lost,
            badgesReadable = badges != null,
            gaveUpApps = state.gaveUp.map { installedApps.find(it)?.label ?: it },
            restorePendingLabel = restoreLabel,
            // From this run's app list, not the shared flows: those start empty until the
            // installed list first loads, so an early Check-up would miss every update.
            updateCount = run {
                val sources = sourceStore.sources.first()
                myAppsUpdatesCount(
                    apps,
                    catalogUpdates(appUpdateStore.json.first(), sourcedPackagesOf(sources), apps),
                    io.github.devjardins.sidespeed.sources.buildSourceUpdates(
                        apps, sources, sourceStore.states.first(), Build.SUPPORTED_ABIS.toList(),
                    ),
                )
            },
            recoveryFailed = recoveryFailed,
        )
    }

    /**
     * True while the TV is busy with something an update must not interrupt: a compile, a
     * launch-time measurement, a maintenance job, or a cleanup run. Gates the banner's Update now.
     */
    val updateBusy: Flow<Boolean> by lazy {
        combine(
            compileStatus.active,
            launchRunner.measuring,
            homeCompileRunner.measuring,
            maintenance.state,
            cleanup.running,
        ) { compiling, measuring, homeMeasuring, maintenanceState, cleaning ->
            compiling || measuring != null || homeMeasuring != null ||
                maintenanceState.phases.values.any { it == JobPhase.RUNNING } ||
                cleaning
        }
    }

    /** In-app self-update: silently through the helper, or the system installer when it is down. */
    val selfUpdater: SelfUpdater by lazy {
        val fallback = FallbackInstaller(appContext)
        SelfUpdater(
            download = UpdateDownload.forSelfUpdate(),
            readApkFacts = { readApkFacts(appContext.packageManager, it) },
            installed = {
                selfBuild.versionCode to installedSignerSha256(appContext.packageManager, appContext.packageName)
            },
            helperUp = { helper.ping() != null },
            helperInstall = { helper.installSelf(it) },
            fallbackInstall = { apk ->
                when (val outcome = fallback.install(apk)) {
                    is FallbackInstallOutcome.Committed -> InstallOutcome.Started
                    is FallbackInstallOutcome.Failed -> InstallOutcome.Failed(0, outcome.message)
                }
            },
            cacheDir = appContext.cacheDir,
            busy = updateBusy,
            ownPackage = ownPackage,
        )
    }

    /** Sideloaded-app update catalog: notify-only state, refreshed at most once per 24 h. */
    val appUpdateStore: AppUpdateStore by lazy { DataStoreAppUpdateStore(appContext) }

    /** Fetches updates-v2.json with the stored ETag; failures stay silent and keep the last good copy. */
    val appUpdateCheck: AppUpdateCheck by lazy {
        AppUpdateCheck(httpAppUpdateFetch(), appUpdateStore, System::currentTimeMillis)
    }

    /**
     * Per-app update flow ("Update now" on the Compile screen): downloads the picked variant and
     * installs it through the helper, or the system installer when the helper is down.
     * New installs from a followed source never use the helper: only the system installer.
     */
    val appUpdater: AppUpdater by lazy {
        // The Compile screen's retry button says "Try again", so the fallback names that.
        val fallback = FallbackInstaller(appContext, R.string.compile_update_try_again)
        AppUpdater(
            isInstalled = { pkg ->
                runCatching {
                    val pm = appContext.packageManager
                    if (Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    }
                    true
                }.getOrDefault(false)
            },
            ownPackages = io.github.devjardins.sidespeed.helper.SideSpeedPackages.ALL,
            onInstalled = { id, pkg, signers ->
                // Pins only an unpinned source whose package is unset or the same app.
                sourceStore.update(id) {
                    if (it.pinnedSigners.isEmpty() && (it.packageName == null || it.packageName == pkg)) {
                        it.copy(packageName = pkg, pinnedSigners = signers)
                    } else it
                }
            },
            download = UpdateDownload(UpdateDownload::httpOpen),
            readApkFacts = { readApkFacts(appContext.packageManager, it) },
            installed = { pkg ->
                val pm = appContext.packageManager
                val info = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.PackageInfoFlags.of(0),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
                code to installedSignerSha256(pm, pkg)
            },
            installedVersionName = { pkg ->
                val pm = appContext.packageManager
                val info = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                info.versionName
            },
            helperUp = { helper.ping() != null },
            helperInstall = { pkg, apk -> helper.installUpdate(pkg, apk) },
            fallbackInstall = { fallback.install(it) },
            cacheDir = appContext.cacheDir,
            // Rebuild the daily job's pick from the installed apps and saved sources after downloading.
            revalidateUnattended = { request ->
                val wanted = io.github.devjardins.sidespeed.sources.unattendedStillWanted(
                    request,
                    withContext(Dispatchers.IO) { installedApps.list() },
                    sourceStore.sources.first(),
                    sourceStore.states.first(),
                    Build.SUPPORTED_ABIS.toList(),
                )
                wanted && withContext(Dispatchers.IO) {
                    sourceNotices.reserveAutoInstall(System.currentTimeMillis())
                }
            },
        )
    }

    /** Update sources the person added. Stored on the TV only. */
    val sourceStore: io.github.devjardins.sidespeed.sources.SourceStore by lazy {
        io.github.devjardins.sidespeed.sources.DataStoreSourceStore(appContext)
    }

    /** Daily source checks, straight from the TV to each source's host. */
    val sourceCheck: io.github.devjardins.sidespeed.sources.SourceCheck by lazy {
        val http = io.github.devjardins.sidespeed.sources.UrlConnectionSourceHttp()
        val resolvers = listOf(
            io.github.devjardins.sidespeed.sources.GithubResolver(http),
            io.github.devjardins.sidespeed.sources.GitlabResolver(http),
            io.github.devjardins.sidespeed.sources.ForgejoResolver(http),
            io.github.devjardins.sidespeed.sources.FdroidRepoResolver(
                http, Build.SUPPORTED_ABIS.toList(), Build.VERSION.SDK_INT, appContext.cacheDir,
            ),
            io.github.devjardins.sidespeed.sources.DirectUrlResolver(http),
        ).associateBy { it.kind }
        io.github.devjardins.sidespeed.sources.SourceCheck(resolvers, sourceStore, System::currentTimeMillis)
    }

    /** Adds, removes and changes sources; shared by the TV screen and the Companion calls. */
    val sourceActions: io.github.devjardins.sidespeed.sources.SourceActions by lazy {
        io.github.devjardins.sidespeed.sources.SourceActions(
            store = sourceStore,
            checkNow = { id, minAgeMs -> sourceCheck.checkOneNow(id, minAgeMs) },
            scope = appScope,
            eligible = { pkg ->
                runCatching { installedApps.list().any { it.packageName == pkg && it.isSideloaded } }
                    .getOrDefault(false)
            },
            installed = { pkg ->
                runCatching { appContext.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
            },
            ownPackage = ownPackage,
            clock = System::currentTimeMillis,
            installedVersionCode = { pkg ->
                runCatching {
                    val pm = appContext.packageManager
                    val info = if (Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(
                            pkg,
                            PackageManager.PackageInfoFlags.of(0),
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    }
                    if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                        @Suppress("DEPRECATION")
                        info.versionCode.toLong()
                    }
                }.getOrNull()
            },
            installedSigners = { pkg ->
                runCatching { installedSignerSha256(appContext.packageManager, pkg) }.getOrDefault(emptySet())
            },
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            // The detail view is gone with the source: nothing can confirm it any more.
            onSourceRemoved = { appUpdater.cancelForSource(it) },
        )
    }

    /** Last notified update version per package, so each version notifies once. */
    val sourceNotices by lazy {
        io.github.devjardins.sidespeed.sources.SourceNotices(
            appContext.getSharedPreferences("source_notices", Context.MODE_PRIVATE),
        )
    }

    /** Daily background run: rechecks, auto-installs auto-update sources, then notifies. */
    val sourceUpdatesRunner by lazy {
        io.github.devjardins.sidespeed.sources.SourceUpdatesRunner(
            check = { sourceCheck.checkDue() },
            apps = { withContext(Dispatchers.IO) { installedApps.list() } },
            sources = { sourceStore.sources.first() },
            states = { sourceStore.states.first() },
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            notices = sourceNotices,
            canNotify = { io.github.devjardins.sidespeed.sources.UpdateNotifier.canNotify(appContext) },
            post = { update, label ->
                io.github.devjardins.sidespeed.sources.UpdateNotifier(appContext).post(update, label)
            },
            helperUp = { helper.ping() != null },
            runUnattended = appUpdater::runUnattended,
            postResult = { kind, pkg, label, versionName ->
                io.github.devjardins.sidespeed.sources.UpdateNotifier(appContext)
                    .postResult(kind, pkg, label, versionName)
            },
        )
    }

    /** Keeps the daily source check scheduled while at least one source exists. */
    fun startSourceJobScheduling() {
        appScope.launch {
            sourceStore.sources.map { it.isNotEmpty() }.distinctUntilChanged().collect { hasSources ->
                if (hasSources) {
                    io.github.devjardins.sidespeed.maintenance.SourceCheckJob.ensureScheduled(appContext)
                } else {
                    io.github.devjardins.sidespeed.maintenance.SourceCheckJob.cancel(appContext)
                }
            }
        }
    }

    /** Lets the person send a source address to this TV from their phone. */
    val phoneRelay: io.github.devjardins.sidespeed.sources.PhoneRelay by lazy {
        io.github.devjardins.sidespeed.sources.PhoneRelay()
    }

    /**
     * Ticks on start and when any package is added, replaced or removed, so
     * the update maps below re-read the installed list after an install. A
     * replacing uninstall and its reinstall arrive as one burst: coalesce it
     * so one snapshot serves both maps, and start eagerly so the first
     * collectors never wait for a package event.
     */
    private val installedChanges: Flow<Unit> by lazy {
        appContext.packageChanges()
            .debounce(500)
            .onStart { emit(Unit) }
            .shareIn(appScope, SharingStarted.Eagerly, replay = 1)
    }

    /**
     * One installed-apps read per package burst, shared by both update maps
     * below instead of one PackageManager read each.
     */
    private val installedSnapshot: Flow<List<AppEntry>> by lazy {
        installedChanges.map {
            runCatching { installedApps.list() }.getOrDefault(emptyList())
        }
            .flowOn(Dispatchers.Default)
            .stateIn(appScope, SharingStarted.Eagerly, emptyList())
    }

    /**
     * The last good catalog, parsed for badges; empty until the first successful fetch.
     * Parsed once per new body on a background thread, filtered to installed
     * packages so the in-memory map stays small, and shared so every collector
     * (Home, My Apps, Compile) sees the same parse. A package with any source
     * never uses the curated feed: sourced packages are dropped here, so every
     * consumer gets the precedence for free. Only a changed sourced-package
     * set reparses the catalog: check-result and budget writes leave it alone.
     */
    val appUpdateCatalog: Flow<Map<String, UpdateEntry>> by lazy {
        combine(
            appUpdateStore.json,
            sourceStore.sources.map { sourcedPackagesOf(it) }
                .distinctUntilChanged(),
            installedSnapshot,
        ) { raw, sourced, apps -> catalogUpdates(raw, sourced, apps) }
            .flowOn(Dispatchers.Default)
            .stateIn(appScope, SharingStarted.Eagerly, emptyMap())
    }

    private fun sourcedPackagesOf(sources: List<io.github.devjardins.sidespeed.sources.AppSource>) =
        io.github.devjardins.sidespeed.sources.sourcedPackages(sources)

    /** Catalog updates for the installed [apps], minus the packages a source already follows. */
    private fun catalogUpdates(raw: String?, sourced: Set<String>, apps: List<AppEntry>): Map<String, UpdateEntry> {
        if (raw == null) return emptyMap()
        val parsed = parseAppUpdates(raw, apps.map { it.packageName }.toSet()) ?: emptyMap()
        return if (sourced.isEmpty()) parsed else parsed - sourced
    }

    /**
     * One source update per installed app with a newer release (or a direct
     * file link to check). Recomputed when sources, their check results, or
     * the installed packages change.
     */
    val sourceUpdates: Flow<Map<String, io.github.devjardins.sidespeed.sources.SourceUpdate>> by lazy {
        combine(sourceStore.sources, sourceStore.states, installedSnapshot) { sources, states, apps ->
            val abis = Build.SUPPORTED_ABIS.toList()
            io.github.devjardins.sidespeed.sources.buildSourceUpdates(apps, sources, states, abis)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(appScope, SharingStarted.Eagerly, emptyMap())
    }

    private val homeActionLock = Mutex()

    /** Home screen switcher: in-app PackageManager reads, helper writes. */
    val homeSwitcher: io.github.devjardins.sidespeed.tools.HomeSwitcher by lazy {
        io.github.devjardins.sidespeed.tools.HomeSwitcher(
            queries = io.github.devjardins.sidespeed.tools.AndroidHomeQueries(appContext),
            commands = toolsCommands,
            store = toolsStore,
            ownPackage = appContext.packageName,
            isFireOs = isFireOs,
            sideSpeedDisabled = {
                toolsStore.extrasDisabled.first().map { it.pkg }.toSet()
            },
            homeLock = homeActionLock,
        )
    }

    val extras: Extras by lazy { createExtras(null) }

    fun extras(forcedListId: String? = null): Extras =
        if (forcedListId == null || !BuildConfig.DEBUG) extras else createExtras(forcedListId)

    private fun createExtras(forcedListId: String?): Extras =
        Extras(
            index = extrasIndex(),
            loadEntries = { loadExtrasList(appContext, it.file) },
            queries = AndroidExtrasQueries(appContext, appContext.packageName),
            commands = toolsCommands,
            store = toolsStore,
            homeCurrent = { homeSwitcher.currentWithFallback() },
            ownPackage = appContext.packageName,
            forcedFolderId = forcedListId,
        )

    private val bundledExtrasIndex by lazy { loadExtrasIndex(appContext) }

    fun extrasIndex() = bundledExtrasIndex

    val deviceInfo: DeviceInfo by lazy { AndroidDeviceInfo(appContext) }

    /** App sizes for the Storage screen; no helper involved. */
    val appSizes: io.github.devjardins.sidespeed.storage.AppSizeSource by lazy {
        io.github.devjardins.sidespeed.storage.AndroidAppSizes(appContext)
    }
    val statusChecker: StatusChecker by lazy { StatusChecker(helper) }

    val maintenanceStore: MaintenanceStore by lazy { DataStoreMaintenanceStore(appContext) }

    val rebootRecoveryStore: RebootRecoveryStore by lazy { DataStoreRebootRecoveryStore(appContext) }

    val rebootRecovery: RebootRecovery by lazy {
        RebootRecovery(
            store = rebootRecoveryStore,
            helperUp = { helper.ping() != null },
            bssidReader = AndroidBssidReader(appContext),
            settings = settings,
            secureWriter = AndroidSecureSettingsWriter(appContext.contentResolver),
            ensureReady = { strategy.ensureReady() },
            onHelperRecovered = { maintenance.scan() },
            isFireOs = isFireOs,
        )
    }

    val rebootRecoveryController: RebootRecoveryController by lazy {
        RebootRecoveryController(
            commands = toolsCommands,
            store = rebootRecoveryStore,
            prefs = prefs,
            bssidReader = AndroidBssidReader(appContext),
            settings = settings,
            secureWriter = AndroidSecureSettingsWriter(appContext.contentResolver),
            permissions = AndroidRecoveryPermissions(appContext),
            jobs = AndroidRecoveryJobScheduler(appContext),
            isFireOs = isFireOs,
            isWifiConnected = { AndroidBssidReader.isWifiConnected(appContext) },
            probeWirelessTls = { strategy.probeWirelessTls() },
            remoteRunning = remoteJobs.anyRunning,
        )
    }

    /** Container-level scope: outlives screens and ViewModels, so launch sequences survive them. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> })

    /** Remote-control background jobs started by the Companion through `CompileStatusProvider`. */
    val remoteJobs: RemoteJobs by lazy {
        RemoteJobs(
            scope = appScope,
            onStart = {
                MaintenanceService.start(appContext)
                runCatching { RemoteCompileJob.schedule(appContext) }
            },
        )
    }

    private val remoteDevice = DeviceMatch(Build.MANUFACTURER, Build.MODEL, Build.DEVICE)

    val socModel: String? by lazy { readSocModel() }
    val ramGb: Int? by lazy { readRamGb(appContext) }

    /** Non-blocking snapshots for `CompileStatusProvider.query()` on remote topics. */
    val remoteReads: RemoteReads by lazy {
        RemoteReads(
            checkup = checkup,
            jobs = remoteJobs,
            deviceInfo = deviceInfo,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            readDeviceName = {
                runCatching {
                    Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
                }.getOrNull()
            },
            helperUp = { helper.ping() != null },
            recoveryEnabled = rebootRecoveryStore.enabled,
            lastRecovery = rebootRecoveryStore.lastRecovery,
            dailyRefreshFailed = rebootRecoveryStore.dailyRefreshFailed,
            scope = appScope,
            toolsStore = toolsStore,
            animations = animations,
            homeSwitcher = homeSwitcher,
            extras = { extras },
            extrasIndex = ::extrasIndex,
            device = remoteDevice,
            recovery = rebootRecoveryController,
            recoveryStore = rebootRecoveryStore,
            appEntries = installedApps::list,
            maintenanceStore = maintenanceStore,
            maintenanceState = maintenance.state,
            hasLearnedData = ::hasLearnedData,
            lastCompiles = prefs.lastCompiles(),
            badgeSource = statusChecker,
            launchActivityOf = installedApps::launchActivity,
            appVersionOf = installedApps::versionOf,
            readingStore = launchReadingStore,
            shareSettings = launchShareStore,
            benchmarkShares = benchmarkShares,
            tvModel = Build.MODEL,
            androidApi = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            socModel = socModel,
            ramGb = ramGb,
            compileTargets = compileTargets,
            sourceStore = sourceStore,
            isInstalled = { pkg -> installedApps.find(pkg) != null },
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            opHistory = opHistory,
            allApps = installedApps::listAll,
            appSizes = appSizes,
            storageSdk = Build.VERSION.SDK_INT,
        )
    }

    /** Remote-control action handler for `CompileStatusProvider.call()`. */
    val remoteCalls: RemoteCalls by lazy {
        RemoteCalls(
            checkup = checkup,
            jobs = remoteJobs,
            reads = remoteReads,
            cleanup = cleanup,
            animations = animations,
            homeSwitcher = homeSwitcher,
            homeCompileBusy = { homeCompileRunner.isBusy() },
            extras = { extras },
            recovery = rebootRecoveryController,
            device = remoteDevice,
            setCleanupThreshold = ::setCleanupThreshold,
            ownPackage = ownPackage,
            setKeep = ::setKeepAndStart,
            setAutoMode = ::setAutoModeAndStart,
            setLearnedPicks = ::setLearnedPicksAndStart,
            setCompileFloor = maintenanceStore::setCompileFloor,
            setAppMode = ::setAppModeOverride,
            launchRunner = launchRunner,
            homeCompileRunner = homeCompileRunner,
            appCompile = appCompile,
            appEntries = installedApps::list,
            appVersionOf = installedApps::versionOf,
            launchActivityOf = installedApps::launchActivity,
            appLabelOf = { pkg -> runCatching { installedApps.find(pkg)?.label }.getOrNull() },
            benchmarkShares = benchmarkShares,
            toolsStore = toolsStore,
            shareSettings = launchShareStore,
            setLaunchReading = { on -> if (on) startLaunchReading() else stopLaunchReading() },
            tvModel = Build.MODEL,
            androidApi = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            socModel = socModel,
            ramGb = ramGb,
            sourceActions = sourceActions,
            sourceCheck = sourceCheck,
            sourceStore = sourceStore,
            readCompileState = statusChecker::state,
            opHistory = opHistory,
        )
    }

    /** What SideSpeed is compiling right now, for the shell-only status provider. */
    val compileStatus: CompileStatus by lazy {
        CompileStatus(
            store = DataStoreCompileStatusStore(appContext),
            version = selfBuild.versionName,
            debuggable = selfBuild.debuggable,
            loadSelfOptimized = {
                try {
                    prefs.selfCompile.first()?.let {
                        it.versionCode == selfBuild.versionCode && it.lastUpdateTime == selfBuild.lastUpdateTime
                    } ?: false
                } catch (_: Exception) {
                    false
                }
            },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }),
        )
    }

    /**
     * Launch-timing sequences. Created on first use; its retry also runs from
     * app start, the maintenance loop, and helper-up. Its own compiles
     * (restore path) report to [compileStatus]; timed/measure recompiles
     * report through the Compile screen's [doCompile][io.github.devjardins.sidespeed.ui.compile.CompileViewModel].
     */
    val launchRunner: LaunchRunner by lazy {
        LaunchRunner(
            commands = toolsCommands,
            store = toolsStore,
            prefs = prefs,
            compile = compileRunner,
            scope = appScope,
            awaitEngineIdle = { pkg -> maintenance.awaitNotRunning(pkg) },
            awaitSelfIdle = { selfCompiler.awaitIdle() },
            launchActivityOf = installedApps::launchActivity,
            versionOf = installedApps::versionOf,
            keepAlive = { MaintenanceService.start(appContext) },
            status = compileStatus,
            helperUp = { helper.ping() != null },
            labelOf = { pkg -> runCatching { installedApps.find(pkg)?.label }.getOrNull() },
            onNoGain = { pkg ->
                resetAfterNoGain(
                    pkg,
                    badgeOf = { p -> DexoptParser.badge(statusChecker.check(p)) },
                    reset = { p -> resetApp(compileRunner, maintenanceStore, p, recorder = opRecorder, forgetLastCompile = prefs::clearLastCompile) },
                )
            },
            autoRevertEnabled = { prefs.autoRevertNoGain.first() },
            readFilter = { pkg ->
                try {
                    statusChecker.check(pkg).filter
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            },
            readConditions = { readBenchmarkConditions(appContext) },
        )
    }

    /** Controls SideSpeed's manifest-disabled Home placeholder activity for Try speed. */
    val homePlaceholder: io.github.devjardins.sidespeed.tools.HomePlaceholder by lazy {
        io.github.devjardins.sidespeed.tools.AndroidHomePlaceholder(appContext)
    }

    /**
     * Measured speed-compile experiment for the current Home holder, which Android 14+ keeps at
     * speed-profile. Created on first use; its retry also runs from app start, the maintenance
     * loop, and helper-up. Its restore-path recompiles report to [compileStatus].
     */
    val homeCompileRunner: HomeCompileRunner by lazy {
        HomeCompileRunner(
            commands = toolsCommands,
            home = homeSwitcher,
            placeholder = homePlaceholder,
            store = toolsStore,
            prefs = prefs,
            compile = compileRunner,
            checker = statusChecker,
            scope = appScope,
            awaitEngineIdle = { pkg -> maintenance.awaitNotRunning(pkg) },
            awaitSelfIdle = { selfCompiler.awaitIdle() },
            versionOf = installedApps::versionOf,
            keepAlive = { MaintenanceService.start(appContext) },
            status = compileStatus,
            helperUp = { helper.ping() != null },
            labelOf = { pkg -> runCatching { installedApps.find(pkg)?.label }.getOrNull() },
            homeLock = homeActionLock,
            readConditions = { readBenchmarkConditions(appContext) },
        )
    }

    /** Real launch times tagged with each app's compile filter; polled before compiles and every 15 min. */
    val launchStore: LaunchStore by lazy { DataStoreLaunchStore(appContext) }

    /** Whether the app may read launch times from the system log itself when the helper is down. */
    val launchReadingStore: LaunchReadingStore by lazy { DataStoreLaunchReadingStore(appContext) }

    /** Daily launch-time sharing state; sharing is on until the person turns it off. */
    val launchShareStore: LaunchShareStore by lazy { DataStoreLaunchShareStore(appContext) }

    /** Sends per-app launch-time summaries at most once per 24 hours. */
    val launchUploader: LaunchUploader by lazy {
        LaunchUploader(
            store = launchStore,
            settings = launchShareStore,
            client = BenchmarkClient(),
            removalId = { toolsStore.ensureBenchmarkRemovalId() },
            now = System::currentTimeMillis,
            tvModel = { Build.MODEL },
            api = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
        )
    }

    /** Pooled launch-time summary: one plain GET with nothing about this TV in it. */
    val launchSummaryStore: LaunchSummaryStore by lazy { DataStoreLaunchSummaryStore(appContext) }

    /** Downloads the pooled summary at most once per 24 hours, whether or not sharing is on. */
    val launchSummaryClient: LaunchSummaryClient by lazy {
        LaunchSummaryClient(
            store = launchSummaryStore,
            now = System::currentTimeMillis,
            tvModel = { Build.MODEL },
            get = ::summaryHttpGet,
            url = BuildConfig.LAUNCHES_SUMMARY_URL,
        )
    }

    /** Pooled compile recommendations: one plain GET with nothing about this TV in it. */
    val recommendationsStore: RecommendationsStore by lazy { DataStoreRecommendationsStore(appContext) }

    /** Downloads pooled recommendations at most once per 24 hours, whether or not sharing is on. */
    val recommendationsClient: RecommendationsClient by lazy {
        RecommendationsClient(
            store = recommendationsStore,
            now = System::currentTimeMillis,
            tvModel = { Build.MODEL },
            get = ::summaryHttpGet,
            url = BuildConfig.RECOMMENDATIONS_URL,
        )
    }

    /** Picks each app's compile setting from real launch times; the person's own choice wins. */
    val compileTargets: CompileTargets by lazy {
        CompileTargets(
            launches = launchStore,
            summary = launchSummaryStore,
            maintenance = maintenanceStore,
            lastCompiles = { prefs.lastCompiles().first().mapValues { it.value.mode } },
            recommendations = recommendationsStore,
        )
    }

    /** Checks on start and then every 6 hours; the uploader itself sends at most once per 24 hours. */
    fun startLaunchUploads() {
        appScope.launch {
            runCatching { launchUploader.maybeUpload() }
            fetchSummary()
            fetchRecommendations()
            while (true) {
                kotlinx.coroutines.delay(6 * 3_600_000L)
                runCatching { launchUploader.maybeUpload() }
                fetchSummary()
                fetchRecommendations()
            }
        }
    }

    /** Downloads the pooled summary; failures stay silent, cancellation propagates. */
    private suspend fun fetchSummary() {
        try {
            launchSummaryClient.maybeFetch()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Downloads pooled recommendations; failures stay silent, cancellation propagates. */
    private suspend fun fetchRecommendations() {
        try {
            recommendationsClient.maybeFetch()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Snapshot of [LaunchReadingStore.readingOff] for the synchronous [AppLogReader] gate. */
    private val launchReadingOffNow: StateFlow<Boolean> by lazy {
        launchReadingStore.readingOff.stateIn(appScope, SharingStarted.Eagerly, false)
    }

    private fun hasReadLogs(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_LOGS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * The app path runs only when READ_LOGS is granted and reading is on. The spike (PR #141)
     * found no log-access prompt on API 28 or 34, foreground or background, so no extra gate.
     * Synchronous for [AppLogReader]; the store snapshot refreshes in [appScope].
     */
    private fun isAppLogPermitted(): Boolean {
        if (launchReadingOffNow.value) return false
        if (!hasReadLogs()) return false
        return true
    }

    /** Reads the events log from the app process when the helper is down (never when it is up). */
    private val appLogReader: AppLogReader by lazy {
        AppLogReader(exec = ::runLaunchLogcat, permitted = ::isAppLogPermitted)
    }

    /**
     * Stops reading launch times: persists off, drops the log permission (pending when
     * the helper is down, retried by the poller), and the poller stores nothing more.
     */
    suspend fun stopLaunchReading() {
        launchReadingStore.setReadingOff(true)
        when (toolsCommands.revokeReadLogs()) {
            is ToolResult.Ok, is ToolResult.Refused -> launchReadingStore.setPendingLogRevoke(false)
            else -> launchReadingStore.setPendingLogRevoke(true)
        }
    }

    /**
     * Starts reading again after a stop. The grant is left to the poller, which asks only
     * when no SideSpeed screen shows ([mayGrantReadLogs]): granting kills the app at once.
     */
    suspend fun startLaunchReading() {
        launchReadingStore.setReadingOff(false)
        launchReadingStore.setPendingLogRevoke(false)
    }

    /** Polls real launch times; failures stay silent so compiles never block on a poll. */
    val beforeCompilePoll: suspend () -> Unit = {
        try {
            launchPoller.pollOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    val launchPoller: LaunchPoller by lazy {
        LaunchPoller(
            tools = toolsCommands,
            store = launchStore,
            dexoptDump = {
                try {
                    val lines = mutableListOf<String>()
                    var exit: Int? = null
                    helper.shell("dumpsys package dexopt").collect { event ->
                        when (event) {
                            is ShellEvent.Line -> lines += event.text
                            is ShellEvent.Exit -> exit = event.code
                        }
                    }
                    if (exit == 0) lines else null
                } catch (_: Exception) {
                    null
                }
            },
            versionOf = { pkg -> installedApps.versionOf(pkg)?.versionCode },
            now = System::currentTimeMillis,
            reading = launchReadingStore,
            appLog = appLogReader,
            canGrant = {
                mayGrantReadLogs(
                    onScreen.count,
                    launchRunner.measuring.value ?: homeCompileRunner.measuring.value,
                    remoteJobs.anyRunning.value,
                )
            },
            hasReadLogs = ::hasReadLogs,
        ).also { it.run(appScope) }
    }

    /** Keeps maintained apps compiled; created on first use, which starts its scanning. */
    val maintenance: MaintenanceEngine by lazy {
        MaintenanceEngine(
            source = installedApps,
            store = maintenanceStore,
            prefs = prefs,
            runCompile = { pkg, mode ->
                opRecorder.wrap(pkg.value, io.github.devjardins.sidespeed.history.OpKind.COMPILE, mode.arg, compileRunner.run(pkg, mode))
            },
            helperUp = { helper.ping() != null },
            badges = { statusChecker.badges(it) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }),
            ownPackage = appContext.packageName,
            strings = stringLookup(appContext),
            measuring = { launchRunner.measuring.value ?: homeCompileRunner.measuring.value },
            onHelperUp = {
                appScope.launch { launchRunner.restorePending() }
                appScope.launch { homeCompileRunner.restorePending() }
                appScope.launch { rebootRecoveryController.runPendingRevokesIfNeeded(allowKill = true) }
            },
            status = compileStatus,
            playing = playbackProbe::isPlaying,
            readFilter = { statusChecker.check(it).filter },
            freeBytes = { runCatching { deviceInfo.storage().freeBytes }.getOrNull() },
            spaceFloor = { maintenanceStore.compileFloor.first().bytes },
            beforeCompile = beforeCompilePoll,
            target = { app ->
                runCatching { compileTargets.current(app.packageName, app.versionCode).mode }
                    .getOrElse { e -> if (e is CancellationException) throw e else CompileMode.SPEED }
            },
            rescanTriggers = compileTargets.learnedDataChanges.drop(1),
        )
    }

    /** SideSpeed's own install identity; shared by [selfCompiler] and the Apps header pill. */
    val selfBuild: SelfBuild by lazy {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            appContext.packageManager.getPackageInfo(
                appContext.packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        }
        SelfBuild(
            versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            },
            lastUpdateTime = info.lastUpdateTime,
            debuggable = (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE != 0,
            versionName = info.versionName ?: "",
        )
    }

    /**
     * Compiles SideSpeed itself to speed once per install/update; call only while in the background.
     * Stays pending while a launch sequence is busy ([launchRunner] measuring non-null) and runs on
     * the next normal leave after it ends.
     */
    val selfCompiler: SelfCompiler by lazy {
        SelfCompiler(
            prefs = prefs,
            runCompile = { name, mode -> compileRunner.run(name, mode) },
            helperUp = { helper.ping() != null },
            ownPackage = appContext.packageName,
            versionCode = selfBuild.versionCode,
            lastUpdateTime = selfBuild.lastUpdateTime,
            debuggable = selfBuild.debuggable,
            status = compileStatus,
            measuring = { launchRunner.measuring.value ?: homeCompileRunner.measuring.value },
        )
    }

    val isFireOs: Boolean = Build.MANUFACTURER.equals("Amazon", ignoreCase = true) ||
        appContext.packageManager.hasSystemFeature("amazon.hardware.fire_tv")

    val strategy: ConnectionStrategy = ConnectionStrategy(
        helper = HelperProbe { helper.ping() },
        adb = adb,
        prefs = prefs,
        expectedApk = appContext.applicationInfo.sourceDir,
        isFireOs = isFireOs,
        pkg = ownPackage,
        buildFingerprint = Build.FINGERPRINT,
        adbMutex = adbMutex,
    )

    /** This TV's own showable addresses (LAN first, then Tailscale), or empty when unknown. */
    fun tvAddresses(): List<String> = try {
        val ifs = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        TvAddress.pick(
            ifs.asSequence().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }.filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }.toList(),
        )
    } catch (_: Exception) {
        emptyList()
    }

    fun wifiIp(): String? = try {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork?.let { candidate(cm, it) }
        @Suppress("DEPRECATION") // allNetworks is the only synchronous list; a callback-tracked set would add state.
        val all = cm.allNetworks.mapNotNull { candidate(cm, it) }
        pickLanIpv4(active, all)
    } catch (_: Exception) {
        null
    }

    /** Null when the network vanished between calls (no capabilities). */
    private fun candidate(cm: ConnectivityManager, network: Network): LanCandidate? {
        val caps = cm.getNetworkCapabilities(network) ?: return null
        return LanCandidate(
            isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            ipv4 = cm.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()?.hostAddress,
        )
    }
}
