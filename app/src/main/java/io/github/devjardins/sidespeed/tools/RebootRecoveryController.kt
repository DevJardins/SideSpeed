package io.github.devjardins.sidespeed.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.helper.TrustedBssids
import io.github.devjardins.sidespeed.maintenance.BssidReader
import io.github.devjardins.sidespeed.maintenance.BssidState
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryJob
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.SecureSettingsWriter
import io.github.devjardins.sidespeed.maintenance.sha256HexLower
import io.github.devjardins.sidespeed.ui.setup.SettingsReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface RebootRecoveryCommands {
    suspend fun grantRebootRecovery(): ToolResult<Unit>
    suspend fun revokeSecureSettings(): ToolResult<Unit>
    suspend fun revokeRebootRecovery(): ToolResult<Unit>
    suspend fun adbTrustedNetworks(): ToolResult<List<String>>
}

interface RecoveryPermissions {
    fun hasAll(): Boolean
    fun hasAny(): Boolean
    fun hasSecureSettings(): Boolean
    fun revokeLocationOnKill()
}

class AndroidRecoveryPermissions(private val context: Context) : RecoveryPermissions {
    override fun hasAll(): Boolean = ALL_PERMISSIONS.all { isGranted(it) }

    override fun hasAny(): Boolean = ALL_PERMISSIONS.any { isGranted(it) }

    override fun hasSecureSettings(): Boolean = isGranted(Manifest.permission.WRITE_SECURE_SETTINGS)

    override fun revokeLocationOnKill() {
        // Intentionally a no-op: verified on Android 15 (sidespeed-pixel35) that
        // Context.revokeSelfPermissionsOnKill sets FLAG_PERMISSION_ONE_TIME on the location
        // permissions, and neither `pm revoke` nor `pm grant` clears ONE_TIME afterward—which
        // permanently breaks re-enabling "Auto-start helper" across future reboots.
        // Location permissions are revoked cleanly via the helper's `revoke-reboot-recovery`
        // on ON_STOP / MaintenanceService / onHelperUp without setting ONE_TIME.
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        val LOCATION_PERMISSIONS = listOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        val ALL_PERMISSIONS = LOCATION_PERMISSIONS + Manifest.permission.WRITE_SECURE_SETTINGS
    }
}

interface RecoveryJobScheduler {
    fun scheduleDaily()
    fun cancelAll()
}

class AndroidRecoveryJobScheduler(private val context: Context) : RecoveryJobScheduler {
    override fun scheduleDaily() = RebootRecoveryJob.scheduleDaily(context)
    override fun cancelAll() = RebootRecoveryJob.cancelAll(context)
}

sealed interface EnableResult {
    data object Enabled : EnableResult
    data object NeedsPairing : EnableResult
    data object NeedsLocationSetting : EnableResult
    data object NeedsAlwaysAllowPrompt : EnableResult
    data object NeedsAlwaysAllowToggle : EnableResult
    data object NoWifiOrOldAndroid : EnableResult
    data object HelperDown : EnableResult
    data object GrantFailed : EnableResult
}

sealed interface DisableResult {
    data object Disabled : DisableResult
    data object Deferred : DisableResult
}

enum class RecoveryNotice {
    NEEDS_WIFI_OR_ANDROID_11,
    NEEDS_LOCATION_SETTING,
    NEEDS_ALWAYS_ALLOW_PROMPT,
    NEEDS_ALWAYS_ALLOW_TOGGLE,
    PENDING_REVOKES,
    GRANT_FAILED,
    HELPER_DOWN,
}

/**
 * Coordinates turning "Auto-start helper" on and off on Google TV / Android TV 11+.
 * Maintains the security invariant: `enabled == false && !pendingRevokes` implies zero
 * reboot-recovery permissions remain granted.
 */
