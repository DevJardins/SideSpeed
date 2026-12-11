package io.github.devjardins.sidespeed.updates

import androidx.annotation.StringRes
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.helper.CommandAllowlist
import io.github.devjardins.sidespeed.helper.HelperMain
import io.github.devjardins.sidespeed.helper.InstallOutcome
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.update.ApkFacts
import io.github.devjardins.sidespeed.update.CONFIRM_POLL_MS
import io.github.devjardins.sidespeed.update.CONFIRM_TIMEOUT_MS
import io.github.devjardins.sidespeed.update.FallbackInstallOutcome
import io.github.devjardins.sidespeed.update.FallbackInstallStatus
import io.github.devjardins.sidespeed.update.FallbackResult
import io.github.devjardins.sidespeed.update.UpdateDownload
import io.github.devjardins.sidespeed.update.VerifyResult
import io.github.devjardins.sidespeed.update.sha256Hex
import io.github.devjardins.sidespeed.update.verifyNewInstall
import io.github.devjardins.sidespeed.update.verifyUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The per-app update flow's states. */
sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data class Downloading(val percent: Int) : AppUpdateUiState
    data object Checking : AppUpdateUiState
    /** A new install verified and waiting for the person to confirm. */
    data class ReadyToConfirm(val facts: InstallFacts) : AppUpdateUiState
    data object Installing : AppUpdateUiState
    /** Android owns the confirmation prompt until the committed session reports its result. */
    data object AwaitingConfirmation : AppUpdateUiState
    data class Done(val versionName: String) : AppUpdateUiState
    data class Failed(val reason: UiText) : AppUpdateUiState
}

/** What a new install will put on the TV, shown before the person confirms. */
data class InstallFacts(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: Set<String>,
)

/** The chosen candidate and its Compile card details, held through progress and retry. */
data class AppUpdateRequest(
    val pkg: String,
    val candidate: UpdateCandidate,
    val versionName: String,
    val sourceLabel: UiText? = null,
    val fileLink: Boolean = false,
    val pageLink: String? = null,
    val install: Boolean = false,
    val sourceId: String? = null,
    /** True for the daily job's silent installs: no prompt, no fallback, no new apps. */
    val unattended: Boolean = false,
)

data class AppUpdateProgress(val request: AppUpdateRequest, val state: AppUpdateUiState) {
    fun forPackage(pkg: String): AppUpdateProgress? = takeIf { request.pkg == pkg }
}

private const val APP_UPDATES_DIR = "app-updates"
private const val FALLBACK_TIMEOUT_MS = 15 * 60_000L

/** How long a verified first install waits for the person to confirm before going idle. */
internal const val CONFIRM_WAIT_MS = 10 * 60_000L

/**
 * Downloads, verifies and installs one sideloaded app update at a time. APKs live in
 * `cacheDir/app-updates/` only until the installer no longer needs them.
 *
 * One attempt slot covers both updates and source installs: [start] is a no-op while a job
 * runs, including while an install waits in [AppUpdateUiState.ReadyToConfirm]. After the
 * system installer is committed, [reset] only clears the card: a late result no longer shows,
 * but a confirmed first install still links its source when the installed package, version
 * and signers match the verified APK.
 */
