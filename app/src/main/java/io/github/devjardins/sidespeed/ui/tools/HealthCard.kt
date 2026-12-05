package io.github.devjardins.sidespeed.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.maintenance.RecoveryReason
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.DeviceInfo
import io.github.devjardins.sidespeed.tools.DeviceSummary
import io.github.devjardins.sidespeed.tools.MemoryInfo
import io.github.devjardins.sidespeed.tools.StorageInfo
import io.github.devjardins.sidespeed.tools.formatBytes
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import io.github.devjardins.sidespeed.ui.theme.SsMeterBar
import io.github.devjardins.sidespeed.ui.theme.SsSignalCard
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.tabular

/**
 * Slot for the Tools screen health card: a snapshot of the box, refreshed every time the
 * Tools screen opens. [helperUp] is the suspending helper ping (true = running).
 */
@Composable
fun HealthCardSlot(
    deviceInfo: DeviceInfo,
    helperUp: suspend () -> Boolean,
    rebootRecoveryStore: RebootRecoveryStore? = null,
) {
    val context = LocalContext.current
    val summary = remember { deviceInfo.summary() }
    val memory = remember { deviceInfo.memory() }
    val storage = remember { deviceInfo.storage() }
    val deviceName = remember {
        runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()
    }
    val helperRunning by produceState<Boolean?>(initialValue = null) {
        value = runCatching { helperUp() }.getOrNull()
    }
    val recoveryEnabled by (rebootRecoveryStore?.enabled?.collectAsState(initial = false)
        ?: remember { androidx.compose.runtime.mutableStateOf(false) })
    val lastRecovery by (rebootRecoveryStore?.lastRecovery?.collectAsState(initial = null)
        ?: remember { androidx.compose.runtime.mutableStateOf<RecoveryOutcome?>(null) })
    val dailyRefreshFailed by (rebootRecoveryStore?.dailyRefreshFailed?.collectAsState(initial = false)
        ?: remember { androidx.compose.runtime.mutableStateOf(false) })
    HealthCard(
        summary = summary,
        memory = memory,
        storage = storage,
        helperRunning = helperRunning,
        deviceName = deviceName,
        recoveryLine = recoveryHealthLine(recoveryEnabled, lastRecovery),
        dailyRefreshLine = dailyRefreshHealthLine(recoveryEnabled, dailyRefreshFailed),
    )
}

fun recoveryHealthLine(enabled: Boolean, lastRecovery: RecoveryOutcome?): UiText? {
    if (!enabled || lastRecovery == null) return null
    return when (lastRecovery) {
        is RecoveryOutcome.StartedAgain -> UiText.Res(R.string.tools_health_last_restart_started)
        is RecoveryOutcome.Failed -> when (lastRecovery.reason) {
            RecoveryReason.NEW_NETWORK -> UiText.Res(R.string.tools_health_last_restart_new_network)
            RecoveryReason.LOCATION_OFF -> UiText.Res(R.string.tools_health_last_restart_location_off)
            RecoveryReason.PROMPTED -> UiText.Res(R.string.tools_health_last_restart_prompted)
            RecoveryReason.NO_PERMISSION,
            RecoveryReason.NOT_ON_WIFI,
            RecoveryReason.WRITE_REFUSED,
            RecoveryReason.ADB_FAILED,
            -> UiText.Res(R.string.tools_health_last_restart_failed)
        }
    }
}

fun dailyRefreshHealthLine(enabled: Boolean, failed: Boolean): UiText? =
    if (enabled && failed) UiText.Res(R.string.tools_health_daily_refresh_failed) else null

/**
 * Marketing-friendly device label: the user's own device name when set, otherwise manufacturer
 * plus model (the manufacturer is skipped when the model already starts with it, so Fire TV
 * codes read "Amazon AFTMM" instead of a bare "AFTMM").
 */
