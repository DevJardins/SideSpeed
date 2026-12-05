package io.github.devjardins.sidespeed.ui.tools

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.DeviceMatch
import io.github.devjardins.sidespeed.tools.Extras
import io.github.devjardins.sidespeed.tools.ExtrasActionResult
import io.github.devjardins.sidespeed.tools.ExtrasIndex
import io.github.devjardins.sidespeed.tools.ExtrasListMeta
import io.github.devjardins.sidespeed.tools.ExtrasMatchResult
import io.github.devjardins.sidespeed.tools.ExtrasRow
import io.github.devjardins.sidespeed.tools.ExtrasRowKind
import io.github.devjardins.sidespeed.tools.ExtrasRunStop
import io.github.devjardins.sidespeed.tools.HomeSwitcher
import io.github.devjardins.sidespeed.tools.formatOutcome
import io.github.devjardins.sidespeed.tools.hasCautionNote
import io.github.devjardins.sidespeed.tools.upstreamCommitShort
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsEqualTileRows
import io.github.devjardins.sidespeed.ui.theme.SsIcon
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSignalBadge
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import io.github.devjardins.sidespeed.ui.theme.signalAccent
import kotlinx.coroutines.launch

/** The only two filters on Turn off extras: everything, or only what is turned off. */
enum class ExtrasFilter {
    ALL,
    TURNED_OFF,
}

/** Narrows [rows] to [filter]: everything for ALL, only Off rows for TURNED_OFF. */
fun filterExtrasRows(rows: List<ExtrasRow>, filter: ExtrasFilter): List<ExtrasRow> = when (filter) {
    ExtrasFilter.ALL -> rows
    ExtrasFilter.TURNED_OFF -> rows.filter { it.kind == ExtrasRowKind.Off }
}

/** The uniform perimeter signal tone of an extras tile. */
fun extrasRowTone(row: ExtrasRow): SsSignalTone = when {
    row.kind == ExtrasRowKind.Protected -> SsSignalTone.RED
    row.kind == ExtrasRowKind.NotInstalled -> SsSignalTone.NEUTRAL
    row.entry.home || row.entry.optional || row.entry.hasCautionNote() -> SsSignalTone.AMBER
    else -> SsSignalTone.GREEN
}

/** The inline status glyph of an extras tile, or null when it carries none. */
fun extrasRowIcon(row: ExtrasRow): SsIconKind? = when {
    row.kind == ExtrasRowKind.Protected -> SsIconKind.SHIELD_ALERT
    row.kind == ExtrasRowKind.NotInstalled -> null
    row.entry.home || row.entry.optional || row.entry.hasCautionNote() -> SsIconKind.WARNING
    else -> SsIconKind.CHECK_CIRCLE
}

