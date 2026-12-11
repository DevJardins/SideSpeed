package io.github.devjardins.sidespeed.update

import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.resolve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateVerifyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sums_picks_exact_name_line() {
        val other = "a".repeat(64)
        val good = "b".repeat(64)
        val text = "$other  SideSpeed-0.5.0.apk\n$good  SideSpeed.apk\r\n"
        assertEquals(good, parseSha256Sums(text, "SideSpeed.apk"))
    }

    @Test fun sums_accepts_star_binary_marker_and_uppercase() {
        val upper = "AB".repeat(32)
        assertEquals(upper.lowercase(), parseSha256Sums("$upper  *SideSpeed.apk", "SideSpeed.apk"))
    }

    @Test fun sums_missing_or_malformed_returns_null() {
        val good = "b".repeat(64)
        assertNull(parseSha256Sums("$good  SideSpeed-0.5.0.apk\n", "SideSpeed.apk"))
        assertNull(parseSha256Sums("", "SideSpeed.apk"))
        assertNull(parseSha256Sums("zzz  SideSpeed.apk\n", "SideSpeed.apk"))
        assertNull(parseSha256Sums("${"c".repeat(63)}  SideSpeed.apk\n", "SideSpeed.apk"))
        assertNull(parseSha256Sums("${"c".repeat(65)}  SideSpeed.apk\n", "SideSpeed.apk"))
        assertNull(parseSha256Sums("${"g".repeat(64)}  SideSpeed.apk\n", "SideSpeed.apk"))
    }

    @Test fun verify_ok_when_all_match() {
        val hash = "d".repeat(64)
        val apk = ApkFacts(
            packageName = SideSpeedPackages.RELEASE,
            versionCode = 5,
            signerSha256 = setOf("e".repeat(64)),
        )
        assertEquals(
            VerifyResult.Ok,
            verifyUpdate(
                fileSha256 = hash,
                expectedSha256 = hash,
                apk = apk,
                installedVersionCode = 4,
                installedSignerSha256 = setOf("e".repeat(64)),
                expectedPackage = SideSpeedPackages.RELEASE,
            ),
        )
    }

    // Electric Eel 32.80.9.3 shipped with the same versionCode (2461) as 32.80.9.2.
    private val eelPkg = "org.cygnusx1.electriceel.stable"
    private val eelSigner = setOf("e".repeat(64))
    private fun eel(versionName: String?, code: Long = 2461) = ApkFacts(eelPkg, code, eelSigner, versionName)
    private fun verifyEel(apk: ApkFacts, installedName: String?, installedCode: Long = 2461) = verifyUpdate(
        fileSha256 = "d".repeat(64),
        expectedSha256 = null,
        apk = apk,
        installedVersionCode = installedCode,
        installedSignerSha256 = eelSigner,
        expectedPackage = eelPkg,
        checksumRequired = false,
        installedVersionName = installedName,
    )

    @Test fun same_code_with_newer_version_name_is_accepted() {
        assertEquals(VerifyResult.Ok, verifyEel(eel("32.80.9.3"), "32.80.9.2"))
    }

    @Test fun same_code_with_same_or_older_version_name_is_rejected() {
        for (name in listOf("32.80.9.2", "32.80.9.1", "32.80.9")) {
            val result = verifyEel(eel(name), "32.80.9.2")
            assertTrue(name, result is VerifyResult.Rejected)
            assertEquals(name, "Not newer than the installed version.", (result as VerifyResult.Rejected).reason.english())
        }
    }

    @Test fun same_code_without_comparable_names_is_rejected() {
        assertTrue(verifyEel(eel(null), "32.80.9.2") is VerifyResult.Rejected)
        assertTrue(verifyEel(eel("32.80.9.3"), null) is VerifyResult.Rejected)
        assertTrue(verifyEel(eel("32.80.9.3-beta"), "32.80.9.2") is VerifyResult.Rejected)
        assertTrue(verifyEel(eel("nightly"), "32.80.9.2") is VerifyResult.Rejected)
    }

    @Test fun lower_code_is_rejected_even_with_newer_version_name() {
        assertTrue(verifyEel(eel("99.0", code = 2460), "32.80.9.2") is VerifyResult.Rejected)
    }

    @Test fun same_code_still_checks_signers() {
        val other = eel("32.80.9.3").copy(signerSha256 = setOf("0".repeat(64)))
        assertEquals(
            "Signer does not match the installed app.",
            (verifyEel(other, "32.80.9.2") as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun self_update_never_accepts_same_code() {
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 4, eelSigner, "0.10.2")
        assertTrue(
            verifyUpdate("d".repeat(64), "d".repeat(64), apk, 4, eelSigner, SideSpeedPackages.RELEASE)
                is VerifyResult.Rejected,
        )
    }

    @Test fun debugRejectsReleaseApk() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val releaseApk = ApkFacts(
            packageName = SideSpeedPackages.RELEASE,
            versionCode = 5,
            signerSha256 = signer,
        )
        val result = verifyUpdate(
            fileSha256 = hash,
            expectedSha256 = hash,
            apk = releaseApk,
            installedVersionCode = 4,
            installedSignerSha256 = signer,
            expectedPackage = SideSpeedPackages.DEBUG,
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "Wrong package: ${SideSpeedPackages.RELEASE}.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun verify_rejects() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val pkg = SideSpeedPackages.RELEASE
        fun okApk() = ApkFacts(
            packageName = pkg,
            versionCode = 5,
            signerSha256 = signer,
        )
        val cases = listOf(
            "sha mismatch" to verifyUpdate("f".repeat(64), hash, okApk(), 4, signer, pkg),
            "null expected" to verifyUpdate(hash, null, okApk(), 4, signer, pkg),
            "null apk" to verifyUpdate(hash, hash, null, 4, signer, pkg),
            "wrong package" to verifyUpdate(hash, hash, okApk().copy(packageName = "com.evil.app"), 4, signer, pkg),
            "same version" to verifyUpdate(hash, hash, okApk().copy(versionCode = 4), 4, signer, pkg),
            "older version" to verifyUpdate(hash, hash, okApk().copy(versionCode = 3), 4, signer, pkg),
            "signer differs" to verifyUpdate(hash, hash, okApk().copy(signerSha256 = setOf("0".repeat(64))), 4, signer, pkg),
            "signer subset" to verifyUpdate(hash, hash, okApk().copy(signerSha256 = signer + "0".repeat(64)), 4, signer, pkg),
        )
        for ((name, result) in cases) {
            assertTrue(name, result is VerifyResult.Rejected)
            assertTrue(name, (result as VerifyResult.Rejected).reason.english().isNotEmpty())
        }
        assertEquals("Checksum mismatch.", (cases[0].second as VerifyResult.Rejected).reason.english())
        assertEquals("No checksum found for this update.", (cases[1].second as VerifyResult.Rejected).reason.english())
        assertEquals("Could not read the downloaded APK.", (cases[2].second as VerifyResult.Rejected).reason.english())
        assertEquals("Wrong package: com.evil.app.", (cases[3].second as VerifyResult.Rejected).reason.english())
        assertEquals(
            "Wrong package: \u2066com.evil.app\u2069.",
            (cases[3].second as VerifyResult.Rejected).reason.resolve(EnglishStrings, rtl = true),
        )
        assertEquals("Not newer than the installed version.", (cases[4].second as VerifyResult.Rejected).reason.english())
        assertEquals("Not newer than the installed version.", (cases[5].second as VerifyResult.Rejected).reason.english())
        assertEquals("Signer does not match the installed app.", (cases[6].second as VerifyResult.Rejected).reason.english())
        assertEquals("Signer does not match the installed app.", (cases[7].second as VerifyResult.Rejected).reason.english())
    }

    @Test fun verify_rejects_empty_signer_sets() {
        val hash = "d".repeat(64)
        val pkg = SideSpeedPackages.RELEASE
        val signer = setOf("e".repeat(64))
        val cases = listOf(
            "both empty" to verifyUpdate(hash, hash, ApkFacts(pkg, 5, emptySet()), 4, emptySet(), pkg),
            "apk empty" to verifyUpdate(hash, hash, ApkFacts(pkg, 5, emptySet()), 4, signer, pkg),
            "installed empty (lookup failed)" to verifyUpdate(hash, hash, ApkFacts(pkg, 5, signer), 4, emptySet(), pkg),
        )
        for ((name, result) in cases) {
            assertTrue(name, result is VerifyResult.Rejected)
            assertEquals("Signer unknown: refusing the update.", (result as VerifyResult.Rejected).reason.english())
        }
    }

    @Test fun app_update_ok_when_all_match() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        assertEquals(
            VerifyResult.Ok,
            verifyUpdate(hash, hash, apk, 4, signer, "com.nuvio.tv", 5),
        )
    }

    @Test fun app_update_rejects() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        fun okApk() = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        val cases = listOf(
            "sha mismatch" to verifyUpdate("f".repeat(64), hash, okApk(), 4, signer, "com.nuvio.tv", 5),
            "null apk" to verifyUpdate(hash, hash, null, 4, signer, "com.nuvio.tv", 5),
            "wrong package" to verifyUpdate(hash, hash, okApk().copy(packageName = "com.evil.app"), 4, signer, "com.nuvio.tv", 5),
            "version is not the listed one" to verifyUpdate(hash, hash, okApk().copy(versionCode = 6), 4, signer, "com.nuvio.tv", 5),
            "listed version is not newer" to verifyUpdate(hash, hash, okApk(), 5, signer, "com.nuvio.tv", 5),
            "older than installed" to verifyUpdate(hash, hash, okApk().copy(versionCode = 3), 4, signer, "com.nuvio.tv", 5),
            "signer differs" to verifyUpdate(hash, hash, okApk().copy(signerSha256 = setOf("0".repeat(64))), 4, signer, "com.nuvio.tv", 5),
        )
        for ((name, result) in cases) {
            assertTrue(name, result is VerifyResult.Rejected)
            assertTrue(name, (result as VerifyResult.Rejected).reason.english().isNotEmpty())
        }
        assertEquals("Version does not match the update.", (cases[3].second as VerifyResult.Rejected).reason.english())
    }

    @Test fun self_update_ignores_expected_version() {
        // Self-updates accept any newer version: no listed version is passed.
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 9, signer)
        assertEquals(VerifyResult.Ok, verifyUpdate(hash, hash, apk, 4, signer, SideSpeedPackages.RELEASE))
    }

    @Test fun missingChecksumStillRejectedByDefault() {
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, signer)
        val result = verifyUpdate(
            fileSha256 = "d".repeat(64),
            expectedSha256 = null,
            apk = apk,
            installedVersionCode = 4,
            installedSignerSha256 = signer,
            expectedPackage = SideSpeedPackages.RELEASE,
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "No checksum found for this update.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun missingChecksumAllowedWhenNotRequired() {
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, signer)
        assertEquals(
            VerifyResult.Ok,
            verifyUpdate(
                fileSha256 = "d".repeat(64),
                expectedSha256 = null,
                apk = apk,
                installedVersionCode = 4,
                installedSignerSha256 = signer,
                expectedPackage = SideSpeedPackages.RELEASE,
                checksumRequired = false,
            ),
        )
    }

    @Test fun checksumStillCheckedWhenGivenAndNotRequired() {
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, signer)
        val result = verifyUpdate(
            fileSha256 = "f".repeat(64),
            expectedSha256 = "d".repeat(64),
            apk = apk,
            installedVersionCode = 4,
            installedSignerSha256 = signer,
            expectedPackage = SideSpeedPackages.RELEASE,
            checksumRequired = false,
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "Checksum mismatch.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun pinnedSignersMustMatch() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, signer)
        val result = verifyUpdate(
            fileSha256 = hash,
            expectedSha256 = hash,
            apk = apk,
            installedVersionCode = 4,
            installedSignerSha256 = signer,
            expectedPackage = SideSpeedPackages.RELEASE,
            pinnedSigners = setOf("0".repeat(64)),
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "Signer does not match the installed app.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun pinnedSignersEmptyIgnored() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, signer)
        assertEquals(
            VerifyResult.Ok,
            verifyUpdate(
                hash,
                hash,
                apk,
                4,
                signer,
                SideSpeedPackages.RELEASE,
                pinnedSigners = emptySet(),
            ),
        )
    }

    @Test fun pinnedCheckedAfterInstalledEquality() {
        // The APK signer differs from the installed set: the installed-equality
        // check reports signer_mismatch even when the pin equals the APK set.
        val hash = "d".repeat(64)
        val installed = setOf("e".repeat(64))
        val apkSigners = setOf("0".repeat(64))
        val apk = ApkFacts(SideSpeedPackages.RELEASE, 5, apkSigners)
        val result = verifyUpdate(
            fileSha256 = hash,
            expectedSha256 = hash,
            apk = apk,
            installedVersionCode = 4,
            installedSignerSha256 = installed,
            expectedPackage = SideSpeedPackages.RELEASE,
            pinnedSigners = apkSigners,
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "Signer does not match the installed app.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun newInstallOk() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        assertEquals(
            VerifyResult.Ok,
            verifyNewInstall(hash, hash, apk, "com.nuvio.tv", signer, { false }, emptySet()),
        )
    }

    @Test fun newInstallChecksumMismatch() {
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        val result = verifyNewInstall("f".repeat(64), "d".repeat(64), apk, "com.nuvio.tv", signer, { false }, emptySet())
        assertTrue(result is VerifyResult.Rejected)
        assertEquals("Checksum mismatch.", (result as VerifyResult.Rejected).reason.english())
    }

    @Test fun newInstallWrongPackage() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.evil.app", versionCode = 5, signerSha256 = signer)
        val result = verifyNewInstall(hash, hash, apk, "com.nuvio.tv", emptySet(), { false }, emptySet())
        assertTrue(result is VerifyResult.Rejected)
        assertEquals("Wrong package: com.evil.app.", (result as VerifyResult.Rejected).reason.english())
    }

    @Test fun newInstallAlreadyInstalled() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        val result = verifyNewInstall(hash, hash, apk, "com.nuvio.tv", emptySet(), { true }, emptySet())
        assertTrue(result is VerifyResult.Rejected)
        assertEquals("This app is already on your TV.", (result as VerifyResult.Rejected).reason.english())
    }

    @Test fun newInstallOwnAppRefused() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        for (own in SideSpeedPackages.ALL) {
            val apk = ApkFacts(packageName = own, versionCode = 5, signerSha256 = signer)
            val result = verifyNewInstall(hash, null, apk, null, emptySet(), { false }, SideSpeedPackages.ALL)
            assertTrue(own, result is VerifyResult.Rejected)
            assertEquals(
                "SideSpeed can't install itself from a source.",
                (result as VerifyResult.Rejected).reason.english(),
            )
        }
    }

    @Test fun newInstallSignerUnknown() {
        val hash = "d".repeat(64)
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = emptySet())
        val result = verifyNewInstall(hash, null, apk, "com.nuvio.tv", emptySet(), { false }, emptySet())
        assertTrue(result is VerifyResult.Rejected)
        assertEquals("Signer unknown: refusing the update.", (result as VerifyResult.Rejected).reason.english())
    }

    @Test fun newInstallSignerMismatchWithExpected() {
        val hash = "d".repeat(64)
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = setOf("0".repeat(64)))
        val result = verifyNewInstall(
            hash, null, apk, "com.nuvio.tv", setOf("e".repeat(64)), { false }, emptySet(),
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals(
            "The file isn't signed with the key the source lists.",
            (result as VerifyResult.Rejected).reason.english(),
        )
    }

    @Test fun newInstallRejectsWrongVersionCode() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        val result = verifyNewInstall(
            hash, null, apk, "com.nuvio.tv", emptySet(), { false }, emptySet(),
            expectedVersionCode = 6,
        )
        assertTrue(result is VerifyResult.Rejected)
        assertEquals("Version does not match the update.", (result as VerifyResult.Rejected).reason.english())
    }

    @Test fun newInstallAcceptsMatchingVersionCode() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        assertEquals(
            VerifyResult.Ok,
            verifyNewInstall(
                hash, null, apk, "com.nuvio.tv", emptySet(), { false }, emptySet(),
                expectedVersionCode = 5,
            ),
        )
    }

    @Test fun newInstallWithoutExpectedVersionCodeSkipsTheCheck() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        assertEquals(
            VerifyResult.Ok,
            verifyNewInstall(hash, null, apk, "com.nuvio.tv", emptySet(), { false }, emptySet()),
        )
    }

    @Test fun newInstallNoExpectedSignersTrustsApk() {
        val hash = "d".repeat(64)
        val signer = setOf("e".repeat(64))
        val apk = ApkFacts(packageName = "com.nuvio.tv", versionCode = 5, signerSha256 = signer)
        assertEquals(
            VerifyResult.Ok,
            verifyNewInstall(hash, null, apk, "com.nuvio.tv", emptySet(), { false }, emptySet()),
        )
    }

    @Test fun sha256_hex_matches_file_bytes() {
        val f: File = tmp.newFile("a.bin")
        f.writeBytes("hello".toByteArray())
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha256Hex(f))
    }
}
