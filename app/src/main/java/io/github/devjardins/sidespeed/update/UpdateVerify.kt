package io.github.devjardins.sidespeed.update

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.updates.compareVersionNames
import java.io.File
import java.security.MessageDigest

private val HEX64 = Regex("^[0-9a-fA-F]{64}$")

/** A parsed APK's identity: package, version, and signing-certificate SHA-256 set. */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    val signerSha256: Set<String>,
    val versionName: String? = null,
)

/** Either verified or rejected with a one-line plain reason. */
sealed interface VerifyResult {
    object Ok : VerifyResult
    data class Rejected(val reason: UiText) : VerifyResult
}

/**
 * Returns the lowercase hex SHA-256 for [fileName]'s exact line in a SHA256SUMS text, or null.
 * Accepts `hash  name`, `hash *name` (binary marker), CRLF endings, and ignores other files'
 * lines (including versioned twins like `SideSpeed-0.5.0.apk`). The hash must be 64 hex chars.
 */
fun parseSha256Sums(text: String, fileName: String): String? {
    for (raw in text.split('\n')) {
        val line = raw.trimEnd('\r').trim()
        if (line.isEmpty()) continue
        val parts = line.split(Regex("\\s+"), limit = 2)
        if (parts.size != 2) continue
        val (hash, name) = parts
        if (!HEX64.matches(hash)) continue
        val bare = if (name.startsWith("*")) name.substring(1) else name
        if (bare == fileName) return hash.lowercase()
    }
    return null
}

/**
 * All checks from the design, in order: checksum, parse, package, version, signer set equality.
 * [expectedPackage] is SideSpeed's own package for self-updates, or the updated app's package
 * for sideloaded-app updates. [expectedVersionCode] is null for self-updates (any newer version
 * is accepted) and the catalog variant's version code for app updates (the APK must match it
 * exactly, and it must be newer than the installed one). Sources the person adds often give no
 * checksum or version code: with [checksumRequired] false a missing checksum is skipped (a given
 * one is still checked), and with [expectedVersionCode] null any newer version is accepted, as
 * long as the package and the exact signer set match. When [pinnedSigners] is non-empty the
 * APK's signer set must equal it too, after the installed-set equality check.
 *
 * Some apps publish a new release without raising the version code. When [installedVersionName]
 * is given, an APK with the same version code passes the version check only when its version
 * name is strictly newer by [compareVersionNames] (stable names only). A lower version code never
 * passes. Self-updates leave [installedVersionName] null, so they always need a higher code.
 */
fun verifyUpdate(
    fileSha256: String,
    expectedSha256: String?,
    apk: ApkFacts?,
    installedVersionCode: Long,
    installedSignerSha256: Set<String>,
    expectedPackage: String,
    expectedVersionCode: Long? = null,
    checksumRequired: Boolean = true,
    pinnedSigners: Set<String> = emptySet(),
    installedVersionName: String? = null,
): VerifyResult {
    if (expectedSha256 == null) {
        if (checksumRequired) return VerifyResult.Rejected(UiText.Res(R.string.update_verify_no_checksum))
    } else if (!fileSha256.equals(expectedSha256, ignoreCase = true)) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_checksum_mismatch))
    }
    if (apk == null) return VerifyResult.Rejected(UiText.Res(R.string.update_verify_unreadable_apk))
    if (apk.packageName != expectedPackage) {
        return VerifyResult.Rejected(uiText(R.string.update_verify_wrong_package, UiText.Ltr(apk.packageName)))
    }
    if (expectedVersionCode != null && apk.versionCode != expectedVersionCode) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_version_mismatch))
    }
    if (!isNewerApk(apk, installedVersionCode, installedVersionName)) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_not_newer))
    }
    if (apk.signerSha256.isEmpty() || installedSignerSha256.isEmpty()) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_signer_unknown))
    }
    if (apk.signerSha256 != installedSignerSha256) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_signer_mismatch))
    }
    if (pinnedSigners.isNotEmpty() && apk.signerSha256 != pinnedSigners) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_signer_mismatch))
    }
    return VerifyResult.Ok
}

/**
 * True when [apk] is newer than the installed app: a higher version code, or the same code with
 * a strictly newer stable version name when [installedVersionName] is known.
 */
internal fun isNewerApk(apk: ApkFacts, installedVersionCode: Long, installedVersionName: String?): Boolean = when {
    apk.versionCode > installedVersionCode -> true
    apk.versionCode < installedVersionCode -> false
    else -> {
        val apkName = apk.versionName
        apkName != null && installedVersionName != null &&
            (compareVersionNames(apkName, installedVersionName) ?: 0) > 0
    }
}

/**
 * Checks for a first install from a source, in order: checksum when given, readable APK, package equals
 * [expectedPackage] when known, version equals [expectedVersionCode] when known, not already installed,
 * not SideSpeed, signer set known, and equal to [expectedSigners] when non-empty (F-Droid gives them;
 * forges don't, so the first install trusts the APK's own key).
 */
fun verifyNewInstall(
    fileSha256: String,
    expectedSha256: String?,
    apk: ApkFacts?,
    expectedPackage: String?,
    expectedSigners: Set<String>,
    isInstalled: (String) -> Boolean,
    ownPackages: Set<String>,
    expectedVersionCode: Long? = null,
): VerifyResult {
    if (expectedSha256 != null && !fileSha256.equals(expectedSha256, ignoreCase = true)) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_checksum_mismatch))
    }
    if (apk == null) return VerifyResult.Rejected(UiText.Res(R.string.update_verify_unreadable_apk))
    if (expectedPackage != null && apk.packageName != expectedPackage) {
        return VerifyResult.Rejected(uiText(R.string.update_verify_wrong_package, UiText.Ltr(apk.packageName)))
    }
    if (expectedVersionCode != null && apk.versionCode != expectedVersionCode) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_version_mismatch))
    }
    if (isInstalled(apk.packageName)) {
        return VerifyResult.Rejected(UiText.Res(R.string.install_verify_already_installed))
    }
    if (apk.packageName in ownPackages || apk.packageName in SideSpeedPackages.ALL) {
        return VerifyResult.Rejected(UiText.Res(R.string.install_verify_own_app))
    }
    if (apk.signerSha256.isEmpty()) {
        return VerifyResult.Rejected(UiText.Res(R.string.update_verify_signer_unknown))
    }
    if (expectedSigners.isNotEmpty() && apk.signerSha256 != expectedSigners) {
        return VerifyResult.Rejected(UiText.Res(R.string.install_verify_signer_mismatch))
    }
    return VerifyResult.Ok
}

/** Lowercase hex SHA-256 of a file's bytes. */
fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
