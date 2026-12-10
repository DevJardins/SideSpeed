package io.github.devjardins.sidespeed.companion.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import dev.nucleusframework.composenativetray.tray.api.Tray as NativeTray
import java.awt.EventQueue
import androidx.compose.ui.window.rememberWindowState
import com.flyfishxu.kadb.mdns.KadbMdnsJvm
import com.flyfishxu.kadb.mdns.MdnsConfig
import com.flyfishxu.kadb.mdns.MdnsServiceType
import io.github.devjardins.sidespeed.companion.discovery.Discovery
import io.github.devjardins.sidespeed.companion.discovery.KadbMdnsConnectPorts
import io.github.devjardins.sidespeed.companion.discovery.KadbMdnsPairPorts
import io.github.devjardins.sidespeed.companion.discovery.MdnsSource
import io.github.devjardins.sidespeed.companion.discovery.SharedMdnsBrowser
import io.github.devjardins.sidespeed.companion.discovery.SocketAdbProbe
import io.github.devjardins.sidespeed.companion.discovery.StlsOffer
import io.github.devjardins.sidespeed.companion.discovery.SocketDatagramQuery
import io.github.devjardins.sidespeed.companion.discovery.SsdpSource
import io.github.devjardins.sidespeed.companion.discovery.SweepSource
import io.github.devjardins.sidespeed.companion.discovery.TailscalePeersSource
import io.github.devjardins.sidespeed.companion.net.TrustMatcher
import io.github.devjardins.sidespeed.companion.store.CompanionSettings
import io.github.devjardins.sidespeed.companion.store.JsonFileCompanionStore
import io.github.devjardins.sidespeed.companion.tv.DesktopDirs
import io.github.devjardins.sidespeed.companion.tv.HelperKeeper
import io.github.devjardins.sidespeed.companion.tv.KadbTvConnector
import io.github.devjardins.sidespeed.companion.tv.TvIdentity
import io.github.devjardins.sidespeed.companion.tv.kadbPairer
import io.github.devjardins.sidespeed.companion.net.OverlayTrustMatcher
import io.github.devjardins.sidespeed.companion.discovery.TailscaleStatus
import io.github.devjardins.sidespeed.companion.remote.SourceListFile
import io.github.devjardins.sidespeed.companion.upkeep.OverlayAccess
import io.github.devjardins.sidespeed.companion.upkeep.ProbeScanner
import io.github.devjardins.sidespeed.companion.upkeep.JoinPoll
import io.github.devjardins.sidespeed.companion.upkeep.Trigger
import io.github.devjardins.sidespeed.companion.upkeep.Upkeep
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.about_download
import io.github.devjardins.sidespeed.companion.resources.app_name
import io.github.devjardins.sidespeed.companion.resources.home_restart_now
import io.github.devjardins.sidespeed.companion.resources.notif_restarted
import io.github.devjardins.sidespeed.companion.resources.tray_open
import io.github.devjardins.sidespeed.companion.resources.tray_pause
import io.github.devjardins.sidespeed.companion.resources.tray_quit
import io.github.devjardins.sidespeed.companion.resources.tray_resume
import io.github.devjardins.sidespeed.companion.ui.CompanionApp
import io.github.devjardins.sidespeed.companion.ui.rememberCompanionNav
import io.github.devjardins.sidespeed.companion.ui.CompanionViewModel
import io.github.devjardins.sidespeed.companion.ui.SsButton
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.l10n.effectiveLanguageTag
import io.github.devjardins.sidespeed.companion.ui.text.layoutDirectionForTag
import io.github.devjardins.sidespeed.companion.ui.text.resolveSuspend
import io.github.devjardins.sidespeed.companion.update.CompanionUpdateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.system.exitProcess

/** Holds a lock file for the life of the process so two copies never share the store. Null if already running. */
private const val SHOW_REQUEST = "show.request"

private fun singleInstanceLock(dir: File): RandomAccessFile? {
    dir.mkdirs()
    val raf = RandomAccessFile(File(dir, "instance.lock"), "rw")
    val lock = try { raf.channel.tryLock() } catch (e: Exception) { null }
    return if (lock == null) { raf.close(); null } else raf
}

