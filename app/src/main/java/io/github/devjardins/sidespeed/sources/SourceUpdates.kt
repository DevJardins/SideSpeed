package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.updates.PRERELEASE_RE
import io.github.devjardins.sidespeed.updates.UpdateCandidate
import io.github.devjardins.sidespeed.updates.compareVersionNames
import io.github.devjardins.sidespeed.updates.isPrereleaseName
import io.github.devjardins.sidespeed.updates.numericRuns

/**
 * An update a person's own source offers for an installed app. Versioned
 * sources badge like curated-feed updates; a direct file link never badges
 * (blank [versionName]) but the Compile screen still offers a check.
 */
data class SourceUpdate(
    val packageName: String,
    val sourceId: String,
    val kind: SourceKind,
    val host: String,
    /** Blank for [SourceKind.DIRECT_URL]: the version is known only after download. */
    val versionName: String,
    val page: String?,
    /** Null when the file can't be chosen ([needsFilter]) or proven ([AssetPick.None] never builds one). */
    val candidate: UpdateCandidate?,
    /** The release has more than one file: the person must set a file filter first. */
    val needsFilter: Boolean,
)

/** True for updates that badge: versioned, non-direct-URL ones. */
val SourceUpdate.badgeWorthy: Boolean
    get() = kind != SourceKind.DIRECT_URL && versionName.isNotBlank()

/** Packages with at least one source: the curated feed never serves them. */
fun sourcedPackages(sources: List<AppSource>): Set<String> =
    sources.mapNotNullTo(LinkedHashSet()) { it.packageName }

/**
 * Compares two version names for a source check. Without opt-in this is the
 * curated [compareVersionNames] (null for pre-releases). With opt-in the
 * numeric runs before the first pre-release marker decide first. If those
 * tie, a stable release wins over a pre-release, and two pre-releases are
 * ordered by their suffix identifiers.
 */
fun compareSourceVersions(latest: String, installed: String, includePrereleases: Boolean): Int? {
    if (!includePrereleases) return compareVersionNames(latest, installed)
    val numeric = compareSourceVersionNumbers(latest, installed) ?: return null
    if (numeric != 0) return numeric
    val latestPrerelease = isPrereleaseName(latest)
    val installedPrerelease = isPrereleaseName(installed)
    if (latestPrerelease && installedPrerelease) return comparePrereleaseSuffixes(latest, installed)
    return installedPrerelease.compareTo(latestPrerelease)
}

private val prereleaseSeparators = Regex("[.-]|(?<=[a-zA-Z])(?=[0-9])|(?<=[0-9])(?=[a-zA-Z])")

private fun prereleaseIdentifiers(version: String): List<String> {
    val start = PRERELEASE_RE.find(version)?.range?.first ?: return emptyList()
    return version.substring(start).split(prereleaseSeparators).filter { it.isNotEmpty() }
}

internal fun comparePrereleaseSuffixes(left: String, right: String): Int {
    val a = prereleaseIdentifiers(left)
    val b = prereleaseIdentifiers(right)
    for (i in 0 until minOf(a.size, b.size)) {
        val diff = comparePrereleaseIdentifiers(a[i], b[i])
        if (diff != 0) return diff
    }
    return a.size.compareTo(b.size)
}

private fun comparePrereleaseIdentifiers(left: String, right: String): Int {
    val leftNumeric = left.all { it in '0'..'9' }
    val rightNumeric = right.all { it in '0'..'9' }
    if (leftNumeric != rightNumeric) return rightNumeric.compareTo(leftNumeric)
    if (!leftNumeric) return left.lowercase().compareTo(right.lowercase())

    // Compare digit strings without a fixed-width integer limit.
    val a = left.trimStart('0')
    val b = right.trimStart('0')
    val length = a.length.compareTo(b.length)
    return if (length != 0) length else a.compareTo(b)
}

internal fun compareSourceVersionNumbers(left: String, right: String): Int? {
    val a = numericRuns(baseBeforePrerelease(left))
    val b = numericRuns(baseBeforePrerelease(right))
    if (a.isEmpty() || b.isEmpty()) return null
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0L }.compareTo(b.getOrElse(i) { 0L })
        if (diff != 0) return diff
    }
    return 0
}

/** The text before the first pre-release marker, or the whole name when stable. */
private fun baseBeforePrerelease(v: String): String {
    val at = PRERELEASE_RE.find(v)?.range?.first ?: return v
    return v.substring(0, at)
}

/** The host of a source URL ("github.com"), or the URL itself when it has none. */
private fun sourceHost(url: String): String =
    runCatching { java.net.URI(url).host?.takeIf { it.isNotBlank() } }.getOrNull()
        ?: url.substringAfter("https://").substringBefore('/')

