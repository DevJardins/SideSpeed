package io.github.devjardins.sidespeed.updates

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.helper.CommandAllowlist
import io.github.devjardins.sidespeed.helper.InstallOutcome
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.AutoResult
import io.github.devjardins.sidespeed.sources.FakeNoticePrefs
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceNotices
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.sources.SourceUpdatesRunner
import io.github.devjardins.sidespeed.sources.unattendedStillWanted
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.update.ApkFacts
import io.github.devjardins.sidespeed.update.FallbackInstallOutcome
import io.github.devjardins.sidespeed.update.FallbackInstallStatus
import io.github.devjardins.sidespeed.update.FallbackResult
import io.github.devjardins.sidespeed.update.UpdateDownload
import io.github.devjardins.sidespeed.update.sha256Hex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.util.Arrays
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AppUpdaterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pkg = "com.nuvio.tv"
    private val sessionId = 42
    private val signer = setOf("e".repeat(64))

    private fun testVariant(
        bytes: ByteArray,
        version: Long = 3,
        signerSet: Set<String> = signer,
    ): ApkVariant {
        val f = tmp.newFile()
        f.writeBytes(bytes)
        val sha = sha256Hex(f).also { f.delete() }
        return ApkVariant(
            url = "https://example.com/a.apk",
            sha256 = sha,
            size = bytes.size.toLong(),
            versionCode = version,
            abis = listOf("arm64-v8a"),
            minSdk = 28,
            signer = signerSet,
        )
    }

    private fun updater(
        apkBytes: ByteArray = "apk-bytes".toByteArray(),
        variant: ApkVariant? = null,
        candidate: UpdateCandidate? = null,
        apkFacts: ApkFacts? = null,
        readApkFacts: ((File) -> ApkFacts?)? = null,
        freeBytes: Long = Long.MAX_VALUE,
        helperUp: Boolean = true,
        helperResult: InstallOutcome = InstallOutcome.Started,
        onHelperInstall: suspend () -> Unit = {},
        fallbackResult: FallbackInstallOutcome = FallbackInstallOutcome.Committed(sessionId),
        onFallback: () -> Unit = {},
        installed: (String) -> Pair<Long, Set<String>> = { 2L to signer },
        installedVersionName: (String) -> String? = { null },
        confirmTimeoutMs: Long = 200,
        confirmWaitMs: Long = 10_000,
        confirmPollMs: Long = 5,
        disconnectTimeoutMs: Long = 200,
        throttleMs: Long = 0,
        fakeLength: Long? = null,
        fakeBody: InputStream? = null,
        requestedUrls: MutableList<String>? = null,
        helperCalls: MutableList<String> = Collections.synchronizedList(mutableListOf()),
        fallbackCalls: MutableList<File> = Collections.synchronizedList(mutableListOf()),
        scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
        statusResults: StateFlow<Map<Int, FallbackResult>> = MutableStateFlow(emptyMap()),
        isInstalled: (String) -> Boolean = { false },
        ownPackages: Set<String> = emptySet(),
        onInstalled: suspend (String, String, Set<String>) -> Unit = { _, _, _ -> },
        downloadGate: CountDownLatch? = null,
        revalidateUnattended: (suspend (AppUpdateRequest) -> Boolean)? = null,
    ): AppUpdater {
        val bytes = apkBytes
        val c = candidate ?: (variant ?: testVariant(bytes)).toCandidate()
        val facts = apkFacts ?: ApkFacts(pkg, c.versionCode ?: 3L, signer)
        val dl = UpdateDownload(open = { url ->
            requestedUrls?.add(url)
            downloadGate?.await(10, TimeUnit.SECONDS)
            val body: InputStream = fakeBody
                ?: if (throttleMs > 0) ThrottledInputStream(bytes, throttleMs) else bytes.inputStream()
            UpdateDownload.Opened(url, fakeLength ?: bytes.size.toLong(), body)
        })
        return AppUpdater(
            download = dl,
            readApkFacts = readApkFacts ?: { facts },
            installed = installed,
            installedVersionName = installedVersionName,
            helperUp = { helperUp },
            helperInstall = { p, _ ->
                helperCalls += p
                onHelperInstall()
                helperResult
            },
            fallbackInstall = { apk ->
                fallbackCalls += apk
                onFallback()
                fallbackResult
            },
            cacheDir = tmp.root,
            freeSpace = { freeBytes },
            scope = scope,
            statusResults = statusResults,
            confirmTimeoutMs = confirmTimeoutMs,
            confirmWaitMs = confirmWaitMs,
            confirmPollMs = confirmPollMs,
            disconnectTimeoutMs = disconnectTimeoutMs,
            isInstalled = isInstalled,
            ownPackages = ownPackages,
            onInstalled = onInstalled,
            revalidateUnattended = revalidateUnattended,
        )
    }

    private fun AppUpdater.start(pkg: String, candidate: UpdateCandidate, version: String) =
        start(AppUpdateRequest(pkg, candidate, version))

    private val AppUpdater.uiState get() = progress.value?.state ?: AppUpdateUiState.Idle
    private val AppUpdater.currentPkg get() = progress.value?.request?.pkg

    private suspend fun AppUpdater.awaitState(predicate: (AppUpdateUiState) -> Boolean): AppUpdateUiState =
        withTimeout(5_000) { progress.map { it?.state ?: AppUpdateUiState.Idle }.first(predicate) }

    private suspend fun awaitCalls(calls: List<*>, count: Int = 1) {
        withTimeout(5_000) {
            while (synchronized(calls) { calls.size } < count) delay(10)
        }
    }

    private fun updateFiles() = File(tmp.root, "app-updates").list().orEmpty().toList()

    @Test fun happy_path_is_done_and_deletes_file() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val u = updater(apkBytes = bytes, variant = v, installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer })
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun checksum_fail_is_failed_and_deletes_file() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes).copy(sha256 = "f".repeat(64))
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(apkBytes = bytes, variant = v, helperCalls = helperCalls)
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Checksum mismatch.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun signer_fail_is_failed() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val facts = ApkFacts(pkg, v.versionCode, setOf("0".repeat(64)))
        val u = updater(apkBytes = bytes, variant = v, apkFacts = facts)
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        val reason = (end as AppUpdateUiState.Failed).reason.english()
        assertTrue(reason, reason.contains("Signer"))
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun helper_down_goes_to_fallback() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(apkBytes = bytes, variant = v, helperUp = false, helperCalls = helperCalls, fallbackCalls = fallbackCalls)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        awaitCalls(fallbackCalls)
        assertTrue(helperCalls.isEmpty())
        assertEquals(1, fallbackCalls.size)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun helper_result_down_goes_to_fallback() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(apkBytes = bytes, variant = v, helperResult = InstallOutcome.HelperDown, fallbackCalls = fallbackCalls)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        awaitCalls(fallbackCalls)
    }

    @Test fun disconnected_then_rise_is_done_without_fallback() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperResult = InstallOutcome.Disconnected,
            fallbackCalls = fallbackCalls,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
        )
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    // Some apps ship a new release without raising the version code (Electric Eel 32.80.9.2 and
    // 32.80.9.3 are both 2461): the name decides, and only a changed installed name confirms it.
    @Test fun same_code_newer_name_installs_and_confirms_by_name() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes, version = 2)
        val names = AtomicInteger()
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            apkFacts = ApkFacts(pkg, 2L, signer, "1.1"),
            installed = { 2L to signer },
            installedVersionName = { if (names.incrementAndGet() <= 2) "1.0" else "1.1" },
            helperCalls = helperCalls,
        )
        u.start(pkg, v.toCandidate(), "1.1")
        val end = u.awaitState { it is AppUpdateUiState.Done || it is AppUpdateUiState.Failed }
        assertEquals(AppUpdateUiState.Done("1.1"), end)
        assertEquals(listOf(pkg), helperCalls.toList())
    }

    @Test fun same_code_update_whose_name_never_changes_is_not_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes, version = 2)
        val u = updater(
            apkBytes = bytes,
            variant = v,
            apkFacts = ApkFacts(pkg, 2L, signer, "1.1"),
            installed = { 2L to signer },
            installedVersionName = { "1.0" },
        )
        u.start(pkg, v.toCandidate(), "1.1")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertTrue(end is AppUpdateUiState.Failed)
    }

    @Test fun same_code_same_name_is_rejected_before_install() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes, version = 2)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            apkFacts = ApkFacts(pkg, 2L, signer, "1.0"),
            installed = { 2L to signer },
            installedVersionName = { "1.0" },
            helperCalls = helperCalls,
        )
        u.start(pkg, v.toCandidate(), "1.0")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Not newer than the installed version.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(helperCalls.isEmpty())
    }

    @Test fun disconnected_without_rise_is_failed_not_fallback() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperResult = InstallOutcome.Disconnected,
            fallbackCalls = fallbackCalls,
        )
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals(
            "Couldn't confirm the update. Check the app's version, then try again.",
            (end as AppUpdateUiState.Failed).reason.english(),
        )
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun start_tracks_package() {
        runBlocking {
            val bytes = "apk-bytes".toByteArray()
            val v = testVariant(bytes)
            val u = updater(apkBytes = bytes, variant = v, throttleMs = 10)
            u.start(pkg, v.toCandidate(), "2")
            u.awaitState { it is AppUpdateUiState.Downloading }
            assertEquals(pkg, u.currentPkg)
            u.cancel()
            u.awaitState { it is AppUpdateUiState.Idle }
        }
    }

    @Test fun done_keeps_package_until_reset() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val u = updater(apkBytes = bytes, variant = v, installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer })
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(pkg, u.currentPkg)
        u.reset()
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.currentPkg)
    }

    @Test fun reset_cancels_running_update() = runBlocking {
        val bytes = ByteArray(4 * 1024 * 1024) { it.toByte() }
        val v = testVariant(bytes)
        val u = updater(apkBytes = bytes, variant = v, throttleMs = 10)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.Downloading }
        u.reset()
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.currentPkg)
        withTimeout(5_000) {
            while (updateFiles().isNotEmpty()) delay(5)
        }
    }

    @Test fun start_other_package_while_running_is_noop() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val installed = AtomicInteger(2)
        val u = AppUpdater(
            download = UpdateDownload(open = { url -> UpdateDownload.Opened(url, bytes.size.toLong(), bytes.inputStream()) }),
            readApkFacts = { ApkFacts(pkg, v.versionCode, signer) },
            installed = { installed.get().toLong() to signer },
            helperUp = { true },
            helperInstall = { p, _ ->
                helperCalls += p
                entered.complete(Unit)
                release.await()
                installed.set(3)
                InstallOutcome.Started
            },
            fallbackInstall = { FallbackInstallOutcome.Committed(sessionId) },
            cacheDir = tmp.root,
            freeSpace = { Long.MAX_VALUE },
            confirmTimeoutMs = 2_000,
            confirmPollMs = 5,
        )
        u.start(pkg, v.toCandidate(), "2")
        withTimeout(5_000) { entered.await() }
        u.start("com.other.app", v.toCandidate(), "2")
        release.complete(Unit)
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(pkg, u.currentPkg)
        assertEquals(1, helperCalls.size)
    }

    @Test fun version_that_never_rises_is_failed_not_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(apkBytes = bytes, variant = v, fallbackCalls = fallbackCalls)
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("The update didn't install.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun helper_failed_goes_failed_with_last_line() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val u = updater(apkBytes = bytes, variant = v, helperResult = InstallOutcome.Failed(3, "boom"))
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("boom", (end as AppUpdateUiState.Failed).reason.english())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun free_space_fail_needs_double_size() = runBlocking {
        val bytes = ByteArray(100) { it.toByte() }
        val v = testVariant(bytes)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(apkBytes = bytes, variant = v, freeBytes = v.size * 2 - 1, helperCalls = helperCalls)
        u.start(pkg, v.toCandidate(), "2")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Not enough free space on the TV.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun cancel_during_download_returns_idle_and_deletes() = runBlocking {
        val bytes = ByteArray(4 * 1024 * 1024) { it.toByte() }
        val v = testVariant(bytes)
        val u = updater(apkBytes = bytes, variant = v, throttleMs = 10)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.Downloading }
        u.cancel()
        u.awaitState { it is AppUpdateUiState.Idle }
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun second_start_while_running_is_noop() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val installed = AtomicInteger(2)
        val u = AppUpdater(
            download = UpdateDownload(open = { url -> UpdateDownload.Opened(url, bytes.size.toLong(), bytes.inputStream()) }),
            readApkFacts = { ApkFacts(pkg, v.versionCode, signer) },
            installed = { installed.get().toLong() to signer },
            helperUp = { true },
            helperInstall = { p, _ ->
                helperCalls += p
                entered.complete(Unit)
                release.await()
                installed.set(3)
                InstallOutcome.Started
            },
            fallbackInstall = { FallbackInstallOutcome.Committed(sessionId) },
            cacheDir = tmp.root,
            freeSpace = { Long.MAX_VALUE },
            confirmTimeoutMs = 2_000,
            confirmPollMs = 5,
        )
        u.start(pkg, v.toCandidate(), "2")
        withTimeout(5_000) { entered.await() }
        u.start(pkg, v.toCandidate(), "2")
        release.complete(Unit)
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(1, helperCalls.size)
    }

    @Test fun curatedVariantBehavesAsBefore() {
        // toCandidate keeps the curated contract: everything passes through,
        // the checksum stays required, and no signers are pinned.
        val v = testVariant("apk-bytes".toByteArray(), version = 7)
        val c = v.toCandidate()
        assertEquals(v.url, c.url)
        assertEquals(v.sha256, c.sha256)
        assertEquals(v.size, c.size)
        assertEquals(v.versionCode, c.versionCode)
        assertTrue(c.requireChecksum)
        assertTrue(c.pinnedSigners.isEmpty())
    }

    @Test fun sourceCandidateWithoutChecksumInstalls() = runBlocking {
        // 72 MB clears MAX_INSTALL_BYTES (64 MiB): only the update cap lets it through.
        val size = 72_000_000L
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = size,
            versionCode = null,
            requireChecksum = false,
        )
        val reads = AtomicInteger()
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            fakeBody = ZeroStream(size),
            fakeLength = size,
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun sourceCandidateWrongPackageRejected() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = bytes.size.toLong(),
            versionCode = null,
            requireChecksum = false,
        )
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts("com.evil.app", 3, signer),
            helperCalls = helperCalls,
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Wrong package: com.evil.app.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun sourceCandidateNotNewerRejected() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = bytes.size.toLong(),
            versionCode = null,
            requireChecksum = false,
        )
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts(pkg, 2, signer),
            helperCalls = helperCalls,
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals(
            "Not newer than the installed version.",
            (end as AppUpdateUiState.Failed).reason.english(),
        )
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun sourceCandidateSignerMismatchRejected() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = bytes.size.toLong(),
            versionCode = null,
            requireChecksum = false,
        )
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, setOf("0".repeat(64))),
            helperCalls = helperCalls,
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        val reason = (end as AppUpdateUiState.Failed).reason.english()
        assertTrue(reason, reason.contains("Signer"))
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unknownSizeUsesUpdateCap() = runBlocking {
        // The reported length tops the update cap, so the length gate trips
        // before any byte is trusted. A wider cap would stream the body and
        // reach the helper instead.
        val over = CommandAllowlist.MAX_UPDATE_BYTES + 1
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = null,
            versionCode = 3,
            requireChecksum = false,
        )
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            candidate = c,
            fakeBody = ZeroStream(over),
            fakeLength = over,
            helperCalls = helperCalls,
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Download failed.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unknownSizeSkipsSpaceCheck() = runBlocking {
        // No known size means nothing to double: even zero free bytes pass.
        val bytes = "apk-bytes".toByteArray()
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = null,
            versionCode = null,
            requireChecksum = false,
        )
        val reads = AtomicInteger()
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            freeBytes = 0,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun waitsForApkVersionWhenCandidateHasNone() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = UpdateCandidate(
            url = "https://example.com/b.apk",
            sha256 = null,
            size = bytes.size.toLong(),
            versionCode = null,
            requireChecksum = false,
        )
        val reads = AtomicInteger()
        val u = updater(
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
        )
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun httpUrlRefusedWithoutDownload() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val c = UpdateCandidate(
            url = "http://example.com/b.apk",
            sha256 = null,
            size = bytes.size.toLong(),
            versionCode = 3,
            requireChecksum = false,
        )
        val u = updater(candidate = c, requestedUrls = requested, helperCalls = helperCalls)
        u.start(pkg, c, "9")
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Download failed.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(requested.isEmpty())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    /** Endless zeros up to [remaining] bytes, without materialising them. */
    private class ZeroStream(private var remaining: Long) : InputStream() {
        override fun read(): Int = if (remaining-- > 0) 0 else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = minOf(len.toLong(), remaining, 65_536L).toInt()
            Arrays.fill(b, off, off + n, 0.toByte())
            remaining -= n
            return n
        }
    }

    @Test fun fallback_success_with_rise_is_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperUp = false,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun fallback_failure_is_failed() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val u = updater(apkBytes = bytes, variant = v, helperUp = false, statusResults = statuses)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Failure)
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Install failed.", (end as AppUpdateUiState.Failed).reason.english())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun fallback_success_without_rise_is_failed() = runBlocking {
        // The system said success but the version never rose: not Done.
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val u = updater(apkBytes = bytes, variant = v, helperUp = false, statusResults = statuses)
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("The update didn't install.", (end as AppUpdateUiState.Failed).reason.english())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun fallbackIgnoresOtherSessions() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val statuses = MutableStateFlow(mapOf(sessionId + 1 to FallbackResult.Success))
        var installedVersion = 2L
        val u = updater(
            variant = v, helperUp = false, installed = { installedVersion to signer },
            scope = CoroutineScope(dispatcher + SupervisorJob()), statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "3")
        dispatcher.scheduler.runCurrent()
        installedVersion = 3
        statuses.value = mapOf(sessionId + 2 to FallbackResult.Failure)
        dispatcher.scheduler.runCurrent()
        assertEquals(AppUpdateUiState.AwaitingConfirmation, u.uiState)
        statuses.value = statuses.value + (sessionId to FallbackResult.Success)
        dispatcher.scheduler.runCurrent()
        assertEquals(AppUpdateUiState.Done("3"), u.uiState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun fallbackKeepsCallbackDeliveredBeforeCommitReturns() {
        val dispatcher = StandardTestDispatcher()
        val committedSessionId = 40_001
        val v = testVariant("apk-bytes".toByteArray())
        var installedVersion = 2L
        val u = updater(
            variant = v, helperUp = false, installed = { installedVersion to signer },
            scope = CoroutineScope(dispatcher + SupervisorJob()),
            fallbackResult = FallbackInstallOutcome.Committed(committedSessionId),
            statusResults = FallbackInstallStatus.results,
            onFallback = {
                installedVersion = 3
                FallbackInstallStatus.emit(committedSessionId, FallbackResult.Success)
            },
        )
        u.start(pkg, v.toCandidate().copy(versionCode = null), "3")
        dispatcher.scheduler.runCurrent()
        assertEquals(AppUpdateUiState.Done("3"), u.uiState)
    }

    @Test fun reset_while_awaiting_drops_late_status() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperUp = false,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.reset()
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.currentPkg)
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        delay(100)
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @Test fun resetIfIdle_resets_terminal() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val u = updater(apkBytes = bytes, variant = v, installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer })
        u.start(pkg, v.toCandidate(), "2")
        u.awaitState { it is AppUpdateUiState.Done }
        u.resetIfIdle(pkg)
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.currentPkg)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun resetIfIdleKeepsAwaitingConfirmationAcrossReopen() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        var installedVersion = 2L
        val u = updater(
            variant = v, helperUp = false, installed = { installedVersion to signer },
            scope = CoroutineScope(dispatcher + SupervisorJob()), statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "3")
        dispatcher.scheduler.runCurrent()
        u.resetIfIdle(pkg)
        u.resetIfIdle("com.other.app")
        assertEquals(AppUpdateUiState.AwaitingConfirmation, u.uiState)
        assertEquals(pkg, u.currentPkg)
        installedVersion = 3
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        dispatcher.scheduler.runCurrent()
        assertEquals(AppUpdateUiState.Done("3"), u.uiState)
    }

    @Test fun resetIfIdle_never_cancels_running() {
        runBlocking {
            val bytes = ByteArray(4 * 1024 * 1024) { it.toByte() }
            val v = testVariant(bytes)
            val u = updater(apkBytes = bytes, variant = v, throttleMs = 10)
            u.start(pkg, v.toCandidate(), "2")
            u.awaitState { it is AppUpdateUiState.Downloading }
            u.resetIfIdle("com.other.app")
            u.resetIfIdle(pkg)
            assertTrue(u.uiState is AppUpdateUiState.Downloading)
            assertEquals(pkg, u.currentPkg)
            u.cancel()
            u.awaitState { it is AppUpdateUiState.Idle }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun resetIfIdle_doesNotCancelQueuedStart() {
        // A queued start (job launched but not yet run) counts as running.
        val dispatcher = StandardTestDispatcher()
        val queued = CoroutineScope(dispatcher + SupervisorJob())
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            scope = queued,
        )
        u.start(pkg, v.toCandidate(), "2")
        u.resetIfIdle("com.other.app")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(AppUpdateUiState.Done("2"), u.uiState)
        assertEquals(pkg, u.currentPkg)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun retryPublishesImmediatelyAndSurvivesReopen() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        var installedVersion = 2L
        val u = updater(
            variant = v,
            installed = { installedVersion to signer },
            scope = CoroutineScope(dispatcher + SupervisorJob()),
        )
        u.start(pkg, v.toCandidate().copy(url = "http://example.com/app.apk"), "3")
        dispatcher.scheduler.runCurrent()
        assertTrue(u.uiState is AppUpdateUiState.Failed)
        u.start(pkg, v.toCandidate(), "3")
        val queued = u.uiState
        u.resetIfIdle(pkg)
        dispatcher.scheduler.runCurrent()
        installedVersion = 3
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(AppUpdateUiState.Downloading(0), queued)
        assertEquals(AppUpdateUiState.Done("3"), u.uiState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun fallbackSuccessForDifferentInstalledVersionIsUnconfirmed() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        var installedVersion = 2L
        val u = updater(
            variant = v, helperUp = false, installed = { installedVersion to signer },
            scope = CoroutineScope(dispatcher + SupervisorJob()), statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "3")
        dispatcher.scheduler.runCurrent()
        installedVersion = 4
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        dispatcher.scheduler.runCurrent()
        assertTrue(u.uiState is AppUpdateUiState.Failed)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun fallbackSuccessWithUnreadableInstalledVersionIsUnconfirmed() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        var confirming = false
        val u = updater(
            variant = v, helperUp = false,
            installed = {
                check(!confirming)
                2L to signer
            },
            scope = CoroutineScope(dispatcher + SupervisorJob()), statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "3")
        dispatcher.scheduler.runCurrent()
        confirming = true
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        dispatcher.scheduler.runCurrent()
        assertEquals("The update didn't install.", (u.uiState as AppUpdateUiState.Failed).reason.english())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun fallbackTimesOutAndChecksInstalledVersion() {
        for (installedAfterCommit in listOf(2L, 3L)) {
            val dispatcher = StandardTestDispatcher()
            val v = testVariant("apk-bytes".toByteArray())
            var installedVersion = 2L
            val u = updater(
                variant = v, helperUp = false, installed = { installedVersion to signer },
                scope = CoroutineScope(dispatcher + SupervisorJob()),
            )
            u.start(pkg, v.toCandidate(), "3")
            dispatcher.scheduler.runCurrent()
            installedVersion = installedAfterCommit
            dispatcher.scheduler.advanceTimeBy(15 * 60_000L)
            assertEquals(AppUpdateUiState.AwaitingConfirmation, u.uiState)
            dispatcher.scheduler.runCurrent()
            val expected = if (installedAfterCommit == 3L) AppUpdateUiState.Done("3") else AppUpdateUiState.Idle
            assertEquals(expected, u.uiState)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun resetDuringFallbackVersionReadKeepsIdle() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        var confirming = false
        lateinit var u: AppUpdater
        u = updater(
            variant = v, helperUp = false,
            installed = {
                if (confirming) {
                    u.reset()
                    3L to signer
                } else {
                    2L to signer
                }
            },
            scope = CoroutineScope(dispatcher + SupervisorJob()), statusResults = statuses,
        )
        u.start(pkg, v.toCandidate(), "3")
        dispatcher.scheduler.runCurrent()
        confirming = true
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        dispatcher.scheduler.runCurrent()
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun compileReopenKeepsInFlightRequestDetails() {
        val dispatcher = StandardTestDispatcher()
        val v = testVariant("apk-bytes".toByteArray())
        val candidate = v.toCandidate()
        val sourceLabel = UiText.Ltr("example.com")
        val original = AppUpdateRequest(pkg, candidate, "3", sourceLabel)
        val u = updater(
            variant = v, helperUp = false,
            scope = CoroutineScope(dispatcher + SupervisorJob()),
        )

        u.start(original)
        dispatcher.scheduler.runCurrent()
        u.resetIfIdle(pkg)
        val reopened = u.progress.value?.forPackage(pkg)
        assertEquals(AppUpdateProgress(original, AppUpdateUiState.AwaitingConfirmation), reopened)
        assertEquals(null, u.progress.value?.forPackage("com.example.other"))
        u.reset()
        assertEquals(null, u.progress.value)
    }

    /** Finite body with a per-chunk delay, so cancel lands mid-download. */
    private class ThrottledInputStream(private val data: ByteArray, private val chunkDelayMs: Long) : InputStream() {
        private var pos = 0
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            Thread.sleep(chunkDelayMs)
            val n = minOf(len, 4096, data.size - pos)
            data.copyInto(b, off, pos, pos + n)
            pos += n
            return n
        }
    }

    @Test fun invalidDeclaredSizeFailsBeforeOpeningTheDownload() = runBlocking {
        for (size in listOf(0L, -1L, CommandAllowlist.MAX_UPDATE_BYTES + 1, Long.MAX_VALUE)) {
            val candidate = UpdateCandidate("https://example.com/app.apk", null, size, 3, requireChecksum = false)
            val opened = mutableListOf<String>()
            val updater = updater(candidate = candidate, requestedUrls = opened)
            updater.start(pkg, candidate, "3")
            val end = updater.awaitState { it is AppUpdateUiState.Failed || it is AppUpdateUiState.Done }
            assertEquals("size=$size", "Download failed.", (end as? AppUpdateUiState.Failed)?.reason?.english())
            assertTrue("size=$size opened $opened", opened.isEmpty())
        }
    }

    private fun installCandidate(bytes: ByteArray, version: Long = 3) = UpdateCandidate(
        url = "https://example.com/b.apk",
        sha256 = null,
        size = bytes.size.toLong(),
        versionCode = null,
        requireChecksum = false,
    )

    private fun installRequest(candidate: UpdateCandidate, version: String = "9", sourceId: String? = "src1") =
        AppUpdateRequest(pkg, candidate, version, install = true, sourceId = sourceId)

    @Test fun install_waits_for_confirm_then_commits() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            fallbackCalls = fallbackCalls,
        )
        u.start(installRequest(c))
        val ready = u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        val facts = (ready as AppUpdateUiState.ReadyToConfirm).facts
        assertEquals(pkg, facts.packageName)
        assertEquals(3L, facts.versionCode)
        assertEquals(signer, facts.signerSha256)
        assertTrue(fallbackCalls.isEmpty())
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        assertEquals(1, fallbackCalls.size)
        u.reset()
    }

    @Test fun install_refuses_a_file_changed_while_waiting_for_confirm() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            fallbackCalls = fallbackCalls,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        tmp.root.walkTopDown().filter { it.isFile }.forEach { it.writeBytes("swapped".toByteArray()) }
        u.confirmInstall()
        val end = u.awaitState { it is AppUpdateUiState.Failed || it is AppUpdateUiState.AwaitingConfirmation }
        assertTrue("ended in $end", end is AppUpdateUiState.Failed)
        assertTrue(fallbackCalls.isEmpty())
    }

    @Test fun install_never_uses_helper() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            helperUp = true,
            helperCalls = helperCalls,
            fallbackCalls = fallbackCalls,
            installed = { 3L to signer },
            statusResults = statuses,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        awaitCalls(fallbackCalls)
        assertTrue(helperCalls.isEmpty())
        assertEquals(1, fallbackCalls.size)
        u.reset()
    }

    @Test fun install_success_pins_source() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
        assertEquals(listOf(Triple("src1", pkg, signer)), pinned)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun install_success_with_other_signers_is_not_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        var pinned = 0
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to setOf("0".repeat(64)) },
            statusResults = statuses,
            onInstalled = { _, _, _ -> pinned++ },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("The update didn't install.", (end as AppUpdateUiState.Failed).reason.english())
        assertEquals(0, pinned)
    }

    @Test fun install_rechecks_installed_before_commit() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val present = AtomicInteger(0)
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            isInstalled = { present.get() == 1 },
            installed = { 3L to signer },
            statusResults = statuses,
            fallbackCalls = fallbackCalls,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        present.set(1)
        u.confirmInstall()
        val end = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("This app is already on your TV.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun install_reset_while_ready_cancels_and_deletes() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            fallbackCalls = fallbackCalls,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.reset()
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.progress.value)
        assertTrue(fallbackCalls.isEmpty())
        withTimeout(5_000) {
            while (updateFiles().isNotEmpty()) delay(5)
        }
    }

    @Test fun staleAttemptCannotReplaceTheConfirmGate() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val candidate = installCandidate(bytes)
        val firstApk = CompletableDeferred<File>()
        val resumeFirstRead = CountDownLatch(1)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val updater = updater(
            apkBytes = bytes,
            candidate = candidate,
            readApkFacts = { apk ->
                if (firstApk.complete(apk)) check(resumeFirstRead.await(10, TimeUnit.SECONDS))
                ApkFacts(pkg, 3, signer)
            },
            installed = { 3L to signer },
            fallbackCalls = fallbackCalls,
            statusResults = MutableStateFlow(mapOf(sessionId to FallbackResult.Success)),
        )
        try {
            updater.start(installRequest(candidate, version = "A", sourceId = "first"))
            val staleApk = withTimeout(5_000) { firstApk.await() }
            updater.reset()
            updater.start(installRequest(candidate, version = "B", sourceId = "second"))
            val ready = updater.awaitState { it is AppUpdateUiState.ReadyToConfirm }
            resumeFirstRead.countDown()
            withTimeout(5_000) {
                while (staleApk.exists()) delay(5)
            }
            assertEquals(ready, updater.uiState)
            assertEquals("second", updater.progress.value?.request?.sourceId)

            updater.confirmInstall()
            assertEquals(AppUpdateUiState.Done("B"), updater.awaitState { it is AppUpdateUiState.Done })
            assertTrue(fallbackCalls.single() != staleApk)
        } finally {
            resumeFirstRead.countDown()
            updater.reset()
        }
    }

    @Test fun install_confirmed_after_reset_still_links_source() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.reset()
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        awaitCalls(pinned)
        assertEquals(listOf(Triple("src1", pkg, signer)), pinned)
        assertEquals(AppUpdateUiState.Idle, u.uiState)
        assertEquals(null, u.currentPkg)
    }

    @Test fun install_confirmed_after_cancel_still_links_source() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.cancel()
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        awaitCalls(pinned)
        assertEquals(listOf(Triple("src1", pkg, signer)), pinned)
    }

    @Test fun install_confirmed_after_reset_with_other_signers_links_nothing() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to setOf("0".repeat(64)) },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.reset()
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        delay(200)
        assertTrue(pinned.isEmpty())
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @Test fun install_confirmed_after_reset_with_other_version_links_nothing() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 4L to signer },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.reset()
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        delay(200)
        assertTrue(pinned.isEmpty())
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @Test fun install_failed_after_reset_links_nothing() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        u.reset()
        statuses.value = mapOf(sessionId to FallbackResult.Failure)
        delay(200)
        assertTrue(pinned.isEmpty())
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @Test fun reset_before_confirm_never_commits_or_links() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val pinned = Collections.synchronizedList(mutableListOf<Triple<String, String, Set<String>>>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            fallbackCalls = fallbackCalls,
            onInstalled = { id, p, s -> pinned += Triple(id, p, s) },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.reset()
        delay(200)
        assertTrue(fallbackCalls.isEmpty())
        assertTrue(pinned.isEmpty())
        assertEquals(AppUpdateUiState.Idle, u.uiState)
    }

    @Test fun confirm_outside_ready_is_noop() {
        runBlocking {
            val bytes = ByteArray(4 * 1024 * 1024) { it.toByte() }
            val v = testVariant(bytes)
            val u = updater(apkBytes = bytes, variant = v, throttleMs = 10)
            u.start(pkg, v.toCandidate(), "2")
            u.awaitState { it is AppUpdateUiState.Downloading }
            u.confirmInstall()
            assertTrue(u.uiState is AppUpdateUiState.Downloading)
            u.cancel()
            u.awaitState { it is AppUpdateUiState.Idle }
        }
    }

    @Test fun update_and_install_share_one_slot() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(mapOf(sessionId to FallbackResult.Success))
        val v = testVariant(bytes)
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.start(v.toCandidate().let { AppUpdateRequest(pkg, it, "2") })
        assertTrue(u.uiState is AppUpdateUiState.ReadyToConfirm)
        assertEquals(true, u.progress.value?.request?.install)
        u.confirmInstall()
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
    }

    @Test fun firstInstallConfirmWaitTimesOutAndFreesSlot() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            confirmWaitMs = 100,
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        // Nobody confirms: the wait times out and the attempt goes idle, deleting the file.
        val end = u.awaitState { it is AppUpdateUiState.Idle }
        assertEquals(AppUpdateUiState.Idle, end)
        assertEquals(emptyList<String>(), updateFiles())
        // The slot is free: a new start is accepted instead of refused as a no-op.
        val bad = UpdateCandidate("http://example.com/b.apk", null, 10, 3, requireChecksum = false)
        u.start(AppUpdateRequest(pkg, bad, "2"))
        val failed = u.awaitState { it is AppUpdateUiState.Failed }
        assertEquals("Download failed.", (failed as AppUpdateUiState.Failed).reason.english())
    }

    @Test fun cancelForSourceStopsWaitingFirstInstall() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            fallbackCalls = fallbackCalls,
        )
        u.start(installRequest(c, sourceId = "src1"))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        // Another source's removal changes nothing.
        u.cancelForSource("src2")
        assertTrue(u.uiState is AppUpdateUiState.ReadyToConfirm)
        u.cancelForSource("src1")
        u.awaitState { it is AppUpdateUiState.Idle }
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun cancelForSourceKeepsCommittingInstall() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
        )
        u.start(installRequest(c, sourceId = "src1"))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        // Past the commit point the install must finish: no cancel.
        u.cancelForSource("src1")
        assertTrue(u.uiState is AppUpdateUiState.AwaitingConfirmation)
        u.reset()
    }

    @Test fun install_onInstalled_failure_still_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val statuses = MutableStateFlow<Map<Int, FallbackResult>>(emptyMap())
        val u = updater(
            apkBytes = bytes,
            candidate = c,
            apkFacts = ApkFacts(pkg, 3, signer),
            installed = { 3L to signer },
            statusResults = statuses,
            onInstalled = { _, _, _ -> throw IllegalStateException("store down") },
        )
        u.start(installRequest(c))
        u.awaitState { it is AppUpdateUiState.ReadyToConfirm }
        u.confirmInstall()
        u.awaitState { it is AppUpdateUiState.AwaitingConfirmation }
        statuses.value = mapOf(sessionId to FallbackResult.Success)
        val end = u.awaitState { it is AppUpdateUiState.Done }
        assertEquals(AppUpdateUiState.Done("9"), end)
    }

    private fun unattendedRequest(candidate: UpdateCandidate, version: String = "2") =
        AppUpdateRequest(pkg, candidate, version, unattended = true)

    @Test fun unattended_update_with_helper_up_installs_and_ends_done() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val reads = AtomicInteger()
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
        )
        val end = u.runUnattended(unattendedRequest(v.toCandidate()))
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(listOf(pkg), helperCalls)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattended_with_helper_down_fails_without_fallback() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val fallbackCalls = Collections.synchronizedList(mutableListOf<File>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperUp = false,
            helperCalls = helperCalls,
            fallbackCalls = fallbackCalls,
        )
        val end = u.runUnattended(unattendedRequest(v.toCandidate()))
        assertEquals(
            "The helper isn\'t running, so this update needs you. Open the app\'s page to install it.",
            (end as AppUpdateUiState.Failed).reason.english(),
        )
        assertTrue(helperCalls.isEmpty())
        assertTrue(fallbackCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattended_install_fails_without_downloading() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val c = installCandidate(bytes)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(apkBytes = bytes, candidate = c, requestedUrls = requested)
        val end = u.runUnattended(AppUpdateRequest(pkg, c, "9", install = true, unattended = true))
        assertEquals("Update failed.", (end as AppUpdateUiState.Failed).reason.english())
        assertTrue(requested.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun runUnattended_returns_null_while_busy_and_does_not_download() {
        runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val u = AppUpdater(
            download = UpdateDownload(open = { url ->
                requested += url
                UpdateDownload.Opened(url, bytes.size.toLong(), bytes.inputStream())
            }),
            readApkFacts = { ApkFacts(pkg, v.versionCode, signer) },
            installed = { 2L to signer },
            helperUp = { true },
            helperInstall = { _, _ ->
                entered.complete(Unit)
                release.await()
                InstallOutcome.Started
            },
            fallbackInstall = { FallbackInstallOutcome.Committed(sessionId) },
            cacheDir = tmp.root,
            freeSpace = { Long.MAX_VALUE },
            confirmTimeoutMs = 2_000,
            confirmPollMs = 5,
        )
        u.start(pkg, v.toCandidate(), "2")
        withTimeout(5_000) { entered.await() }
        val second = u.runUnattended(unattendedRequest(v.toCandidate()))
        assertEquals(null, second)
        assertEquals(1, requested.size)
        u.cancel()
        release.complete(Unit)
        u.awaitState { it is AppUpdateUiState.Idle }
        }
    }

    @Test fun unattended_verify_failure_never_calls_helper() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            apkFacts = ApkFacts(pkg, v.versionCode, setOf("0".repeat(64))),
            helperCalls = helperCalls,
        )
        val end = u.runUnattended(unattendedRequest(v.toCandidate()))
        val reason = (end as AppUpdateUiState.Failed).reason.english()
        assertTrue(reason, reason.contains("Signer"))
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    private class UnattendedStore(
        var sources: List<AppSource>,
        var states: Map<String, SourceState>,
    )

    private fun unattendedStore(candidate: UpdateCandidate, versionCode: Long? = 3L): UnattendedStore {
        val source = AppSource(
            id = "a1b2c3d4e5f6",
            kind = SourceKind.GITHUB,
            url = "https://github.com/example/app",
            packageName = pkg,
            autoUpdate = true,
            addedAtMs = 1L,
        )
        val release = ResolvedRelease(
            versionName = "2",
            versionCode = versionCode,
            page = "https://github.com/example/app/releases",
            assets = listOf(ResolvedAsset("app.apk", candidate.url, sha256 = candidate.sha256, size = candidate.size)),
        )
        return UnattendedStore(listOf(source), mapOf(source.id to SourceState(source.id, releases = listOf(release))))
    }

    private suspend fun awaitDownload(urls: List<String>) {
        withTimeout(5_000) {
            while (synchronized(urls) { urls.isEmpty() }) delay(10)
        }
    }

    @Test fun unattendedStopsWhenSourceRemovedDuringDownload() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val store = unattendedStore(v.sourceCandidate())
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            requestedUrls = requested,
            downloadGate = gate,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val deferred = async {
            u.runUnattended(AppUpdateRequest(pkg, v.sourceCandidate(), "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        }
        awaitDownload(requested)
        store.sources = emptyList()
        gate.countDown()
        assertEquals(AppUpdateUiState.Idle, deferred.await())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattendedStopsWhenAutoTurnedOffDuringDownload() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val store = unattendedStore(v.sourceCandidate())
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            requestedUrls = requested,
            downloadGate = gate,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val deferred = async {
            u.runUnattended(AppUpdateRequest(pkg, v.sourceCandidate(), "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        }
        awaitDownload(requested)
        store.sources = listOf(store.sources.single().copy(autoUpdate = false))
        gate.countDown()
        assertEquals(AppUpdateUiState.Idle, deferred.await())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattendedStopsWhenPickChangedDuringDownload() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val store = unattendedStore(v.sourceCandidate())
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            requestedUrls = requested,
            downloadGate = gate,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val deferred = async {
            u.runUnattended(AppUpdateRequest(pkg, v.sourceCandidate(), "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        }
        awaitDownload(requested)
        // A re-check resolved a newer release: the downloaded pick is stale.
        val id = "a1b2c3d4e5f6"
        val newer = ResolvedRelease(
            versionName = "3",
            versionCode = 4L,
            page = "https://github.com/example/app/releases",
            assets = listOf(ResolvedAsset("app.apk", "https://example.com/3/app.apk")),
        )
        store.states = mapOf(id to SourceState(id, releases = listOf(newer)))
        gate.countDown()
        assertEquals(AppUpdateUiState.Idle, deferred.await())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    private fun installedApp() = AppEntry(pkg, "Example", null, 0L, versionName = "1", versionCode = 2L)

    private fun ApkVariant.sourceCandidate() = toCandidate().copy(requireChecksum = false)

    private fun stillWanted(
        request: AppUpdateRequest,
        sources: List<AppSource>,
        states: Map<String, SourceState>,
    ) = unattendedStillWanted(request, listOf(installedApp()), sources, states, listOf("arm64-v8a"))

    @Test fun unattendedRejectsPickWhenFilterChanges() {
        val candidate = testVariant("apk-bytes".toByteArray()).sourceCandidate()
        val store = unattendedStore(candidate)
        val source = store.sources.single()
        val state = store.states.getValue(source.id)
        val release = state.releases.single()
        val other = ResolvedAsset("other.apk", "https://example.com/other.apk")
        val states = mapOf(source.id to state.copy(releases = listOf(release.copy(assets = release.assets + other))))
        val request = AppUpdateRequest(pkg, candidate, "2", unattended = true, sourceId = source.id)
        assertTrue(stillWanted(request, listOf(source.copy(assetFilter = "app.apk")), states))
        assertFalse(stillWanted(request, listOf(source.copy(assetFilter = "other.apk")), states))
    }

    @Test fun unattendedKeepsOlderPickWhenNewestHasNoCompatibleApk() {
        val candidate = testVariant("apk-bytes".toByteArray()).sourceCandidate()
        val store = unattendedStore(candidate)
        val source = store.sources.single()
        val state = store.states.getValue(source.id)
        val newer = state.releases.single().copy(
            versionName = "3",
            versionCode = 4L,
            assets = listOf(ResolvedAsset("app-x86.apk", "https://example.com/3/app-x86.apk")),
        )
        val request = AppUpdateRequest(pkg, candidate, "2", unattended = true, sourceId = source.id)
        assertTrue(stillWanted(request, store.sources, mapOf(source.id to state.copy(releases = listOf(newer) + state.releases))))
    }

    private fun unattendedRunner(
        updater: AppUpdater,
        store: UnattendedStore,
        notices: SourceNotices,
        results: MutableList<AutoResult>,
    ) = SourceUpdatesRunner(
        check = { 0 },
        apps = { listOf(installedApp()) },
        sources = { store.sources },
        states = { store.states },
        supportedAbis = listOf("arm64-v8a"),
        notices = notices,
        canNotify = { true },
        post = { _, _ -> error("The stopped runner should not post a pending update") },
        runUnattended = updater::runUnattended,
        postResult = { result, _, _, _ -> results += result },
    )

    @Test fun stoppingRunnerDuringDownloadCancelsAttemptWithoutRecording() = runBlocking {
        val variant = testVariant("apk-bytes".toByteArray())
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val updater = updater(
            variant = variant,
            installed = { (if (reads.incrementAndGet() == 1) 2L else 3L) to signer },
            requestedUrls = requested,
            helperCalls = helperCalls,
            downloadGate = gate,
        )
        val notices = SourceNotices(FakeNoticePrefs())
        val results = mutableListOf<AutoResult>()
        val runner = unattendedRunner(updater, unattendedStore(variant.toCandidate()), notices, results)

        val daily = launch { runner.runDaily() }
        try {
            awaitDownload(requested)
            daily.cancelAndJoin()
        } finally {
            gate.countDown()
        }
        val end = updater.awaitState { it is AppUpdateUiState.Done || it is AppUpdateUiState.Failed || it == AppUpdateUiState.Idle }
        assertEquals(AppUpdateUiState.Idle, end)
        assertTrue(helperCalls.isEmpty())
        assertTrue(notices.notified().isEmpty())
        assertTrue(notices.autoFailed().isEmpty())
        assertTrue(results.isEmpty())
        assertTrue(updateFiles().isEmpty())
    }

    @Test fun stoppingRunnerAfterHelperHandoffStillRecordsResultOnce() = runBlocking {
        val variant = testVariant("apk-bytes".toByteArray())
        val handedOff = CompletableDeferred<Unit>()
        val finishInstall = CompletableDeferred<Unit>()
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val updater = updater(
            variant = variant,
            installed = { (if (reads.incrementAndGet() == 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            onHelperInstall = {
                handedOff.complete(Unit)
                finishInstall.await()
            },
        )
        val notices = SourceNotices(FakeNoticePrefs())
        val results = mutableListOf<AutoResult>()
        val runner = unattendedRunner(updater, unattendedStore(variant.toCandidate()), notices, results)

        val daily = launch { runner.runDaily() }
        try {
            withTimeout(5_000) { handedOff.await() }
            daily.cancelAndJoin()
        } finally {
            finishInstall.complete(Unit)
        }
        assertEquals(AppUpdateUiState.Done("2"), updater.awaitState { it is AppUpdateUiState.Done })
        assertEquals(listOf(pkg), helperCalls)
        assertEquals(mapOf(pkg to "2"), notices.notified())
        assertEquals(listOf(AutoResult.UPDATED), results)
    }

    @Test fun unattendedOnlyWantsTheCurrentPick() {
        val bytes = "apk-bytes".toByteArray()
        val candidate = testVariant(bytes).sourceCandidate()
        val base = unattendedStore(candidate)
        val id = "a1b2c3d4e5f6"
        val pre = ResolvedRelease(
            versionName = "3-beta",
            versionCode = 3L,
            prerelease = true,
            page = "https://github.com/example/app/releases",
            assets = listOf(ResolvedAsset("app.apk", candidate.url, sha256 = candidate.sha256, size = candidate.size)),
        )
        val stable = ResolvedRelease(
            versionName = "1",
            versionCode = 1L,
            page = "https://github.com/example/app/releases",
            assets = listOf(ResolvedAsset("app.apk", "https://example.com/1/app.apk")),
        )
        val states = mapOf(id to SourceState(id, releases = listOf(pre, stable)))
        val request = AppUpdateRequest(pkg, candidate, "3-beta", unattended = true, sourceId = id)
        val withPre = base.sources.map { it.copy(includePrereleases = true) }
        assertTrue(stillWanted(request, withPre, states))
        // Pre-releases turned off while it downloaded: the pick is now the stable release.
        assertFalse(stillWanted(request, base.sources, states))
    }

    @Test fun unattendedStillInstallsWithNullVersionCodeWhenAssetMatches() = runBlocking {
        // Forges usually give no version code. The release name and asset still identify the pick.
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val candidate = v.sourceCandidate().copy(versionCode = null)
        val store = unattendedStore(candidate, versionCode = null)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            candidate = candidate,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val end = u.runUnattended(AppUpdateRequest(pkg, candidate, "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(listOf(pkg), helperCalls)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattendedStopsWhenAssetChangedWithNullVersionCode() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val candidate = v.sourceCandidate().copy(versionCode = null)
        val store = unattendedStore(candidate, versionCode = null)
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            candidate = candidate,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            requestedUrls = requested,
            downloadGate = gate,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val deferred = async {
            u.runUnattended(AppUpdateRequest(pkg, candidate, "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        }
        awaitDownload(requested)
        // A re-check resolved another file for the same release: the download is stale.
        val id = "a1b2c3d4e5f6"
        val other = ResolvedRelease(
            versionName = "2",
            versionCode = null,
            page = "https://github.com/example/app/releases",
            assets = listOf(ResolvedAsset("app.apk", "https://example.com/2/other.apk")),
        )
        store.states = mapOf(id to SourceState(id, releases = listOf(other)))
        gate.countDown()
        assertEquals(AppUpdateUiState.Idle, deferred.await())
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattendedStillInstallsWhenNothingChanged() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val store = unattendedStore(v.sourceCandidate())
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val reads = AtomicInteger()
        val u = updater(
            apkBytes = bytes,
            variant = v,
            installed = { (if (reads.incrementAndGet() <= 1) 2L else 3L) to signer },
            helperCalls = helperCalls,
            requestedUrls = requested,
            revalidateUnattended = { request -> stillWanted(request, store.sources, store.states) },
        )
        val end = u.runUnattended(AppUpdateRequest(pkg, v.sourceCandidate(), "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        assertEquals(AppUpdateUiState.Done("2"), end)
        assertEquals(listOf(pkg), helperCalls)
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun cancelForSourceCancelsUnattendedRun() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val gate = CountDownLatch(1)
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val u = updater(
            apkBytes = bytes,
            variant = v,
            helperCalls = helperCalls,
            requestedUrls = requested,
            downloadGate = gate,
        )
        u.start(AppUpdateRequest(pkg, v.toCandidate(), "2", unattended = true, sourceId = "a1b2c3d4e5f6"))
        awaitDownload(requested)
        // Another source's removal changes nothing.
        u.cancelForSource("other-source")
        assertTrue(u.uiState is AppUpdateUiState.Downloading)
        u.cancelForSource("a1b2c3d4e5f6")
        gate.countDown()
        u.awaitState { it is AppUpdateUiState.Idle }
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }

    @Test fun unattended_pinned_signer_mismatch_is_refused() = runBlocking {
        val bytes = "apk-bytes".toByteArray()
        val v = testVariant(bytes)
        val helperCalls = Collections.synchronizedList(mutableListOf<String>())
        val pinned = v.toCandidate().copy(pinnedSigners = setOf("1".repeat(64)))
        val u = updater(apkBytes = bytes, candidate = pinned, helperCalls = helperCalls)
        val end = u.runUnattended(unattendedRequest(pinned))
        assertTrue((end as AppUpdateUiState.Failed).reason.english(), end is AppUpdateUiState.Failed)
        assertTrue(helperCalls.isEmpty())
        assertEquals(emptyList<String>(), updateFiles())
    }
}
