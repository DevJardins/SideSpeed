package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.resources.Res
import kotlin.math.min
import io.github.devjardins.sidespeed.companion.resources.about_licence_text
import io.github.devjardins.sidespeed.companion.resources.about_title
import io.github.devjardins.sidespeed.companion.resources.brand_sidespeed
import io.github.devjardins.sidespeed.companion.resources.common_back
import io.github.devjardins.sidespeed.companion.resources.home_add_tv
import io.github.devjardins.sidespeed.companion.resources.nav_devices
import io.github.devjardins.sidespeed.companion.resources.nav_settings
import io.github.devjardins.sidespeed.companion.store.TvStatus
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.companion.l10n.LanguageController
import io.github.devjardins.sidespeed.companion.remote.SourceListExportFile
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.update.CompanionUpdateState
import org.jetbrains.compose.resources.stringResource

enum class Page { HOME, ADD, SETTINGS, ABOUT, LANGUAGE, INSTALL, TV, TV_EXTRAS, TV_SOURCES, TV_APP, TV_STORAGE }

/**
 * Where the user is in the app. Held outside [CompanionApp] so a language switch, which rebuilds
 * the app's content, keeps the page; saveable so an Android activity recreate keeps it too.
 */
class CompanionNav(
    page: Page = Page.HOME,
    dismissedFirstRun: Boolean = false,
    focusLanguage: Boolean = false,
    tvId: String? = null,
    appPkg: String? = null,
    tvTab: TvTab = TvTab.OVERVIEW,
) {
    var page by mutableStateOf(page)
    var dismissedFirstRun by mutableStateOf(dismissedFirstRun)
    var focusLanguage by mutableStateOf(focusLanguage)
    var tvId by mutableStateOf(tvId)
    var appPkg by mutableStateOf(appPkg)
    var tvTab by mutableStateOf(tvTab)

    /** Opens the per-TV page for [id]. */
    fun openTv(id: String) {
        if (id != tvId) tvTab = TvTab.OVERVIEW
        tvId = id
        appPkg = null
        page = Page.TV
    }

    /** Opens that TV's Turn off extras page, keeping the same verified session. */
    fun openTvExtras() {
        page = Page.TV_EXTRAS
    }

    /** Opens that TV's Update sources page, keeping the same verified session. */
    fun openTvSources() {
        page = Page.TV_SOURCES
    }

    /** Opens the Storage list, keeping the same verified session. */
    fun openTvStorage() {
        page = Page.TV_STORAGE
    }

    /** Opens one app's page, keeping the same verified session. */
    fun openTvApp(pkg: String) {
        appPkg = pkg
        page = Page.TV_APP
    }

    companion object {
        val Saver: Saver<CompanionNav, Any> = listSaver(
            save = {
                listOf(it.page.name, it.dismissedFirstRun, it.focusLanguage, it.tvId, it.appPkg, it.tvTab.name)
            },
            restore = {
                CompanionNav(
                    Page.valueOf(it[0] as String),
                    it[1] as Boolean,
                    it.getOrNull(2) as? Boolean ?: false,
                    it.getOrNull(3) as? String,
                    it.getOrNull(4) as? String,
                    (it.getOrNull(5) as? String)
                        ?.let { name -> runCatching { TvTab.valueOf(name) }.getOrNull() }
                        ?: TvTab.OVERVIEW,
                )
            },
        )
    }
}

/** A [CompanionNav] that survives configuration changes and activity recreation. */
@Composable
fun rememberCompanionNav(): CompanionNav = rememberSaveable(saver = CompanionNav.Saver) { CompanionNav() }

/** The page one level up, where Back goes; Home has none, so Back there leaves the app. */
fun Page.up(): Page? = when (this) {
    Page.HOME -> null
    Page.ADD, Page.SETTINGS, Page.INSTALL, Page.TV -> Page.HOME
    Page.ABOUT, Page.LANGUAGE -> Page.SETTINGS
    Page.TV_EXTRAS, Page.TV_SOURCES, Page.TV_APP, Page.TV_STORAGE -> Page.TV
}