fun deviceLabel(deviceName: String?, manufacturer: String, model: String): String {
    if (!deviceName.isNullOrBlank()) return deviceName.trim()
    val maker = manufacturer.trim().replaceFirstChar { it.uppercase() }
    val mdl = model.trim()
    if (maker.isEmpty()) return mdl
    if (mdl.startsWith(maker, ignoreCase = true)) return mdl
    return "$maker $mdl"
}

/** "Living Room TV · Android 14". Each part is isolated so it stays whole in right-to-left languages. */
fun deviceLine(deviceName: String?, manufacturer: String, model: String, androidVersion: String): UiText =
    uiText(
        R.string.tools_health_device_line,
        UiText.Ltr(deviceLabel(deviceName, manufacturer, model)),
        UiText.Ltr("Android $androidVersion"),
    )

internal fun freeFraction(freeBytes: Long, totalBytes: Long): Float =
    if (totalBytes > 0L) (freeBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

internal fun ramFreeTone(availBytes: Long, totalBytes: Long): SsSignalTone {
    if (totalBytes <= 0L) return SsSignalTone.NEUTRAL
    val frac = freeFraction(availBytes, totalBytes)
    return when {
        frac < 0.15f -> SsSignalTone.RED
        frac < 0.25f -> SsSignalTone.AMBER
        else -> SsSignalTone.CYAN
    }
}

internal fun storageFreeTone(freeBytes: Long, totalBytes: Long): SsSignalTone {
    if (totalBytes <= 0L) return SsSignalTone.NEUTRAL
    val frac = freeFraction(freeBytes, totalBytes)
    return when {
        frac < 0.15f || freeBytes < 500_000_000L -> SsSignalTone.RED
        frac < 0.25f || freeBytes < 1_500_000_000L -> SsSignalTone.AMBER
        else -> SsSignalTone.CYAN
    }
}

/** Box health at a glance: model, RAM, storage and helper status. No helper needed. */
@Composable
fun HealthCard(
    summary: DeviceSummary,
    memory: MemoryInfo,
    storage: StorageInfo,
    helperRunning: Boolean?,
    deviceName: String? = null,
    recoveryLine: UiText? = null,
    dailyRefreshLine: UiText? = null,
) {
    val tone = if (helperRunning == true) SsSignalTone.GREEN else SsSignalTone.NEUTRAL
    SsSignalCard(
        tone = tone,
        title = stringResource(R.string.tools_health_title),
        icon = SsIconKind.TV,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            deviceLine(deviceName, Build.MANUFACTURER, summary.model, summary.androidVersion).resolve(),
            style = SsType.Body,
            color = SsColors.TextBody,
        )
        Text(
            uiText(R.string.tools_health_ram, formatBytes(memory.availBytes), formatBytes(memory.totalBytes)).resolve(),
            style = SsType.Body.tabular(),
            color = SsColors.TextBody,
        )
        SsMeterBar(
            fraction = freeFraction(memory.availBytes, memory.totalBytes),
            tone = ramFreeTone(memory.availBytes, memory.totalBytes),
        )
        Text(
            uiText(R.string.tools_health_storage, formatBytes(storage.freeBytes), formatBytes(storage.totalBytes)).resolve(),
            style = SsType.Body.tabular(),
            color = SsColors.TextBody,
        )
        SsMeterBar(
            fraction = freeFraction(storage.freeBytes, storage.totalBytes),
            tone = storageFreeTone(storage.freeBytes, storage.totalBytes),
        )
        Text(
            when (helperRunning) {
                true -> stringResource(R.string.tools_health_helper_running)
                false -> stringResource(R.string.tools_health_helper_not_running)
                null -> stringResource(R.string.tools_health_helper_checking)
            },
            style = SsType.Body,
            color = SsColors.TextBody,
        )
        recoveryLine?.let { line ->
            Text(line.resolve(), style = SsType.Body, color = SsColors.TextBody)
        }
        dailyRefreshLine?.let { line ->
            Text(line.resolve(), style = SsType.Body, color = SsColors.WarnPillText)
        }
    }
}
