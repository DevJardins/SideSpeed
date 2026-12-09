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
internal fun isEligibleRelease(r: ResolvedRelease, includePrereleases: Boolean): Boolean =
    r.assets.any { it.name.endsWith(".apk", ignoreCase = true) } &&
        (includePrereleases || (!r.prerelease && !isPrereleaseName(r.versionName)))

/** Whether the release names a pre-release, by flag or by name marker. */
private fun isPrerelease(r: ResolvedRelease): Boolean =
    r.prerelease || isPrereleaseName(r.versionName)

/**
 * The release to offer: the highest one that is eligible under the
 * pre-release opt-in, newer than the installed app (by version code when the
 * release knows one, else by version name). Prefer releases with one usable APK.
 * If every usable release needs a file filter, pick the highest of those.
 * A stable release beats a pre-release on a version tie. Full ties keep the
 * earliest listed release.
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
    val eligible = releases.mapNotNull { release ->
        if (!isEligibleRelease(release, includePrereleases)) return@mapNotNull null
        val code = release.versionCode
        val newer = if (code != null) {
            code > installedVersionCode
        } else {
            if (installedName == null) return@mapNotNull null
            (compareSourceVersions(release.versionName, installedName, includePrereleases) ?: 0) > 0
        }
        if (!newer) return@mapNotNull null
        when (pickAsset(release.assets, assetFilter, supportedAbis)) {
            is AssetPick.One -> release to true
            is AssetPick.NeedsFilter -> release to false
            AssetPick.None -> null
        }
    }
    return eligible.maxWithOrNull(
        compareBy<Pair<ResolvedRelease, Boolean>> { it.second }
            .thenComparator { a, b -> compareReleases(a.first, b.first) },
    )?.first
}

internal fun compareReleases(a: ResolvedRelease, b: ResolvedRelease): Int {
    val ac = a.versionCode
    val bc = b.versionCode
    val version = if (ac != null && bc != null) {
        ac.compareTo(bc)
    } else {
        compareSourceVersionNumbers(a.versionName, b.versionName) ?: 0
    }
    if (version != 0) return version
    return isPrerelease(b).compareTo(isPrerelease(a))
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
    return when (neutral.size) {
        0 -> AssetPick.None
        1 -> AssetPick.One(neutral.single())
        else -> AssetPick.NeedsFilter(neutral.map { it.name })
    }
}
