package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.updates.isPrereleaseName

private val ABI_TOKENS: Map<String, List<String>> = mapOf(
    "arm64-v8a" to listOf("arm64-v8a", "arm64", "aarch64"),
    "armeabi-v7a" to listOf("armeabi-v7a", "armeabi", "armv7", "arm32"),
    "x86_64" to listOf("x86_64", "x64"),
    "x86" to listOf("x86"),
)

private fun tokensOf(abi: String): List<String> = ABI_TOKENS[abi].orEmpty()

private fun allTokens(): List<Pair<String, List<String>>> = ABI_TOKENS.entries.map { it.key to it.value }

private fun nameHasToken(lowerName: String, token: String): Boolean {
    if (token == "x86") {
        var from = 0
        while (true) {
            val at = lowerName.indexOf(token, from)
            if (at < 0) return false
            if (!lowerName.startsWith("_64", at + token.length)) return true
            from = at + token.length
        }
    }
    return token in lowerName
}

private fun matchesToken(lowerName: String, tokens: List<String>): Boolean =
    tokens.any { nameHasToken(lowerName, it) }

private fun hasAnyKnownToken(lowerName: String): Boolean =
    allTokens().any { (_, tokens) -> matchesToken(lowerName, tokens) }

/**
 * Glob over asset file names: `*` runs, `?` chars, case-insensitive, whole
 * name, linear time. Stands in for AssetGlob, which is not on this branch.
 */
internal fun globMatches(pattern: String, name: String): Boolean {
    val p = pattern.lowercase()
    val s = name.lowercase()
    var pi = 0
    var si = 0
    var star = -1
    var back = 0
    while (si < s.length) {
        if (pi < p.length && (p[pi] == '?' || p[pi] == s[si])) {
            pi++
            si++
        } else if (pi < p.length && p[pi] == '*') {
            star = pi
            back = si
            pi++
        } else if (star >= 0) {
            back++
            si = back
            pi = star + 1
        } else {
            return false
        }
    }
    while (pi < p.length && p[pi] == '*') pi++
    return pi == p.length
}

fun pickRelease(releases: List<ResolvedRelease>, includePrereleases: Boolean): ResolvedRelease? {
    for (r in releases) {
        if (r.assets.none { it.name.endsWith(".apk", ignoreCase = true) }) continue
        if (!includePrereleases && (r.prerelease || isPrereleaseName(r.versionName))) continue
        return r
    }
    return null
}

sealed interface AssetPick {
    data class One(val asset: ResolvedAsset) : AssetPick
    data class NeedsFilter(val names: List<String>) : AssetPick
    data object None : AssetPick
}

fun pickAsset(assets: List<ResolvedAsset>, filter: String?, supportedAbis: List<String>): AssetPick {
    var apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (filter != null) {
        apks = apks.filter { globMatches(filter, it.name) }
    }
    if (apks.isEmpty()) return AssetPick.None
    if (apks.size == 1) return AssetPick.One(apks[0])
    for (abi in supportedAbis) {
        val tokens = tokensOf(abi)
        if (tokens.isEmpty()) continue
        val hits = apks.filter { matchesToken(it.name.lowercase(), tokens) }
        if (hits.size == 1) return AssetPick.One(hits[0])
        if (hits.size > 1) return AssetPick.NeedsFilter(hits.map { it.name })
    }
    val neutral = apks.filter {
        val lower = it.name.lowercase()
        "universal" in lower || !hasAnyKnownToken(lower)
    }
    if (neutral.size == 1) return AssetPick.One(neutral[0])
    return AssetPick.NeedsFilter(apks.map { it.name })
}