class RebootRecoveryController(
    private val commands: RebootRecoveryCommands,
    private val store: RebootRecoveryStore,
    private val prefs: Prefs,
    private val bssidReader: BssidReader,
    private val settings: SettingsReader,
    private val secureWriter: SecureSettingsWriter,
    private val permissions: RecoveryPermissions,
    private val jobs: RecoveryJobScheduler,
    val isFireOs: Boolean,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val isWifiConnected: () -> Boolean,
    private val probeWirelessTls: suspend () -> Boolean = { false },
    private val remoteRunning: StateFlow<Boolean> = MutableStateFlow(false),
) {
    private val recoveryLock = Mutex()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private suspend fun <T> tracked(action: suspend () -> T): T {
        _busy.value = true
        try {
            return action()
        } finally {
            _busy.value = false
        }
    }

    private suspend fun <T> tryAction(action: suspend () -> T): T? {
        if (!recoveryLock.tryLock()) return null
        try {
            return tracked(action)
        } finally {
            recoveryLock.unlock()
        }
    }

    fun canEnable(): Boolean = !isFireOs && sdkInt >= 30 && isWifiConnected()

    fun hasPendingSecureSettingsRevoke(): Boolean = permissions.hasSecureSettings()

    suspend fun enable(): EnableResult = recoveryLock.withLock { tracked { enableUnlocked() } }

    suspend fun tryEnable(): EnableResult? = tryAction { enableUnlocked() }

    private suspend fun enableUnlocked(): EnableResult {
        if (!canEnable()) return EnableResult.NoWifiOrOldAndroid

        var paired = prefs.pairedTls.first()
        var wroteAdbWifi = false
        if (!paired && settings.getInt(SettingsReader.ADB_WIFI_ENABLED) == 1) {
            if (!probeWirelessTls()) return EnableResult.NeedsPairing
            prefs.setPairedTls(true)
            paired = true
        }

        try {
            store.setPendingRevokes(true)
            currentCoroutineContext().ensureActive()
            // The helper finishes granting even if its client disconnects. Wait for its reply
            // before reacting to cancellation so rollback cannot race the grant.
            val grant = withContext(NonCancellable) { commands.grantRebootRecovery() }
            currentCoroutineContext().ensureActive()
            if (grant !is ToolResult.Ok || !permissions.hasAll()) {
                turnOffAndRevoke()
                return if (grant == ToolResult.HelperDown) {
                    EnableResult.HelperDown
                } else {
                    EnableResult.GrantFailed
                }
            }

            if (!paired) {
                wroteAdbWifi = secureWriter.enableAdbWifi()
                if (!wroteAdbWifi || !probeWirelessTls()) {
                    turnOffAndRevoke()
                    return EnableResult.NeedsPairing
                }
                prefs.setPairedTls(true)
            }

            store.setEnabled(true)
            store.setPendingRevokes(false)
            store.setDailyRefreshFailed(false)
            jobs.scheduleDaily()
        } catch (e: CancellationException) {
            turnOffAndRevoke()
            throw e
        }

        return evaluateAndSyncNetwork(mayTriggerPrompt = !wroteAdbWifi)
    }

    suspend fun disable(): DisableResult = recoveryLock.withLock { tracked { disableUnlocked() } }

    suspend fun tryDisable(): DisableResult? = tryAction { disableUnlocked() }

    private suspend fun disableUnlocked(): DisableResult =
        if (turnOffAndRevoke()) DisableResult.Disabled else DisableResult.Deferred

    /** Retries recorded cleanup from process startup, even when no maintenance work is scheduled. */
    suspend fun retryPendingRevokes() {
        combine(store.enabled, store.pendingRevokes) { enabled, pending -> !enabled && pending }
            .distinctUntilChanged()
            .collect { pending ->
                if (pending) {
                    while (true) {
                        remoteRunning.first { !it }
                        if (runPendingRevokesIfNeeded(allowKill = true)) break
                        delay(REVOKE_RETRY_MS)
                    }
                }
            }
    }

    /**
     * Completes deferred permission revokes whenever the feature is disabled.
     * Returns true once all four recovery permissions are confirmed denied.
     */
    suspend fun runPendingRevokesIfNeeded(allowKill: Boolean): Boolean = recoveryLock.withLock {
        revokePermissionsIfDisabled(allowKill)
    }

    private suspend fun revokePermissionsIfDisabled(allowKill: Boolean): Boolean {
        if (store.enabled.first()) return true
        if (!permissions.hasAny()) {
            store.setPendingRevokes(false)
            return true
        }
        if (!store.pendingRevokes.first()) {
            store.setPendingRevokes(true)
        }
        if (allowKill) {
            if (remoteRunning.value) return false
            commands.revokeRebootRecovery()
        } else {
            if (permissions.hasSecureSettings()) {
                commands.revokeSecureSettings()
            }
            permissions.revokeLocationOnKill()
        }
        val cleared = !permissions.hasAny()
        if (cleared) store.setPendingRevokes(false)
        return cleared
    }

    /**
     * Refreshes allowed BSSID hashes from `adb-trusted-networks` while the feature is enabled,
     * so mesh nodes join automatically as they are marked "Always allow", and returns any active
     * setup notice for the Tools card.
     */
    suspend fun syncTrustedBssidsIfEnabled(): RecoveryNotice? = recoveryLock.withLock {
        if (isFireOs || !store.enabled.first()) return@withLock null
        syncTrustedFromHelper()
        when (val state = bssidReader.read()) {
            BssidState.LocationOff -> RecoveryNotice.NEEDS_LOCATION_SETTING
            BssidState.NotOnWifi -> null
            is BssidState.Found -> {
                val norm = TrustedBssids.normalizeBssid(state.bssid)
                val allowed = store.allowedBssidHashes.first()
                if (norm != null && sha256HexLower(norm) in allowed) {
                    null
                } else {
                    RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE
                }
            }
            BssidState.NoPermission, BssidState.Unknown -> RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE
        }
    }

    private suspend fun turnOffAndRevoke(): Boolean = withContext(NonCancellable) {
        // Record cleanup before switching Off, then clear trust and jobs before calling the helper.
        store.setPendingRevokes(true)
        store.setEnabled(false)
        store.clearAllowedBssidHashes()
        jobs.cancelAll()
        revokePermissionsIfDisabled(allowKill = false)
    }

    private suspend fun evaluateAndSyncNetwork(mayTriggerPrompt: Boolean): EnableResult {
        syncTrustedFromHelper()
        return when (val state = bssidReader.read()) {
            BssidState.LocationOff -> EnableResult.NeedsLocationSetting
            is BssidState.Found -> {
                val norm = TrustedBssids.normalizeBssid(state.bssid)
                val allowed = store.allowedBssidHashes.first()
                if (norm != null && sha256HexLower(norm) in allowed) {
                    EnableResult.Enabled
                } else {
                    handleUntrustedNetwork(mayTriggerPrompt)
                }
            }
            BssidState.NotOnWifi -> EnableResult.NoWifiOrOldAndroid
            BssidState.NoPermission, BssidState.Unknown -> handleUntrustedNetwork(mayTriggerPrompt)
        }
    }

    private fun handleUntrustedNetwork(mayTriggerPrompt: Boolean): EnableResult {
        val wirelessOn = settings.getInt(SettingsReader.ADB_WIFI_ENABLED) == 1
        return if (!wirelessOn && mayTriggerPrompt) {
            secureWriter.enableAdbWifi()
            EnableResult.NeedsAlwaysAllowPrompt
        } else {
            EnableResult.NeedsAlwaysAllowToggle
        }
    }

    private suspend fun syncTrustedFromHelper() {
        val res = commands.adbTrustedNetworks()
        if (res is ToolResult.Ok) {
            val hashes = res.value.mapNotNull { mac ->
                TrustedBssids.normalizeBssid(mac)?.let { sha256HexLower(it) }
            }.toSet()
            store.replaceAllowedBssidHashes(hashes)
        }
    }

    private companion object {
        const val REVOKE_RETRY_MS = 30_000L
    }
}