fun main() {
    // The device language, captured before anything else so choosing null can put it back.
    val systemLocale = Locale.getDefault()
    val appData = DesktopDirs.appData()
    val lock = singleInstanceLock(appData)
    if (lock == null) {
        // Already running: ask that copy to show its window, then leave.
        File(appData, SHOW_REQUEST).writeText("show")
        exitProcess(0)
    }

    // The store keeps its own subdirectory; the app-data folder itself is never re-permissioned.
    val store = JsonFileCompanionStore(File(appData, "store"))
    // The saved language applies before any window or tray text is built.
    val savedLanguage: String? = runBlocking { store.settings().language }
    if (savedLanguage != null) {
        Locale.setDefault(Locale.forLanguageTag(savedLanguage))
    }
    val fingerprints = DesktopFingerprintSource()
    val connector = KadbTvConnector(DesktopDirs.keyDir())
    val identity = TvIdentity.forKeys(DesktopDirs.keyDir())
    // kadb-mdns 2.1.4 has no public way to choose interfaces.
    // KadbMdnsJvm(MdnsConfig) opens one JmDNS per address via createDefaultJmDnsBackends:
    // every up, non-loopback, non-virtual interface, IPv4 and IPv6.
    // MdnsConfig only has serviceTypes and preferIpv4. preferIpv4 is not read when those
    // JmDNS instances are opened. The constructor that takes a backend factory is internal.
    val mdnsBrowser = SharedMdnsBrowser(open = {
        KadbMdnsJvm(MdnsConfig(serviceTypes = setOf(MdnsServiceType.TLS_CONNECT, MdnsServiceType.TLS_PAIRING)))
    })
    val ports = KadbMdnsConnectPorts(mdnsBrowser)
    val linkOffer = StlsOffer(SocketAdbProbe())
    val pairer = kadbPairer(DesktopDirs.keyDir()) { store.tvs().map { it.address }.toSet() }
    @OptIn(ExperimentalCoroutinesApi::class)
    val scanner = ProbeScanner(SocketAdbProbe(), Dispatchers.IO.limitedParallelism(Discovery.PARALLELISM))
    val tailscale = TailscaleCli()
    // Desktop only (design decision D1): the tailnet's administrators are trusted to reach the TV.
    val overlay = OverlayAccess({ tailscale.statusJson()?.let(TailscaleStatus::snapshot) }, DesktopEgressCheck())
    val upkeep = Upkeep(
        store, fingerprints, connector, HelperKeeper(), scanner, overlay,
        ports = ports, classicTls = { linkOffer.encryptedAvailable(it) },
        identity = identity,
    ) { System.currentTimeMillis() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Hints first, so the 4096-probe cap on the sweep can never push them out; the ARP table is read on IO.
    val osName = System.getProperty("os.name").orEmpty().lowercase()
    val arpReader: suspend () -> String = {
        withContext(Dispatchers.IO) {
            when {
                osName.startsWith("mac") || osName.startsWith("darwin") -> runCommand("arp", "-an")
                osName.startsWith("windows") -> runCommand("arp", "-a")
                else -> runCommand("ip", "neigh", "show")
            }
        }
    }
    val arpParser = when {
        osName.startsWith("mac") || osName.startsWith("darwin") -> NeighbourParsers::mac
        osName.startsWith("windows") -> NeighbourParsers::windows
        else -> NeighbourParsers::linux
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    val discovery = Discovery(
        listOf(
            TailscalePeersSource(tailscale::statusJson),
            ArpSource(arpReader, arpParser),
            MdnsSource(SocketDatagramQuery()),
            SsdpSource(SocketDatagramQuery()),
            SweepSource,
        ),
        SocketAdbProbe(),
        Dispatchers.IO.limitedParallelism(Discovery.PARALLELISM),
    )
    val vm = CompanionViewModel(
        store, fingerprints, upkeep, connector, discovery, scope,
        overlay = overlay, pairer = pairer, ports = ports, pairPorts = KadbMdnsPairPorts(mdnsBrowser), linkOffer = linkOffer,
        identity = identity,
        installConnector = KadbTvConnector.forInstalls(DesktopDirs.keyDir()),
    )
    val desktopUpdater = DesktopUpdater(CompanionVersion.APP_VERSION, scope = scope)
    val languageController = DesktopLanguageController(systemLocale, savedLanguage) { tag ->
        vm.updateSettings(vm.state.value.settings.copy(language = tag))
    }

    val trayBackend = trayBackendFor(osName)

    application {
        // Cancel a running install so the TV is not left with a half-written session.
        // The shutdown wait itself is bounded (SHUTDOWN_WAIT_MS), so Quit blocks ~5 s max.
        val quit: () -> Unit = {
            runBlocking { vm.cancelInstallForShutdown() }
            lock.close(); exitApplication()
        }
        val tray = rememberTrayState()
        // Linux: whether a tray host was running when the tray icon registered. The icon registers once, so
        // a host that starts later (at login it may come up after this app) only sees it after a fresh start.
        var linuxTrayRegistered by remember { mutableStateOf<Boolean?>(null) }
        var linuxTrayGeneration by remember { mutableStateOf(0) }
        if (trayBackend == TrayBackend.LINUX_NATIVE) {
            LaunchedEffect(Unit) { linuxTrayRegistered = withContext(Dispatchers.IO) { LinuxTrayHost.available() } }
        }
        val icon = remember { BitmapPainter(useResource("tray.png", ::loadImageBitmap)) }
        val windowIcon = remember { BitmapPainter(useResource("icons/app.png", ::loadImageBitmap)) }
        var windowVisible by remember { mutableStateOf(true) }
        var paused by remember { mutableStateOf(false) }
        val state by vm.state.collectAsState()
        // Every language choice bumps this, rebuilding the tray and window content below.
        val epoch by languageController.epoch.collectAsState()
        // Held outside key(epoch) so a language switch keeps the page the user is on.
        val nav = rememberCompanionNav()

        suspend fun runAndNotify(trigger: Trigger) {
            val report = upkeep.runOnce(trigger)
            if (store.settings().notifications && report.restartedNames.isNotEmpty()) {
                val title = UiText.Res(Res.string.app_name).resolveSuspend()
                report.restartedNames.forEach {
                    val body = UiText.Res(Res.string.notif_restarted, listOf(UiText.Fsi(it))).resolveSuspend()
                    when (trayBackend) {
                        TrayBackend.JAVA -> tray.sendNotification(Notification(title, body))
                        TrayBackend.LINUX_NATIVE -> withContext(Dispatchers.IO) {
                            runCommand(*notifySendArgv(title, title, body).toTypedArray())
                        }
                    }
                }
            }
            vm.refreshNow()
        }

        LaunchedEffect(Unit) { vm.onOpen() }
        // The activity poller runs only with a visible window: closing it to the tray pauses polls.
        LaunchedEffect(windowVisible) { vm.setForeground(windowVisible) }
        // Check every intervalMinutes, unless paused. Keyed on the interval, so a change restarts the wait.
        LaunchedEffect(state.settings.intervalMinutes) {
            while (true) {
                delay(state.settings.intervalMinutes * 60_000L)
                if (!paused) runAndNotify(Trigger.BACKGROUND)
            }
        }
        // Every 30 s: joining a Trusted Network or a trusted tailnet triggers a check. Nothing is read while
        // paused or before either exists, so the poll spawns no processes then.
        LaunchedEffect(Unit) {
            suspend fun currentOverlayId(): String? {
                val overlays = store.trustedOverlays()
                return if (overlays.isEmpty()) null else OverlayTrustMatcher.currentTrusted(overlay.source.snapshot(), overlays)?.id
            }
            // Seeded with the state at startup: an already-trusted tailnet is not a join on the first tick.
            val poll = JoinPoll(fingerprints.current(), currentOverlayId())
            while (true) {
                delay(30_000)
                if (paused || state.firstRun) continue
                val joined = poll.tick(fingerprints.current(), currentOverlayId()) { fp ->
                    TrustMatcher.currentTrusted(fp, store.trustedNetworks()) != null
                }
                // One run per tick at most, whichever scope was joined.
                if (joined) runAndNotify(Trigger.NETWORK_JOINED)
            }
        }
        // A second launch leaves a request file; show the window for it.
        LaunchedEffect(Unit) {
            val request = File(appData, SHOW_REQUEST)
            while (true) {
                delay(1_000)
                if (request.exists()) { request.delete(); windowVisible = true }
            }
        }
        // "Start when I log in" follows the saved setting, applied off the UI thread. A loaded "on" is
        // re-applied (it heals a moved app); a loaded "off" needs nothing. If enabling fails the setting goes back off.
        var autostartSeen by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(state.settings.startAtLogin, state.loaded) {
            if (!state.loaded) return@LaunchedEffect
            val want = state.settings.startAtLogin
            val first = autostartSeen == null
            autostartSeen = want
            if (first && !want) return@LaunchedEffect
            val ok = withContext(Dispatchers.IO) { Autostart.set(want) }
            if (!ok && want) vm.updateSettings(state.settings.copy(startAtLogin = false))
        }

        key(epoch) {
            val restartLabel = stringResource(Res.string.home_restart_now)
            val openLabel = stringResource(Res.string.tray_open)
            val pauseLabel = stringResource(if (paused) Res.string.tray_resume else Res.string.tray_pause)
            val quitLabel = stringResource(Res.string.tray_quit)
            val tooltip = stringResource(Res.string.app_name)
            when (trayBackend) {
                TrayBackend.JAVA -> Tray(
                    icon = icon,
                    tooltip = tooltip,
                    state = tray,
                    onAction = { windowVisible = true },
                    menu = {
                        Item(restartLabel, onClick = { vm.restartNow() })
                        Item(openLabel, onClick = { windowVisible = true })
                        Item(pauseLabel, onClick = { paused = !paused })
                        Separator()
                        Item(quitLabel, onClick = quit)
                    },
                )
                // Clicks arrive on the tray's D-Bus thread; each action runs on the UI thread.
                TrayBackend.LINUX_NATIVE -> if (linuxTrayRegistered != null) {
                    key(linuxTrayGeneration) {
                        NativeTray(
                            icon = icon,
                            tooltip = tooltip,
                            primaryAction = { EventQueue.invokeLater { windowVisible = true } },
                            menuContent = {
                                Item(restartLabel) { EventQueue.invokeLater { vm.restartNow() } }
                                Item(openLabel) { EventQueue.invokeLater { windowVisible = true } }
                                Item(pauseLabel) { EventQueue.invokeLater { paused = !paused } }
                                Divider()
                                Item(quitLabel) { EventQueue.invokeLater(quit) }
                            },
                        )
                    }
                }
            }
        }
        // Closing the window keeps the app in the tray, when there is a tray to come back from.
        // On Linux the tray host is asked at close time: at login it may start after this app.
        Window(
            onCloseRequest = {
                when (trayBackend) {
                    TrayBackend.JAVA -> if (isTraySupported) windowVisible = false else quit()
                    TrayBackend.LINUX_NATIVE -> scope.launch {
                        val hasTray = LinuxTrayHost.available()
                        EventQueue.invokeLater {
                            if (!hasTray) {
                                quit()
                            } else {
                                // The host started after the icon registered: start the icon again so it shows.
                                if (linuxTrayRegistered == false) {
                                    linuxTrayRegistered = true
                                    linuxTrayGeneration++
                                }
                                windowVisible = false
                            }
                        }
                    }
                }
            },
            visible = windowVisible,
            title = stringResource(Res.string.app_name),
            icon = windowIcon,
            state = rememberWindowState(size = DpSize(420.dp, 640.dp)),
            resizable = true,
        ) {
            val updateState by desktopUpdater.state.collectAsState()
            val installDrop = remember { DesktopInstallDrop { id, file -> vm.beginInstall(id, FileInstallSource(file)) } }
            // An install owns the window while it runs: no hint or highlight is left behind from before it.
            LaunchedEffect(state.install != null) { installDrop.clear() }
            key(epoch) {
                CompositionLocalProvider(
                    // Layout follows the language actually shown, so English text stays
                    // left to right when the requested language never shipped.
                    LocalLayoutDirection provides layoutDirectionForTag(effectiveLanguageTag()),
                ) {
                    CompanionApp(
                        vm,
                        desktop = true,
                        nav = nav,
                        aboutVersion = CompanionVersion.APP_VERSION,
                        updateState = updateState,
                        onCheckUpdates = desktopUpdater::checkNow,
                        updateAction = {
                            if (updateState is CompanionUpdateState.Available) {
                                SsButton(stringResource(Res.string.about_download), onClick = desktopUpdater::openDownload)
                            }
                        },
                        language = languageController,
                        onPickInstallFile = { id ->
                            DesktopInstallPicker.pickFile(window)?.let { vm.beginInstall(id, FileInstallSource(it)) }
                        },
                        onPickSourceListFile = { id ->
                            val picked = DesktopSourceListFiles.pickJson(window)
                            if (picked != null) {
                                scope.launch {
                                    if (vm.tvRemote.state.value?.tvId != id) return@launch
                                    val bytes = withContext(Dispatchers.IO) {
                                        runCatching { picked.inputStream().use(SourceListFile::read) }.getOrNull()
                                    } ?: return@launch
                                    if (bytes.size > SourceListFile.MAX_FILE_BYTES) {
                                        vm.tvRemote.sourceListFileTooBig(id)
                                    } else {
                                        vm.tvRemote.importSourceList(id, bytes)
                                    }
                                }
                            }
                        },
                        onSaveSourceListFile = { id, file ->
                            val target = DesktopSourceListFiles.saveJson(
                                window,
                                DesktopSourceListFiles.SOURCE_LIST_FILE_NAME,
                            )
                            if (target != null) {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { target.writeText(file.text) }.isSuccess
                                    }
                                    if (ok) {
                                        vm.tvRemote.sourceListSaved(id, file.saved, file.skipped)
                                    } else {
                                        vm.tvRemote.sourceListSaveFailed(id)
                                    }
                                }
                            }
                        },
                        dropHighlightTvId = installDrop.highlightTvId,
                        dropHintVisible = installDrop.hintVisible,
                        installDrop = installDrop,
                        onQuit = quit,
                    )
                }
            }
        }
    }
}
