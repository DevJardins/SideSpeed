package io.github.devjardins.sidespeed

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.launch.Pick
import io.github.devjardins.sidespeed.launch.answerShareQuestion
import androidx.lifecycle.lifecycleScope
import io.github.devjardins.sidespeed.l10n.AppLanguage
import io.github.devjardins.sidespeed.maintenance.MaintenanceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import io.github.devjardins.sidespeed.status.TvAddress
import io.github.devjardins.sidespeed.tools.UpdateCheck
import io.github.devjardins.sidespeed.tools.githubReleaseFetch
import io.github.devjardins.sidespeed.updates.pickVariant
import io.github.devjardins.sidespeed.updates.toCandidate
import io.github.devjardins.sidespeed.updates.updateFor
import io.github.devjardins.sidespeed.update.installedSignerSha256
import io.github.devjardins.sidespeed.ui.about.AboutScreen
import io.github.devjardins.sidespeed.ui.about.AboutViewModel
import io.github.devjardins.sidespeed.ui.about.LaunchShareQuestion
import io.github.devjardins.sidespeed.ui.about.LanguageScreen
import io.github.devjardins.sidespeed.l10n.languageOptions
import io.github.devjardins.sidespeed.l10n.nativeLanguageName
import io.github.devjardins.sidespeed.ui.apps.AppsScreen
import io.github.devjardins.sidespeed.ui.apps.AppsViewModel
import io.github.devjardins.sidespeed.ui.apps.AutoOptimizePane
import io.github.devjardins.sidespeed.ui.apps.UpdateBannerSlot
import io.github.devjardins.sidespeed.ui.home.BenchmarkPointer
import io.github.devjardins.sidespeed.ui.home.shouldShowBenchmarkPointer
import io.github.devjardins.sidespeed.ui.home.HomeScreen
import io.github.devjardins.sidespeed.ui.home.exitToSystemHome
import io.github.devjardins.sidespeed.ui.home.homeExitIntent
import io.github.devjardins.sidespeed.ui.nav.AppsOrigin
import io.github.devjardins.sidespeed.ui.nav.ToolCategory
import io.github.devjardins.sidespeed.ui.nav.TvRailShell
import io.github.devjardins.sidespeed.ui.nav.TvRoute
import io.github.devjardins.sidespeed.ui.nav.TvSection
import io.github.devjardins.sidespeed.ui.nav.appsBackDestination
import io.github.devjardins.sidespeed.ui.nav.backTarget
import io.github.devjardins.sidespeed.ui.nav.railVisitResets
import io.github.devjardins.sidespeed.ui.tools.AnimationsCard
import io.github.devjardins.sidespeed.tools.toolsTileStatus
import io.github.devjardins.sidespeed.ui.tools.CheckupCard
import io.github.devjardins.sidespeed.ui.tools.HealthCardSlot
import io.github.devjardins.sidespeed.ui.tools.checkupTone
import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.ui.tools.ExtrasCard
import io.github.devjardins.sidespeed.ui.tools.ExtrasScreen
import io.github.devjardins.sidespeed.ui.tools.HomeCard
import io.github.devjardins.sidespeed.ui.tools.RebootConfirmScreen
import io.github.devjardins.sidespeed.ui.tools.RebootRecoverySlot
import io.github.devjardins.sidespeed.ui.tools.SpaceCard
import io.github.devjardins.sidespeed.ui.tools.StorageScreen
import io.github.devjardins.sidespeed.storage.AndroidAppSizes
import io.github.devjardins.sidespeed.ui.tools.SourcesCard
import io.github.devjardins.sidespeed.ui.tools.SourcesScreen
import io.github.devjardins.sidespeed.ui.tools.ToolsFocusTarget
import io.github.devjardins.sidespeed.ui.tools.ToolsPlaceholder
import io.github.devjardins.sidespeed.ui.tools.ToolsScreen
import io.github.devjardins.sidespeed.ui.compile.CompileScreen
import io.github.devjardins.sidespeed.ui.compile.CompileViewModel
import io.github.devjardins.sidespeed.updates.ApkVariant
import io.github.devjardins.sidespeed.ui.setup.PairingScreen
import io.github.devjardins.sidespeed.ui.setup.SetupScreen
import io.github.devjardins.sidespeed.ui.setup.SetupViewModel
import io.github.devjardins.sidespeed.ui.setup.StrategyReadier
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.theme.SideSpeedTheme

/** Saved sub-route names for the full-focus screens above the rail sections. */
private const val SUB_COMPILE = "COMPILE"
private const val SUB_EXTRAS = "EXTRAS"
private const val SUB_SOURCES = "SOURCES"
private const val SUB_STORAGE = "STORAGE"
private const val SUB_LANGUAGE = "LANGUAGE"
private const val SUB_REBOOT_CONFIRM = "REBOOT_CONFIRM"
private const val SUB_REBOOT_PAIRING = "REBOOT_PAIRING"

