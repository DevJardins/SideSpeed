package io.github.devjardins.sidespeed.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.tv.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.Cleanup
import io.github.devjardins.sidespeed.tools.CleanupRecord
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.StorageInfo
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.tools.formatBytes
import io.github.devjardins.sidespeed.tools.shortLabel
import io.github.devjardins.sidespeed.tools.skipText
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsMeterBar
import io.github.devjardins.sidespeed.ui.theme.SsSignalCard
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun lastCleanupLine(record: CleanupRecord): UiText {
    val time = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(record.atMs))
    val outcome = record.skipText() ?: uiText(R.string.tools_space_last_freed, formatBytes(record.freedBytes ?: 0))
    return uiText(R.string.tools_space_last_cleanup, time, outcome)
}

/**
 * Free-up-space card: storage summary, a Clean-up-now button, and the automatic-cleanup choice.
 * The host persists the threshold and starts the service when needed.
 */
@Composable
fun SpaceCard(
    store: ToolsStore,
    deviceInfo: DeviceInfo,
    cleanup: Cleanup,
    setCleanupThreshold: suspend (CleanupThreshold) -> Unit,
) {
    val threshold by store.cleanupThreshold.collectAsState(initial = CleanupThreshold.OFF)
    val last by store.lastCleanup.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var storage by remember { mutableStateOf<StorageInfo?>(null) }
    val cleaning by cleanup.running.collectAsState()
    // Button feedback: the freed amount (or skip reason) for a few seconds after a run.
    var flash by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(last) {
        storage = withContext(Dispatchers.IO) { runCatching { deviceInfo.storage() }.getOrNull() }
    }
    SsSignalCard(
        tone = SsSignalTone.NEUTRAL,
        title = stringResource(R.string.tools_space_title),
        icon = SsIconKind.STORAGE,
        modifier = Modifier.fillMaxWidth(),
    ) {
            Text(
                storage?.let { uiText(R.string.tools_space_free_of, formatBytes(it.freeBytes), formatBytes(it.totalBytes)).resolve() }
                    ?: stringResource(R.string.tools_space_loading),
                style = SsType.Body.tabular(),
                color = SsColors.TextSecondary,
            )
            storage?.let {
                SsMeterBar(
                    fraction = if (it.totalBytes > 0) 1f - it.freeBytes.toFloat() / it.totalBytes else 0f,
                    tone = SsSignalTone.CYAN,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Never disabled while running: extra presses are ignored and focus stays on the button.
                SsButton(
                    when {
                        cleaning -> stringResource(R.string.tools_space_cleaning)
                        flash != null -> flash!!.resolve()
                        else -> stringResource(R.string.tools_space_clean_now)
                    },
                    style = SsButtonStyle.PRIMARY,
                    onClick = {
                        if (cleaning) return@SsButton
                        scope.launch {
                            val record = runCatching { cleanup.tryCleanNow() }.getOrNull() ?: return@launch
                            flash = record.skipText()
                                ?: uiText(R.string.tools_space_freed, formatBytes(record.freedBytes ?: 0))
                            delay(4_000)
                            flash = null
                        }
                    },
                )
                if (cleaning) SsSpinner()
            }
            Text(stringResource(R.string.tools_space_auto_title), style = SsType.Body, color = SsColors.TextPrimary)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CleanupThreshold.entries.forEach { t ->
                    val label = t.shortLabel().resolve()
                    SsButton(
                        if (t == threshold) stringResource(R.string.tools_selected, label) else label,
                        onClick = {
                            scope.launch { setCleanupThreshold(t) }
                        },
                        selected = t == threshold,
                    )
                }
            }
            Text(
                stringResource(R.string.tools_space_auto_caption),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            val record = last
            Text(
                record?.let { lastCleanupLine(it).resolve() } ?: stringResource(R.string.tools_space_last_never),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
    }
}
