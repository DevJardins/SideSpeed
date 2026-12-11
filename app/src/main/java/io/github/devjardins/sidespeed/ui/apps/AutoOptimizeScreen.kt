package io.github.devjardins.sidespeed.ui.apps

import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.flow.emptyFlow
import io.github.devjardins.sidespeed.maintenance.CompileFloor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.JobMessage
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsEqualTileRows
import io.github.devjardins.sidespeed.ui.theme.SsPill
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsSwitchRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.tabular
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.Flow

/**
 * The Auto-optimize screen: the three modes with the current one's
 * description, and a History button opening the history view inside this
 * screen (Back from history returns to the modes).
 */
@Composable
fun AutoOptimizeScreen(
    mode: Flow<AutoOptimizeMode>,
    onMode: (AutoOptimizeMode) -> Unit,
    learnedPicks: Flow<Boolean>,
    learnedAvailable: Flow<Boolean>,
    onLearned: (Boolean) -> Unit,
    history: Flow<List<JobRecord>>,
    onBack: () -> Unit,
    compileFloor: Flow<CompileFloor> = emptyFlow(),
    onCompileFloor: (CompileFloor) -> Unit = {},
) {
    SsScreen {
        AutoOptimizePane(
            mode, onMode, learnedPicks, learnedAvailable, onLearned, history, onBack = onBack,
            compileFloor = compileFloor, onCompileFloor = onCompileFloor,
        )
    }
}

/**
 * The same Auto-optimize content as a pane for the Tools Master-Detail workspace.
 * With [onBack] set it draws its own Back button and handles Back; embedded under
 * Tools it draws the title only and the workspace owns Back.
 */
@Composable
fun AutoOptimizePane(
    mode: Flow<AutoOptimizeMode>,
    onMode: (AutoOptimizeMode) -> Unit,
    learnedPicks: Flow<Boolean>,
    learnedAvailable: Flow<Boolean>,
    onLearned: (Boolean) -> Unit,
    history: Flow<List<JobRecord>>,
    onBack: (() -> Unit)? = null,
    compileFloor: Flow<CompileFloor> = emptyFlow(),
    onCompileFloor: (CompileFloor) -> Unit = {},
) {
    val floor by compileFloor.collectAsState(initial = null)
    var showHistory by remember { mutableStateOf(false) }
    val current by mode.collectAsState(initial = null)
    val learnedOn by learnedPicks.collectAsState(initial = true)
    val learnedData by learnedAvailable.collectAsState(initial = false)
    val embedded = onBack == null
    // Give the D-pad a starting point: when standalone, the current mode takes focus on open,
    // and the History button takes it back when returning from History. Embedded inside Tools,
    // category browsing keeps initial focus on the category list.
    val modeFocus = remember { FocusRequester() }
    val historyFocus = remember { FocusRequester() }
    var returnToHistory by remember { mutableStateOf(false) }
    LaunchedEffect(current, showHistory) {
        if (showHistory || current == null) return@LaunchedEffect
        if (returnToHistory) {
            returnToHistory = false
            runCatching { historyFocus.requestFocus() }
        } else if (!embedded) {
            runCatching { modeFocus.requestFocus() }
        }
    }
    val historyBackFocus = remember { FocusRequester() }
    LaunchedEffect(showHistory) {
        if (showHistory) runCatching { historyBackFocus.requestFocus() }
    }

    val paneSizeModifier = if (embedded) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    if (showHistory) {
        BackHandler { showHistory = false }
        Column(paneSizeModifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Back sits beside the title, as on About, so a long history can't push it off screen.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SsButton(stringResource(R.string.common_back), onClick = { showHistory = false }, modifier = Modifier.focusRequester(historyBackFocus))
                Spacer(Modifier.width(16.dp))
                Text(
                    stringResource(R.string.maint_history_title),
                    style = if (embedded) SsType.Title else SsType.Headline,
                    color = SsColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HistoryList(history, embedded = embedded)
        }
        return
    }

    val goBack = onBack
    if (goBack != null) BackHandler(onBack = goBack)
    Column(paneSizeModifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (goBack != null) {
                SsButton(stringResource(R.string.common_back), onClick = goBack)
                Spacer(Modifier.width(16.dp))
            }
            Text(stringResource(R.string.maint_auto_optimize_title), style = SsType.Headline, color = SsColors.TextPrimary)
        }
            current?.let {
                Text(
                    stringResource(R.string.maint_learned_body),
                    style = SsType.Caption,
                    color = SsColors.TextSecondary,
                )
                if (!learnedData) {
                    Text(
                        stringResource(R.string.maint_learned_none),
                        style = SsType.Caption,
                        color = SsColors.TextSecondary,
                    )
                }
                SsSwitchRow(
                    label = stringResource(R.string.maint_smart_mode_title),
                    checked = learnedOn,
                    onChange = onLearned,
                    onLabel = stringResource(R.string.tools_reboot_state_on),
                    offLabel = stringResource(R.string.tools_reboot_state_off),
                )
                Text(
                    autoOptimizeOption(it).description.resolve(),
                    style = SsType.Caption,
                    color = SsColors.TextSecondary,
                )
                val modes = AutoOptimizeMode.entries
                SsEqualTileRows(itemCount = modes.size, columns = 2) { index, tileModifier ->
                    val m = modes[index]
                    val optionTitle = autoOptimizeOption(m).title.resolve()
                    SsButton(
                        if (m == it) stringResource(R.string.maint_mode_selected, optionTitle) else optionTitle,
                        onClick = { onMode(m) },
                        selected = m == it,
                        modifier = tileModifier.then(
                            if (m == it) Modifier.focusRequester(modeFocus) else Modifier,
                        ),
                    )
                }
            }
            floor?.let { chosen ->
                Text(stringResource(R.string.maint_floor_title), style = SsType.Body, color = SsColors.TextPrimary)
                val floors = CompileFloor.entries
                SsEqualTileRows(itemCount = floors.size, columns = 3) { index, tileModifier ->
                    val f = floors[index]
                    val label = f.shortLabel().resolve()
                    SsButton(
                        if (f == chosen) stringResource(R.string.maint_mode_selected, label) else label,
                        onClick = { onCompileFloor(f) },
                        selected = f == chosen,
                        modifier = tileModifier,
                    )
                }
                Text(stringResource(R.string.maint_floor_caption), style = SsType.Caption, color = SsColors.TextSecondary)
            }
            SsButton(
                stringResource(R.string.maint_history_button),
                onClick = { returnToHistory = true; showHistory = true },
                modifier = Modifier.fillMaxWidth().focusRequester(historyFocus),
            )
        }
}

