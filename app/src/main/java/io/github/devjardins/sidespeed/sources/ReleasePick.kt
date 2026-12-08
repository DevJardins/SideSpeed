package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.updates.isPrereleaseName

private val ABI_BY_TOKEN = mapOf(
    "arm64-v8a" to "arm64-v8a",
    "arm64" to "arm64-v8a",
    "aarch64" to "arm64-v8a",
    "armeabi-v7a" to "armeabi-v7a",
    "armeabi" to "armeabi-v7a",
    "armv7" to "armeabi-v7a",
    "arm32" to "armeabi-v7a",
    "arm" to "armeabi-v7a",
    "x86_64" to "x86_64",
    "x64" to "x86_64",
    "x86" to "x86",
)

private val abiToken = Regex(
    ABI_BY_TOKEN.keys.joinToString("|") {
        when (it) {
            "arm" -> "(?<![a-z0-9])arm(?![a-z0-9])"
            "x86" -> "x86(?!_64)"
            else -> Regex.escape(it)
        }
    },
)

private fun abisInName(name: String): Set<String> =
    abiToken.findAll(name.lowercase()).map { ABI_BY_TOKEN.getValue(it.value) }.toSet()

fun pickRelease(releases: List<ResolvedRelease>, includePrereleases: Boolean): ResolvedRelease? {
    for (r in releases) {
        if (r.assets.none { it.name.endsWith(".apk", ignoreCase = true) }) continue
        if (!includePrereleases && (r.prerelease || isPrereleaseName(r.versionName))) continue
        return r
    }
    return null
}

/** The same eligibility rule as [pickRelease]: an APK asset and no un-opted-in pre-release. */
private fun isEligibleRelease(r: ResolvedRelease, includePrereleases: Boolean): Boolean =
    r.assets.any { it.name.endsWith(".apk", ignoreCase = true) } &&
        (includePrereleases || (!r.prerelease && !isPrereleaseName(r.versionName)))

/**
 * The newest eligible release: highest version code when both sides know it,
 * else the higher version name. Ties keep the earliest listed release.
 */
fun pickHighestRelease(releases: List<ResolvedRelease>, includePrereleases: Boolean): ResolvedRelease? =
    releases.filter { isEligibleRelease(it, includePrereleases) }
        .maxWithOrNull { a, b -> compareReleases(a, b, includePrereleases) }

private fun compareReleases(a: ResolvedRelease, b: ResolvedRelease, includePrereleases: Boolean): Int {
    val ac = a.versionCode
    val bc = b.versionCode
    if (ac != null && bc != null) return ac.compareTo(bc)
    return compareSourceVersions(a.versionName, b.versionName, includePrereleases) ?: 0
}

sealed interface AssetPick {
    data class One(val asset: ResolvedAsset) : AssetPick
    data class NeedsFilter(val names: List<String>) : AssetPick
    data object None : AssetPick
}

fun pickAsset(assets: List<ResolvedAsset>, filter: String?, supportedAbis: List<String>): AssetPick {
    var apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (filter != null) {
        apks = apks.filter { AssetGlob.matches(filter, it.name) }
    }
    if (apks.isEmpty()) return AssetPick.None
    val abisByAsset = apks.associateWith { abisInName(it.name) }
    if (apks.size == 1) {
        val apk = apks.single()
        val abis = abisByAsset.getValue(apk)
        return if (abis.isEmpty() || supportedAbis.any { it in abis }) AssetPick.One(apk) else AssetPick.None
    }
    for (abi in supportedAbis) {
        val hits = apks.filter { abi in abisByAsset.getValue(it) }
        if (hits.size == 1) return AssetPick.One(hits[0])
        if (hits.size > 1) return AssetPick.NeedsFilter(hits.map { it.name })
    }
    val neutral = apks.filter { abisByAsset.getValue(it).isEmpty() }
    if (neutral.size == 1) return AssetPick.One(neutral[0])
    return AssetPick.NeedsFilter(apks.map { it.name })
}