/**
 * Goes one page up, as the on-screen and system Back do. Coming back from Language puts focus
 * on the Language button, where the user left from.
 */
fun CompanionNav.goUp() {
    val target = page.up() ?: return
    if (page == Page.LANGUAGE) focusLanguage = true
    page = target
}

/** The screens in navigation order; a higher ordinal is "deeper", so it slides in from the right. */
private enum class Screen {
    LOADING, FIRST_RUN, HOME, ADD, SETTINGS, ABOUT, LANGUAGE, INSTALL,
    TV, TV_EXTRAS, TV_SOURCES, TV_APP, TV_STORAGE,
}

/**
 * Root of the companion UI, shared by the Android and desktop apps.
 *
 * [systemBack] lets the platform route its own Back (Android's Back button or gesture) to the
 * page above: it is called with whether there is one and what to do. Desktop has no system Back.
 */
@Composable
fun CompanionApp(
    vm: CompanionViewModel,
    desktop: Boolean,
    aboutText: UiText = UiText.Res(Res.string.about_licence_text),
    aboutVersion: String = "",
    updateState: CompanionUpdateState = CompanionUpdateState.Idle,
    onCheckUpdates: () -> Unit = {},
    updateAction: @Composable () -> Unit = {},
    systemBack: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> },
    language: LanguageController? = null,
    nav: CompanionNav = rememberCompanionNav(),
    onPickInstallFile: (tvId: String) -> Unit = {},
    onPickSourceListFile: (tvId: String) -> Unit = {},
    onSaveSourceListFile: (tvId: String, file: SourceListExportFile) -> Unit = { _, _ -> },
    dropHighlightTvId: String? = null,
    dropHintVisible: Boolean = false,
    installDrop: InstallDropHook? = null,
    onQuit: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsState()
    var page by nav::page
    val tvId = nav.tvId
    val tvCard = state.tvs.firstOrNull { it.id == tvId }
    var dismissedFirstRun by nav::dismissedFirstRun
    var focusLanguage by nav::focusLanguage
    // A TV was added from the Add screen: go Home, where its card is the confirmation.
    LaunchedEffect(state.addedAddress) {
        if (state.addedAddress != null) {
            if (page == Page.ADD) page = Page.HOME
            vm.acknowledgeAdded()
        }
    }
    // An install owns the screen while it runs; Home returns when it ends.
    val installing = state.install != null
    LaunchedEffect(installing) {
        if (installing) page = Page.INSTALL else if (page == Page.INSTALL) page = Page.HOME
    }
    val appPkg = nav.appPkg
    val inTvFlow = (page == Page.TV || page == Page.TV_EXTRAS || page == Page.TV_SOURCES || page == Page.TV_APP || page == Page.TV_STORAGE) && tvCard != null
    // One verified session for the whole TV flow: navigating TV <-> Turn off extras <-> Update sources
    // <-> app keeps it open, and it closes only when leaving the flow, removing the TV, or backgrounding.
    DisposableEffect(tvId, inTvFlow) {
        if (inTvFlow) {
            val id = tvId
            val card = tvCard
            if (id != null && card != null) vm.tvRemote.show(id, card.name)
        }
        onDispose { vm.tvRemote.hide() }
    }
    val screen = when {
        !state.loaded -> Screen.LOADING
        installing -> Screen.INSTALL
        page == Page.INSTALL -> Screen.HOME
        state.firstRun && !dismissedFirstRun -> Screen.FIRST_RUN
        (page == Page.TV || page == Page.TV_EXTRAS || page == Page.TV_SOURCES || page == Page.TV_APP || page == Page.TV_STORAGE) && tvCard == null -> Screen.HOME
        page == Page.TV_EXTRAS -> Screen.TV_EXTRAS
        page == Page.TV_SOURCES -> Screen.TV_SOURCES
        page == Page.TV_APP -> Screen.TV_APP
        page == Page.TV_STORAGE -> Screen.TV_STORAGE
        page == Page.TV -> Screen.TV
        page == Page.HOME -> Screen.HOME
        page == Page.ADD -> Screen.ADD
        page == Page.SETTINGS -> Screen.SETTINGS
        page == Page.LANGUAGE && language != null -> Screen.LANGUAGE
        page == Page.LANGUAGE -> Screen.SETTINGS
        else -> Screen.ABOUT
    }
    val up = page.up().takeIf { screen != Screen.LOADING && screen != Screen.FIRST_RUN }
    val pairingOnHome = screen == Screen.HOME && state.tvs.any {
        it.id == state.pairing?.tvId && it.attention != TvAttention.NONE
    }
    val pairingPanelVisible = screen == Screen.ADD || pairingOnHome
    DisposableEffect(vm, pairingPanelVisible) {
        vm.setPairingPanelVisible(pairingPanelVisible)
        onDispose { vm.setPairingPanelVisible(false) }
    }
    val goUp = {
        if (page == Page.ADD) vm.cancelPairing()
        nav.goUp()
    }
    // On the install screen Back cancels while that is still allowed, and is swallowed once the TV is committing.
    val installPhase = state.install?.phase
    systemBack(up != null || installing) {
        if (installing) { if (installPhase?.canCancel == true) vm.cancelInstall() } else goUp()
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    SideSpeedCompanionTheme {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Ss.background)
                .drawBehind {
                    val minDim = min(size.width, size.height)
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(Ss.ambientEmerald, Color.Transparent),
                            center = Offset(size.width * 0.22f, size.height * 0.14f),
                            radius = minDim * 0.9f,
                        ),
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(Ss.ambientCyan, Color.Transparent),
                            center = Offset(size.width * 0.84f, size.height * 0.86f),
                            radius = minDim * 0.85f,
                        ),
                    )
                },
        ) {
            val wide = maxWidth >= 600.dp
            val showSidebar = wide && screen != Screen.LOADING && screen != Screen.FIRST_RUN && screen != Screen.INSTALL
            val showPhoneBar = !wide && (page == Page.HOME || page == Page.SETTINGS) &&
                screen != Screen.LOADING && screen != Screen.FIRST_RUN && screen != Screen.INSTALL
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (showSidebar) {
                        CompanionSidebar(
                            state = state,
                            nav = nav,
                            onAddTv = { page = Page.ADD },
                            onAbout = { page = Page.ABOUT },
                        )
                        Box(Modifier.fillMaxHeight().width(1.dp).background(Ss.border))
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
            AnimatedContent(
            targetState = screen,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val forward = targetState.ordinal > initialState.ordinal
                val sign = if (rtl) -1 else 1
                val dir = (if (forward) 1 else -1) * sign
                (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { dir * it / 14 }) togetherWith
                    (fadeOut(tween(120)) + slideOutHorizontally(tween(220)) { -dir * it / 14 })
            },
            label = "screen",
        ) { target ->
            when (target) {
                Screen.LOADING -> Unit
                Screen.FIRST_RUN ->
                    FirstRunScreen(
                        state.currentNetwork, state.tailnet,
                        { vm.trustCurrentNetwork("") }, { vm.trustCurrentOverlay("") },
                        { dismissedFirstRun = true },
                    )
                Screen.HOME -> HomeScreen(
                    state, { vm.restartNow(it) }, { page = Page.ADD }, { page = Page.SETTINGS },
                    vm::removeTv, vm::acknowledgeRestart, onVisibleChange = vm::setHomeVisible,
                    onAcknowledge = vm::acknowledgeClassic,
                    onPair = vm::pairSaved,
                    onPort = vm::useTypedPort,
                    onSubmitPair = vm::submitPair,
                    onSubmitConnectPort = vm::submitConnectPort,
                    onCancelPair = vm::cancelPairing,
                    onConfirm = vm::confirmTv,
                    onInstall = onPickInstallFile,
                    onOptimize = vm::optimizeNow,
                    onReset = vm::resetApp,
                    onOpen = nav::openTv,
                    onDismissInstallNotice = vm::dismissInstallNotice,
                    dropHighlightTvId = dropHighlightTvId,
                    dropHintVisible = dropHintVisible,
                    installDrop = installDrop,
                    showBrandHeader = !showSidebar,
                    showSettingsButton = !showSidebar && !showPhoneBar,
                    showAddButton = !showSidebar,
                )
                Screen.INSTALL -> state.install?.let {
                    InstallScreen(it, vm::setInstallKeepOptimized, vm::confirmInstall, vm::cancelInstall, vm::retryInstall)
                }
                Screen.ADD -> {
                    DisposableEffect(Unit) { onDispose { vm.onDispose() } }
                    AddTvScreen(
                        state, vm::findTvsIn, vm::addTvByAddress, vm::cancelFind, vm::keepScanning,
                        onBack = goUp,
                        onClassicCheck = vm::setClassicChecked,
                        onStartPair = { vm.startPairing(it) },
                        onSubmitPair = vm::submitPair,
                        onSubmitConnectPort = vm::submitConnectPort,
                        onCancelPair = vm::cancelPairing,
                    )
                }
                Screen.SETTINGS -> SettingsScreen(
                    state, desktop, vm::updateSettings,
                    { vm.trustCurrentNetwork("") },
                    vm::renameTrustedNetwork, vm::removeTrustedNetwork, vm::removeTrustedOverlay,
                    { page = Page.ABOUT }, { nav.goUp() },
                    language = language,
                    onLanguage = { page = Page.LANGUAGE },
                    focusLanguage = focusLanguage,
                    onConsumeLanguageFocus = { focusLanguage = false },
                    onQuit = onQuit,
                )
                Screen.LANGUAGE -> {
                    val controller = language
                    // Unreachable: Settings shows the Language button only when a controller is set.
                    if (controller != null) {
                        LanguageScreen(
                            controller = controller,
                            onBack = { nav.goUp() },
                        )
                    }
                }
                Screen.TV -> {
                val id = tvId
                val card = tvCard
                if (id != null && card != null) {
                    TvPage(
                        id, card.name, vm.tvRemote,
                        onBack = goUp, onOpenExtras = nav::openTvExtras, onOpenSources = nav::openTvSources,
                        onOpenApp = nav::openTvApp, onOpenStorage = nav::openTvStorage,
                        selectedTab = nav.tvTab,
                        onTabChange = { nav.tvTab = it },
                    )
                }
            }
            Screen.TV_APP -> {
                val id = tvId
                val card = tvCard
                val pkg = appPkg
                if (id != null && card != null && pkg != null) {
                    TvAppPage(id, card.name, pkg, vm.tvRemote, onBack = goUp)
                }
            }
            Screen.TV_STORAGE -> {
                val id = tvId
                val card = tvCard
                if (id != null && card != null) {
                    TvStoragePage(id, card.name, vm.tvRemote, onBack = goUp)
                }
            }
            Screen.TV_EXTRAS -> {
                val id = tvId
                val card = tvCard
                if (id != null && card != null) TvExtrasPage(id, card.name, vm.tvRemote, onBack = goUp)
            }
            Screen.TV_SOURCES -> {
                val id = tvId
                val card = tvCard
                if (id != null && card != null) {
                    TvSourcesPage(
                        id,
                        card.name,
                        vm.tvRemote,
                        onBack = goUp,
                        onInstallFromSource = vm::installFromSource,
                        onImportSourceList = onPickSourceListFile,
                        onExportSourceList = onSaveSourceListFile,
                    )
                }
            }
                Screen.ABOUT -> AboutScreen(
                        aboutText = aboutText,
                        versionName = aboutVersion,
                        update = updateState,
                        onCheckUpdates = onCheckUpdates,
                        onBack = { nav.goUp() },
                        updateAction = updateAction,
                    )
                }
                    }
                    }
                }
                if (showPhoneBar) {
                    CompanionBottomBar(
                        page = page,
                        onHome = { page = Page.HOME },
                        onSettings = { page = Page.SETTINGS },
                    )
                }
            }
        }
    }
}