class AppUpdater(
    private val download: UpdateDownload,
    private val readApkFacts: (File) -> ApkFacts?,
    private val installed: (pkg: String) -> Pair<Long, Set<String>>,
    /** The installed version name, read only when an update keeps the installed version code. */
    private val installedVersionName: (pkg: String) -> String? = { null },
    private val helperUp: suspend () -> Boolean,
    private val helperInstall: suspend (pkg: String, apk: File) -> InstallOutcome,
    private val fallbackInstall: suspend (apk: File) -> FallbackInstallOutcome,
    private val cacheDir: File,
    private val freeSpace: () -> Long = { cacheDir.usableSpace },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val statusResults: StateFlow<Map<Int, FallbackResult>> = FallbackInstallStatus.results,
    private val confirmTimeoutMs: Long = CONFIRM_TIMEOUT_MS,
    private val confirmWaitMs: Long = CONFIRM_WAIT_MS,
    private val confirmPollMs: Long = CONFIRM_POLL_MS,
    // A cut connection shares the helper's install deadline, since its install may still land.
    private val disconnectTimeoutMs: Long = HelperMain.INSTALL_WAIT_MS,
    private val isInstalled: (pkg: String) -> Boolean = { false },
    private val ownPackages: Set<String> = emptySet(),
    private val onInstalled: suspend (sourceId: String, pkg: String, signers: Set<String>) -> Unit = { _, _, _ -> },
    /**
     * Re-reads the store before an unattended helper handoff; a false answer (or a
     * throw) skips the install quietly. Null skips the check.
     */
    private val revalidateUnattended: (suspend (AppUpdateRequest) -> Boolean)? = null,
) {
    private val _progress = MutableStateFlow<AppUpdateProgress?>(null)
    val progress: StateFlow<AppUpdateProgress?> = _progress.asStateFlow()

    private var attempt = 0L
    private var job: Job? = null
    private var handedOffAttempt: Long? = null
    // Registered by the current attempt and detached immediately on reset.
    private var confirmGate: CompletableDeferred<Unit>? = null

    private val updateDir by lazy {
        File(cacheDir, APP_UPDATES_DIR).apply {
            // The first attempt also clears files left by a previous process.
            listFiles()?.forEach { runCatching { it.deleteRecursively() } }
            mkdirs()
        }
    }

    /** Starts the update unless the current job still owns the attempt. */
    @Synchronized
    fun start(request: AppUpdateRequest) {
        launchAttempt(request)
    }

    /**
     * Runs [request] (unattended) to its end, or returns null without starting when the slot is busy.
     * Cancellation stops the attempt until helper handoff. [onResult] runs in the updater's
     * scope, so a handed-off attempt still reports if the caller stops waiting.
     */
    suspend fun runUnattended(
        request: AppUpdateRequest,
        onResult: (AppUpdateUiState) -> Unit = {},
    ): AppUpdateUiState? {
        require(request.unattended)
        val caller = currentCoroutineContext()
        caller.ensureActive()
        val (launched, token) = launchAttempt(request, caller[Job], onResult) ?: return null
        return try {
            launched.await()
        } catch (e: CancellationException) {
            if (caller.isActive) return AppUpdateUiState.Idle
            synchronized(this) {
                if (token == attempt && handedOffAttempt != token) launched.cancel()
            }
            throw e
        }
    }

    /**
     * Starts [request] unless the current job still owns the attempt. One code path for
     * [start] and [runUnattended]. The caller can await the result of its own attempt.
     */
    @Synchronized
    private fun launchAttempt(
        request: AppUpdateRequest,
        caller: Job? = null,
        onResult: (AppUpdateUiState) -> Unit = {},
    ): Pair<Deferred<AppUpdateUiState>, Long>? {
        if (job?.isCompleted == false) return null
        val token = ++attempt
        val next = scope.async(start = CoroutineStart.LAZY) {
            val result = try {
                execute(token, request, caller)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed(R.string.update_error_failed)
            }
            currentCoroutineContext().ensureActive()
            synchronized(this@AppUpdater) {
                if (handedOffAttempt != token) caller?.ensureActive()
            }
            try {
                onResult(result)
            } finally {
                finish(token, result)
            }
            result
        }
        job = next
        _progress.value = AppUpdateProgress(request, AppUpdateUiState.Downloading(0))
        next.invokeOnCompletion { cause ->
            if (cause is CancellationException) finish(token, AppUpdateUiState.Idle)
        }
        next.start()
        return next to token
    }

    /** Cancels the waiter or download. An installer that already owns the APK can finish. */
    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    /** Confirms a verified new install waiting in [AppUpdateUiState.ReadyToConfirm]. Otherwise no-op. */
    @Synchronized
    fun confirmInstall() {
        if (_progress.value?.state is AppUpdateUiState.ReadyToConfirm) {
            confirmGate?.complete(Unit)
        }
    }

    /**
     * Cancels the current attempt when it waits for the person to confirm a first
     * install from [sourceId] (used when that source is removed: nothing can confirm
     * or cancel it any more). Never touches an install past the commit point
     * ([AppUpdateUiState.Installing] or [AppUpdateUiState.AwaitingConfirmation]).
     */
    @Synchronized
    fun cancelForSource(sourceId: String) {
        val current = _progress.value ?: return
        if (current.request.sourceId != sourceId) return
        when (current.state) {
            is AppUpdateUiState.Installing,
            is AppUpdateUiState.AwaitingConfirmation,
            -> return
            else -> job?.cancel()
        }
    }

    /** Invalidates ownership before cancelling, so late work cannot republish progress. */
    @Synchronized
    fun reset() {
        ++attempt
        val previous = job
        job = null
        confirmGate = null
        _progress.value = null
        previous?.cancel()
    }

    /** Reopening Compile clears a settled attempt. Android may still own a confirmation prompt. */
    @Synchronized
    fun resetIfIdle(pkg: String) {
        if (job?.isCompleted == false) return
        val current = _progress.value ?: return
        when (current.state) {
            AppUpdateUiState.AwaitingConfirmation -> Unit
            is AppUpdateUiState.Done, is AppUpdateUiState.Failed -> reset()
            else -> if (current.request.pkg != pkg) reset()
        }
    }

    @Synchronized
    private fun publish(token: Long, state: AppUpdateUiState) {
        if (token != attempt) return
        _progress.value = _progress.value?.copy(state = state)
    }

    @Synchronized
    private fun finish(token: Long, state: AppUpdateUiState) {
        if (token != attempt) return
        job = null
        if (state == AppUpdateUiState.Idle) _progress.value = null else publish(token, state)
    }

    /** Marks the handoff under the same lock used to cancel the waiting caller's attempt. */
    @Synchronized
    private fun beginHelperHandoff(token: Long, caller: Job?): Boolean {
        if (token != attempt) return false
        job?.ensureActive()
        caller?.ensureActive()
        handedOffAttempt = token
        return true
    }

    private suspend fun execute(token: Long, request: AppUpdateRequest, caller: Job?): AppUpdateUiState {
        val pkg = request.pkg
        val candidate = request.candidate
        val versionName = request.versionName
        // Unattended never installs a new app: fail before downloading anything.
        if (request.unattended && request.install) return failed(R.string.update_error_failed)
        if (!candidate.url.startsWith("https://")) {
            return failed(R.string.update_error_download_failed)
        }
        val size = candidate.size
        if (size != null && size !in 1..CommandAllowlist.MAX_UPDATE_BYTES) {
            return failed(R.string.update_error_download_failed)
        }
        if (size != null && size > freeSpace() / 2) return failed(R.string.update_error_no_space)

        // A reset can let a new attempt start while cancellation unwinds the previous one.
        val apk = File.createTempFile("update-", ".apk", updateDir)
        try {
            download.downloadTo(
                candidate.url, apk,
                maxBytes = size ?: CommandAllowlist.MAX_UPDATE_BYTES,
                onProgress = { publish(token, AppUpdateUiState.Downloading(it)) },
            ).getOrElse { return failed(R.string.update_error_download_failed) }

            publish(token, AppUpdateUiState.Checking)
            if (request.install) return executeInstall(token, request, apk)
            val (installedVersion, installedSigners) = try {
                installed(pkg)
            } catch (_: Exception) {
                return failed(R.string.update_error_read_installed)
            }
            val facts = readApkFacts(apk)
            // A release that keeps the installed version code is judged, and later confirmed, by name.
            val installedName = if (facts != null && facts.versionCode == installedVersion) {
                runCatching { installedVersionName(pkg) }.getOrNull()
            } else null
            when (
                val verdict = verifyUpdate(
                    sha256Hex(apk), candidate.sha256, facts,
                    installedVersion, installedSigners, pkg, candidate.versionCode,
                    checksumRequired = candidate.requireChecksum,
                    pinnedSigners = candidate.pinnedSigners,
                    installedVersionName = installedName,
                )
            ) {
                is VerifyResult.Ok -> Unit
                is VerifyResult.Rejected -> return AppUpdateUiState.Failed(verdict.reason)
            }
            val target = InstallTarget(
                checkNotNull(facts).versionCode,
                sameCodeName = facts.versionName.takeIf { facts.versionCode == installedVersion },
            )
            publish(token, AppUpdateUiState.Installing)
            val useHelper = helperUp()
            currentCoroutineContext().ensureActive()
            // The source may have been removed, un-opted, or re-resolved while the
            // APK downloaded: one last store read before the helper handoff, and a
            // quiet skip when it no longer wants this install.
            if (useHelper && request.unattended && request.sourceId != null) {
                val revalidate = revalidateUnattended
                if (revalidate != null) {
                    val stillWanted = try {
                        revalidate(request)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    currentCoroutineContext().ensureActive()
                    if (!stillWanted) return AppUpdateUiState.Idle
                }
            }
            val outcome = if (useHelper) {
                if (request.unattended && !beginHelperHandoff(token, caller)) return AppUpdateUiState.Idle
                helperInstall(pkg, apk)
            } else {
                InstallOutcome.HelperDown
            }
            return when (outcome) {
                // HelperDown guarantees no APK body was sent. A disconnected install may still land.
                // Unattended never falls back and never waits for a person: it just reports.
                InstallOutcome.HelperDown ->
                    if (request.unattended) failed(R.string.auto_update_needs_person)
                    else finishFallback(token, apk, request, target)
                InstallOutcome.Disconnected -> {
                    if (awaitVersionRise(pkg, target, disconnectTimeoutMs)) AppUpdateUiState.Done(versionName)
                    else failed(R.string.update_error_confirm_timeout)
                }
                InstallOutcome.Started -> {
                    if (awaitVersionRise(pkg, target, confirmTimeoutMs)) AppUpdateUiState.Done(versionName)
                    else failed(R.string.update_error_didnt_install)
                }
                is InstallOutcome.Failed -> AppUpdateUiState.Failed(
                    outcome.lastLine?.let(UiText::Raw) ?: UiText.Res(R.string.update_error_install_failed),
                )
            }
        } finally {
            apk.delete()
        }
    }

    /**
     * A first install from a followed source. Never uses the helper: after the person
     * confirms, only Android's own installer ([fallbackInstall]) commits the verified APK,
     * and the source pins the installed signer set on success.
     */
    private suspend fun executeInstall(
        token: Long,
        request: AppUpdateRequest,
        apk: File,
    ): AppUpdateUiState {
        val candidate = request.candidate
        val facts = readApkFacts(apk)
        val verifiedSha256 = sha256Hex(apk)
        when (
            val verdict = verifyNewInstall(
                verifiedSha256,
                candidate.sha256,
                facts,
                request.pkg.ifEmpty { null },
                candidate.pinnedSigners,
                isInstalled,
                ownPackages,
                expectedVersionCode = candidate.versionCode,
            )
        ) {
            is VerifyResult.Ok -> Unit
            is VerifyResult.Rejected -> return AppUpdateUiState.Failed(verdict.reason)
        }
        val apkFacts = checkNotNull(facts)
        val installFacts = InstallFacts(
            packageName = apkFacts.packageName,
            versionName = request.versionName,
            versionCode = apkFacts.versionCode,
            signerSha256 = apkFacts.signerSha256,
        )
        val gate = CompletableDeferred<Unit>()
        synchronized(this) {
            if (token != attempt) return AppUpdateUiState.Idle
            confirmGate = gate
            publish(token, AppUpdateUiState.ReadyToConfirm(installFacts))
        }
        try {
            // The detail view can go away while this waits (its source removed):
            // time out so the slot frees instead of blocking the updater.
            if (withTimeoutOrNull(confirmWaitMs) { gate.await() } == null) {
                return AppUpdateUiState.Idle
            }
        } finally {
            synchronized(this) { if (confirmGate === gate) confirmGate = null }
        }
        currentCoroutineContext().ensureActive()
        if (isInstalled(apkFacts.packageName)) return failed(R.string.install_verify_already_installed)
        // The file waited for the person: commit only the exact bytes that were verified.
        if (runCatching { sha256Hex(apk) }.getOrNull() != verifiedSha256) {
            return failed(R.string.update_verify_checksum_mismatch)
        }
        currentCoroutineContext().ensureActive()
        publish(token, AppUpdateUiState.Installing)
        val sessionId = when (val outcome = fallbackInstall(apk)) {
            is FallbackInstallOutcome.Committed -> outcome.sessionId
            is FallbackInstallOutcome.Failed -> return AppUpdateUiState.Failed(
                outcome.message?.let(UiText::Raw) ?: UiText.Res(R.string.update_error_install_failed),
            )
        }
        apk.delete()
        publish(token, AppUpdateUiState.AwaitingConfirmation)
        // Once committed, Android owns the result: settle in the updater's own scope so the
        // wait and the onInstalled call below still finish when this attempt is reset or
        // cancelled. Nothing is published from here; finish(token, ...) drops a late state.
        val settled = scope.async {
            val result = withTimeoutOrNull(FALLBACK_TIMEOUT_MS) {
                statusResults.first { sessionId in it }.getValue(sessionId)
            }
            if (result == FallbackResult.Failure) return@async failed(R.string.update_error_install_failed)
            val confirmed = runCatching { installed(apkFacts.packageName) }.getOrNull()
            val matches = confirmed != null &&
                confirmed.first == apkFacts.versionCode &&
                confirmed.second == apkFacts.signerSha256
            return@async when {
                matches -> {
                    val sourceId = request.sourceId
                    if (sourceId != null) {
                        runCatching { onInstalled(sourceId, apkFacts.packageName, apkFacts.signerSha256) }
                    }
                    AppUpdateUiState.Done(request.versionName)
                }
                result == null -> AppUpdateUiState.Idle
                else -> failed(R.string.update_error_didnt_install)
            }
        }
        return settled.await()
    }

    private suspend fun finishFallback(
        token: Long,
        apk: File,
        request: AppUpdateRequest,
        target: InstallTarget,
    ): AppUpdateUiState {
        currentCoroutineContext().ensureActive()
        val sessionId = when (val outcome = fallbackInstall(apk)) {
            is FallbackInstallOutcome.Committed -> outcome.sessionId
            is FallbackInstallOutcome.Failed -> return AppUpdateUiState.Failed(
                outcome.message?.let(UiText::Raw) ?: UiText.Res(R.string.update_error_install_failed),
            )
        }
        apk.delete()
        publish(token, AppUpdateUiState.AwaitingConfirmation)
        val result = withTimeoutOrNull(FALLBACK_TIMEOUT_MS) {
            statusResults.first { sessionId in it }.getValue(sessionId)
        }
        if (result == FallbackResult.Failure) return failed(R.string.update_error_install_failed)

        val confirmed = runCatching {
            val code = installed(request.pkg).first
            code == target.versionCode && target.nameMatches(request.pkg)
        }.getOrDefault(false)
        return when {
            confirmed -> AppUpdateUiState.Done(request.versionName)
            result == null -> AppUpdateUiState.Idle
            else -> failed(R.string.update_error_didnt_install)
        }
    }

    /**
     * The version an update must reach. [sameCodeName] is set when the APK keeps the installed
     * version code: only the installed version name changing to it shows the update landed.
     */
    private class InstallTarget(val versionCode: Long, val sameCodeName: String?)

    private fun InstallTarget.nameMatches(pkg: String): Boolean =
        sameCodeName == null || runCatching { installedVersionName(pkg) }.getOrNull() == sameCodeName

    /** True when the installed version reaches [target] within [timeoutMs]. */
    private suspend fun awaitVersionRise(pkg: String, target: InstallTarget, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val current = try {
                installed(pkg).first
            } catch (_: Exception) {
                -1L
            }
            if (current > target.versionCode || (current == target.versionCode && target.nameMatches(pkg))) return true
            if (System.currentTimeMillis() >= deadline) return false
            delay(confirmPollMs)
        }
    }

    private fun failed(@StringRes reason: Int) = AppUpdateUiState.Failed(UiText.Res(reason))
}