/** One source's offer plus its release version code, or null when it has nothing newer. */
private data class RankedUpdate(val update: SourceUpdate, val code: Long?, val addedAtMs: Long)

private fun compareOfferNames(a: RankedUpdate, b: RankedUpdate): Int {
    val left = a.update.versionName
    val right = b.update.versionName
    // When numeric comparison is unavailable, classifying each name separately
    // keeps every unparseable name below every parseable one.
    return compareSourceVersions(left, right, includePrereleases = true)
        ?: numericRuns(baseBeforePrerelease(left)).isNotEmpty()
            .compareTo(numericRuns(baseBeforePrerelease(right)).isNotEmpty())
}

/**
 * The source update for [app], or null when no attached source has anything
 * newer. Only sideloaded apps qualify, never SideSpeed itself. Several
 * sources for one package resolve under one total order (version codes when
 * every offer knows one, else version names); ties keep the earliest added
 * source, so the winner never depends on the sources' listing order. A
 * direct file link always qualifies but never outranks a versioned update.
 */
fun sourceUpdateFor(
    app: AppEntry,
    sources: List<AppSource>,
    states: Map<String, SourceState>,
    supportedAbis: List<String>,
): SourceUpdate? {
    if (!app.isSideloaded) return null
    if (app.packageName in SideSpeedPackages.ALL) return null
    val ranked = sources
        .filter { it.packageName == app.packageName }
        .mapNotNull { source ->
            val (update, code) = evaluate(app, source, states[source.id], supportedAbis)
                ?: return@mapNotNull null
            RankedUpdate(update, code, source.addedAtMs)
        }
    val versioned = ranked.filter { it.update.kind != SourceKind.DIRECT_URL }
    if (versioned.isEmpty()) return ranked.minByOrNull { it.addedAtMs }?.update
    // A single comparison basis for the full set keeps the ordering transitive.
    val byVersion = if (versioned.all { it.code != null }) {
        compareBy<RankedUpdate> { it.code }
    } else {
        Comparator(::compareOfferNames)
    }
    return versioned.maxWithOrNull(byVersion.thenByDescending { it.addedAtMs })?.update
}

/**
 * One update per installed app with a newer release (or a direct file link).
 * Pure mapping over the inputs, so collectors recompute it with a fresh app
 * list whenever packages change instead of keeping a stale map.
 */
fun buildSourceUpdates(
    apps: List<AppEntry>,
    sources: List<AppSource>,
    states: Map<String, SourceState>,
    supportedAbis: List<String>,
): Map<String, SourceUpdate> = apps.mapNotNull { app ->
    sourceUpdateFor(app, sources, states, supportedAbis)?.let { app.packageName to it }
}.toMap()

/** One source's update plus its release version code for ranking, or null when it has none. */
private fun evaluate(
    app: AppEntry,
    source: AppSource,
    state: SourceState?,
    supportedAbis: List<String>,
): Pair<SourceUpdate, Long?>? {
    if (source.kind == SourceKind.DIRECT_URL) {
        return SourceUpdate(
            packageName = app.packageName,
            sourceId = source.id,
            kind = source.kind,
            host = sourceHost(source.url),
            versionName = "",
            page = null,
            candidate = UpdateCandidate(
                url = source.url,
                sha256 = null,
                size = null,
                versionCode = null,
                pinnedSigners = source.pinnedSigners,
                requireChecksum = false,
            ),
            needsFilter = false,
        ) to null
    }
    // Eligibility, newness and file choice rank the source's own releases first.
    val release = pickBestRelease(
        state?.releases.orEmpty(),
        source.includePrereleases,
        app.versionName,
        app.versionCode,
        source.assetFilter,
        supportedAbis,
    ) ?: return null
    val pick = pickAsset(release.assets, source.assetFilter, supportedAbis)
    val candidate = when (pick) {
        is AssetPick.One -> UpdateCandidate(
            url = pick.asset.url,
            sha256 = pick.asset.sha256,
            size = pick.asset.size,
            versionCode = release.versionCode,
            pinnedSigners = source.pinnedSigners,
            requireChecksum = false,
        )
        is AssetPick.NeedsFilter -> null
        AssetPick.None -> return null
    }
    return SourceUpdate(
        packageName = app.packageName,
        sourceId = source.id,
        kind = source.kind,
        host = sourceHost(source.url),
        versionName = release.versionName,
        page = release.page,
        candidate = candidate,
        needsFilter = pick is AssetPick.NeedsFilter,
    ) to release.versionCode
}
