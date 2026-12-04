package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.maintenance.BssidReader
import io.github.devjardins.sidespeed.maintenance.BssidState
import io.github.devjardins.sidespeed.maintenance.RebootRecoveryStore
import io.github.devjardins.sidespeed.maintenance.RecoveryOutcome
import io.github.devjardins.sidespeed.maintenance.SecureSettingsWriter
import io.github.devjardins.sidespeed.maintenance.sha256HexLower
import io.github.devjardins.sidespeed.ui.setup.SettingsReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RebootRecoveryControllerTest {
    private class FakeStore(
        initialEnabled: Boolean = false,
        initialHashes: Set<String> = emptySet(),
        initialPendingRevokes: Boolean = false,
    ) : RebootRecoveryStore {
        val enabledFlow = MutableStateFlow(initialEnabled)
        val hashesFlow = MutableStateFlow(initialHashes)
        val pendingFlow = MutableStateFlow(initialPendingRevokes)
        val lastFlow = MutableStateFlow<RecoveryOutcome?>(null)
        val dailyFailedFlow = MutableStateFlow(false)

        override val enabled: Flow<Boolean> = enabledFlow
        override suspend fun setEnabled(v: Boolean) { enabledFlow.value = v }
        override val allowedBssidHashes: Flow<Set<String>> = hashesFlow
        override suspend fun replaceAllowedBssidHashes(hashes: Set<String>) { hashesFlow.value = hashes }
        override suspend fun clearAllowedBssidHashes() { hashesFlow.value = emptySet() }
        override val pendingRevokes: Flow<Boolean> = pendingFlow
        override suspend fun setPendingRevokes(v: Boolean) { pendingFlow.value = v }
        override val lastRecovery: Flow<RecoveryOutcome?> = lastFlow
        override suspend fun setLastRecovery(v: RecoveryOutcome?) { lastFlow.value = v }
        override val dailyRefreshFailed: Flow<Boolean> = dailyFailedFlow
        override suspend fun setDailyRefreshFailed(v: Boolean) { dailyFailedFlow.value = v }
    }

    private class FakePrefs(tls: Boolean = true) : Prefs {
        val tlsState = MutableStateFlow(tls)
        override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setLanWarningAcked(v: Boolean) {}
        override val pairedTls: Flow<Boolean> = tlsState
        override suspend fun setPairedTls(v: Boolean) { tlsState.value = v }
        override fun lastCompile(pkg: String): Flow<LastCompile?> = MutableStateFlow(null)
        override suspend fun setLastCompile(pkg: String, value: LastCompile) {}
        override suspend fun clearLastCompile(pkg: String) {}
        override fun lastCompiles(): Flow<Map<String, LastCompile>> = MutableStateFlow(emptyMap())
        override val selfCompile: Flow<SelfCompile?> = MutableStateFlow(null)
        override suspend fun setSelfCompile(v: SelfCompile) {}
        override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOnBoxAdbRefusedBuild(build: String?) {}
    }

    private class FakePermissions(
        var secureSettings: Boolean = false,
        var location: Boolean = false,
    ) : RecoveryPermissions {
        var revokeOnKillCalls = 0
        override fun hasAll(): Boolean = secureSettings && location
        override fun hasAny(): Boolean = secureSettings || location
        override fun hasSecureSettings(): Boolean = secureSettings
        override fun revokeLocationOnKill() { revokeOnKillCalls++ }
    }

    private class FakeJobs : RecoveryJobScheduler {
        var scheduleDailyCalls = 0
        var cancelAllCalls = 0
        override fun scheduleDaily() { scheduleDailyCalls++ }
        override fun cancelAll() { cancelAllCalls++ }
    }

    private class FakeCommands(
        private val perms: FakePermissions,
        var grantResult: ToolResult<Unit> = ToolResult.Ok(Unit),
        var revokeSecureResult: ToolResult<Unit> = ToolResult.Ok(Unit),
        var revokeAllResult: ToolResult<Unit> = ToolResult.Ok(Unit),
        var trustedResult: ToolResult<List<String>> = ToolResult.Ok(listOf(BSSID_1)),
        var onRevokeCall: (suspend () -> Unit)? = null,
        private val beforeGrantCompletes: suspend () -> Unit = {},
    ) : RebootRecoveryCommands {
        val calls = mutableListOf<String>()

        override suspend fun grantRebootRecovery(): ToolResult<Unit> {
            calls += "grant"
            beforeGrantCompletes()
            if (grantResult is ToolResult.Ok) {
                perms.secureSettings = true
                perms.location = true
            }
            return grantResult
        }

        override suspend fun revokeSecureSettings(): ToolResult<Unit> {
            calls += "revoke-secure"
            onRevokeCall?.invoke()
            if (revokeSecureResult is ToolResult.Ok) {
                perms.secureSettings = false
            }
            return revokeSecureResult
        }

        override suspend fun revokeRebootRecovery(): ToolResult<Unit> {
            calls += "revoke-all"
            onRevokeCall?.invoke()
            if (revokeAllResult is ToolResult.Ok) {
                perms.secureSettings = false
                perms.location = false
            }
            return revokeAllResult
        }

        override suspend fun adbTrustedNetworks(): ToolResult<List<String>> {
            calls += "trusted"
            return trustedResult
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cancellingInFlightGrantKeepsCleanupPendingAndRevokesSecureSettings() = runTest {
        val perms = FakePermissions()
        val store = FakeStore()
        val finishGrant = CompletableDeferred<Unit>()
        var pendingAtGrant = false
        val commands = FakeCommands(perms, beforeGrantCompletes = {
            pendingAtGrant = store.pendingRevokes.first()
            finishGrant.await()
        })
        val ctrl = pairedController(store, perms, commands)

        val enabling = launch { ctrl.enable() }
        runCurrent()
        enabling.cancel()
        val retrying = launch { ctrl.runPendingRevokesIfNeeded(allowKill = false) }
        runCurrent()
        val retryFinishedDuringGrant = retrying.isCompleted
        finishGrant.complete(Unit)
        enabling.join()
        retrying.join()

        assertTrue("Cleanup must already be pending when the grant starts", pendingAtGrant)
        assertFalse("Cleanup must wait for the grant to finish", retryFinishedDuringGrant)
        assertFalse(store.enabled.first())
        assertTrue(store.pendingRevokes.first())
        assertEquals(listOf("grant", "revoke-secure"), commands.calls)
        assertFalse(perms.hasSecureSettings())
        assertTrue(perms.hasAny())
    }

    @Test fun enableWithHelperDownAndNoGrantsClearsPendingRevokes() = runTest {
        val perms = FakePermissions()
        val store = FakeStore()
        val commands = FakeCommands(perms, grantResult = ToolResult.HelperDown)
        val ctrl = pairedController(store, perms, commands)

        assertEquals(EnableResult.HelperDown, ctrl.enable())
        assertEquals(listOf("grant"), commands.calls)
        assertFalse(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertFalse(perms.hasAny())
    }

    @Test fun successfulEnableClearsPendingRevokes() = runTest {
        val perms = FakePermissions()
        val store = FakeStore()
        val commands = FakeCommands(perms, beforeGrantCompletes = {
            assertTrue(store.pendingRevokes.first())
        })
        val ctrl = pairedController(store, perms, commands)

        assertEquals(EnableResult.Enabled, ctrl.enable())
        assertTrue(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertTrue(perms.hasAll())
    }

    @Test fun enableRefusesWithoutPairingWhenTlsProbeFailsWithWirelessOn() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        var probes = 0
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; false },
        )
        assertEquals(EnableResult.NeedsPairing, ctrl.enable())
        assertEquals(1, probes)
        assertEquals(0, writes)
        assertTrue(commands.calls.isEmpty())
        assertFalse(perms.hasAny())
        assertFalse(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertFalse(prefs.pairedTls.first())
    }

    @Test fun unpairedWithWirelessOnAndSuccessfulTlsProbeSetsPairedTlsAndEnables() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        val jobs = FakeJobs()
        var probes = 0
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; true },
        )
        assertEquals(EnableResult.Enabled, ctrl.enable())
        assertEquals(1, probes)
        assertEquals(0, writes)
        assertTrue(prefs.pairedTls.first())
        assertTrue(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertEquals(1, jobs.scheduleDailyCalls)
    }

    @Test fun unpairedWithWirelessOffGrantsEnablesWifiProbesAndSetsPairedTls() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        val jobs = FakeJobs()
        val events = mutableListOf<String>()
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter {
                assertTrue(perms.hasSecureSettings())
                events += "enable-wifi"
                true
            },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = {
                assertTrue(store.pendingRevokes.first())
                assertFalse(store.enabled.first())
                events += "probe"
                true
            },
        )
        assertEquals(EnableResult.Enabled, ctrl.enable())
        assertEquals(listOf("enable-wifi", "probe"), events)
        assertTrue(prefs.pairedTls.first())
        assertTrue(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertEquals(1, jobs.scheduleDailyCalls)
    }

    @Test fun unpairedWithWirelessOffAndFailedProbeRollsBackAndReturnsNeedsPairing() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        val jobs = FakeJobs()
        var writes = 0
        var probes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; false },
        )
        assertEquals(EnableResult.NeedsPairing, ctrl.enable())
        assertEquals(1, writes)
        assertEquals(1, probes)
        assertFalse(prefs.pairedTls.first())
        assertFalse(store.enabled.first())
        assertFalse(perms.secureSettings)
        assertTrue(store.pendingRevokes.first())
        assertEquals(0, jobs.scheduleDailyCalls)

        // Once deferred revokes finish on stop/helper-up, zero permissions remain and pendingRevokes clears.
        assertTrue(ctrl.runPendingRevokesIfNeeded(allowKill = true))
        assertFalse(perms.hasAny())
        assertFalse(store.pendingRevokes.first())
    }

    @Test fun unpairedWithWirelessOffAndRefusedWifiWriteRollsBackWithoutProbing() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        var probes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { false },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; true },
        )
        assertEquals(EnableResult.NeedsPairing, ctrl.enable())
        assertEquals(0, probes)
        assertFalse(prefs.pairedTls.first())
        assertFalse(store.enabled.first())
        assertFalse(perms.secureSettings)
        assertTrue(store.pendingRevokes.first())
    }

    @Test fun unpairedWithWirelessOffAndCancelledProbeRollsBackBeforeRethrowing() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { throw CancellationException("left screen") },
        )
        var cancelled = false
        try {
            ctrl.enable()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(prefs.pairedTls.first())
        assertFalse(store.enabled.first())
        assertFalse(perms.secureSettings)
        assertTrue(store.pendingRevokes.first())
    }

    @Test fun unpairedWithWirelessOffAndUntrustedNetworkDoesNotDoubleWriteAdbWifi() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(emptyList()))
        val store = FakeStore()
        val prefs = FakePrefs(tls = false)
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = prefs,
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { true },
        )
        assertEquals(EnableResult.NeedsAlwaysAllowToggle, ctrl.enable())
        assertEquals(1, writes)
        assertTrue(prefs.pairedTls.first())
        assertTrue(store.enabled.first())
    }

    @Test fun alreadyPairedNeverProbesWirelessTls() = runTest {
        var probes = 0
        val permsOn = FakePermissions()
        val ctrlOn = RebootRecoveryController(
            commands = FakeCommands(permsOn),
            store = FakeStore(),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = permsOn,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; true },
        )
        assertEquals(EnableResult.Enabled, ctrlOn.enable())

        val permsOff = FakePermissions()
        val ctrlOff = RebootRecoveryController(
            commands = FakeCommands(permsOff),
            store = FakeStore(),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { true },
            permissions = permsOff,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            probeWirelessTls = { probes++; true },
        )
        assertEquals(EnableResult.Enabled, ctrlOff.enable())
        assertEquals(0, probes)
    }

    @Test fun enableRefusesOnEthernetOrAndroid10() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val ethCtrl = RebootRecoveryController(
            commands = commands,
            store = FakeStore(),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.NotOnWifi },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 34,
            isWifiConnected = { false },
        )
        assertFalse(ethCtrl.canEnable())
        assertEquals(EnableResult.NoWifiOrOldAndroid, ethCtrl.enable())

        val api29Ctrl = RebootRecoveryController(
            commands = commands,
            store = FakeStore(),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 29,
            isWifiConnected = { true },
        )
        assertFalse(api29Ctrl.canEnable())
        assertEquals(EnableResult.NoWifiOrOldAndroid, api29Ctrl.enable())
        assertTrue(commands.calls.isEmpty())
    }

    @Test fun recoveryOffWorksAfterEligibilityLoss() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms)
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        val jobs = FakeJobs()
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.NotOnWifi },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 34,
            isWifiConnected = { false },
        )
        assertFalse(ctrl.canEnable())
        val res = ctrl.tryDisable()
        assertEquals(DisableResult.Deferred, res)
        assertFalse(store.enabled.first())
        assertEquals(emptySet<String>(), store.allowedBssidHashes.first())
        assertEquals(1, jobs.cancelAllCalls)
        assertFalse(perms.secureSettings)
        assertEquals(1, perms.revokeOnKillCalls)
        assertTrue(store.pendingRevokes.first())
    }

    @Test fun grantFailureRollsBackAndLeavesSwitchOff() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms, grantResult = ToolResult.Failed("denied"))
        val store = FakeStore()
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(EnableResult.GrantFailed, ctrl.enable())
        assertFalse(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
    }

    @Test fun grantsSucceedPersistsEnabledEvenWhenAlwaysAllowPending() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(emptyList()))
        val store = FakeStore()
        val jobs = FakeJobs()
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(EnableResult.NeedsAlwaysAllowPrompt, ctrl.enable())
        assertTrue(store.enabled.first())
        assertFalse(store.pendingRevokes.first())
        assertEquals(1, jobs.scheduleDailyCalls)
        assertEquals(1, writes)
    }

    @Test fun notTrustedWithWirelessOnNeverTogglesOffAndReturnsToggleNotice() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(emptyList()))
        val store = FakeStore()
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(EnableResult.NeedsAlwaysAllowToggle, ctrl.enable())
        assertTrue(store.enabled.first())
        assertEquals(0, writes)
    }

    @Test fun notTrustedWithWirelessOffWritesOnceAndReturnsPromptNotice() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(emptyList()))
        val store = FakeStore()
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(EnableResult.NeedsAlwaysAllowPrompt, ctrl.enable())
        assertEquals(1, writes)
    }

    @Test fun locationOffStaysEnabledAndReturnsLocationNotice() = runTest {
        val perms = FakePermissions()
        val commands = FakeCommands(perms)
        val store = FakeStore()
        var writes = 0
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.LocationOff },
            settings = SettingsReader { 0 },
            secureWriter = SecureSettingsWriter { writes++; true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(EnableResult.NeedsLocationSetting, ctrl.enable())
        assertTrue(store.enabled.first())
        assertEquals(0, writes)
    }

    @Test fun recoveryOffPersistsBeforeExpectedRestart() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        val jobs = FakeJobs()
        val revokeStarted = CompletableDeferred<Unit>()
        val finishRevoke = CompletableDeferred<Unit>()
        val commands = FakeCommands(
            perms,
            onRevokeCall = {
                revokeStarted.complete(Unit)
                finishRevoke.await()
            },
        )
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = jobs,
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        val disable = async { ctrl.tryDisable() }
        revokeStarted.await()
        assertFalse(store.enabled.first())
        assertTrue(store.pendingRevokes.first())
        assertTrue(store.allowedBssidHashes.first().isEmpty())
        assertEquals(1, jobs.cancelAllCalls)
        assertTrue(ctrl.busy.value)
        assertNull(ctrl.tryEnable())
        assertEquals(listOf("revoke-secure"), commands.calls)
        finishRevoke.complete(Unit)
        assertEquals(DisableResult.Deferred, disable.await())
        assertFalse(ctrl.busy.value)
        assertEquals(1, perms.revokeOnKillCalls)
    }

    @Test fun disableWithHelperDownDefersRevokes() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(
            perms,
            revokeSecureResult = ToolResult.HelperDown,
            revokeAllResult = ToolResult.HelperDown,
        )
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(DisableResult.Deferred, ctrl.disable())
        assertFalse(store.enabled.first())
        assertTrue(store.pendingRevokes.first())
        assertTrue(perms.hasAny())
    }

    @Test fun runPendingRevokesRunsOnHelperUpAndClearsOnlyWhenDenied() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms)
        val store = FakeStore(initialEnabled = false, initialPendingRevokes = true)
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertTrue(ctrl.runPendingRevokesIfNeeded(allowKill = true))
        assertEquals(listOf("revoke-all"), commands.calls)
        assertFalse(perms.hasAny())
        assertFalse(store.pendingRevokes.first())
    }

    @Test fun runPendingRevokesRetainsFlagWhenHelperDownOrStillGranted() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms, revokeAllResult = ToolResult.HelperDown)
        val store = FakeStore(initialEnabled = false, initialPendingRevokes = true)
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertFalse(ctrl.runPendingRevokesIfNeeded(allowKill = true))
        assertTrue(store.pendingRevokes.first())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun startupRetriesPendingRevokesWhenHelperReturns() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val store = FakeStore(initialPendingRevokes = true)
        val commands = FakeCommands(perms, revokeAllResult = ToolResult.HelperDown)
        val ctrl = pairedController(store, perms, commands)

        backgroundScope.launch { ctrl.retryPendingRevokes() }
        runCurrent()
        assertEquals(listOf("revoke-all"), commands.calls)
        assertTrue(store.pendingRevokes.first())

        commands.revokeAllResult = ToolResult.Ok(Unit)
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertEquals(listOf("revoke-all", "revoke-all"), commands.calls)
        assertFalse(store.pendingRevokes.first())
        assertFalse(perms.hasAny())
    }

    @Test fun syncTrustedBssidsAddsNewMeshNodesAndClearsNoticeOnReturn() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(listOf(BSSID_1)))
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        var currentBssid: BssidState = BssidState.Found(BSSID_2)
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { currentBssid },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )

        // New mesh node not yet in dumpsys adb -> notice asks user to toggle Always allow
        assertEquals(RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE, ctrl.syncTrustedBssidsIfEnabled())

        // User ticks Always allow on the new mesh node and returns -> sync adds hash & clears notice
        commands.trustedResult = ToolResult.Ok(listOf(BSSID_1, BSSID_2))
        assertNull(ctrl.syncTrustedBssidsIfEnabled())
        assertTrue(sha256HexLower(BSSID_2) in store.allowedBssidHashes.first())
    }

    @Test fun successfulSyncRemovesNetworksAndroidNoLongerTrusts() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(listOf(BSSID_2)))
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        val ctrl = pairedController(store, perms, commands)

        assertEquals(RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE, ctrl.syncTrustedBssidsIfEnabled())
        assertEquals(setOf(sha256HexLower(BSSID_2)), store.allowedBssidHashes.first())
    }

    @Test fun successfulEmptySyncClearsAllNetworks() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms, trustedResult = ToolResult.Ok(emptyList()))
        val store = FakeStore(initialEnabled = true, initialHashes = setOf(sha256HexLower(BSSID_1)))
        val ctrl = pairedController(store, perms, commands)

        assertEquals(RecoveryNotice.NEEDS_ALWAYS_ALLOW_TOGGLE, ctrl.syncTrustedBssidsIfEnabled())
        assertTrue(store.allowedBssidHashes.first().isEmpty())
    }

    @Test fun failedTrustedNetworkSyncKeepsStoredHashes() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val commands = FakeCommands(perms, trustedResult = ToolResult.Failed("could not read networks"))
        val hashes = setOf(sha256HexLower(BSSID_1), sha256HexLower(BSSID_2))
        val store = FakeStore(initialEnabled = true, initialHashes = hashes)
        val ctrl = pairedController(store, perms, commands)

        assertNull(ctrl.syncTrustedBssidsIfEnabled())
        assertEquals(hashes, store.allowedBssidHashes.first())
    }

    @Test fun hasPendingSecureSettingsRevokeReflectsHelperAvailabilityOnDisable() = runTest {
        val permsUp = FakePermissions(secureSettings = true, location = true)
        val ctrlUp = RebootRecoveryController(
            commands = FakeCommands(permsUp),
            store = FakeStore(initialEnabled = true),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = permsUp,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(DisableResult.Deferred, ctrlUp.disable())
        assertFalse(ctrlUp.hasPendingSecureSettingsRevoke())

        val permsDown = FakePermissions(secureSettings = true, location = true)
        val ctrlDown = RebootRecoveryController(
            commands = FakeCommands(permsDown, revokeSecureResult = ToolResult.HelperDown),
            store = FakeStore(initialEnabled = true),
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = permsDown,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )
        assertEquals(DisableResult.Deferred, ctrlDown.disable())
        assertTrue(ctrlDown.hasPendingSecureSettingsRevoke())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun retryPendingRevokesWaitsWhileRemoteJobRuns() = runTest {
        val perms = FakePermissions(secureSettings = true, location = true)
        val store = FakeStore(initialPendingRevokes = true)
        val commands = FakeCommands(perms, revokeAllResult = ToolResult.Ok(Unit))
        val remoteRunning = MutableStateFlow(true)
        val ctrl = RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
            remoteRunning = remoteRunning,
        )

        backgroundScope.launch { ctrl.retryPendingRevokes() }
        runCurrent()
        assertTrue(commands.calls.isEmpty())
        assertTrue(store.pendingRevokes.first())

        remoteRunning.value = false
        runCurrent()
        assertEquals(listOf("revoke-all"), commands.calls)
        assertFalse(store.pendingRevokes.first())
    }

    private fun pairedController(store: FakeStore, perms: FakePermissions, commands: FakeCommands) =
        RebootRecoveryController(
            commands = commands,
            store = store,
            prefs = FakePrefs(tls = true),
            bssidReader = BssidReader { BssidState.Found(BSSID_1) },
            settings = SettingsReader { 1 },
            secureWriter = SecureSettingsWriter { true },
            permissions = perms,
            jobs = FakeJobs(),
            isFireOs = false,
            sdkInt = 35,
            isWifiConnected = { true },
        )

    private companion object {
        const val BSSID_1 = "02:15:b2:00:00:01"
        const val BSSID_2 = "aa:bb:cc:dd:ee:02"
    }
}
