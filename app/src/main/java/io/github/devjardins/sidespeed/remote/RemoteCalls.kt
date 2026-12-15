package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.PkgVersion
import io.github.devjardins.sidespeed.compile.AppCompile
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.history.OpHistoryStore
import io.github.devjardins.sidespeed.history.STATE_READ_TIMEOUT_MS
import io.github.devjardins.sidespeed.launch.LaunchShareStore
import io.github.devjardins.sidespeed.maintenance.AutoOptimizeMode
import io.github.devjardins.sidespeed.maintenance.CompileFloor
import io.github.devjardins.sidespeed.sources.AssetGlob
import io.github.devjardins.sidespeed.sources.SourceActions
import io.github.devjardins.sidespeed.sources.SourceCheckResult
import io.github.devjardins.sidespeed.sources.SourceAddOutcome
import io.github.devjardins.sidespeed.sources.SourceLinkOutcome
import io.github.devjardins.sidespeed.sources.SourceCheck
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceStore
import io.github.devjardins.sidespeed.sources.SourceUrl
import io.github.devjardins.sidespeed.sources.SourceUrlResult
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.status.RemoteCallResult
import io.github.devjardins.sidespeed.tools.AnimationLevel
import io.github.devjardins.sidespeed.tools.Animations
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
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
import io.github.devjardins.sidespeed.tools.HomeCompileRunner
import io.github.devjardins.sidespeed.tools.HomeResult
import io.github.devjardins.sidespeed.tools.HomeSwitcher
import io.github.devjardins.sidespeed.tools.LaunchRunner
import io.github.devjardins.sidespeed.tools.RebootRecoveryController
import io.github.devjardins.sidespeed.tools.ShareOutcome
import io.github.devjardins.sidespeed.tools.ToolResult
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.tools.UiCompile
import io.github.devjardins.sidespeed.tools.benchmarkSubmission
import io.github.devjardins.sidespeed.tools.isExcludedHome
import io.github.devjardins.sidespeed.tools.parseHomeComponent
import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    // Phase 3 (Apps): the same actions the TV's My Apps, Compile and About screens run.
    private val setKeep: (suspend (pkg: String, on: Boolean) -> Unit)? = null,
    private val setAutoMode: (suspend (AutoOptimizeMode) -> Unit)? = null,
    private val setLearnedPicks: (suspend (on: Boolean) -> Unit)? = null,
    private val setCompileFloor: (suspend (CompileFloor) -> Unit)? = null,
    private val setAppMode: (suspend (pkg: String, mode: CompileMode?) -> Unit)? = null,
    private val launchRunner: LaunchRunner? = null,
    private val homeCompileRunner: HomeCompileRunner? = null,
    private val appCompile: AppCompile? = null,
    private val appEntries: (() -> List<AppEntry>)? = null,
    private val appVersionOf: ((String) -> PkgVersion?)? = null,
    private val launchActivityOf: ((String) -> String?)? = null,
    private val appLabelOf: ((String) -> String?)? = null,
    private val benchmarkShares: BenchmarkShareRepository? = null,
    private val toolsStore: ToolsStore? = null,
    private val shareSettings: LaunchShareStore? = null,
    private val setLaunchReading: (suspend (on: Boolean) -> Unit)? = null,
    private val tvModel: String = "",
    private val androidApi: Int = 0,
    private val appVersion: String = "",
    private val socModel: String? = null,
    private val ramGb: Int? = null,
    // Update sources: the same actions, checks and store the TV's Sources screen uses.
    private val sourceActions: SourceActions? = null,
    private val sourceCheck: SourceCheck? = null,
    private val sourceStore: SourceStore? = null,
    /** The Compile screen's state read. SideSpeed's own package is allowed: this is a read. */
    private val readCompileState: (suspend (String) -> CompileState)? = null,
    /** Clears one app's History. Acknowledges without a job. */
    private val opHistory: OpHistoryStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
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
            RemoteWire.METHOD_KEEP_SET -> changeKeep(arg!!, extras[RemoteWire.EXTRA_KEEP] as Boolean)
            RemoteWire.METHOD_AUTO_MODE -> changeAutoMode(arg!!)
            RemoteWire.METHOD_AUTO_LEARNED -> changeAutoLearned(arg!!)
            RemoteWire.METHOD_APP_MODE -> changeAppMode(arg!!, extras[RemoteWire.EXTRA_MODE] as String)
            RemoteWire.METHOD_COMPILE_FLOOR -> changeCompileFloor(arg!!)
            RemoteWire.METHOD_LAUNCH_MEASURE -> startMeasure(arg!!)
            RemoteWire.METHOD_LAUNCH_COMPILE_TIMED -> startTimed(arg!!, extras[RemoteWire.EXTRA_MODE] as String)
            RemoteWire.METHOD_TRY_SPEED -> startTrySpeed(arg!!)
            RemoteWire.METHOD_SHARE_LAUNCH -> startShare(arg!!)
            RemoteWire.METHOD_LAUNCH_READING -> setReading(arg!!)
            RemoteWire.METHOD_SHARE_LAUNCHES -> setSharing(arg!!)
            RemoteWire.METHOD_REMOVE_SHARED -> startRemoveShared()
            RemoteWire.METHOD_SOURCE_ADD -> addSource(arg!!, extras[RemoteWire.EXTRA_URL] as String)
            RemoteWire.METHOD_SOURCE_REMOVE -> removeSource(arg!!)
            RemoteWire.METHOD_SOURCE_SET -> setSource(
                arg!!,
                extras[RemoteWire.EXTRA_PRERELEASE] as? Boolean,
                extras[RemoteWire.EXTRA_FILTER] as? String,
                extras[RemoteWire.EXTRA_AUTO] as? Boolean,
            )
            RemoteWire.METHOD_SOURCE_CHECK -> checkSources(arg)
            RemoteWire.METHOD_SOURCE_ADD_NEW -> addSourceNew(
                extras[RemoteWire.EXTRA_URL] as String,
                extras[RemoteWire.EXTRA_PKG] as? String,
            )
            RemoteWire.METHOD_SOURCE_LINK -> linkSource(
                arg!!,
                extras[RemoteWire.EXTRA_PKG] as String,
                extras[RemoteWire.EXTRA_VERSION_CODE] as Long,
            )
            RemoteWire.METHOD_STATE_REFRESH -> startStateRefresh(arg!!)
            RemoteWire.METHOD_OPS_CLEAR -> clearOps(arg!!)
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

    /** Ticks or unticks one keep box, then starts the service like the TV's My Apps row. Quick. */
    private suspend fun changeKeep(pkg: String, on: Boolean): RemoteCallResult {
        val set = setKeep ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        set(pkg, on)
        sampleAfterAction { reads?.refreshApps() }
        return RemoteCallResult(ok = true)
    }

    /** Sets the Auto-optimize mode, then starts the service like the TV's screen. Quick. */
    private suspend fun changeAutoMode(token: String): RemoteCallResult {
        val set = setAutoMode ?: return refuse(RemoteWire.ERR_NOT_READY)
        set(AutoOptimizeMode.valueOf(token.uppercase()))
        sampleAfterAction { reads?.refreshApps() }
        return RemoteCallResult(ok = true)
    }

    /** Turns learned compile picks on or off, like the TV's Auto-optimize switch. Quick. */
    private suspend fun changeAutoLearned(token: String): RemoteCallResult {
        val set = setLearnedPicks ?: return refuse(RemoteWire.ERR_NOT_READY)
        set(token == RemoteWire.AUTO_LEARNED_ON)
        sampleAfterAction { reads?.refreshApps() }
        return RemoteCallResult(ok = true)
    }

    /** Sets the free-space floor, like the TV's Auto-optimize picker. Quick. */
    private suspend fun changeCompileFloor(token: String): RemoteCallResult {
        val set = setCompileFloor ?: return refuse(RemoteWire.ERR_NOT_READY)
        set(CompileFloor.valueOf(token.uppercase()))
        sampleAfterAction { reads?.refreshApps() }
        return RemoteCallResult(ok = true)
    }

    /** Sets or clears one app's manual compile-mode override (`auto`, `speed`, or `speed_profile`). Quick. */
    private suspend fun changeAppMode(pkg: String, modeToken: String): RemoteCallResult {
        val set = setAppMode ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        val mode = when (modeToken) {
            RemoteWire.APP_MODE_SPEED -> CompileMode.SPEED
            RemoteWire.APP_MODE_SPEED_PROFILE -> CompileMode.SPEED_PROFILE
            RemoteWire.APP_MODE_AUTO -> null
            else -> return refuse(RemoteWire.ERR_INVALID_ARG)
        }
        set(pkg, mode)
        sampleAfterAction { reads?.refreshApps() }
        return RemoteCallResult(ok = true)
    }

    /** The compile the runners report through: the same compile the TV screen passes. */
    private fun uiCompile(recordChoice: Boolean): UiCompile? {
        val compile = appCompile ?: return null
        return { pkg, mode ->
            if (recordChoice) compile.record(pkg.value, mode)
            compile.compile(pkg, mode, appLabelOf?.invoke(pkg.value) ?: pkg.value)
        }
    }

    private suspend fun listed(pkg: String): Boolean =
        withContext(Dispatchers.IO) { appEntries?.invoke()?.any { it.packageName == pkg } } == true

    private suspend fun launchable(pkg: String): Boolean =
        withContext(Dispatchers.IO) { launchActivityOf?.invoke(pkg) } != null

    /** Measures one app's launch time, like the Compile screen's Measure now. */
    private suspend fun startMeasure(pkg: String): RemoteCallResult {
        val runner = launchRunner ?: return refuse(RemoteWire.ERR_NOT_READY)
        val compile = uiCompile(recordChoice = false) ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        if (!launchable(pkg)) return refuse(RemoteWire.ERR_NOT_SHOWING)
        if (runner.isBusy() || homeCompileRunner?.isBusy() == true) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.JOB_TOPIC_LAUNCH
        return startJob(topic, RemoteWire.ACTION_LAUNCH_MEASURE, setOf(topic)) {
            val job = runner.measure(PackageName.parse(pkg)!!, compile)
                ?: return@startJob done(topic, RemoteWire.ACTION_LAUNCH_MEASURE, RemoteWire.ERR_BUSY)
            job.join()
            sampleAfterAction { reads?.refreshApps() }
            done(topic, RemoteWire.ACTION_LAUNCH_MEASURE, RemoteWire.CODE_OK)
        }
    }

    /** Times one app's launch before and after a compile, like the TV's timed Start compile. */
    private suspend fun startTimed(pkg: String, modeToken: String): RemoteCallResult {
        val runner = launchRunner ?: return refuse(RemoteWire.ERR_NOT_READY)
        val compile = uiCompile(recordChoice = true) ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        if (!launchable(pkg)) return refuse(RemoteWire.ERR_NOT_SHOWING)
        if (runner.isBusy() || homeCompileRunner?.isBusy() == true) return refuse(RemoteWire.ERR_BUSY)
        val mode = if (modeToken == RemoteWire.TIMED_MODE_SPEED_PROFILE) CompileMode.SPEED_PROFILE else CompileMode.SPEED
        val topic = RemoteWire.JOB_TOPIC_LAUNCH
        return startJob(topic, RemoteWire.ACTION_LAUNCH_TIMED, setOf(topic)) {
            val job = runner.startTimed(PackageName.parse(pkg)!!, mode, compile)
                ?: return@startJob done(topic, RemoteWire.ACTION_LAUNCH_TIMED, RemoteWire.ERR_BUSY)
            job.join()
            sampleAfterAction { reads?.refreshApps() }
            done(topic, RemoteWire.ACTION_LAUNCH_TIMED, RemoteWire.CODE_OK)
        }
    }

    /** Runs the measured speed experiment for the current Home holder. */
    private suspend fun startTrySpeed(pkg: String): RemoteCallResult {
        val runner = homeCompileRunner ?: return refuse(RemoteWire.ERR_NOT_READY)
        val compile = uiCompile(recordChoice = false) ?: return refuse(RemoteWire.ERR_NOT_READY)
        val controller = homeSwitcher ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (controller.isFireOs) return refuse(RemoteWire.CODE_FIRE_OS)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        val current = withContext(Dispatchers.IO) { controller.currentWithFallback() }
        if (current == null || current.pkg != pkg) return refuse(RemoteWire.ERR_NOT_SHOWING)
        if (launchRunner?.isBusy() == true || runner.isBusy()) return refuse(RemoteWire.ERR_BUSY)
        val topic = RemoteWire.JOB_TOPIC_LAUNCH
        return startJob(topic, RemoteWire.ACTION_TRY_SPEED, setOf(topic, RemoteWire.TOPIC_HOME)) {
            val job = runner.start(PackageName.parse(pkg)!!, compile)
                ?: return@startJob done(topic, RemoteWire.ACTION_TRY_SPEED, RemoteWire.ERR_BUSY)
            job.join()
            sampleAfterAction { reads?.refreshApps() }
            done(topic, RemoteWire.ACTION_TRY_SPEED, RemoteWire.CODE_OK)
        }
    }

    /** Sends the stored launch result for one app. Refused when nothing is ready to send. */
    private suspend fun startShare(pkg: String): RemoteCallResult {
        val shares = benchmarkShares ?: return refuse(RemoteWire.ERR_NOT_READY)
        val store = toolsStore ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (!listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        val installed = withContext(Dispatchers.IO) { appVersionOf?.invoke(pkg) }
            ?: return refuse(RemoteWire.ERR_INVALID_ARG)
        val stored = store.launchResult(pkg).first() ?: return refuse(RemoteWire.ERR_NOT_SHOWING)
        val submission = benchmarkSubmission(
            stored, installed.versionCode, tvModel, androidApi, appVersion, shares.previewRemovalId(), socModel, ramGb,
        ) ?: return refuse(RemoteWire.ERR_NOT_SHOWING)
        if (store.benchmarkSharedAt(pkg).first() == stored.atMs) return refuse(RemoteWire.ERR_NOT_SHOWING)
        val topic = RemoteWire.JOB_TOPIC_SHARE
        return startJob(topic, RemoteWire.ACTION_SHARE_SEND, setOf(topic)) {
            val code = when (shares.send(submission, stored.atMs)) {
                ShareOutcome.Sent -> RemoteWire.CODE_OK
                ShareOutcome.Failed -> RemoteWire.CODE_FAILED
            }
            sampleAfterAction { reads?.refreshApps() }
            done(topic, RemoteWire.ACTION_SHARE_SEND, code)
        }
    }

    /** Removes every result this TV shared. */
    private fun startRemoveShared(): RemoteCallResult {
        val shares = benchmarkShares ?: return refuse(RemoteWire.ERR_NOT_READY)
        val topic = RemoteWire.JOB_TOPIC_SHARE
        return startJob(topic, RemoteWire.ACTION_SHARE_REMOVE, setOf(topic)) {
            val code = when (shares.removeAll()) {
                ShareOutcome.Sent -> RemoteWire.CODE_OK
                ShareOutcome.Failed -> RemoteWire.CODE_FAILED
            }
            sampleAfterAction { reads?.refreshApps() }
            done(topic, RemoteWire.ACTION_SHARE_REMOVE, code)
        }
    }

    /** Adds an update source for one installed app, like the TV's Sources screen. Quick. */
    private suspend fun addSource(pkg: String, url: String): RemoteCallResult {
        val actions = sourceActions ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg == ownPackage || !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        // Every non-added outcome (bad URL, wrong package, ineligible app, duplicate,
        // full) reads as invalid_arg: the wire carries no reason beyond the code.
        val added = actions.add(url, pkg) is SourceAddOutcome.Added
        if (!added) return refuse(RemoteWire.ERR_INVALID_ARG)
        sampleAfterAction { reads?.refreshSources() }
        return RemoteCallResult(ok = true)
    }

    /** Adds an update source for an app that isn't installed yet. Quick. */
    private suspend fun addSourceNew(url: String, pkg: String?): RemoteCallResult {
        val actions = sourceActions ?: return refuse(RemoteWire.ERR_NOT_READY)
        // Every non-added outcome (bad URL, expected package known, refused
        // package, duplicate, full) reads as invalid_arg: the wire carries no
        // reason beyond the code.
        val added = actions.addNew(url, pkg) is SourceAddOutcome.Added
        if (!added) return refuse(RemoteWire.ERR_INVALID_ARG)
        sampleAfterAction { reads?.refreshSources() }
        return RemoteCallResult(ok = true)
    }

    /** Links a Companion-installed app to its source and pins its signers. Quick. */
    private suspend fun linkSource(id: String, pkg: String, versionCode: Long): RemoteCallResult {
        val actions = sourceActions ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (sourceStore == null) return refuse(RemoteWire.ERR_NOT_READY)
        if (actions.link(id, pkg, versionCode) != SourceLinkOutcome.Linked) {
            return refuse(RemoteWire.ERR_INVALID_ARG)
        }
        sampleAfterAction { reads?.refreshSources() }
        return RemoteCallResult(ok = true)
    }

    /** Removes one update source by id. Quick. */
    private suspend fun removeSource(id: String): RemoteCallResult {
        val actions = sourceActions ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (sourceStore == null) return refuse(RemoteWire.ERR_NOT_READY)
        if (!knownSource(id) || !actions.remove(id)) return refuse(RemoteWire.ERR_INVALID_ARG)
        sampleAfterAction { reads?.refreshSources() }
        return RemoteCallResult(ok = true)
    }

    /**
     * Changes one source's pre-release flag, asset filter and/or auto-update
     * switch in one store write, like the TV's Sources screen. Quick. A
     * missing row (including one removed after the existence check above)
     * reads as invalid_arg, as does a refused auto-update switch-on.
     */
    private suspend fun setSource(
        id: String,
        prerelease: Boolean?,
        filter: String?,
        auto: Boolean?,
    ): RemoteCallResult {
        val actions = sourceActions ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (sourceStore == null) return refuse(RemoteWire.ERR_NOT_READY)
        if (!knownSource(id)) return refuse(RemoteWire.ERR_INVALID_ARG)
        if (!actions.applySettings(id, prerelease, filter?.ifEmpty { null }, setFilter = filter != null, auto = auto)) {
            return refuse(RemoteWire.ERR_INVALID_ARG)
        }
        sampleAfterAction { reads?.refreshSources() }
        return RemoteCallResult(ok = true)
    }

    /**
     * Checks update sources: every due source, or one source by id.
     * The single check awaits the whole check under the sources lock, so the
     * lock is held until the check really finishes; [SourceCheck] itself
     * serialises overlapping checks.
     */
    private fun checkSources(id: String?): RemoteCallResult {
        if (id == null && sourceCheck == null) return refuse(RemoteWire.ERR_NOT_READY)
        if (id != null && (sourceActions == null || sourceStore == null)) {
            return refuse(RemoteWire.ERR_NOT_READY)
        }
        val topic = RemoteWire.TOPIC_SOURCES
        return startJob(topic, RemoteWire.ACTION_SOURCES_CHECK, setOf(topic)) {
            if (id == null) {
                val checked = sourceCheck?.checkDue() ?: return@startJob done(
                    topic, RemoteWire.ACTION_SOURCES_CHECK, RemoteWire.ERR_NOT_READY,
                )
                sampleAfterAction { reads?.refreshSources() }
                done(topic, RemoteWire.ACTION_SOURCES_CHECK, RemoteWire.CODE_OK).copy(count = checked)
            } else {
                val actions = sourceActions ?: return@startJob done(
                    topic, RemoteWire.ACTION_SOURCES_CHECK, RemoteWire.ERR_NOT_READY,
                )
                if (!knownSource(id)) return@startJob done(
                    topic, RemoteWire.ACTION_SOURCES_CHECK, RemoteWire.ERR_INVALID_ARG,
                )
                // Awaits the whole check, so the sources lock stays held until
                // it really finishes. Only a stored result counts: a fresh
                // state (cooldown), a source removed mid-flight, no resolver,
                // or a spent rate-limit budget complete ok with a count of 0.
                val result = actions.checkNow(id)
                sampleAfterAction { reads?.refreshSources() }
                done(topic, RemoteWire.ACTION_SOURCES_CHECK, RemoteWire.CODE_OK)
                    .copy(count = if (result == SourceCheckResult.CHECKED) 1 else 0)
            }
        }
    }

    private suspend fun knownSource(id: String): Boolean =
        sourceStore?.sources?.first()?.any { it.id == id } == true

    /**
     * Reads one package's compile state, the same read the Compile screen runs.
     * One job per package. A timeout or a failed read stores [CompileState.UNKNOWN].
     * The job count is 1 when the read returns.
     */
    private suspend fun startStateRefresh(pkg: String): RemoteCallResult {
        val reader = readCompileState ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (pkg != ownPackage && !listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        val topic = RemoteWire.stateRefreshTopic(pkg)
        val action = RemoteWire.ACTION_STATE_REFRESH
        return startJob(topic, action, setOf(topic)) {
            val read = try {
                withTimeoutOrNull(STATE_READ_TIMEOUT_MS) { reader(pkg) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val at = clock()
            if (read == null) {
                reads?.recordCompileState(pkg, CompileState.UNKNOWN, at)
                done(topic, action, RemoteWire.COMPILE_STATE_UNKNOWN)
            } else {
                reads?.recordCompileState(pkg, read, at)
                done(topic, action, RemoteWire.CODE_OK).copy(count = 1)
            }
        }
    }

    /** Clears one listed app's History and acknowledges. No job. */
    private suspend fun clearOps(pkg: String): RemoteCallResult {
        val store = opHistory ?: return refuse(RemoteWire.ERR_NOT_READY)
        if (!listed(pkg)) return refuse(RemoteWire.ERR_INVALID_ARG)
        store.clear(pkg)
        reads?.dropCachedOps(pkg)
        return RemoteCallResult(ok = true)
    }

    /** Starts or stops reading launch times, like the TV's About toggle. Quick. */
    private suspend fun setReading(token: String): RemoteCallResult {
        val set = setLaunchReading ?: return refuse(RemoteWire.ERR_NOT_READY)
        set(token == RemoteWire.ARG_ON)
        return RemoteCallResult(ok = true)
    }

    /** Turns the daily launch-time sharing on or off, like the TV's About switch. Quick. */
    private suspend fun setSharing(token: String): RemoteCallResult {
        val settings = shareSettings ?: return refuse(RemoteWire.ERR_NOT_READY)
        settings.setShareLaunches(token == RemoteWire.ARG_ON)
        return RemoteCallResult(ok = true)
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
            val typedExtras = method == RemoteWire.METHOD_EXTRAS_OFF || method == RemoteWire.METHOD_EXTRAS_ON ||
                method == RemoteWire.METHOD_KEEP_SET || method == RemoteWire.METHOD_LAUNCH_COMPILE_TIMED ||
                method == RemoteWire.METHOD_APP_MODE || method == RemoteWire.METHOD_SOURCE_ADD ||
                method == RemoteWire.METHOD_SOURCE_SET || method == RemoteWire.METHOD_SOURCE_ADD_NEW ||
                method == RemoteWire.METHOD_SOURCE_LINK
            if (!typedExtras && extras.isNotEmpty()) return RemoteWire.ERR_INVALID_ARG
            val valid = when (method) {
                RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                RemoteWire.METHOD_HOME_BACK, RemoteWire.METHOD_EXTRAS_RESTORE_ALL,
                RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
                RemoteWire.METHOD_REMOVE_SHARED,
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
                RemoteWire.METHOD_KEEP_SET -> {
                    if (extras.size != 1 || extras[RemoteWire.EXTRA_KEEP] !is Boolean || arg == null) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    PackageNames.isValid(arg)
                }
                RemoteWire.METHOD_AUTO_MODE -> arg in RemoteWire.APPS_MODES
                RemoteWire.METHOD_AUTO_LEARNED -> arg in RemoteWire.AUTO_LEARNED_ARGS
                RemoteWire.METHOD_COMPILE_FLOOR -> arg in RemoteWire.FLOOR_TOKENS
                RemoteWire.METHOD_APP_MODE -> {
                    val mode = extras[RemoteWire.EXTRA_MODE] as? String
                    if (extras.size != 1 || mode == null || arg == null) return RemoteWire.ERR_INVALID_ARG
                    PackageNames.isValid(arg) && mode in RemoteWire.APP_MODE_CHOICES
                }
                RemoteWire.METHOD_LAUNCH_MEASURE, RemoteWire.METHOD_TRY_SPEED, RemoteWire.METHOD_SHARE_LAUNCH ->
                    arg != null && PackageNames.isValid(arg)
                RemoteWire.METHOD_LAUNCH_COMPILE_TIMED -> {
                    val mode = extras[RemoteWire.EXTRA_MODE] as? String
                    if (extras.size != 1 || mode == null || arg == null) return RemoteWire.ERR_INVALID_ARG
                    PackageNames.isValid(arg) && mode in RemoteWire.TIMED_MODES
                }
                RemoteWire.METHOD_LAUNCH_READING, RemoteWire.METHOD_SHARE_LAUNCHES ->
                    arg in RemoteWire.ON_OFF_ARGS
                RemoteWire.METHOD_SOURCE_ADD -> {
                    val url = extras[RemoteWire.EXTRA_URL] as? String
                    if (extras.size != 1 || url == null || arg == null || !PackageNames.isValid(arg)) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    // The raw extra travels as-is: no trimming leniency, so a
                    // whitespace-padded URL never reaches the parser.
                    if (url.length > SourceUrl.MAX_LENGTH || url.any { it < '!' || it > '~' }) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    when (val parsed = SourceUrl.parse(url)) {
                        is SourceUrlResult.Ok -> parsed.packageName == null || parsed.packageName == arg
                        is SourceUrlResult.Invalid -> false
                    }
                }
                RemoteWire.METHOD_SOURCE_ADD_NEW -> {
                    if (!extras.keys.all { it == RemoteWire.EXTRA_URL || it == RemoteWire.EXTRA_PKG }) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    // A present pkg extra keeps its exact type: an explicit
                    // null or a wrongly typed value is refused, not read as absent.
                    if (extras.containsKey(RemoteWire.EXTRA_PKG) && extras[RemoteWire.EXTRA_PKG] !is String) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    val url = extras[RemoteWire.EXTRA_URL] as? String
                    val pkg = extras[RemoteWire.EXTRA_PKG] as? String
                    if (url == null || !(arg == null || arg.isEmpty())) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    // The raw extra travels as-is: no trimming leniency, so a
                    // whitespace-padded URL never reaches the parser.
                    if (url.length > SourceUrl.MAX_LENGTH || url.any { it < '!' || it > '~' }) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    when (val parsed = SourceUrl.parse(url)) {
                        is SourceUrlResult.Ok -> {
                            val named = parsed.packageName
                            (parsed.kind != SourceKind.FDROID_REPO || named != null || pkg != null) &&
                                (named == null || PackageNames.isValid(named)) &&
                                (pkg == null || PackageNames.isValid(pkg)) &&
                                (named == null || pkg == null || named == pkg)
                        }
                        is SourceUrlResult.Invalid -> false
                    }
                }
                RemoteWire.METHOD_SOURCE_LINK -> {
                    val pkg = extras[RemoteWire.EXTRA_PKG] as? String
                    val versionCode = extras[RemoteWire.EXTRA_VERSION_CODE] as? Long
                    if (extras.size != 2 || pkg == null || versionCode == null) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    arg != null && RemoteWire.isValidSourceId(arg) &&
                        PackageNames.isValid(pkg) && versionCode > 0L
                }
                RemoteWire.METHOD_SOURCE_REMOVE ->
                    arg != null && RemoteWire.isValidSourceId(arg)
                RemoteWire.METHOD_SOURCE_SET -> {
                    if (arg == null || !RemoteWire.isValidSourceId(arg)) return RemoteWire.ERR_INVALID_ARG
                    if (!extras.keys.all {
                            it == RemoteWire.EXTRA_PRERELEASE || it == RemoteWire.EXTRA_FILTER ||
                                it == RemoteWire.EXTRA_AUTO
                        }
                    ) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    // Every present extra keeps its exact type: an explicit
                    // null for any key is refused, not read as absent.
                    if (extras.containsKey(RemoteWire.EXTRA_PRERELEASE) &&
                        extras[RemoteWire.EXTRA_PRERELEASE] !is Boolean
                    ) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    if (extras.containsKey(RemoteWire.EXTRA_FILTER) &&
                        extras[RemoteWire.EXTRA_FILTER] !is String
                    ) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    if (extras.containsKey(RemoteWire.EXTRA_AUTO) &&
                        extras[RemoteWire.EXTRA_AUTO] !is Boolean
                    ) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    // Checked above: a present extra has its exact type.
                    val filter = extras[RemoteWire.EXTRA_FILTER] as? String
                    if (extras[RemoteWire.EXTRA_PRERELEASE] == null && filter == null &&
                        extras[RemoteWire.EXTRA_AUTO] == null
                    ) {
                        return RemoteWire.ERR_INVALID_ARG
                    }
                    filter == null || filter.isEmpty() || AssetGlob.isValid(filter)
                }
                RemoteWire.METHOD_SOURCE_CHECK ->
                    arg == null || RemoteWire.isValidSourceId(arg)
                RemoteWire.METHOD_STATE_REFRESH, RemoteWire.METHOD_OPS_CLEAR ->
                    arg != null && PackageNames.isValid(arg)
                else -> return RemoteWire.ERR_UNKNOWN_METHOD
            }
            return if (valid) null else RemoteWire.ERR_INVALID_ARG
        }
    }
}
