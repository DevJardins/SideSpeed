package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.companion.discovery.Discovery
import io.github.devjardins.sidespeed.companion.discovery.FakeLan
import io.github.devjardins.sidespeed.companion.discovery.SweepSource
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures
import io.github.devjardins.sidespeed.companion.install.SourceDownload
import io.github.devjardins.sidespeed.companion.net.FingerprintSource
import io.github.devjardins.sidespeed.companion.net.NetworkFingerprint
import io.github.devjardins.sidespeed.companion.net.TrustedNetwork
import io.github.devjardins.sidespeed.companion.remote.SourceOffer
import io.github.devjardins.sidespeed.companion.store.InMemoryCompanionStore
import io.github.devjardins.sidespeed.companion.store.SavedTv
import io.github.devjardins.sidespeed.companion.store.TvLink
import io.github.devjardins.sidespeed.companion.store.TvStatus
import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.companion.tv.FakeTvSession
import io.github.devjardins.sidespeed.companion.tv.HelperKeeper
import io.github.devjardins.sidespeed.companion.tv.InstallStream
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvConnector
import io.github.devjardins.sidespeed.companion.upkeep.TcpScanner
import io.github.devjardins.sidespeed.companion.upkeep.Upkeep
import io.github.devjardins.sidespeed.remote.RemoteWire
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class CompanionViewModelSourceInstallTest {
    private val home = NetworkFingerprint("192.168.5.1", "192.168.5.0/24", setOf("192.168.5.1"))
    private val apk = "/data/app/x/base.apk"
    private val pkgName = "com.example.app"
    private val sourceId = "abcdef012345"

    private fun statusRow(api: String) = "Row: 0 v=1, state=idle, pkg=, label=, mode=, started_ms=0, queue=0, " +
        "last_pkg=, last_label=, last_result=, last_ms=0, self=pending, version=1.0, api=$api"

    private fun checkup() =
        "Row: 0 v=1, kind=head, state=all_good, checked_ms=1731000000000, incomplete=0, " +
            "id=, severity=, fix=, safe_for_all=, free_bytes=, total_bytes=, count=, labels=, more="

    private fun health() =
        "Row: 0 v=1, kind=head, free_bytes=1200000000, total_bytes=8000000000, " +
            "avail_mem=900000000, total_mem=4000000000, name=Living%20Room, manufacturer=Vendor, " +
            "model=Box, android=14, sdk=34, helper=up, " +
            "recovery_on=0, recovery_last=, recovery_refresh_failed=0, " +
            "state=, checked_ms=, incomplete=, id=, severity=, fix=, safe_for_all=, count=, labels=, more="

    private fun sourcesRow() =
        "Row: 0 v=1, kind=item, id=$sourceId, source_kind=github, url=https://github.com/owner/repo, " +
            "pkg=$pkgName, state=ok, latest=, prerelease=0, filter=, last_check=, error="

    private fun offerRow(
        pkg: String = pkgName,
        signers: String = "",
        sha: String = "",
        size: Long = payloadBytes.size.toLong(),
        versionName: String = "1.5",
        versionCode: String = "5",
    ): String {
        val payloadMarker = "download_url=https://example.com/app.apk"
        return "Row: 0 v=1, kind=item, id=$sourceId, version_name=$versionName, version_code=$versionCode, " +
            "$payloadMarker, sha256=$sha, size=$size, signers=$signers, pkg=$pkg"
    }

    private val payloadBytes: ByteArray by lazy {
        val manifest = InstallTestFixtures.buildAxml(
            InstallTestFixtures.AxmlSpec(packageName = pkgName, versionCode = 5, versionName = "1.5", appLabelLiteral = "Example"),
        )
        InstallTestFixtures.buildZipBytes(listOf("AndroidManifest.xml" to manifest))
    }

    private inner class Rig(
        val testScope: TestScope,
        extraOutputs: Map<String, String> = emptyMap(),
        downloadBytes: ByteArray = payloadBytes,
    ) {
        var fp: NetworkFingerprint = home
        val args = mutableListOf<List<String>>()
        val sessions = mutableListOf<FakeTvSession>()
        val tmpDir = java.nio.file.Files.createTempDirectory("sidespeed-source-install-test-").toFile()
        val connector = TvConnector { _, _ ->
            FakeTvSession(
                buildMap {
                    put(TvCommands.SERIAL, "SER-1")
                    put(TvCommands.STATUS_QUERY, statusRow("5"))
                    put(TvCommands.QUERY_CHECKUP, checkup())
                    put(TvCommands.QUERY_HEALTH, health())
                    put(TvCommands.QUERY_SPACE, "Row: 0 v=1, kind=head, threshold=gb_1, last_at_ms=1731000000000, last_freed=500000000, last_skipped=")
                    put(TvCommands.QUERY_ANIMATIONS, "Row: 0 v=1, kind=head, level=faster, has_originals=1, fire_os=0")
                    put(
                        TvCommands.QUERY_HOME,
                        "Row: 0 v=1, kind=head, state=ready, current=com.example.home/com.example.home.MainActivity, original=, drifted=0, component=, label=\n" +
                            "Row: 1 v=1, kind=item, state=, current=, original=, drifted=, component=com.example.home/com.example.home.MainActivity, label=My%20Home",
                    )
                    put(TvCommands.QUERY_RECOVERY, "Row: 0 v=1, kind=head, can_enable=1, enabled=0, pending_revoke=0, fire_os=0, notice=")
                    put(
                        TvCommands.QUERY_APPS,
                        "Row: 0 v=1, kind=head, mode=selected, pkg=, label=, sideloaded=, box=, phase=, last_ms=, last_mode=, badge=\n" +
                            "Row: 1 v=1, kind=item, mode=, pkg=com.example.one, label=One, sideloaded=1, box=1, phase=waiting, last_ms=7000, last_mode=speed, badge=speed_ok",
                    )
                    put(TvCommands.QUERY_HISTORY, "Row: 0 v=1, kind=item, pkg=com.example.one, label=One, ms=8000, ok=1, code=success")
                    put(TvCommands.QUERY_ABOUT, "Row: 0 v=1, kind=head, reading_off=0, share_launches=0")
                    put(TvCommands.QUERY_SOURCES, sourcesRow())
                    put(TvCommands.PROP_ABILIST, "arm64-v8a,armeabi-v7a")
                    put(TvCommands.PROP_SDK, "34")
                    put(TvCommands.PROP_DENSITY, "320")
                    put(TvCommands.PROP_LOCALE, "en-US")
                    put(TvCommands.packagePath(pkgName), "")
                    put(TvCommands.PKG_PATH, "package:$apk")
                    put(TvCommands.PIDOF, "123")
                    put(TvCommands.cmdline(123), "app_process\u0000--apk=$apk")
                    put(TvCommands.callCompilePackage(pkgName, keepOptimized = true), "Result: Bundle[{ok=true, queued=1, req_seq=7}]")
                    put(TvCommands.callCompilePackage(pkgName, keepOptimized = false), "Result: Bundle[{ok=true, queued=1, req_seq=7}]")
                    put(TvCommands.callSourceLink(sourceId, pkgName, 5L), "Bundle[{ok=true, req_seq=0}]")
                    putAll(extraOutputs)
                },
                packageCmdHandler = { a ->
                    val list = a.toList()
                    args += list
                    val reply = when (list[0]) {
                        "install-create" -> "Success: created install session [41]"
                        "install-write" -> "Success: streamed"
                        "install-commit" -> "Success"
                        else -> "Success"
                    }
                    object : InstallStream {
                        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
                        override fun flush() = Unit
                        override fun readAllText() = reply
                        override fun close() = Unit
                    }
                },
            ).also { sessions += it }
        }
        val store = InMemoryCompanionStore(
            tvs = listOf(
                SavedTv(
                    id = "tv-1", name = "Cube", address = "192.168.5.20", serial = "SER-1", trustedNetworkId = "home",
                    link = TvLink.Classic(ackAtEpochMs = 1L), status = TvStatus.RUNNING,
                ),
            ),
            networks = listOf(TrustedNetwork("home", "Living room", home)),
        )
        val source = FingerprintSource { fp }
        val io = UnconfinedTestDispatcher(testScope.testScheduler)
        val download = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", downloadBytes.size.toLong(), ByteArrayInputStream(downloadBytes))
        })
        val vm = CompanionViewModel(
            store, source, Upkeep(store, source, connector, HelperKeeper(), TcpScanner()) { 1_000_000L }, connector,
            Discovery(listOf(SweepSource), FakeLan()), testScope, { 1_000_000L }, { "tv-1" },
            installConnector = connector, ioDispatcher = io,
            sourceDownload = download, sourceTempDir = tmpDir,
        )

        fun showSources() {
            vm.tvRemote.show("tv-1", "Cube")
            testScope.runCurrent()
        }

        fun tmpFiles(): List<String> = tmpDir.listFiles()?.map { it.name } ?: emptyList()
    }

    @Test fun noOfferFailsAndDeletesTempFile() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to "No result found."))
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("Nothing to install yet. Check now to look again.", phase.message.english())
        assertTrue(phase.canRetry)
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun signerMismatchRefusesBeforeAnyInstallCall() = runTest(UnconfinedTestDispatcher()) {
        val signers = "ab12".repeat(16)
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(signers = signers)))
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("The file isn't signed with the key the source lists.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun offerIsReadAfterTheTvPageCloses() = runTest(UnconfinedTestDispatcher()) {
        // Opening the install screen leaves the TV flow, which hides the page and closes its session.
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(pkg = "com.other.app")))
        r.showSources()
        r.vm.tvRemote.hide()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        // The offer was read: the run got past it to the package check.
        assertEquals("The file is a different app than this source names.", phase.message.english())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun wrongAppRefuses() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(pkg = "com.other.app")))
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("The file is a different app than this source names.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun bundleRefusesSingleApkOnly() = runTest(UnconfinedTestDispatcher()) {
        val base = InstallTestFixtures.buildApkBytes(
            InstallTestFixtures.AxmlSpec(packageName = pkgName, versionCode = 5, versionName = "1.5"),
        )
        val split = InstallTestFixtures.buildApkBytes(
            InstallTestFixtures.AxmlSpec(packageName = pkgName, versionCode = 5, splitName = "config.en"),
        )
        val bundle = InstallTestFixtures.buildZipBytes(listOf("base.apk" to base, "split.apk" to split))
        val r = Rig(
            this,
            mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(size = bundle.size.toLong())),
            downloadBytes = bundle,
        )
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals(
            "This source's file is a bundle. Only single APK files can be installed from a source.",
            phase.message.english(),
        )
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun alreadyInstalledRefuses() = runTest(UnconfinedTestDispatcher()) {
        val dump = "Packages:\n  Package [$pkgName] (1):\n    versionCode=5 minSdk=21 targetSdk=34\n    versionName=1.5\n"
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(),
                TvCommands.packagePath(pkgName) to "package:/data/app/$pkgName/base.apk",
                TvCommands.packageDump(pkgName) to dump,
            ),
        )
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("This app is already on the TV.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun unknownPresenceRefusesSourceInstall() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(),
                TvCommands.packagePath(pkgName) to "package:/data/app/$pkgName/base.apk",
                TvCommands.packageDump(pkgName) to "not a package dump",
            ),
        )
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("This app is already on the TV.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun unknownPresenceAtRecheckRefuses() = runTest(UnconfinedTestDispatcher()) {
        val outputs = mutableMapOf(TvCommands.querySourceOffer(sourceId) to offerRow())
        val r = Rig(this, outputs)
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        // The path appears while the person is still deciding, but dumpsys can't be parsed.
        outputs[TvCommands.packagePath(pkgName)] = "package:/data/app/$pkgName/base.apk"
        outputs[TvCommands.packageDump(pkgName)] = "not a package dump"
        r.vm.confirmInstall()
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("This app is already on the TV.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        r.vm.cancelInstall()
        runCurrent()
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun sourceInstallRefusesReplacementFromApi28() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink(sourceId, pkgName, 5L)
        val outputs = mutableMapOf(
            TvCommands.querySourceOffer(sourceId) to offerRow(),
            TvCommands.PROP_SDK to "27",
        )
        val r = Rig(this, outputs)
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        outputs[TvCommands.PROP_SDK] = "28"

        r.vm.confirmInstall()
        runCurrent()

        assertEquals(
            listOf("install-create", "-R", "-S", payloadBytes.size.toString(), "--pkg", pkgName),
            r.args.single { it[0] == "install-create" },
        )
        assertTrue(TvCommands.PROP_SDK in r.sessions.single { link in it.sent }.sent)
    }

    @Test fun sourceInstallKeepsReplacementFlagBelowApi28() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(),
                TvCommands.PROP_SDK to "27",
            ),
        )
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        r.vm.confirmInstall()
        runCurrent()

        assertEquals(
            listOf("install-create", "-r", "-S", payloadBytes.size.toString(), "--pkg", pkgName),
            r.args.single { it[0] == "install-create" },
        )
    }

    @Test fun sourceInstallRefusesAnUnreadableTransferSdk() = runTest(UnconfinedTestDispatcher()) {
        val outputs = mutableMapOf(TvCommands.querySourceOffer(sourceId) to offerRow())
        val r = Rig(this, outputs)
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        outputs[TvCommands.PROP_SDK] = ""

        r.vm.confirmInstall()
        runCurrent()

        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Failed)
        assertTrue(r.args.none { it[0] == "install-create" })
        r.vm.cancelInstall()
        runCurrent()
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun successLinksSourceWithInspectedPackage() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink(sourceId, pkgName, 5L)
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(),
                link to "Bundle[{ok=true, req_seq=0}]",
            ),
        )
        r.showSources()
        // Opening the install screen leaves the TV flow, which hides the page and closes its session.
        r.vm.tvRemote.hide()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        r.vm.confirmInstall()
        runCurrent()
        assertEquals(1, r.args.count { it[0] == "install-commit" })
        val notice = r.vm.state.value.installNotice["tv-1"]
        assertTrue(notice != null)
        assertEquals(1, r.sessions.flatMap { it.sent }.count { it == link })
        assertTrue(notice.english() != "Installed, but the TV couldn't link it to this source.")
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun refusedLinkNoticesButInstallStillSucceeds() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink(sourceId, pkgName, 5L)
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(),
                link to "Bundle[{ok=false, error=invalid_arg}]",
            ),
        )
        r.showSources()
        r.vm.tvRemote.hide()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        r.vm.confirmInstall()
        runCurrent()
        assertEquals(1, r.args.count { it[0] == "install-commit" })
        val notice = r.vm.state.value.installNotice["tv-1"]
        assertEquals("Installed, but the TV couldn't link it to this source.", notice?.english())
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun signerCheckUsesTvSdk() = runTest(UnconfinedTestDispatcher()) {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val signed = signedPayload(v2cert, v3cert)
        val r = Rig(
            this,
            mapOf(
                TvCommands.querySourceOffer(sourceId) to offerRow(signers = shaOf(v3cert), size = signed.size.toLong()),
                TvCommands.PROP_SDK to "27",
            ),
            downloadBytes = signed,
        )
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("The file isn't signed with the key the source lists.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun appInstalledDuringReviewRefuses() = runTest(UnconfinedTestDispatcher()) {
        val outputs = mutableMapOf(TvCommands.querySourceOffer(sourceId) to offerRow())
        val r = Rig(this, outputs)
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        // The app lands on the TV while the person is still deciding.
        outputs[TvCommands.packagePath(pkgName)] = "package:/data/app/$pkgName/base.apk"
        outputs[TvCommands.packageDump(pkgName)] =
            "Packages:\n  Package [$pkgName] (1):\n    versionCode=5 minSdk=21 targetSdk=34\n    versionName=1.5\n"
        r.vm.confirmInstall()
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("This app is already on the TV.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        r.vm.cancelInstall()
        runCurrent()
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun directLinkOfferReachesReview() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(versionName = "")))
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Review
        assertEquals("1.5", phase.review.newVersion)
        r.vm.cancelInstall()
        runCurrent()
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun wrongVersionCodeRefuses() = runTest(UnconfinedTestDispatcher()) {
        val r = Rig(this, mapOf(TvCommands.querySourceOffer(sourceId) to offerRow(versionCode = "6")))
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        val phase = r.vm.state.value.install?.phase as InstallPhase.Failed
        assertEquals("The file is a different version than the source lists.", phase.message.english())
        assertTrue(r.args.none { it[0] == "install-create" })
        assertEquals(emptyList(), r.tmpFiles())
        r.vm.cancelInstall()
        runCurrent()
    }

    @Test fun retryThenSuccessDeletesTempFile() = runTest(UnconfinedTestDispatcher()) {
        val link = TvCommands.callSourceLink(sourceId, pkgName, 5L)
        val outputs = mutableMapOf(
            TvCommands.querySourceOffer(sourceId) to "No result found.",
            link to "Bundle[{ok=true, req_seq=0}]",
        )
        val r = Rig(this, outputs)
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue((r.vm.state.value.install?.phase as InstallPhase.Failed).canRetry)
        outputs[TvCommands.querySourceOffer(sourceId)] = offerRow()
        r.vm.retryInstall()
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        r.vm.confirmInstall()
        runCurrent()
        assertEquals(1, r.args.count { it[0] == "install-commit" })
        assertEquals(emptyList(), r.tmpFiles())
    }

    @Test fun retryThenCancelDeletesTempFile() = runTest(UnconfinedTestDispatcher()) {
        val outputs = mutableMapOf(TvCommands.querySourceOffer(sourceId) to "No result found.")
        val r = Rig(this, outputs)
        r.showSources()
        r.vm.installFromSource("tv-1", sourceId)
        runCurrent()
        assertTrue((r.vm.state.value.install?.phase as InstallPhase.Failed).canRetry)
        outputs[TvCommands.querySourceOffer(sourceId)] = offerRow()
        r.vm.retryInstall()
        runCurrent()
        assertTrue(r.vm.state.value.install?.phase is InstallPhase.Review)
        r.vm.cancelInstall()
        runCurrent()
        assertEquals(emptyList(), r.tmpFiles())
    }

    private fun shaOf(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun le32(value: Int): ByteArray =
        java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun le64(value: Long): ByteArray =
        java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    private fun leU32(bytes: ByteArray, at: Int): Long =
        java.nio.ByteBuffer.wrap(bytes, at, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

    private fun framed(payload: ByteArray): ByteArray = le32(payload.size) + payload

    private fun signerBytes(vararg certs: ByteArray): ByteArray {
        val digestsField = framed(ByteArray(0))
        val certsField = framed(certs.fold(ByteArray(0)) { acc, cert -> acc + framed(cert) })
        val signedData = digestsField + certsField
        return framed(framed(signedData) + framed(ByteArray(0)) + framed(byteArrayOf(1, 2, 3)))
    }

    private fun schemeBytes(vararg each: ByteArray): ByteArray =
        framed(each.fold(ByteArray(0)) { acc, s -> acc + s })

    private fun signingBlock(v2: ByteArray, v3: ByteArray): ByteArray {
        fun pair(id: Long, value: ByteArray): ByteArray {
            val idBytes = le32(id.toInt())
            return le64((idBytes.size + value.size).toLong()) + idBytes + value
        }
        val pairs = pair(0x7109871aL, v2) + pair(0xf05368c0L, v3)
        val size = le64((pairs.size + 24).toLong())
        return size + pairs + size + "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
    }

    /** Splices an APK Signing Block between the zip entries and the central directory. */
    private fun signedPayload(v2cert: ByteArray, v3cert: ByteArray): ByteArray {
        val zip = payloadBytes
        var eocd = zip.size - 22
        while (eocd >= 0) {
            if (leU32(zip, eocd) == 0x06054b50L && eocd + 22 == zip.size) break
            eocd--
        }
        check(eocd >= 0)
        val cdOffset = leU32(zip, eocd + 16).toInt()
        val contents = zip.copyOfRange(0, cdOffset)
        val centralDir = zip.copyOfRange(cdOffset, eocd)
        val block = signingBlock(schemeBytes(signerBytes(v2cert)), schemeBytes(signerBytes(v3cert)))
        val patched = zip.copyOfRange(eocd, zip.size)
        le32(contents.size + block.size).copyInto(patched, 16)
        return contents + block + centralDir + patched
    }
}