/**
 * Persistent left sidebar on wide screens: brand, primary destinations, a compact saved-TV
 * quick switcher with live status dots, and bottom actions.
 */
@Composable
private fun CompanionSidebar(
    state: CompanionUiState,
    nav: CompanionNav,
    onAddTv: () -> Unit,
    onAbout: () -> Unit,
) {
    val page = nav.page
    val tvId = nav.tvId
    Column(
        Modifier.width(240.dp).fillMaxHeight().background(Ss.surface)
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SsLogoMark(32.dp)
            SsText(stringResource(Res.string.brand_sidespeed), Ss.title, Modifier.weight(1f))
        }
        SsButton(
            stringResource(Res.string.nav_devices),
            { nav.page = Page.HOME },
            selected = page == Page.HOME,
            modifier = Modifier.fillMaxWidth(),
        )
        SsButton(
            stringResource(Res.string.nav_settings),
            { nav.page = Page.SETTINGS },
            selected = page == Page.SETTINGS || page == Page.LANGUAGE,
            modifier = Modifier.fillMaxWidth(),
        )
        for (tv in state.tvs) {
            val parked = tv.status == TvStatus.CHECK_FAILED
            val dot = cardDot(tv.status, tv.checkableHere, tv.attention, parked)
            SsButton(
                tv.name,
                { nav.openTv(tv.id) },
                selected = tv.id == tvId && (page == Page.TV || page == Page.TV_EXTRAS || page == Page.TV_SOURCES || page == Page.TV_APP || page == Page.TV_STORAGE),
                style = SsButtonStyle.GHOST,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SsStatusDot(dot)
                    SsText(
                        tv.name, Ss.body, Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        SsButton(
            stringResource(Res.string.home_add_tv),
            onAddTv,
            style = SsButtonStyle.SUBTLE,
            modifier = Modifier.fillMaxWidth(),
        )
        SsButton(
            stringResource(Res.string.about_title),
            onAbout,
            selected = page == Page.ABOUT,
            style = SsButtonStyle.GHOST,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Sleek bottom navigation bar on phones for the two top-level destinations. */
@Composable
private fun CompanionBottomBar(
    page: Page,
    onHome: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Ss.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ss.border))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            val devicesLabel = stringResource(Res.string.nav_devices)
            val settingsLabel = stringResource(Res.string.nav_settings)
            val homeSelected = page == Page.HOME
            val settingsSelected = page == Page.SETTINGS
            SsButton(
                devicesLabel,
                onHome,
                selected = homeSelected,
                style = SsButtonStyle.GHOST,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    SsIcon(SsIconKind.TV, tint = if (homeSelected) Ss.accent else Ss.textSecondary, size = 20.dp)
                    SsText(
                        devicesLabel,
                        Ss.caption.copy(color = if (homeSelected) Ss.accent else Ss.textSecondary),
                    )
                }
            }
            SsButton(
                settingsLabel,
                onSettings,
                selected = settingsSelected,
                style = SsButtonStyle.GHOST,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    SsIcon(SsIconKind.SETTINGS, tint = if (settingsSelected) Ss.accent else Ss.textSecondary, size = 20.dp)
                    SsText(
                        settingsLabel,
                        Ss.caption.copy(color = if (settingsSelected) Ss.accent else Ss.textSecondary),
                    )
                }
            }
        }
    }
}

/** Screen header: an optional back chevron, the title, and optional trailing content. */
@Composable
fun Header(title: String, onBack: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) SsIconButton(onBack, stringResource(Res.string.common_back)) { SsGlyph(Glyph.BACK) }
        SsText(title, Ss.title, Modifier.weight(1f))
        trailing()
    }
}