@Composable
private fun HistoryList(history: Flow<List<JobRecord>>, embedded: Boolean) {
    val records by history.collectAsState(initial = emptyList())
    if (records.isEmpty()) {
        Text(stringResource(R.string.maint_history_empty), style = SsType.Body, color = SsColors.TextSecondary)
        return
    }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    if (embedded) {
        // Parent Tools pane owns vertical scrolling; nested LazyColumn would throw under infinite height.
        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            records.forEach { HistoryRecordRow(it, format, embedded = true) }
        }
    } else {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
        ) {
            items(records) { r -> HistoryRecordRow(r, format, embedded = false) }
        }
    }
}

@Composable
private fun HistoryRecordRow(r: JobRecord, format: DateFormat, embedded: Boolean) {
    // The label owns its own full-width line so the date can never squeeze it
    // (e.g. "SideSpeed Companion"); the date and its pill share the second row.
    // Focusable so the D-pad can scroll the list.
    SsRow(onClick = {}, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                r.label,
                style = SsType.Body,
                color = SsColors.TextBody,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    format.format(Date(r.epochMs)),
                    style = SsType.Caption.tabular(),
                    color = SsColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HistoryRecordPill(r)
            }
        }
    }
}

@Composable
private fun HistoryRecordPill(r: JobRecord) {
    when {
        r.messageKey == JobMessage.SUCCESS_UNCHECKED.name || r.messageKey == JobMessage.LOW_STORAGE.name ->
            SsPill(r.display.resolve(), SsColors.Button, SsColors.TextSecondary)
        r.messageKey == JobMessage.NOT_APPLIED.name ->
            SsPill(r.display.resolve(), SsColors.WarnPillBg, SsColors.WarnPillText)
        r.success ->
            SsPill(stringResource(R.string.maint_history_optimized), SsColors.OkPillBg, SsColors.OkPillText)
        else ->
            SsPill(stringResource(R.string.maint_history_failed, r.display.resolve()), SsColors.WarnPillBg, SsColors.WarnPillText)
    }
}

/** Short choice label for the free-space floor, e.g. "512 MB". */
internal fun CompileFloor.shortLabel(): UiText = when (this) {
    CompileFloor.MB_512 -> uiText(R.string.tools_bytes_mb, UiText.Integer(512))
    CompileFloor.GB_1 -> uiText(R.string.tools_bytes_gb, UiText.Integer(1))
    CompileFloor.GB_2 -> uiText(R.string.tools_bytes_gb, UiText.Integer(2))
}