class MainActivity : ComponentActivity() {
    companion object {
        /** Notification tap extra: the package whose Compile screen to open. Validated, navigation only. */
        const val EXTRA_OPEN_APP = "open_app_pkg"
    }

    private val setupVm: SetupViewModel by lazy {
        val c = (application as SideSpeedApp).container
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SetupViewModel(StrategyReadier(c.strategy), c.adb, c.prefs, c.isFireOs, c::wifiIp, c.settings, c.ownPackage, adbMutex = c.adbMutex) as T
        })[SetupViewModel::class.java]
    }

    private val appsVm: AppsViewModel by lazy {
        val c = (application as SideSpeedApp).container
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AppsViewModel(c.installedApps, c.statusChecker, maintenance = c.maintenanceStore, targets = c.compileTargets) as T
        })[AppsViewModel::class.java]
    }

    private val aboutVm: AboutViewModel by lazy {
        val c = (application as SideSpeedApp).container
        val versionName = runCatching {
            val info = if (android.os.Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(
                    packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0)
            }
            info.versionName
        }.getOrNull() ?: "0.0.0"
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AboutViewModel(
                    UpdateCheck(
                        githubReleaseFetch(),
                        c.toolsStore,
                        System::currentTimeMillis,
                        versionName,
                    ),
                    startUpdate = { tag -> c.selfUpdater.start(tag) },
                    benchmarkShares = c.benchmarkShares,
                    // Same debug hook as the Apps banner: debuggable builds act as if 9.9.9 shipped.
                    debugNewerTag = if (c.selfBuild.debuggable) "9.9.9" else null,
                ) as T
        })[AboutViewModel::class.java]
    }

    private val compileVm: CompileViewModel by lazy {
        val c = (application as SideSpeedApp).container
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CompileViewModel(
                    c.compileRunner, c.statusChecker, c.prefs,
                    store = c.maintenanceStore,
                    launches = c.launchRunner,
                    homeCompile = c.homeCompileRunner,
                    appCompile = c.appCompile,
                    recorder = c.opRecorder,
                    status = c.compileStatus, helperUp = { c.helper.ping() != null },
                    benchmarkShares = c.benchmarkShares,
                    tvModel = android.os.Build.MODEL,
                    androidApi = android.os.Build.VERSION.SDK_INT,
                    appVersion = BuildConfig.VERSION_NAME,
                    socModel = c.socModel,
                    ramGb = c.ramGb,
                    beforeCompile = c.beforeCompilePoll,
                    recordChoice = { pkg, mode ->
                        (application as SideSpeedApp).container.compileTargets.setManualOverride(pkg, mode)
                    },
                    onStateRead = { pkg, state, at ->
                        c.remoteReads.recordCompileState(pkg, state, at)
                    },
                ) as T
        })[CompileViewModel::class.java]
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // singleTask delivery: a tap while alive arrives here, then ON_RESUME consumes it.
        addOnNewIntentListener { setIntent(it) }
        // Self-compile and complete any deferred permission revokes only while SideSpeed is in the background.
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                lifecycleScope.launch {
                    val c = (application as SideSpeedApp).container
                    runCatching { c.selfCompiler.maybeCompile() }
                    runCatching { c.rebootRecoveryController.runPendingRevokesIfNeeded(allowKill = true) }
                }
            }
        })
        lifecycleScope.launch {
            val c = (application as SideSpeedApp).container
            c.startServiceIfNeeded()
            // Retry restores left pending by an interrupted sequence (no-ops when none).
            runCatching { c.launchRunner.restorePending() }
            runCatching { c.homeCompileRunner.restorePending() }
            runCatching { c.rebootRecoveryController.runPendingRevokesIfNeeded(allowKill = false) }
        }
        setContent {
            val icons = (application as SideSpeedApp).container.appIcons
            SideSpeedTheme {
                // Not saveable: after process death HelperClient has no verified port, so always re-check
                // through Setup (a fast ping when the helper is alive).
                var ready by remember { mutableStateOf(false) }
                // A notification tap names the package whose Compile screen to open.
                // Read once, then drop it so it never fires twice.
                fun consumeOpenAppExtra(): String? {
                    val extra = intent.getStringExtra(EXTRA_OPEN_APP)
                    if (extra != null) intent.removeExtra(EXTRA_OPEN_APP)
                    return extra
                }
                val pendingOpenPkg = remember { mutableStateOf(consumeOpenAppExtra()) }
                var selectedPkg by rememberSaveable { mutableStateOf<String?>(null) }
                // The rail section and the full-focus sub-screen on top of it. Sections
                // render inside TvRailShell; sub-screens render full-width with Back
                // returning to the originating section.
                var sectionName by rememberSaveable { mutableStateOf(TvSection.OVERVIEW.name) }
                var subRouteName by rememberSaveable { mutableStateOf<String?>(null) }
                var toolCategoryName by rememberSaveable { mutableStateOf(ToolCategory.CHECKUP.name) }
                // Set when the Language screen closes, so About focuses its Language row on return.
                var focusLanguageRow by rememberSaveable { mutableStateOf(false) }
                val languageRowFocus = remember { FocusRequester() }
                val railFocusers = remember { TvSection.entries.associateWith { FocusRequester() } }
                // Last Home tile opened: Home leaves composition on these screens,
                // so this survives and decides which tile takes focus on return.
                var lastHomeTile by rememberSaveable {
                    mutableStateOf(io.github.devjardins.sidespeed.ui.home.HomeTile.MY_APPS.name)
                }
                var appsFilterName by rememberSaveable {
                    mutableStateOf(io.github.devjardins.sidespeed.ui.apps.AppsFilter.ALL.name)
                }
                // Where My Apps was opened from, so its Back returns there (Check-up or Overview).
                var appsOriginName by rememberSaveable { mutableStateOf(AppsOrigin.OVERVIEW.name) }
                // Last app opened from My Apps: survives the Compile screen (where
                // My Apps leaves composition) so Back can scroll to it and refocus it.
                var lastAppsPkg by rememberSaveable { mutableStateOf<String?>(null) }
                val launchShareStore = remember {
                    (application as SideSpeedApp).container.launchShareStore
                }
                val launchNoticeShown by launchShareStore.launchNoticeShown.collectAsState(initial = true)
                var pendingEnableAfterConfirm by rememberSaveable { mutableStateOf(false) }
                // Set when a sub-screen opens from Tools so focus restores to its trigger on return.
                var toolsFocusTargetName by rememberSaveable { mutableStateOf(ToolsFocusTarget.NONE.name) }
                val rebootRecoveryFocus = remember { FocusRequester() }
                val checkupOpenFocus = remember { FocusRequester() }
                val extrasOpenFocus = remember { FocusRequester() }
                val sourcesOpenFocus = remember { FocusRequester() }
                val storageOpenFocus = remember { FocusRequester() }
                val section = TvSection.fromSaved(sectionName)
                val goSection: (TvSection) -> Unit = {
                    sectionName = it.name
                    subRouteName = null
                }
                // Back from a sub-screen: return to its originating section.
                fun applyBack(from: TvRoute) {
                    val target = from.backTarget(section)
                    if (target is TvRoute.Section) sectionName = target.section.name
                    else sectionName = TvSection.OVERVIEW.name
                    subRouteName = null
                }
                val forcedExtrasListId = remember {
                    if (BuildConfig.DEBUG) intent.getStringExtra("extras_list_id") else null
                }
                // Shown in the update banner and compared against the latest GitHub tag.
                val currentVersion = remember {
                    runCatching {
                        val info = if (android.os.Build.VERSION.SDK_INT >= 33) {
                            packageManager.getPackageInfo(
                                packageName,
                                android.content.pm.PackageManager.PackageInfoFlags.of(0),
                            )
                        } else {
                            @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0)
                        }
                        info.versionName
                    }.getOrNull() ?: "0.0.0"
                }
                var selectedMode by rememberSaveable { mutableStateOf(CompileMode.SPEED) }
                var selected by remember { mutableStateOf<AppEntry?>(null) }
                // A notification tap opens that app's Compile screen: validated, navigation only.
                OpenAppOnNotification(pendingOpenPkg, lookup = { raw ->
                    val pkg = withContext(Dispatchers.IO) {
                        openAppTarget(raw) { candidate -> appsVm.findApp(candidate) != null }
                    } ?: return@OpenAppOnNotification null
                    withContext(Dispatchers.IO) { appsVm.findApp(pkg) }
                }) { entry ->
                    selected = entry
                    selectedPkg = entry.packageName
                    lastAppsPkg = entry.packageName
                    subRouteName = SUB_COMPILE
                }
                val app = selected ?: selectedPkg?.let { p -> remember(p) { appsVm.findApp(p) } }
                // The header's address line follows the network: recomputed off the main thread on
                // every resume and whenever the default network's link properties change or drop.
                var tvAddress by remember { mutableStateOf<UiText?>(null) }
                val refreshScope = rememberCoroutineScope()
                fun refreshTvAddress() {
                    refreshScope.launch {
                        val label = withContext(Dispatchers.IO) {
                            TvAddress.label((application as SideSpeedApp).container.tvAddresses())
                        }
                        tvAddress = label
                    }
                }
                DisposableEffect(Unit) {
                    val connectivity = applicationContext.getSystemService(ConnectivityManager::class.java)
                    val callback = object : ConnectivityManager.NetworkCallback() {
                        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                            refreshTvAddress()

                        override fun onLost(network: Network) = refreshTvAddress()
                    }
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            consumeOpenAppExtra()?.let { pendingOpenPkg.value = it }
                            refreshTvAddress()
                            if (ready) {
                                refreshScope.launch {
                                    runCatching { (application as SideSpeedApp).container.rebootRecoveryController.syncTrustedBssidsIfEnabled() }
                                }
                            }
                        }
                    }
                    lifecycle.addObserver(observer)
                    var registered = false
                    runCatching {
                        connectivity?.registerDefaultNetworkCallback(callback)
                        registered = true
                    }
                    refreshTvAddress()
                    onDispose {
                        lifecycle.removeObserver(observer)
                        if (registered) runCatching { connectivity?.unregisterNetworkCallback(callback) }
                    }
                }
                when {
                    !ready -> SetupScreen(setupVm, onReady = {
                        ready = true
                        // The helper is up now: retry pending sequence restores, revokes, and trusted BSSID sync.
                        lifecycleScope.launch {
                            val c = (application as SideSpeedApp).container
                            runCatching { c.launchRunner.restorePending() }
                            runCatching { c.homeCompileRunner.restorePending() }
                            runCatching { c.rebootRecoveryController.runPendingRevokesIfNeeded(allowKill = false) }
                            runCatching { c.rebootRecoveryController.syncTrustedBssidsIfEnabled() }
                        }
                    })
                    ready && !launchNoticeShown -> {
                        val c = (application as SideSpeedApp).container
                        LaunchShareQuestion(
                            onShare = {
                                lifecycleScope.launch {
                                    runCatching { c.launchShareStore.answerShareQuestion(true) }
                                }
                            },
                            onDontShare = {
                                lifecycleScope.launch {
                                    runCatching { c.launchShareStore.answerShareQuestion(false) }
                                }
                            },
                        )
                    }
                    subRouteName == SUB_REBOOT_PAIRING && app == null -> {
                        val c = (application as SideSpeedApp).container
                        PairingScreen(
                            adb = c.adb,
                            adbMutex = c.adbMutex,
                            prefs = c.prefs,
                            wifiIp = c::wifiIp,
                            onPaired = {
                                subRouteName = SUB_REBOOT_CONFIRM
                            },
                            onCancel = { applyBack(TvRoute.RebootPairing) },
                        )
                    }
                    subRouteName == SUB_REBOOT_CONFIRM && app == null -> {
                        RebootConfirmScreen(
                            onTurnOn = {
                                subRouteName = null
                                pendingEnableAfterConfirm = true
                            },
                            onCancel = { applyBack(TvRoute.RebootConfirm) },
                        )
                    }
                    subRouteName == SUB_EXTRAS && app == null -> {
                        val c = (application as SideSpeedApp).container
                        ExtrasScreen(
                            extras = remember(c, forcedExtrasListId) { c.extras(forcedExtrasListId) },
                            index = c.extrasIndex(),
                            homeSwitcher = c.homeSwitcher,
                            onBack = { applyBack(TvRoute.Extras) },
                        )
                    }
                    subRouteName == SUB_SOURCES && app == null -> {
                        val c = (application as SideSpeedApp).container
                        SourcesScreen(
                            store = c.sourceStore,
                            actions = c.sourceActions,
                            installedApps = c.installedApps,
                            ownPackage = c.ownPackage,
                            appUpdater = c.appUpdater,
                            phoneRelay = c.phoneRelay,
                            appScope = c.appScope,
                            onBack = { applyBack(TvRoute.Sources) },
                        )
                    }
                    subRouteName == SUB_STORAGE && app == null -> {
                        val c = (application as SideSpeedApp).container
                        StorageScreen(
                            apps = { c.installedApps.listAll() },
                            ticked = c.maintenanceStore.maintained,
                            sizes = c.appSizes,
                            deviceInfo = c.deviceInfo,
                            cleanup = c.cleanup,
                            cleanScope = c.appScope,
                            sdk = android.os.Build.VERSION.SDK_INT,
                            openUsageAccess = {
                                runCatching { startActivity(AndroidAppSizes.usageAccessIntent()) }.isSuccess
                            },
                            onBack = { applyBack(TvRoute.Storage) },
                        )
                    }
                    subRouteName == SUB_LANGUAGE && app == null -> {
                        val shipped = remember { AppLanguage.shipped }
                        val chosen = remember { AppLanguage.chosen(this@MainActivity) }
                        val deviceLabel = stringResource(R.string.about_language_same_as_device)
                        val options = remember(shipped, chosen) {
                            languageOptions(shipped, chosen, ::nativeLanguageName)
                        }
                        LanguageScreen(
                            deviceLabel = deviceLabel,
                            options = options,
                            onChoose = { tag ->
                                // Close the list before choosing: the activity may recreate,
                                // and the list must not reopen after it.
                                subRouteName = null
                                focusLanguageRow = true
                                AppLanguage.choose(this@MainActivity, tag)
                            },
                            onBack = {
                                applyBack(TvRoute.Language)
                                focusLanguageRow = true
                            },
                        )
                    }
                    subRouteName == null && app == null -> TvRailShell(
                        selected = section,
                        onSelect = { chosen ->
                            // A rail tap starts a fresh visit: drop any sub-screen return
                            // target so focus lands on the section's own starting point.
                            val resets = railVisitResets(chosen)
                            resets.appsOrigin?.let { appsOriginName = it.name }
                            if (resets.clearLastAppsPkg) lastAppsPkg = null
                            if (resets.clearToolsFocusTarget) toolsFocusTargetName = ToolsFocusTarget.NONE.name
                            if (resets.clearFocusLanguageRow) focusLanguageRow = false
                            goSection(chosen)
                        },
                        railFocusers = railFocusers,
                    ) {
                        when (section) {
                            TvSection.TOOLS -> ToolsScreen(
                                checkup = {
                                    val c = (application as SideSpeedApp).container
                                    LaunchedEffect(Unit) {
                                        runCatching { c.checkup.refresh() }
                                    }
                                    val result by c.checkup.result.collectAsState()
                                    val checkedAt by c.checkup.checkedAtMs.collectAsState()
                                    val checkupBusy by c.checkup.busy.collectAsState()
                                    val fixAllBusy by c.checkup.fixAllBusy.collectAsState()
                                    val maintenanceState by c.maintenance.state.collectAsState()
                                    val cleaning by c.cleanup.running.collectAsState()
                                    CheckupCard(
                                        result = result,
                                        checkedAtMs = checkedAt,
                                        queueLength = maintenanceState.queueLength,
                                        waitingForPlayback = maintenanceState.waitingForPlayback,
                                        cleaning = cleaning,
                                        busy = checkupBusy,
                                        fixAllBusy = fixAllBusy,
                                        fix = { action -> c.checkup.tryFix(action) },
                                        fixAll = { c.checkup.tryFixAll() },
                                        onOpenMyApps = {
                                            toolsFocusTargetName = ToolsFocusTarget.CHECKUP.name
                                            appsOriginName = AppsOrigin.TOOLS_CHECKUP.name
                                            goSection(TvSection.APPS)
                                        },
                                        onOpenRebootRecovery = {
                                            toolCategoryName = ToolCategory.REBOOT_RECOVERY.name
                                            runCatching { rebootRecoveryFocus.requestFocus() }
                                        },
                                        myAppsButtonFocus = checkupOpenFocus,
                                        backFocus = railFocusers.getValue(TvSection.TOOLS),
                                    )
                                },
                                // Worker A owns space; worker C owns health + animations.
                                health = {
                                    val c = (application as SideSpeedApp).container
                                    HealthCardSlot(
                                        c.deviceInfo,
                                        { c.helper.ping() != null },
                                        rebootRecoveryStore = c.rebootRecoveryStore,
                                    )
                                },
                                rebootRecovery = {
                                    val c = (application as SideSpeedApp).container
                                    RebootRecoverySlot(
                                        controller = c.rebootRecoveryController,
                                        store = c.rebootRecoveryStore,
                                        switchFocus = rebootRecoveryFocus,
                                        pendingEnableAfterConfirm = pendingEnableAfterConfirm,
                                        onConsumePendingEnable = { pendingEnableAfterConfirm = false },
                                        onRequestPairing = {
                                            toolsFocusTargetName = ToolsFocusTarget.REBOOT_RECOVERY.name
                                            subRouteName = SUB_REBOOT_PAIRING
                                        },
                                        onRequestConfirm = {
                                            toolsFocusTargetName = ToolsFocusTarget.REBOOT_RECOVERY.name
                                            subRouteName = SUB_REBOOT_CONFIRM
                                        },
                                    )
                                },
                                space = {
                                    val c = (application as SideSpeedApp).container
                                    SpaceCard(
                                        store = c.toolsStore,
                                        deviceInfo = c.deviceInfo,
                                        cleanup = c.cleanup,
                                        setCleanupThreshold = c::setCleanupThreshold,
                                        onOpenStorage = {
                                            toolsFocusTargetName = ToolsFocusTarget.STORAGE.name
                                            subRouteName = SUB_STORAGE
                                        },
                                        openStorageFocus = storageOpenFocus,
                                    )
                                },
                                animations = {
                                    val tools = (application as SideSpeedApp).container
                                    AnimationsCard(
                                        tools.animations,
                                        tools.toolsStore,
                                    )
                                },
                                extras = {
                                    ExtrasCard(
                                        onOpen = {
                                            toolsFocusTargetName = ToolsFocusTarget.EXTRAS.name
                                            subRouteName = SUB_EXTRAS
                                        },
                                        openButtonFocus = extrasOpenFocus,
                                    )
                                },
                                home = {
                                    val c = (application as SideSpeedApp).container
                                    val homeCompilePackage by c.homeCompileRunner.measuring.collectAsState()
                                    HomeCard(c.homeSwitcher, icons, homeCompileBusy = homeCompilePackage != null)
                                },
                                sources = {
                                    SourcesCard(
                                        onOpen = {
                                            toolsFocusTargetName = ToolsFocusTarget.SOURCES.name
                                            subRouteName = SUB_SOURCES
                                        },
                                        openButtonFocus = sourcesOpenFocus,
                                    )
                                },
                                autoOptimize = {
                                    val c = (application as SideSpeedApp).container
                                    AutoOptimizePane(
                                        mode = c.maintenanceStore.mode,
                                        onMode = { chosen ->
                                            lifecycleScope.launch {
                                                c.setAutoModeAndStart(chosen)
                                            }
                                        },
                                        learnedPicks = appsVm.learnedPicks,
                                        learnedAvailable = appsVm.learnedAvailable,
                                        onLearned = { on ->
                                            lifecycleScope.launch {
                                                c.setLearnedPicksAndStart(on)
                                            }
                                        },
                                        history = c.maintenanceStore.history,
                                        compileFloor = c.maintenanceStore.compileFloor,
                                        onCompileFloor = { f ->
                                            lifecycleScope.launch {
                                                try {
                                                    c.maintenanceStore.setCompileFloor(f)
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (_: Exception) {
                                                    // The picker reads the stored floor back from its flow, so it keeps showing the truth.
                                                }
                                            }
                                        },
                                    )
                                },
                                onBack = {
                                    goSection(TvSection.OVERVIEW)
                                    toolsFocusTargetName = ToolsFocusTarget.NONE.name
                                },
                                categoryName = toolCategoryName,
                                onCategoryChange = {
                                    toolCategoryName = it
                                    toolsFocusTargetName = ToolsFocusTarget.NONE.name
                                },
                                initialFocus = ToolsFocusTarget.entries.firstOrNull { it.name == toolsFocusTargetName }
                                    ?: ToolsFocusTarget.NONE,
                                innerFocusRequesters = mapOf(
                                    ToolsFocusTarget.CHECKUP to checkupOpenFocus,
                                    ToolsFocusTarget.EXTRAS to extrasOpenFocus,
                                    ToolsFocusTarget.SOURCES to sourcesOpenFocus,
                                    ToolsFocusTarget.REBOOT_RECOVERY to rebootRecoveryFocus,
                                    ToolsFocusTarget.STORAGE to storageOpenFocus,
                                ),
                                embedded = true,
                            )
                            TvSection.SETTINGS -> AboutScreen(
                                versionName = currentVersion,
                                viewModel = aboutVm,
                                selfUpdater = (application as SideSpeedApp).container.selfUpdater,
                                busy = (application as SideSpeedApp).container.updateBusy,
                                onBack = { goSection(TvSection.OVERVIEW) },
                                onOpenLanguage = { subRouteName = SUB_LANGUAGE },
                                languageRowFocus = languageRowFocus,
                                focusLanguageRow = focusLanguageRow,
                                launchReadingOn = (application as SideSpeedApp).container.launchReadingStore.readingOff.map { !it },
                                onToggleLaunchReading = {
                                    lifecycleScope.launch {
                                        val c = (application as SideSpeedApp).container
                                        if (c.launchReadingStore.readingOff.first()) c.startLaunchReading()
                                        else c.stopLaunchReading()
                                    }
                                },
                                shareLaunchesOn = (application as SideSpeedApp).container.launchShareStore.shareLaunches,
                                onToggleShareLaunches = {
                                    lifecycleScope.launch {
                                        val c = (application as SideSpeedApp).container
                                        runCatching {
                                            c.launchShareStore.setShareLaunches(!c.launchShareStore.shareLaunches.first())
                                        }
                                    }
                                },
                                autoRevertOn = (application as SideSpeedApp).container.prefs.autoRevertNoGain,
                                onToggleAutoRevert = {
                                    lifecycleScope.launch {
                                        val c = (application as SideSpeedApp).container
                                        runCatching {
                                            c.prefs.setAutoRevertNoGain(!c.prefs.autoRevertNoGain.first())
                                        }
                                    }
                                },
                                embedded = true,
                            )
                            TvSection.APPS -> AppsScreen(
                                appsVm,
                                lastCompilesFlow = (application as SideSpeedApp).container.prefs.lastCompiles(),
                                icon = icons,
                                maintenance = (application as SideSpeedApp).container.maintenance.state,
                                autoOptimizeMode = (application as SideSpeedApp).container.maintenanceStore.mode,
                                maintained = (application as SideSpeedApp).container.maintenanceStore.maintained,
                                appUpdates = (application as SideSpeedApp).container.appUpdateCatalog,
                                sourceUpdates = (application as SideSpeedApp).container.sourceUpdates,
                                compileRecords = (application as SideSpeedApp).container.compileRecords,
                                onToggleKeep = { pkg, on ->
                                    lifecycleScope.launch {
                                        val c = (application as SideSpeedApp).container
                                        c.setKeepAndStart(pkg, on)
                                    }
                                },
                                onSelect = { a, m ->
                                    selected = a
                                    selectedPkg = a.packageName
                                    lastAppsPkg = a.packageName
                                    selectedMode = m
                                    subRouteName = SUB_COMPILE
                                },
                                // Leaving My Apps forgets the opened row, so the next visit starts on the filter.
                                // Back returns where My Apps was opened from: Check-up in Tools, else Overview.
                                onBack = {
                                    val destination = appsBackDestination(AppsOrigin.fromSaved(appsOriginName))
                                    destination.toolCategory?.let { toolCategoryName = it.name }
                                    toolsFocusTargetName = if (destination.section == TvSection.TOOLS) {
                                        ToolsFocusTarget.CHECKUP.name
                                    } else {
                                        ToolsFocusTarget.NONE.name
                                    }
                                    goSection(destination.section)
                                    lastAppsPkg = null
                                },
                                filterName = appsFilterName,
                                onFilterChange = { appsFilterName = it },
                                returnToPackage = lastAppsPkg,
                                onOpenAutoOptimize = {
                                    toolCategoryName = ToolCategory.AUTO_OPTIMIZE.name
                                    toolsFocusTargetName = ToolsFocusTarget.NONE.name
                                    goSection(TvSection.TOOLS)
                                },
                                embedded = true,
                            )
                            TvSection.OVERVIEW -> {
                                val c = (application as SideSpeedApp).container
                                val checkupResult by c.checkup.result.collectAsState()
                                HomeScreen(
                                    appsVm,
                                    maintenance = c.maintenance.state,
                                    autoOptimizeMode = c.maintenanceStore.mode,
                                    appUpdates = c.appUpdateCatalog,
                                    sourceUpdates = c.sourceUpdates,
                                    toolsStatus = toolsTileStatus(checkupResult),
                                    toolsTone = checkupTone(checkupResult),
                                    maintained = c.maintenanceStore.maintained,
                                    onVisible = {
                                        lifecycleScope.launch(Dispatchers.IO) {
                                            runCatching { c.appUpdateCheck.checkIfDue() }
                                            runCatching { c.sourceCheck.checkDue() }
                                            runCatching { c.checkup.refresh() }
                                        }
                                    },
                                    onOpenMyApps = {
                                        lastHomeTile = io.github.devjardins.sidespeed.ui.home.HomeTile.MY_APPS.name
                                        appsOriginName = AppsOrigin.OVERVIEW.name
                                        goSection(TvSection.APPS)
                                    },
                                    onOpenAutoOptimize = {
                                        lastHomeTile = io.github.devjardins.sidespeed.ui.home.HomeTile.AUTO_OPTIMIZE.name
                                        toolCategoryName = ToolCategory.AUTO_OPTIMIZE.name
                                        toolsFocusTargetName = ToolsFocusTarget.NONE.name
                                        goSection(TvSection.TOOLS)
                                    },
                                    onOpenTools = {
                                        lastHomeTile = io.github.devjardins.sidespeed.ui.home.HomeTile.TOOLS.name
                                        toolsFocusTargetName = ToolsFocusTarget.NONE.name
                                        goSection(TvSection.TOOLS)
                                    },
                                    onOpenAbout = {
                                        lastHomeTile = io.github.devjardins.sidespeed.ui.home.HomeTile.ABOUT.name
                                        goSection(TvSection.SETTINGS)
                                        focusLanguageRow = false
                                    },
                                    banner = {
                                        val container = (application as SideSpeedApp).container
                                        UpdateBannerSlot(
                                            remember(currentVersion) {
                                                UpdateCheck(
                                                    githubReleaseFetch(),
                                                    container.toolsStore,
                                                    System::currentTimeMillis,
                                                    currentVersion,
                                                )
                                            },
                                            container.toolsStore,
                                            currentVersion,
                                            container.selfUpdater,
                                            container.updateBusy,
                                        )
                                        val history by container.maintenanceStore.history.collectAsState(initial = emptyList())
                                        val launchResults by container.toolsStore.launchResults().collectAsState(initial = emptyMap())
                                        val pointerDone by container.toolsStore.benchmarkPointerDone.collectAsState(initial = true)
                                        if (shouldShowBenchmarkPointer(history, launchResults, pointerDone)) {
                                            BenchmarkPointer(
                                                onOpenMyApps = {
                                                    lastHomeTile = io.github.devjardins.sidespeed.ui.home.HomeTile.MY_APPS.name
                                                    appsOriginName = AppsOrigin.OVERVIEW.name
                                                    goSection(TvSection.APPS)
                                                    lifecycleScope.launch {
                                                        runCatching { container.toolsStore.setBenchmarkPointerDone() }
                                                    }
                                                },
                                                onDismiss = {
                                                    lifecycleScope.launch {
                                                        runCatching { container.toolsStore.setBenchmarkPointerDone() }
                                                    }
                                                },
                                            )
                                        }
                                    },
                                    tvAddress = tvAddress,
                                    selfCompile = (application as SideSpeedApp).container.prefs.selfCompile,
                                    selfVersionCode = (application as SideSpeedApp).container.selfBuild.versionCode,
                                    selfLastUpdateTime = (application as SideSpeedApp).container.selfBuild.lastUpdateTime,
                                    selfDebuggable = (application as SideSpeedApp).container.selfBuild.debuggable,
                                    versionName = currentVersion,
                                    focusedTile = io.github.devjardins.sidespeed.ui.home.homeTileFromSaved(lastHomeTile),
                                    onBack = { exitToSystemHome({ startActivity(homeExitIntent()) }, ::finishAffinity) },
                                    embedded = true,
                                )
                            }
                        }
                    }
                    app != null -> {
                        val running = compileVm.state.collectAsState().value.running
                        // Blocked while a sequence is busy: leaving would hide its progress and
                        // invite a second one (the runner restores regardless).
                        val seqBusy = compileVm.launch.collectAsState().value.busy != null ||
                            compileVm.home.collectAsState().value.busy != null
                        val pkg = app.packageName
                        val back = {
                            if (!running && !seqBusy) {
                                selected = null
                                selectedPkg = null
                                applyBack(TvRoute.Compile(pkg))
                            }
                        }
                        BackHandler { back() }
                        val container = (application as SideSpeedApp).container
                        val appUpdate by container.appUpdater.progress.collectAsState()
                        val catalog by container.appUpdateCatalog.collectAsState(initial = emptyMap())
                        val sourcedUpdates by container.sourceUpdates.collectAsState(initial = emptyMap())
                        val sourceUpdate = sourcedUpdates[app.packageName]
                        // A package with any source never uses the curated feed.
                        val available = if (sourceUpdate != null) {
                            null
                        } else {
                            updateFor(app, app.versionName, catalog[app.packageName])
                        }
                        // Reopening permits another check after a settled attempt.
                        LaunchedEffect(app.packageName) {
                            container.appUpdater.resetIfIdle(app.packageName)
                        }
                        // Signer reads go through PackageManager: off the main thread.
                        val pickedVariant by produceState<ApkVariant?>(
                            null, available?.apk, app.packageName to app.versionCode,
                        ) {
                            value = withContext(Dispatchers.IO) {
                                val variants = available?.apk.orEmpty()
                                if (variants.isEmpty()) {
                                    null
                                } else {
                                    pickVariant(
                                        variants,
                                        android.os.Build.SUPPORTED_ABIS.toList(),
                                        android.os.Build.VERSION.SDK_INT,
                                        app.versionCode,
                                        installedSignerSha256(packageManager, app.packageName),
                                    )
                                }
                            }
                        }
                        val manualModes by container.maintenanceStore.manualModes.collectAsState(initial = emptyMap())
                        val manualModesSeeded by container.maintenanceStore.manualModesSeeded.collectAsState(initial = false)
                        val learnedOn by container.maintenanceStore.learnedPicks.collectAsState(initial = true)
                        var autoPick by remember(app.packageName) { mutableStateOf<Pick?>(null) }
                        LaunchedEffect(app.packageName, learnedOn) {
                            runCatching { container.compileTargets.manualOverride(app.packageName) }
                            container.compileTargets.learnedDataChanges.collect {
                                autoPick = runCatching {
                                    container.compileTargets.auto(app.packageName, app.versionCode)
                                }.getOrNull()
                            }
                        }
                        val manualOverride = if (manualModesSeeded) manualModes[app.packageName] else null
                        val effectiveMode = manualOverride ?: autoPick?.mode ?: selectedMode
                        CompileScreen(
                            compileVm, app, effectiveMode,
                            icon = icons,
                            autoPick = autoPick,
                            manualOverride = manualOverride,
                            smartModeOn = learnedOn,
                            onModeChange = { selectedMode = it },
                            onModeOverrideChange = { choice ->
                                lifecycleScope.launch {
                                    container.setAppModeOverride(app.packageName, choice)
                                }
                            },
                            onBack = back,
                            onKeepOptimized = { MaintenanceService.start(applicationContext) },
                            onCheckHelper = { selected = null; selectedPkg = null; setupVm.checkAgain(); ready = false },
                            availableUpdate = available,
                            sourceUpdate = sourceUpdate,
                            updateCandidate = if (sourceUpdate != null) sourceUpdate.candidate else pickedVariant?.toCandidate(),
                            appUpdate = appUpdate,
                            onUpdateNow = container.appUpdater::start,
                            onCancelUpdate = container.appUpdater::reset,
                            history = container.opHistory.records,
                            onClearHistory = {
                                lifecycleScope.launch { runCatching { container.opHistory.clear(app.packageName) } }
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Validates a notification deep-link extra: a valid, installed package opens its
 * Compile screen; anything else is ignored silently. Navigation only, never an action.
 */
fun openAppTarget(extra: String?, installed: (String) -> Boolean): String? {
    val pkg = extra?.takeIf { PackageNames.isValid(it) } ?: return null
    return pkg.takeIf(installed)
}

@Composable
internal fun OpenAppOnNotification(
    pending: MutableState<String?>,
    lookup: suspend (String) -> AppEntry?,
    onOpen: (AppEntry) -> Unit,
) {
    LaunchedEffect(pending.value) {
        val raw = pending.value ?: return@LaunchedEffect
        val entry = lookup(raw)
        // Clearing the key during lookup would cancel this effect on recomposition.
        if (pending.value != raw) return@LaunchedEffect
        pending.value = null
        entry?.let(onOpen)
    }
}
