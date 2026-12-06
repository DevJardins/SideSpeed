package io.github.devjardins.sidespeed.tools

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText

data class StorageInfo(val freeBytes: Long, val totalBytes: Long)
data class MemoryInfo(val availBytes: Long, val totalBytes: Long)
data class DeviceSummary(val model: String, val androidVersion: String, val sdk: Int)
data class BenchmarkConditions(val thermalStatus: Int? = null, val lowMemory: Boolean? = null)

fun readBenchmarkConditions(context: Context): BenchmarkConditions {
    val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus?.takeIf { it in 0..6 }
        }.getOrNull()
    } else {
        null
    }
    val lowMem = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        info.lowMemory
    }.getOrNull()
    return BenchmarkConditions(thermalStatus = thermal, lowMemory = lowMem)
}

fun readSocModel(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    runCatching {
        Build.SOC_MODEL.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            ?.let(::cleanSocModel)
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()
} else {
    null
}

fun readRamGb(context: Context): Int? = runCatching {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val info = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(info)
    val total = info.totalMem
    if (total > 0L) {
        ((total + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L)).toInt().coerceIn(1, 64)
    } else {
        null
    }
}.getOrNull()

interface DeviceInfo {
    fun storage(): StorageInfo
    fun memory(): MemoryInfo
    fun summary(): DeviceSummary
}

/** Reads storage (StatFs on the data dir), RAM (ActivityManager) and Build fields. No helper needed. */
class AndroidDeviceInfo(private val context: Context) : DeviceInfo {
    override fun storage(): StorageInfo {
        val stat = StatFs(Environment.getDataDirectory().path)
        return StorageInfo(
            freeBytes = stat.availableBytes,
            totalBytes = stat.totalBytes,
        )
    }

    override fun memory(): MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return MemoryInfo(availBytes = info.availMem, totalBytes = info.totalMem)
    }

    override fun summary(): DeviceSummary =
        DeviceSummary(model = Build.MODEL, androidVersion = Build.VERSION.RELEASE, sdk = Build.VERSION.SDK_INT)
}

/** 1000-based: whole MB below 1 GB, one decimal GB at or above. */
fun formatBytes(bytes: Long): UiText {
    val b = bytes.coerceAtLeast(0)
    if (b < 1_000_000_000) return uiText(R.string.tools_bytes_mb, UiText.Integer(b / 1_000_000))
    return uiText(R.string.tools_bytes_gb, UiText.Decimal(b / 1_000_000_000.0, 1))
}
