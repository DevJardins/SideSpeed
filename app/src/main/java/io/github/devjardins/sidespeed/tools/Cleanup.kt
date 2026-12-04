package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Free-up-space actions over [ToolsCommands.trimCaches]. Every run is persisted to
 * [ToolsStore.setLastCleanup] so the Tools screen can show the last line.
 */
class Cleanup(
    private val commands: ToolsCommands,
    private val deviceInfo: DeviceInfo,
    private val store: ToolsStore,
    private val playing: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _running = MutableStateFlow(false)

    /** True while a cleanup run is in flight. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private suspend fun <T> tracked(block: suspend () -> T): T {
        _running.value = true
        try {
            return block()
        } finally {
            _running.value = false
        }
    }

    /** Clears all caches the helper can and records the amount freed. */
    suspend fun cleanNow(): CleanupRecord = mutex.withLock { cleanNowUnlocked() }

    /** Runs manual cleanup unless another cleanup already holds the lock. */
    suspend fun tryCleanNow(): CleanupRecord? {
        if (!mutex.tryLock()) return null
        try {
            return cleanNowUnlocked()
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun cleanNowUnlocked(): CleanupRecord = tracked {
        trimAndRecord(deviceInfo.storage().freeBytes, CLEAN_NOW_TARGET_BYTES)
    }

    /**
     * One automatic-cleanup pass for the 6 h loop. Skips during playback, when cleanup is
     * already running, or when free space meets the threshold (including when it is off).
     */
    suspend fun maybeAuto(): CleanupRecord? {
        val thresholdBytes = store.cleanupThreshold.first().bytes ?: return null
        if (playing() || !mutex.tryLock()) return null
        try {
            if (playing()) return null
            val before = deviceInfo.storage().freeBytes
            if (before >= thresholdBytes) return null
            return tracked { trimAndRecord(before, thresholdBytes) }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun trimAndRecord(before: Long, target: Long): CleanupRecord {
        val record = recordFor(before, commands.trimCaches(target))
        store.setLastCleanup(record)
        return record
    }

    private fun recordFor(before: Long, result: ToolResult<Unit>): CleanupRecord = when (result) {
        is ToolResult.Ok -> {
            val after = deviceInfo.storage().freeBytes
            CleanupRecord(atMs = clock(), freedBytes = (after - before).coerceAtLeast(0), skipped = null)
        }
        is ToolResult.HelperDown -> CleanupRecord(atMs = clock(), freedBytes = null, skipped = SkipReason.HELPER_DOWN.name)
        is ToolResult.HelperOutdated -> CleanupRecord(atMs = clock(), freedBytes = null, skipped = SkipReason.HELPER_OUTDATED.name)
        is ToolResult.Refused -> CleanupRecord(atMs = clock(), freedBytes = null, skipped = SkipReason.REFUSED.name)
        is ToolResult.Failed -> CleanupRecord(atMs = clock(), freedBytes = null, skipped = result.message)
    }

    companion object {
        /** Very large target: clears all caches the helper can. */
        const val CLEAN_NOW_TARGET_BYTES = 999_999_999_999_999L
    }
}

/** Short choice label, e.g. "1 GB": shared by the SpaceCard row and the service notification. */
internal fun CleanupThreshold.shortLabel(): UiText = when (this) {
    CleanupThreshold.OFF -> UiText.Res(R.string.tools_threshold_off)
    CleanupThreshold.MB_500 -> uiText(R.string.tools_bytes_mb, UiText.Integer(500))
    CleanupThreshold.GB_1 -> uiText(R.string.tools_bytes_gb, UiText.Integer(1))
    CleanupThreshold.GB_2 -> uiText(R.string.tools_bytes_gb, UiText.Integer(2))
}
