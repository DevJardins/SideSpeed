package io.github.devjardins.sidespeed.updates

/**
 * One APK to try as an update of an installed app, from the curated feed or a person's source.
 */
data class UpdateCandidate(
    val url: String, // https only
    val sha256: String?, // 64 lowercase hex when known; checked when present
    val size: Long?, // exact size when known
    val versionCode: Long?, // exact versionCode the APK must have, when known
    val pinnedSigners: Set<String> = emptySet(), // when non-empty, the APK's signer set must equal it too
    val requireChecksum: Boolean, // true for the curated feed (today's rule), false for a person's source
)

fun ApkVariant.toCandidate(): UpdateCandidate =
    UpdateCandidate(url, sha256, size, versionCode, requireChecksum = true)
