package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.activity_reset_failed
import io.github.devjardins.sidespeed.companion.resources.brand_sidespeed
import io.github.devjardins.sidespeed.companion.resources.common_add
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.common_continue
import io.github.devjardins.sidespeed.companion.resources.common_remove
import io.github.devjardins.sidespeed.companion.resources.home_add_tv
import io.github.devjardins.sidespeed.companion.resources.home_empty_body
import io.github.devjardins.sidespeed.companion.resources.home_empty_title
import io.github.devjardins.sidespeed.companion.resources.home_drop_on_card
import io.github.devjardins.sidespeed.companion.resources.home_install_app
import io.github.devjardins.sidespeed.companion.resources.home_not_trusted
import io.github.devjardins.sidespeed.companion.resources.home_optimize_now
import io.github.devjardins.sidespeed.companion.resources.home_remove_confirm
import io.github.devjardins.sidespeed.companion.resources.home_remove_tv
import io.github.devjardins.sidespeed.companion.resources.home_restart_now
import io.github.devjardins.sidespeed.companion.resources.home_restarted
import io.github.devjardins.sidespeed.companion.resources.home_restarting
import io.github.devjardins.sidespeed.companion.resources.home_trust_banner
import io.github.devjardins.sidespeed.companion.resources.home_trust_tailnet_banner
import io.github.devjardins.sidespeed.companion.resources.home_tv_open
import io.github.devjardins.sidespeed.companion.resources.nav_devices
import io.github.devjardins.sidespeed.companion.resources.settings_title
import io.github.devjardins.sidespeed.companion.store.TvStatus
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/**
 * Lets a platform make Home accept dropped app files. Both calls are composable so the platform can remember
 * its own drop handlers. Only cards that can take an install right now are given [card], and [home] gets the
 * ids of those cards (empty while an install is running).
 */
interface InstallDropHook {
    /** The drop target for one card that can take an install now. */
    @Composable fun card(tvId: String): Modifier

    /** The drop target for the rest of Home: a file dropped outside every card lands here. */
    @Composable fun home(installableTvIds: Set<String>): Modifier
}

/** How long an install or optimize notice stays on a card. */
private const val NOTICE_MS = 8_000L

/** One equal-sized action tile in the TV card's 2-column grid under Open. */
private data class TvCardTile(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val style: SsButtonStyle? = null,
    val busy: Boolean = false,
)

/**
 * Failure notices a TV card can show: [Copy.OPTIMIZE_FAILED] from a failed optimize run,
 * [Copy.resetFailed] from a failed reset, and [Copy.NOT_TRUSTED_ERROR] when either an install
 * or an optimize run finds the TV is not on a Trusted Network. Every other notice the card shows
 * ([Copy.installed], [Copy.OPTIMIZE_STARTED], [Copy.OPTIMIZE_CAUGHT_UP], [Copy.resetDone])
 * reports success.
 */
private val ERROR_NOTICES: Set<UiText> = setOf(Copy.OPTIMIZE_FAILED, Copy.NOT_TRUSTED_ERROR)

/** The signal tone matching a TV status dot, for badges on the same card. */
private fun dotTone(dot: StatusKind): SsSignalTone = when (dot) {
    StatusKind.GOOD -> SsSignalTone.GREEN
    StatusKind.WAITING -> SsSignalTone.AMBER
    StatusKind.TRUST -> SsSignalTone.ORANGE
    StatusKind.BAD -> SsSignalTone.RED
    StatusKind.UNKNOWN -> SsSignalTone.NEUTRAL
}

/** True when [notice] is a failure, shown in the error colour; success notices stay green. */
fun noticeIsError(notice: UiText): Boolean {
    if (notice in ERROR_NOTICES) return true
    // A reset failure names the app, so every instance differs: match by string instead.
    return notice is UiText.Res && notice.id == Res.string.activity_reset_failed
}

/** The Home banner: the current Trusted Network, else a trusted tailnet Tailscale is on; null when neither. */
fun trustBanner(state: CompanionUiState): UiText? =
    state.trustedNetworkName?.let { UiText.Res(Res.string.home_trust_banner, listOf(UiText.Fsi(it))) }
        ?: state.tailnet?.takeIf { it.trusted }?.let { UiText.Res(Res.string.home_trust_tailnet_banner, listOf(UiText.Fsi(it.name))) }

