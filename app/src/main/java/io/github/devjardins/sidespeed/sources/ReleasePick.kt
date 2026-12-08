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

/** Whether the release names a pre-release, by flag or by name marker. */
private fun isPrerelease(r: ResolvedRelease): Boolean =
    r.prerelease || isPrereleaseName(r.versionName)

/**
 * The release to offer: the highest one that is eligible under the
 * pre-release opt-in, newer than the installed app (by version code when the
 * release knows one, else by version name), and has a file this TV can use
 * ([pickAsset] chooses one file or asks for a filter). Highest wins; an
 * equal numeric version prefers the stable release over a pre-release no
 * matter the listing order; a full tie keeps the earliest listed release.
 */
fun pickBestRelease(
    releases: List<ResolvedRelease>,
    includePrereleases: Boolean,
    installedVersionName: String?,
    installedVersionCode: Long,
    assetFilter: String?,
    supportedAbis: List<String>,
): ResolvedRelease? {
    val installedName = installedVersionName?.takeIf { it.isNotBlank() }
    return releases.filter { r ->
        if (!isEligibleRelease(r, includePrereleases)) return@filter false
        val code = r.versionCode
        val newer = if (code != null) {
            code > installedVersionCode
        } else {
            if (installedName == null) return@filter false
            (compareSourceVersions(r.versionName, installedName, includePrereleases) ?: return@filter false) > 0
        }
        if (!newer) return@filter false
        pickAsset(r.assets, assetFilter, supportedAbis) !is AssetPick.None
    }.maxWithOrNull { a, b -> compareReleases(a, b) }
}

private fun compareReleases(a: ResolvedRelease, b: ResolvedRelease): Int {
    val ac = a.versionCode
    val bc = b.versionCode
    // Both sides know their code: it decides, and equal codes tie (the
    // earliest listed release wins) even when the names differ.
    if (ac != null && bc != null) return ac.compareTo(bc)
    // Otherwise the names decide with opt-in comparison (pre-releases
    // comparable), an incomparable pair ties; either way a stable release
    // beats a pre-release on an equal numeric version, whatever order they
    // were listed in.
    val cmp = compareSourceVersions(a.versionName, b.versionName, includePrereleases = true)
    if (cmp != null && cmp != 0) return cmp
    val ap = isPrerelease(a)
    val bp = isPrerelease(b)
    if (ap != bp) return if (ap) -1 else 1
    return 0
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
