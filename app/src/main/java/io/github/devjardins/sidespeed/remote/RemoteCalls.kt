package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.status.RemoteCallResult
import io.github.devjardins.sidespeed.tools.AnimationLevel
import io.github.devjardins.sidespeed.tools.Animations
import io.github.devjardins.sidespeed.tools.CheckupResult
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.Cleanup
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.DeviceMatch
import io.github.devjardins.sidespeed.tools.EnableResult
import io.github.devjardins.sidespeed.tools.Extras
import io.github.devjardins.sidespeed.tools.ExtrasActionResult
import io.github.devjardins.sidespeed.tools.ExtrasMatchResult
import io.github.devjardins.sidespeed.tools.ExtrasRunStop
import io.github.devjardins.sidespeed.tools.FixAction
import io.github.devjardins.sidespeed.tools.FixOutcome
import io.github.devjardins.sidespeed.tools.GoogleTvStockLauncherPkgs
import io.github.devjardins.sidespeed.tools.HomeResult
import io.github.devjardins.sidespeed.tools.HomeSwitcher
import io.github.devjardins.sidespeed.tools.RebootRecoveryController
import io.github.devjardins.sidespeed.tools.ToolResult
import io.github.devjardins.sidespeed.tools.isExcludedHome
import io.github.devjardins.sidespeed.tools.parseHomeComponent
import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Validates requests before touching TV state and runs long actions in [RemoteJobs]. */
class RemoteCalls(
    private val checkup: CheckupSource,
    private val jobs: RemoteJobs,
    private val reads: RemoteReads? = null,
    private val cleanup: Cleanup? = null,
    private val animations: Animations? = null,
    private val homeSwitcher: HomeSwitcher? = null,
    private val homeCompileBusy: () -> Boolean = { false },
    private val extras: (() -> Extras)? = null,
    private val recovery: RebootRecoveryController? = null,
    private val device: DeviceMatch? = null,
    private val setCleanupThreshold: (suspend (CleanupThreshold) -> Unit)? = null,
    private val ownPackage: String = "",
) {
    suspend fun call(method: String, arg: String?, extras: Map<String, Any?> = emptyMap()): RemoteCallResult {
        validateCall(method, arg, extras)?.let { return refuse(it) }
        return when (method) {
            RemoteWire.METHOD_CHECKUP_REFRESH -> startRefresh()
            RemoteWire.METHOD_CHECKUP_FIX -> startFix(arg!!)
            RemoteWire.METHOD_CHECKUP_FIX_ALL -> startFixAll()
            RemoteWire.METHOD_CLEANUP_NOW -> startCleanup()
            RemoteWire.METHOD_CLEANUP_THRESHOLD -> changeCleanupThreshold(arg!!)
            RemoteWire.METHOD_ANIMATIONS_SET -> startAnimations(arg!!)
            RemoteWire.METHOD_ANIMATIONS_RESTORE -> startAnimations(null)
            RemoteWire.METHOD_HOME_MAKE -> startHome(arg!!)
            RemoteWire.METHOD_HOME_BACK -> startHome(null)
            RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON ->
                startExtras(method, arg!!.split(';'), extras[RemoteWire.EXTRA_VARIANT] as String)
            RemoteWire.METHOD_EXTRAS_RESTORE_ALL -> startExtras(method)
            RemoteWire.METHOD_EXTRAS_SUGGESTION -> decideSuggestion(arg!!)
            RemoteWire.METHOD_RECOVERY_ON -> startRecovery()
            RemoteWire.METHOD_RECOVERY_OFF -> disableRecovery()
            else -> refuse(RemoteWire.ERR_UNKNOWN_METHOD)
        }
    }

    private fun startRefresh(): RemoteCallResult {
        if (checkup.isBusy) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_CHECKUP
        val action = RemoteWire.ACTION_REFRESH
        return startJob(topic, action) {
            done(topic, action, if (checkup.tryRefresh()) RemoteWire.CODE_OK else RemoteWire.ERR_BUSY)
        }
    }

    private fun startFix(token: String): RemoteCallResult {
        val action = when (token) {
            RemoteWire.FIX_CLEAN_UP -> FixAction.CLEAN_UP
            RemoteWire.FIX_OPTIMIZE_NOW -> FixAction.OPTIMIZE_NOW
            RemoteWire.FIX_RETRY_FAILED -> FixAction.RETRY_FAILED
            RemoteWire.FIX_RESTORE_APP -> FixAction.RESTORE_APP
            else -> return refuse(RemoteWire.ERR_INVALID_ARG)
        }
        val current = checkup.result.value as? CheckupResult.Findings
            ?: return refuse(RemoteWire.ERR_NOT_SHOWING)
        if (current.items.none { it.fix == action }) return refuse(RemoteWire.ERR_NOT_SHOWING)
        val cleansSpace = action == FixAction.CLEAN_UP
        if (checkup.isBusy || (cleansSpace && cleanup?.running?.value == true)) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_CHECKUP
        val locks = if (cleansSpace) checkupAndSpace else setOf(topic)
        return startJob(topic, token, locks) {
            val result = outcomeSlot(token, checkup.tryFix(action))
            if (cleansSpace) refreshSpaceAndHealth()
            result
        }
    }

    private fun startFixAll(): RemoteCallResult {
        if (checkup.isBusy || cleanup?.running?.value == true) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_CHECKUP
        val action = RemoteWire.ACTION_FIX_ALL
        return startJob(topic, action, checkupAndSpace) { report ->
            val outcomes = checkup.tryFixAll { fix, outcome ->
                report(outcomeSlot(fix.name.lowercase(), outcome))
            }
            if (outcomes?.any { (fix, _) -> fix == FixAction.CLEAN_UP } == true) refreshSpaceAndHealth()
            done(topic, action, if (outcomes == null) RemoteWire.ERR_BUSY else RemoteWire.CODE_OK)
        }
    }

    private fun outcomeSlot(action: String, outcome: FixOutcome?): JobSlot {
        val code = when (outcome) {
            null, FixOutcome.Busy -> RemoteWire.ERR_BUSY
            is FixOutcome.Freed -> RemoteWire.CODE_FREED
            is FixOutcome.Queued -> RemoteWire.CODE_QUEUED
            FixOutcome.Restored -> RemoteWire.CODE_RESTORED
            FixOutcome.HelperDown -> RemoteWire.CODE_HELPER_DOWN
            is FixOutcome.Failed -> cleanupSkipCode(outcome.code) ?: RemoteWire.CODE_FAILED
            FixOutcome.Opened -> RemoteWire.CODE_OK
        }
        return done(RemoteWire.TOPIC_CHECKUP, action, code).copy(
            bytes = (outcome as? FixOutcome.Freed)?.bytes,
            count = (outcome as? FixOutcome.Queued)?.count,
        )
    }

    private fun startCleanup(): RemoteCallResult {
        val controller = cleanup ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.running.value) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_SPACE
        val action = RemoteWire.ACTION_CLEANUP_NOW
        return startJob(topic, action) {
            val record = controller.tryCleanNow()
            val code = if (record == null) RemoteWire.ERR_BUSY
            else cleanupSkipCode(record.skipped) ?: RemoteWire.CODE_FREED
            refreshSpaceAndHealth()
            sampleAfterAction { checkup.tryRefresh() }
            done(topic, action, code).copy(bytes = record?.freedBytes)
        }
    }

    private suspend fun changeCleanupThreshold(token: String): RemoteCallResult {
        val set = setCleanupThreshold ?: return refuse(RemoteWire.ERR_NOT_READY)
        val threshold = CleanupThreshold.entries.single { it.toWireToken() == token }
        set(threshold)
        sampleAfterAction { reads?.refreshSpace() }
        return RemoteCallResult(ok = true)
    }

    private fun startAnimations(token: String?): RemoteCallResult {
        val controller = animations ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.busy.value) return refuse(RemoteWire.ERR_BUSY)
        val level = when (token) {
            RemoteWire.ANIM_NORMAL -> AnimationLevel.NORMAL
            RemoteWire.ANIM_FASTER -> AnimationLevel.FASTER
            RemoteWire.ANIM_OFF -> AnimationLevel.OFF
            else -> null
        }
        val topic = RemoteWire.TOPIC_ANIMATIONS
        val action = if (level == null) RemoteWire.ACTION_ANIMATIONS_RESTORE else RemoteWire.ACTION_ANIMATIONS_SET
        return startJob(topic, action) {
            val result = if (level == null) controller.tryRestore() else controller.tryApply(level)
            val code = when (result) {
                null -> RemoteWire.ERR_BUSY
                is ToolResult.Ok -> RemoteWire.CODE_OK
                ToolResult.HelperDown -> RemoteWire.CODE_HELPER_DOWN
                ToolResult.HelperOutdated -> RemoteWire.CODE_HELPER_OUTDATED
                ToolResult.Refused -> RemoteWire.CODE_REFUSED
                is ToolResult.Failed -> RemoteWire.CODE_FAILED
            }
            sampleAfterAction { reads?.refreshAnimations() }
            done(topic, action, code)
        }
    }

    private suspend fun startHome(target: String?): RemoteCallResult {
        val controller = homeSwitcher ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.isFireOs) return refuse(RemoteWire.CODE_FIRE_OS)
        val component = if (target == null) null else {
            val parsed = parseHomeComponent(target) ?: return refuse(RemoteWire.ERR_INVALID_ARG)
            if (isExcludedHome(parsed.pkg, parsed.cls, ownPackage) ||
                withContext(Dispatchers.IO) { controller.launchers().none { it.component == parsed } }
            ) return refuse(RemoteWire.ERR_INVALID_ARG)
            parsed
        }
        if (controller.busy.value || homeCompileBusy()) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_HOME
        val action = if (component == null) RemoteWire.ACTION_HOME_BACK else RemoteWire.ACTION_HOME_MAKE
        return startJob(topic, action) {
            val result = if (component == null) controller.tryBackToStock() else controller.tryMakeHome(component)
            val code = when (result) {
                null -> RemoteWire.ERR_BUSY
                is HomeResult.Ok -> RemoteWire.CODE_OK
                HomeResult.CouldntChange ->
                    if (controller.currentWithFallback()?.pkg in GoogleTvStockLauncherPkgs) {
                        RemoteWire.CODE_COULDNT_CHANGE_GOOGLE_TV
                    } else RemoteWire.CODE_COULDNT_CHANGE
                HomeResult.NoOriginal -> RemoteWire.CODE_NO_ORIGINAL
                HomeResult.StockDisabledElsewhere -> RemoteWire.CODE_STOCK_DISABLED_ELSEWHERE
                HomeResult.FireOs -> RemoteWire.CODE_FIRE_OS
                HomeResult.HelperDown -> RemoteWire.CODE_HELPER_DOWN
                HomeResult.HelperOutdated -> RemoteWire.CODE_HELPER_OUTDATED
                HomeResult.Refused -> RemoteWire.CODE_REFUSED
                is HomeResult.Failed -> RemoteWire.CODE_FAILED
            }
            sampleAfterAction { reads?.refreshHome() }
            sampleAfterAction { reads?.refreshExtras() }
            done(topic, action, code)
        }
    }

    private suspend fun startExtras(
        method: String,
        packages: List<String> = emptyList(),
        variant: String? = null,
    ): RemoteCallResult {
        val controller = withContext(Dispatchers.IO) { extras?.invoke() } ?: return refuse(RemoteWire.ERR_NOT_READY)
        val tv = device ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (variant != null) {
            val matched = effectiveExtrasMatch(controller, tv) as? ExtrasMatchResult.Matched
            if (matched?.variants?.any { it.variant == variant } != true) return refuse(RemoteWire.ERR_NOT_SHOWING)
        }
        if (controller.busy.value) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_EXTRAS
        val action = when (method) {
            RemoteWire.METHOD_EXTRAS_OFF -> RemoteWire.ACTION_EXTRAS_OFF
            RemoteWire.METHOD_EXTRAS_ON -> RemoteWire.ACTION_EXTRAS_ON
            else -> RemoteWire.ACTION_EXTRAS_RESTORE_ALL
        }
        return startJob(topic, action) {
            val result = when (method) {
                RemoteWire.METHOD_EXTRAS_OFF -> controller.tryTurnOff(variant!!, packages, tv)
                RemoteWire.METHOD_EXTRAS_ON -> controller.tryTurnOn(variant!!, packages, tv)
                else -> controller.tryRestoreEverything()
            }
            val code = when (result) {
                ExtrasActionResult.Busy -> RemoteWire.ERR_BUSY
                ExtrasActionResult.InvalidSelection -> RemoteWire.ERR_NOT_SHOWING
                ExtrasActionResult.ProtectionCheckFailed -> RemoteWire.CODE_PROTECTION_FAILED
                is ExtrasActionResult.HelperBlocked -> result.stop.toWireCode()
                is ExtrasActionResult.Done -> result.stop?.toWireCode() ?: RemoteWire.CODE_OK
            }
            val counts = result as? ExtrasActionResult.Done
            val failures = counts?.failedByPkg.orEmpty().mapValues { (_, reason) ->
                if (reason == UiText.Res(R.string.extras_row_refused)) RemoteWire.CODE_REFUSED else RemoteWire.CODE_FAILED
            }
            sampleAfterAction { reads?.refreshExtras(variant, failures) }
            sampleAfterAction { reads?.refreshHome() }
            done(topic, action, code).copy(count = counts?.succeeded, failedCount = counts?.failed)
        }
    }

    private suspend fun decideSuggestion(arg: String): RemoteCallResult {
        val controller = withContext(Dispatchers.IO) { extras?.invoke() } ?: return refuse(RemoteWire.ERR_NOT_READY)
        val tv = device ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (jobs.snapshot().any { it.topic == RemoteWire.TOPIC_EXTRAS && it.running }) return refuse(RemoteWire.ERR_BUSY)
        val (accept, folder) = RemoteWire.parseExtrasSuggestion(arg)!!
        return when (controller.tryDecideSuggestion(accept, folder, tv)) {
            null -> refuse(RemoteWire.ERR_BUSY)
            false -> refuse(RemoteWire.ERR_NOT_SHOWING)
            true -> {
                reads?.scheduleExtrasRefresh()
                RemoteCallResult(ok = true)
            }
        }
    }

    private fun startRecovery(): RemoteCallResult {
        val controller = recovery ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.isFireOs) return refuse(RemoteWire.CODE_FIRE_OS)
        if (controller.busy.value) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.TOPIC_RECOVERY
        val action = RemoteWire.ACTION_RECOVERY_ON
        return startJob(topic, action) {
            val code = when (controller.tryEnable()) {
                null -> RemoteWire.ERR_BUSY
                EnableResult.Enabled -> RemoteWire.CODE_OK
                EnableResult.NeedsPairing -> RemoteWire.CODE_NEEDS_PAIRING
                EnableResult.NeedsLocationSetting -> RemoteWire.CODE_NEEDS_LOCATION_SETTING
                EnableResult.NeedsAlwaysAllowPrompt -> RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_PROMPT
                EnableResult.NeedsAlwaysAllowToggle -> RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_TOGGLE
                EnableResult.NoWifiOrOldAndroid -> RemoteWire.CODE_NO_WIFI_OR_OLD_ANDROID
                EnableResult.HelperDown -> RemoteWire.CODE_HELPER_DOWN
                EnableResult.GrantFailed -> RemoteWire.CODE_GRANT_FAILED
            }
            sampleAfterAction { reads?.refreshRecovery() }
            sampleAfterAction { reads?.refreshHealthOnce() }
            sampleAfterAction { checkup.tryRefresh() }
            done(topic, action, code)
        }
    }

    private suspend fun disableRecovery(): RemoteCallResult {
        val controller = recovery ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.isFireOs) return refuse(RemoteWire.CODE_FIRE_OS)
        if (jobs.snapshot().any { it.topic == RemoteWire.TOPIC_RECOVERY && it.running } ||
            controller.tryDisable() == null
        ) return refuse(RemoteWire.ERR_BUSY)
        // Off is already persisted. The disabled recovery sample skips helper I/O.
        // Refresh Health in the background so a helper ping cannot delay acknowledgment.
        sampleAfterAction { reads?.refreshRecovery() }
        reads?.scheduleHealthRefresh()
        return RemoteCallResult(ok = true)
    }

    private suspend fun refreshSpaceAndHealth() {
        sampleAfterAction { reads?.refreshSpace() }
        sampleAfterAction { reads?.refreshHealthOnce() }
    }

    private suspend fun sampleAfterAction(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A snapshot failure does not change the action's result.
        }
    }

    private fun startJob(
        topic: String,
        action: String,
        locks: Set<String> = setOf(topic),
        block: suspend ((JobSlot) -> Unit) -> JobSlot,
    ): RemoteCallResult = if (jobs.start(topic, action, locks, block)) {
        RemoteCallResult(ok = true, job = topic)
    } else refuse(RemoteWire.ERR_BUSY)

    private fun done(topic: String, action: String, code: String) =
        JobSlot(topic, action, running = false, code = code, startedMs = 0L)

    private fun refuse(code: String) = RemoteCallResult(ok = false, error = code)

    private fun ExtrasRunStop.toWireCode() = when (this) {
        ExtrasRunStop.HelperDown -> RemoteWire.CODE_HELPER_DOWN
        ExtrasRunStop.HelperOutdated -> RemoteWire.CODE_HELPER_OUTDATED
    }

    companion object {
        private val checkupAndSpace = setOf(RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_SPACE)

        fun validateCall(method: String, arg: String?, extras: Map<String, Any?> = emptyMap()): String? {
            val selection = method == RemoteWire.METHOD_EXTRAS_OFF || method == RemoteWire.METHOD_EXTRAS_ON
            if (!selection && extras.isNotEmpty()) return RemoteWire.ERR_INVALID_ARG
            val valid = when (method) {
                RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                RemoteWire.METHOD_HOME_BACK, RemoteWire.METHOD_EXTRAS_RESTORE_ALL,
                RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
                -> arg.isNullOrEmpty()
                RemoteWire.METHOD_CHECKUP_FIX -> arg in RemoteWire.RUNNABLE_FIXES
                RemoteWire.METHOD_CLEANUP_THRESHOLD -> arg in RemoteWire.CLEANUP_THRESHOLDS
                RemoteWire.METHOD_ANIMATIONS_SET -> arg in RemoteWire.SET_ANIMATION_LEVELS
                RemoteWire.METHOD_HOME_MAKE -> arg != null && RemoteWire.isValidHomeComponent(arg)
                RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON -> {
                    val variant = extras[RemoteWire.EXTRA_VARIANT] as? String
                    if (extras.size != 1 || variant == null || !RemoteWire.isValidExtrasVariant(variant) || arg == null) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    val packages = arg.split(';', limit = RemoteWire.MAX_EXTRAS_PACKAGES + 1)
                    packages.size <= RemoteWire.MAX_EXTRAS_PACKAGES &&
                        packages.all(PackageNames::isValid) && packages.toSet().size == packages.size
                }
                RemoteWire.METHOD_EXTRAS_SUGGESTION -> arg != null && RemoteWire.parseExtrasSuggestion(arg) != null
                else -> return RemoteWire.ERR_UNKNOWN_METHOD
            }
            return if (valid) null else RemoteWire.ERR_INVALID_ARG
        }
    }
}