@Composable
fun ExtrasScreen(
    extras: Extras,
    index: ExtrasIndex,
    homeSwitcher: HomeSwitcher,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    val busy by extras.busy.collectAsState()
    var status by remember { mutableStateOf<UiText?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var variantIndex by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(ExtrasFilter.ALL) }
    var rows by remember { mutableStateOf<List<ExtrasRow>>(emptyList()) }
    var activeMeta by remember { mutableStateOf<ExtrasListMeta?>(null) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    var confirmHome by remember { mutableStateOf<ExtrasRow?>(null) }
    var confirmHomeOn by remember { mutableStateOf<ExtrasRow?>(null) }
    var restoreEnabled by remember { mutableStateOf(false) }
    var homeLabelForConfirm by remember { mutableStateOf<UiText?>(null) }
    var rowFailures by remember { mutableStateOf<Map<String, UiText>>(emptyMap()) }
    var helperBlock by remember { mutableStateOf<UiText?>(null) }
    var protectionFailed by remember { mutableStateOf(false) }

    val device = remember { DeviceMatch(Build.MANUFACTURER, Build.MODEL, Build.DEVICE) }
    val match = remember(extras, device) { extras.match(device.manufacturer, device.model, device.device) }
    var dismissedIds by remember { mutableStateOf(emptySet<String>()) }
    var acceptedIds by remember { mutableStateOf(emptySet<String>()) }
    // Until the saved answers load, a suggestion shows nothing, so a remembered
    // "Not my TV" or "Use this list" never flashes the question first.
    var suggestionsLoaded by remember { mutableStateOf(false) }
    val useListFocus = remember { FocusRequester() }
    LaunchedEffect(extras, busy) {
        if (busy) return@LaunchedEffect
        dismissedIds = extras.dismissedSuggestions()
        acceptedIds = extras.acceptedSuggestions()
        suggestionsLoaded = true
    }
    // A dismissed suggestion reads as NoList; an accepted one opens as its list.
    val effectiveMatch = when (val m = match) {
        is ExtrasMatchResult.Suggested -> when {
            m.folderId in dismissedIds -> ExtrasMatchResult.NoList
            m.folderId in acceptedIds -> ExtrasMatchResult.Matched(m.folderId, m.variants)
            else -> m
        }
        else -> m
    }

    LaunchedEffect(effectiveMatch, variantIndex, refresh, rowFailures, busy) {
        if (busy) return@LaunchedEffect
        when (val m = effectiveMatch) {
            is ExtrasMatchResult.Matched -> {
                val meta = m.variants.getOrNull(variantIndex) ?: m.variants.first()
                val result = extras.refresh(meta, rowFailures)
                activeMeta = meta
                helperBlock = result.helperMessage
                protectionFailed = result.protectionCheckFailed
                if (result.helperMessage != null) {
                    rows = emptyList()
                    restoreEnabled = false
                } else {
                    rows = result.rows
                    restoreEnabled = result.recordedCount > 0
                    rows.filter { it.selectable }.forEach { row ->
                        if (row.entry.pkg !in checked) checked[row.entry.pkg] = row.checked
                    }
                }
            }
            else -> {
                activeMeta = null
                rows = emptyList()
                restoreEnabled = false
                helperBlock = null
                protectionFailed = false
            }
        }
    }

    LaunchedEffect(confirmHome) {
        if (confirmHome != null) {
            val pkg = homeSwitcher.currentWithFallback()?.pkg
            val label = homeSwitcher.launchers().firstOrNull { it.component.pkg == pkg }?.label
            homeLabelForConfirm = when {
                label != null -> UiText.Raw(label)
                pkg != null -> UiText.Ltr(pkg)
                else -> UiText.Res(R.string.extras_current_home_fallback)
            }
        }
    }

    fun helperMessage(stop: ExtrasRunStop): UiText = when (stop) {
        ExtrasRunStop.HelperDown -> Extras.HELPER_DOWN_MSG
        ExtrasRunStop.HelperOutdated -> Extras.HELPER_OUTDATED_MSG
    }

    fun showResult(result: ExtrasActionResult, countRes: Int) {
        if (result == ExtrasActionResult.Busy) return
        rowFailures = (result as? ExtrasActionResult.Done)?.failedByPkg.orEmpty()
        status = when (result) {
            ExtrasActionResult.Busy -> return
            ExtrasActionResult.InvalidSelection -> formatOutcome(countRes, 0, 0)
            ExtrasActionResult.ProtectionCheckFailed -> Extras.PROTECTION_CHECK_FAILED_MSG
            is ExtrasActionResult.HelperBlocked -> helperMessage(result.stop)
            is ExtrasActionResult.Done -> result.stop?.let(::helperMessage)
                ?: formatOutcome(countRes, result.succeeded, result.failed)
        }
        checked.clear()
        refresh++
    }

    SsScreen {
        val scrollInset = 8.dp
        Column(
            Modifier
                .fillMaxSize()
                .bleed(horizontal = scrollInset, vertical = scrollInset)
                .padding(scrollInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SsButton(stringResource(R.string.common_back), onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.extras_title), style = SsType.Headline, color = SsColors.TextPrimary)
                if (busy) Box(Modifier.padding(start = 12.dp)) { SsSpinner() }
                val badgeMeta = (effectiveMatch as? ExtrasMatchResult.Matched)
                    ?.variants?.getOrNull(variantIndex)
                    ?: (effectiveMatch as? ExtrasMatchResult.Matched)?.variants?.firstOrNull()
                if (badgeMeta != null) {
                    Spacer(Modifier.width(12.dp))
                    SsSignalBadge(shortHeader(badgeMeta), tone = SsSignalTone.NEUTRAL)
                }
            }
            when (val m = effectiveMatch) {
                ExtrasMatchResult.NoList -> {
                    Text(stringResource(R.string.extras_no_list), style = SsType.Body, color = SsColors.TextBody)
                    Text(stringResource(R.string.extras_source_note), style = SsType.Caption, color = SsColors.TextSecondary)
                }
                ExtrasMatchResult.Ambiguous -> {
                    Text(stringResource(R.string.extras_ambiguous), style = SsType.Body, color = SsColors.DangerCardText)
                }
                is ExtrasMatchResult.Suggested -> if (suggestionsLoaded) {
                    LaunchedEffect(Unit) { runCatching { useListFocus.requestFocus() } }
                    Text(
                        stringResource(R.string.extras_suggested_prompt, m.tvHeader),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                    SsEqualTileRows(itemCount = 2, columns = 2) { index, tileModifier ->
                        when (index) {
                            0 -> SsButton(
                                stringResource(R.string.extras_use_this_list),
                                enabled = !busy,
                                modifier = tileModifier.focusRequester(useListFocus),
                                onClick = {
                                    scope.launch {
                                        if (extras.tryDecideSuggestion(true, m.folderId, device) == true) {
                                            acceptedIds = acceptedIds + m.folderId
                                        }
                                    }
                                },
                            )
                            else -> SsButton(
                                stringResource(R.string.extras_not_my_tv),
                                enabled = !busy,
                                modifier = tileModifier,
                                onClick = {
                                    scope.launch {
                                        if (extras.tryDecideSuggestion(false, m.folderId, device) == true) {
                                            dismissedIds = dismissedIds + m.folderId
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                is ExtrasMatchResult.Matched -> {
                    val meta = m.variants.getOrNull(variantIndex) ?: m.variants.first()
                    SsEqualTileRows(itemCount = 2, columns = 2, horizontalSpacing = 8.dp) { index, tileModifier ->
                        when (index) {
                            0 -> SsButton(
                                stringResource(R.string.extras_filter_all),
                                onClick = {
                                    if (filter != ExtrasFilter.ALL) {
                                        checked.clear()
                                        filter = ExtrasFilter.ALL
                                    }
                                },
                                selected = filter == ExtrasFilter.ALL,
                                modifier = tileModifier,
                            )
                            else -> SsButton(
                                stringResource(R.string.extras_filter_turned_off),
                                onClick = {
                                    if (filter != ExtrasFilter.TURNED_OFF) {
                                        checked.clear()
                                        filter = ExtrasFilter.TURNED_OFF
                                    }
                                },
                                selected = filter == ExtrasFilter.TURNED_OFF,
                                modifier = tileModifier,
                            )
                        }
                    }
                    if (m.variants.size > 1) {
                        SsEqualTileRows(
                            itemCount = m.variants.size,
                            columns = 2,
                            horizontalSpacing = 8.dp,
                        ) { index, tileModifier ->
                            val v = m.variants[index]
                            SsButton(
                                v.variant,
                                onClick = { variantIndex = index },
                                selected = index == variantIndex,
                                modifier = tileModifier,
                            )
                        }
                    }
                    Text(
                        uiText(R.string.extras_list_credit, UiText.Ltr(upstreamCommitShort(index.upstreamCommit))).resolve(),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                    helperBlock?.let { msg ->
                        Text(msg.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
                    }
                    if (protectionFailed) {
                        Text(Extras.PROTECTION_CHECK_FAILED_MSG.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
                    }
                    val visibleRows = filterExtrasRows(rows, filter)
                    val listInset = 8.dp
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .bleed(horizontal = listInset, vertical = listInset)
                            .verticalScroll(rememberScrollState())
                            .padding(listInset),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (visibleRows.isEmpty()) {
                            Text(
                                stringResource(R.string.apps_empty),
                                style = SsType.Body,
                                color = SsColors.TextSecondary,
                            )
                        } else {
                            visibleRows.forEach { row ->
                                ExtrasRowUi(
                                    row = row,
                                    checked = checked[row.entry.pkg] == true,
                                    onToggle = {
                                        if (row.entry.home && row.selectable && checked[row.entry.pkg] != true) {
                                            if (row.kind == ExtrasRowKind.On) confirmHome = row else confirmHomeOn = row
                                        } else {
                                            checked[row.entry.pkg] = !(checked[row.entry.pkg] == true)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        status?.let { Text(it.resolve(), style = SsType.Body, color = SsColors.TextBody) }
                        val actionsBlocked = busy || activeMeta != meta || helperBlock != null || protectionFailed
                        val selectable = visibleRows.filter { it.selectable }.associateBy { it.entry.pkg }
                        val ticked = checked.filterValues { it }.keys
                        val tickedOn = ticked.filter { selectable[it]?.kind == ExtrasRowKind.On }
                        val tickedOff = ticked.filter { selectable[it]?.kind == ExtrasRowKind.Off }
                        val turnOffEnabled = !actionsBlocked && tickedOn.isNotEmpty()
                        val turnOnEnabled = !actionsBlocked && tickedOff.isNotEmpty()
                        val restoreAllEnabled = !actionsBlocked && restoreEnabled
                        SsButton(
                            stringResource(R.string.extras_turn_off_selected),
                            style = SsButtonStyle.PRIMARY,
                            enabled = turnOffEnabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusProperties { canFocus = turnOffEnabled },
                            onClick = {
                                scope.launch {
                                    showResult(extras.tryTurnOff(meta.variant, tickedOn, device), R.plurals.extras_turned_off)
                                }
                            },
                        )
                        SsEqualTileRows(itemCount = 2, columns = 2) { index, tileModifier ->
                            when (index) {
                                0 -> SsButton(
                                    stringResource(R.string.extras_turn_on_selected),
                                    enabled = turnOnEnabled,
                                    modifier = tileModifier.focusProperties { canFocus = turnOnEnabled },
                                    onClick = {
                                        scope.launch {
                                            showResult(extras.tryTurnOn(meta.variant, tickedOff, device), R.plurals.extras_turned_on)
                                        }
                                    },
                                )
                                else -> SsButton(
                                    stringResource(R.string.extras_restore_everything),
                                    style = SsButtonStyle.SUBTLE,
                                    enabled = restoreAllEnabled,
                                    modifier = tileModifier.focusProperties { canFocus = restoreAllEnabled },
                                    onClick = {
                                        scope.launch {
                                            showResult(extras.tryRestoreEverything(), R.plurals.extras_turned_back_on)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            confirmHome?.let { confirmRow ->
                val label = homeLabelForConfirm ?: UiText.Res(R.string.extras_current_home_fallback)
                Text(stringResource(R.string.extras_confirm_home_off_title), style = SsType.Title, color = SsColors.TextPrimary)
                Text(
                    uiText(R.string.extras_confirm_home_off_body, label).resolve(),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(R.string.extras_turn_off),
                        onClick = {
                            checked[confirmRow.entry.pkg] = true
                            confirmHome = null
                        },
                    )
                    SsButton(stringResource(R.string.tools_cancel), onClick = { confirmHome = null })
                }
            }
            confirmHomeOn?.let { confirmRow ->
                val appArg = if (confirmRow.label == confirmRow.entry.pkg) UiText.Ltr(confirmRow.label) else confirmRow.label
                Text(stringResource(R.string.extras_confirm_home_on_title), style = SsType.Title, color = SsColors.TextPrimary)
                Text(
                    uiText(R.string.extras_confirm_home_on_body, appArg).resolve(),
                    style = SsType.Body,
                    color = SsColors.TextBody,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SsButton(
                        stringResource(R.string.extras_turn_on),
                        onClick = {
                            checked[confirmRow.entry.pkg] = true
                            confirmHomeOn = null
                        },
                    )
                    SsButton(stringResource(R.string.tools_cancel), onClick = { confirmHomeOn = null })
                }
            }
        }
    }
}

private fun shortHeader(meta: ExtrasListMeta): String {
    val tv = meta.tv.substringBefore("(").trim().ifEmpty { meta.tv }
    return "$tv · ${meta.os}"
}

@Composable
private fun ExtrasRowUi(row: ExtrasRow, checked: Boolean, onToggle: () -> Unit) {
    val tone = extrasRowTone(row)
    if (row.selectable) {
        SsRow(onClick = onToggle, modifier = Modifier.fillMaxWidth(), tone = tone) {
            ExtrasRowContent(row, checked, tone)
        }
    } else {
        SsCard(modifier = Modifier.fillMaxWidth(), tone = tone) {
            ExtrasRowContent(row, checked, tone)
        }
    }
}

@Composable
private fun ExtrasRowContent(row: ExtrasRow, checked: Boolean, tone: SsSignalTone) {
    val greyed = row.kind == ExtrasRowKind.NotInstalled
    val textColor = if (greyed) SsColors.TextSecondary else SsColors.TextBody
    val icon = extrasRowIcon(row)
    val (pillLabelRes, pillTone, pillIcon) = badgeFor(row)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (row.selectable) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (checked) signalAccent(SsSignalTone.GREEN) else SsColors.SurfaceAlt)
                        .border(
                            1.5.dp,
                            if (checked) signalAccent(SsSignalTone.GREEN) else SsColors.BorderStrong,
                            RoundedCornerShape(6.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        SsIcon(SsIconKind.CHECK, tint = SsColors.AccentInk, size = 14.dp)
                    }
                }
            }
            if (icon != null && (!row.selectable || tone != SsSignalTone.GREEN)) {
                SsIcon(icon, tint = signalAccent(tone), size = 18.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(row.label, style = SsType.Title, color = textColor)
                if (row.label != row.entry.pkg) {
                    Text(row.entry.pkg, style = SsType.Caption, color = SsColors.TextSecondary)
                }
            }
            SsSignalBadge(stringResource(pillLabelRes), tone = pillTone, icon = pillIcon)
        }
        if (row.entry.note.isNotBlank()) {
            Text(row.entry.note, style = SsType.Caption, color = SsColors.TextSecondary)
        }
        row.caption?.let { Text(it.resolve(), style = SsType.Caption, color = SsColors.TextSecondary) }
        row.failedLine?.let { Text(uiText(R.string.extras_row_failed, it).resolve(), style = SsType.Caption, color = SsColors.DangerCardText) }
    }
}

private fun badgeFor(row: ExtrasRow): Triple<Int, SsSignalTone, SsIconKind?> = when (row.kind) {
    ExtrasRowKind.On -> Triple(R.string.extras_pill_on, SsSignalTone.GREEN, null)
    ExtrasRowKind.Off -> Triple(R.string.extras_pill_off, SsSignalTone.NEUTRAL, null)
    ExtrasRowKind.NotInstalled -> Triple(R.string.extras_pill_not_installed, SsSignalTone.NEUTRAL, null)
    ExtrasRowKind.Protected -> Triple(R.string.extras_pill_protected, SsSignalTone.RED, null)
}