@Composable
fun HomeScreen(
    state: CompanionUiState,
    onRestart: (String?) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    onRemove: (String) -> Unit = {},
    onAcknowledgeRestart: () -> Unit = {},
    onVisibleChange: (Boolean) -> Unit = {},
    onAcknowledge: (String) -> Unit = {},
    onPair: (String) -> Unit = {},
    onPort: (String, String) -> Unit = { _, _ -> },
    onSubmitPair: (String, String) -> Unit = { _, _ -> },
    onSubmitConnectPort: (String) -> Unit = {},
    onCancelPair: () -> Unit = {},
    onConfirm: (String) -> Unit = {},
    onInstall: (String) -> Unit = {},
    onOptimize: (String) -> Unit = {},
    onReset: (String, String, String) -> Unit = { _, _, _ -> },
    onOpen: (String) -> Unit = {},
    onDismissInstallNotice: (String) -> Unit = {},
    dropHighlightTvId: String? = null,
    dropHintVisible: Boolean = false,
    installDrop: InstallDropHook? = null,
    showBrandHeader: Boolean = true,
    showSettingsButton: Boolean = true,
    showAddButton: Boolean = true,
) {
    DisposableEffect(Unit) {
        onVisibleChange(true)
        onDispose { onVisibleChange(false) }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(15_000); value = System.currentTimeMillis() }
    }
    // The TV whose restart is in flight, and the finished-restart messages (shown briefly). The message
    // timeout lives in [RestartMessageHost], not in the effect below, so ending the in-flight state
    // can't cancel the clearing the way re-keying this effect did.
    var restartingId by remember { mutableStateOf<String?>(null) }
    val messageScope = rememberCoroutineScope()
    val messageHost = remember { RestartMessageHost(messageScope) }
    val messages by messageHost.messages.collectAsState()
    // The TV whose Remove is waiting for a second press, so one stray tap never deletes it.
    var confirmRemoveId by remember { mutableStateOf<String?>(null) }
    val latest by rememberUpdatedState(state)
    LaunchedEffect(restartingId) {
        val id = restartingId ?: return@LaunchedEffect
        delay(600)
        snapshotFlow { latest.busy }.first { !it }
        restartingId = null
        val outcome = latest.lastRestart?.takeIf { it.tvId == id }?.outcome
        messageHost.show(id, outcome?.takeIf { it == RestartOutcome.RESTARTED || it == RestartOutcome.NOT_CHECKED })
        onAcknowledgeRestart()
    }

    // Cards that can take a dropped file right now: none while an install is already running.
    val installableIds = if (state.install != null) emptySet()
    else state.tvs.filter { TvCardAction.INSTALL in cardActions(it) }.mapTo(mutableSetOf()) { it.id }
    val homeDrop = installDrop?.home(installableIds) ?: Modifier
    Column(Modifier.fillMaxSize().then(homeDrop).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.savedByNewerVersion) {
            SsText(
                Copy.OLDER_COPY.resolve(),
                Ss.body.copy(color = Ss.dangerText),
                Modifier.fillMaxWidth().background(Ss.dangerBg, RoundedCornerShape(12.dp)).padding(14.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showBrandHeader) {
                SsLogoMark(30.dp)
                SsText(stringResource(Res.string.brand_sidespeed), Ss.title, Modifier.weight(1f))
            } else {
                SsText(stringResource(Res.string.nav_devices), Ss.title, Modifier.weight(1f))
            }
            if (showSettingsButton) {
                SsIconButton(onSettings, stringResource(Res.string.settings_title)) { SsGlyph(Glyph.SETTINGS) }
            }
        }
        val banner = trustBanner(state)
        val bannerTone = when {
            state.trustedNetworkName != null -> SsSignalTone.GREEN
            state.tailnet?.trusted == true -> SsSignalTone.CYAN
            else -> SsSignalTone.AMBER
        }
        val bannerIcon = when (bannerTone) {
            SsSignalTone.GREEN -> SsIconKind.CHECK_CIRCLE
            SsSignalTone.CYAN -> SsIconKind.TAILNET
            else -> SsIconKind.WARNING
        }
        SsSignalCard(tone = bannerTone) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SsIcon(bannerIcon, tint = signalBadgeFg(bannerTone), size = 18.dp)
                SsText(
                    banner?.resolve() ?: stringResource(Res.string.home_not_trusted),
                    Ss.body.copy(color = signalBadgeFg(bannerTone)),
                )
            }
        }

        state.error?.let {
            SsText(it.resolve(), Ss.body.copy(color = Ss.dangerText), Modifier.fillMaxWidth().background(Ss.dangerBg, RoundedCornerShape(12.dp)).padding(14.dp))
        }

        @Composable
        fun TvCardContent(tv: TvCardState) {
            val restarting = restartingId == tv.id
            val parked = tv.status == TvStatus.CHECK_FAILED
            val cardDrop = if (installDrop != null && tv.id in installableIds) installDrop.card(tv.id) else Modifier
            val highlight = dropHighlightTvId == tv.id
            state.installNotice[tv.id]?.let { notice ->
                LaunchedEffect(notice) { delay(NOTICE_MS); onDismissInstallNotice(tv.id) }
            }
            SsReachCard(
                cardGlow(tv.reach, tv.checkableHere, tv.attention, parked),
                cardDrop
                    .then(if (highlight) Modifier.border(2.dp, Ss.accent, RoundedCornerShape(16.dp)) else Modifier),
            ) {
                val dot = cardDot(tv.status, tv.checkableHere, tv.attention, parked)
                val statusText = if (restarting) stringResource(Res.string.home_restarting)
                else if (tv.checkableHere) tv.statusLabel.resolve()
                else Copy.lastSeen(tv.statusLabel).resolve()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SsStatusDot(dot, pulsing = restarting)
                    SsText(tv.name, Ss.heading, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    SsSignalBadge(statusText, tone = dotTone(dot))
                }
                SsText(UiText.Ltr(tv.address).resolve(), Ss.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                cardCheckedLine(tv.attention, tv.checkableHere, tv.checkedAtEpochMs, now, parked)
                    ?.let { SsText(it.resolve(), Ss.caption.tabular()) }
                tv.note?.let { SsText(it.resolve(), Ss.caption.copy(color = Ss.warnText)) }
                tv.scopeNote?.let { SsText(it.resolve(), Ss.caption) }
                TvActivityBlock(tv, now, resetting = tv.id in state.resettingTvIds, onReset = onReset)
                if (tv.attention != TvAttention.NONE) {
                    AttentionBlock(
                        tv, state.pairing, onAcknowledge, onPair, onRestart, onPort,
                        onSubmitPair, onSubmitConnectPort, onCancelPair, onConfirm,
                    )
                }
                val actions = cardActions(tv)
                val optimizing = tv.id in state.optimizingTvIds
                // Open spans the full row; the rest sit in equal 2-column tiles.
                Column(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SsButton(
                        stringResource(Res.string.home_tv_open),
                        { onOpen(tv.id) },
                        primary = true,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    )
                    val secondary = buildList {
                        if (TvCardAction.INSTALL in actions) {
                            add(
                                TvCardTile(
                                    label = stringResource(Res.string.home_install_app),
                                    onClick = { onInstall(tv.id) },
                                    enabled = state.install == null,
                                ),
                            )
                        }
                        if (TvCardAction.OPTIMIZE in actions) {
                            add(
                                TvCardTile(
                                    label = stringResource(Res.string.home_optimize_now),
                                    onClick = { onOptimize(tv.id) },
                                    enabled = !optimizing,
                                    busy = optimizing,
                                ),
                            )
                        }
                        if (TvCardAction.RESTART in actions) {
                            add(
                                TvCardTile(
                                    label = stringResource(Res.string.home_restart_now),
                                    onClick = { restartingId = tv.id; onRestart(tv.id) },
                                    enabled = restartingId == null && tv.attention == TvAttention.NONE,
                                    busy = restarting,
                                ),
                            )
                        }
                        add(
                            TvCardTile(
                                label = stringResource(Res.string.home_remove_tv),
                                onClick = { confirmRemoveId = tv.id },
                                enabled = !restarting,
                                style = SsButtonStyle.DANGER,
                            ),
                        )
                    }
                    for (pair in secondary.chunked(2)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            for (tile in pair) {
                                SsButton(
                                    tile.label,
                                    tile.onClick,
                                    enabled = tile.enabled,
                                    style = tile.style,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    maxLines = 2,
                                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                    content = if (tile.busy) {
                                        {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                SsSpinner()
                                                SsText(tile.label, Ss.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    when (messages[tv.id]?.outcome) {
                        RestartOutcome.RESTARTED ->
                            SsText(stringResource(Res.string.home_restarted), Ss.body.copy(color = Ss.okText))
                        RestartOutcome.NOT_CHECKED ->
                            SsText(Copy.NOT_CHECKED_HERE.resolve(), Ss.body.copy(color = Ss.warnText))
                        else -> Unit
                    }
                }
                if (highlight || dropHintVisible && tv.id in installableIds) {
                    SsText(stringResource(Res.string.home_drop_on_card), Ss.caption.copy(color = if (highlight) Ss.accent else Ss.textSecondary))
                }
                state.installNotice[tv.id]?.let { SsText(it.resolve(), Ss.body.copy(color = if (noticeIsError(it)) Ss.dangerText else Ss.okText)) }
                state.optimizeNotice[tv.id]?.let { SsText(it.resolve(), Ss.body.copy(color = if (noticeIsError(it)) Ss.dangerText else Ss.okText)) }
            }
        }
        if (state.tvs.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                SsCard {
                    SsText(stringResource(Res.string.home_empty_title), Ss.heading)
                    SsText(stringResource(Res.string.home_empty_body), Ss.caption)
                    Box(Modifier.padding(top = 8.dp)) {
                        SsButton(stringResource(Res.string.home_add_tv), onAdd, primary = true)
                    }
                }
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wideGrid = maxWidth >= 600.dp
                if (!wideGrid) {
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.tvs, key = { it.id }) { tv -> TvCardContent(tv) }
                    }
                } else {
                    val pairs = state.tvs.chunked(2)
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(pairs, key = { it.first().id }) { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (tv in pair) Box(Modifier.weight(1f)) { TvCardContent(tv) }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (showAddButton) {
                SsButton(stringResource(Res.string.home_add_tv), onAdd, primary = true, modifier = Modifier.fillMaxWidth())
            }
        }
        val confirmTv = state.tvs.firstOrNull { it.id == confirmRemoveId }
        SsModalSheet(
            visible = confirmTv != null,
            onDismiss = { confirmRemoveId = null },
            title = confirmTv?.name,
            closeLabel = stringResource(Res.string.common_cancel),
        ) {
            confirmTv?.let { tv ->
                SsText(
                    UiText.Res(Res.string.home_remove_confirm, listOf(UiText.Fsi(tv.name))).resolve(),
                    Ss.body,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(Res.string.common_remove), { confirmRemoveId = null; onRemove(tv.id) },
                        style = SsButtonStyle.DANGER,
                    )
                    SsButton(stringResource(Res.string.common_cancel), { confirmRemoveId = null })
                }
            }
        }
    }
}

@Composable
private fun AttentionBlock(
    tv: TvCardState,
    pairing: PairingForm?,
    onAcknowledge: (String) -> Unit,
    onPair: (String) -> Unit,
    onRestart: (String?) -> Unit,
    onPort: (String, String) -> Unit,
    onSubmitPair: (String, String) -> Unit,
    onSubmitConnectPort: (String) -> Unit,
    onCancelPair: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val form = pairing?.takeIf { it.tvId == tv.id }
    if (form != null) {
        PairingBlock(form, onSubmitPair, onSubmitConnectPort, onCancelPair)
        return
    }
    when (tv.attention) {
        TvAttention.LEGACY_ACK -> {
            var checked by remember(tv.id) { mutableStateOf(false) }
            SsText(Copy.NOT_CONTACTED.resolve(), Ss.caption)
            SsText(Copy.CLASSIC_ACK.resolve(), Ss.caption)
            SsCheckRow(Copy.CLASSIC_ACK_CHECK.resolve(), checked) { checked = it }
            SsButton(stringResource(Res.string.common_continue), { onAcknowledge(tv.id) }, enabled = checked)
        }
        TvAttention.LEGACY_PAIR -> {
            SsText(Copy.NOT_CONTACTED.resolve(), Ss.caption)
            SsText(Copy.PAIR_OFFER.resolve(), Ss.caption)
            SsButton(Copy.PAIR.resolve(), { onPair(tv.id) })
        }
        TvAttention.CONFIRM -> {
            SsText(Copy.CONFIRM_TV.resolve(), Ss.caption)
            SsButton(Copy.CONFIRM.resolve(), { onConfirm(tv.id) })
        }
        TvAttention.WIRELESS_OFF -> {
            var typing by remember(tv.id) { mutableStateOf(false) }
            var port by remember(tv.id) { mutableStateOf("") }
            SsText(Copy.WIRELESS_OFF.resolve(), Ss.caption)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(Copy.TRY_AGAIN.resolve(), { onRestart(tv.id) })
                if (!typing) SsButton(Copy.TYPE_THE_PORT.resolve(), { typing = true })
            }
            if (typing) {
                SsText(Copy.CONNECT_PORT_HINT.resolve(), Ss.caption)
                SsTextField(port, { port = it }, "37123", ltr = true)
                SsButton(stringResource(Res.string.common_add), { onPort(tv.id, port) }, enabled = port.isNotBlank())
            }
        }
        TvAttention.NONE -> Unit
    }
}
