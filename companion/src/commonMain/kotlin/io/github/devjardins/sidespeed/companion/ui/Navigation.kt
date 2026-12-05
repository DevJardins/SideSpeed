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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.resources.Res
import kotlin.math.min
import io.github.devjardins.sidespeed.companion.resources.about_licence_text
import io.github.devjardins.sidespeed.companion.resources.common_back
import io.github.devjardins.sidespeed.companion.l10n.LanguageController
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.update.CompanionUpdateState
import org.jetbrains.compose.resources.stringResource

enum class Page { HOME, ADD, SETTINGS, ABOUT, LANGUAGE, INSTALL, TV, TV_EXTRAS, TV_APP }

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
) {
    var page by mutableStateOf(page)
    var dismissedFirstRun by mutableStateOf(dismissedFirstRun)
    var focusLanguage by mutableStateOf(focusLanguage)
    var tvId by mutableStateOf(tvId)
    var appPkg by mutableStateOf(appPkg)

    /** Opens the per-TV page for [id]. */
    fun openTv(id: String) {
        tvId = id
        appPkg = null
        page = Page.TV
    }

    /** Opens that TV's Turn off extras page, keeping the same verified session. */
    fun openTvExtras() {
        page = Page.TV_EXTRAS
    }

    /** Opens one app's page, keeping the same verified session. */
    fun openTvApp(pkg: String) {
        appPkg = pkg
        page = Page.TV_APP
    }

    companion object {
        val Saver: Saver<CompanionNav, Any> = listSaver(
            save = { listOf(it.page.name, it.dismissedFirstRun, it.focusLanguage, it.tvId, it.appPkg) },
            restore = {
                CompanionNav(
                    Page.valueOf(it[0] as String),
                    it[1] as Boolean,
                    it.getOrNull(2) as? Boolean ?: false,
                    it.getOrNull(3) as? String,
                    it.getOrNull(4) as? String,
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
    Page.TV_EXTRAS, Page.TV_APP -> Page.TV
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
private enum class Screen { LOADING, FIRST_RUN, HOME, ADD, SETTINGS, ABOUT, LANGUAGE, INSTALL, TV, TV_EXTRAS, TV_APP }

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
    dropHighlightTvId: String? = null,
    dropHintVisible: Boolean = false,
    installDrop: InstallDropHook? = null,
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
    val inTvFlow = (page == Page.TV || page == Page.TV_EXTRAS || page == Page.TV_APP) && tvCard != null
    // One verified session for the whole TV flow: navigating TV <-> Turn off extras <-> app keeps it
    // open, and it closes only when leaving the flow, removing the TV, or backgrounding.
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
        (page == Page.TV || page == Page.TV_EXTRAS || page == Page.TV_APP) && tvCard == null -> Screen.HOME
        page == Page.TV_EXTRAS -> Screen.TV_EXTRAS
        page == Page.TV_APP -> Screen.TV_APP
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
        Box(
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
            AnimatedContent(
            targetState = screen,
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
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
                        onBack = goUp, onOpenExtras = nav::openTvExtras, onOpenApp = nav::openTvApp,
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
            Screen.TV_EXTRAS -> {
                val id = tvId
                val card = tvCard
                if (id != null && card != null) TvExtrasPage(id, card.name, vm.tvRemote, onBack = goUp)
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
