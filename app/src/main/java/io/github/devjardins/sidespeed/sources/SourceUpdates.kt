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
 * numeric runs of the text before the first pre-release marker decide, and a
 * tied pre-release against an installed stable release is not newer.
 */
fun compareSourceVersions(latest: String, installed: String, includePrereleases: Boolean): Int? {
    if (!includePrereleases) return compareVersionNames(latest, installed)
    val a = numericRuns(baseBeforePrerelease(latest))
    val b = numericRuns(baseBeforePrerelease(installed))
    if (a.isEmpty() || b.isEmpty()) return null
    val n = maxOf(a.size, b.size)
    for (i in 0 until n) {
        val diff = a.getOrElse(i) { 0L }.compareTo(b.getOrElse(i) { 0L })
        if (diff != 0) return diff
    }
    return when {
        isPrereleaseName(latest) && !isPrereleaseName(installed) -> 0
        !isPrereleaseName(latest) && isPrereleaseName(installed) -> 1
        else -> 0
    }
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

/**
 * The source update for [app], or null when no attached source has anything
 * newer. Only sideloaded apps qualify, never SideSpeed itself. Several sources
 * for one package resolve to the highest version (version code first, else
 * version names); ties keep the earliest added source. A direct file link
 * always qualifies but never outranks a versioned update.
 */
fun sourceUpdateFor(
    app: AppEntry,
    sources: List<AppSource>,
    states: Map<String, SourceState>,
    supportedAbis: List<String>,
): SourceUpdate? {
    if (!app.isSideloaded) return null
    if (app.packageName in SideSpeedPackages.ALL) return null
    val mine = sources.filter { it.packageName == app.packageName }.sortedBy { it.addedAtMs }
    if (mine.isEmpty()) return null
    var best: SourceUpdate? = null
    var bestCode: Long? = null
    var bestName = ""
    for (source in mine) {
        val state = states[source.id]
        val evaluated = evaluate(app, source, state, supportedAbis) ?: continue
        val (update, code) = evaluated
        val better = when {
            best == null -> true
            code != null && bestCode != null -> code > bestCode
            // Only one side knows its code: the version names decide; when they can't be
            // compared, the side with a known code wins.
            update.versionName.isNotBlank() && bestName.isNotBlank() -> {
                val cmp = compareSourceVersions(update.versionName, bestName, includePrereleases = true)
                if (cmp == null) code != null && bestCode == null else cmp > 0
            }
            (code != null) != (bestCode != null) -> code != null
            update.versionName.isNotBlank() != bestName.isNotBlank() -> update.versionName.isNotBlank()
            else -> false
        }
        if (better) {
            best = update
            bestCode = code
            bestName = update.versionName
        }
    }
    return best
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
    val release = pickHighestRelease(state?.releases.orEmpty(), source.includePrereleases) ?: return null
    val releaseCode = release.versionCode
    val newer = if (releaseCode != null) {
        releaseCode > app.versionCode
    } else {
        val installed = app.versionName?.takeIf { it.isNotBlank() } ?: return null
        (compareSourceVersions(release.versionName, installed, source.includePrereleases) ?: return null) > 0
    }
    if (!newer) return null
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
