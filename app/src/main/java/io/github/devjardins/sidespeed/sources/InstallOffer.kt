package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.updates.UpdateCandidate

/** What a source offers to install when its app isn't installed yet. */
data class InstallOffer(
    val sourceId: String,
    val versionName: String,
    val versionCode: Long?,
    val page: String?,
    /** Null when more than one file fits ([needsFilter]). */
    val candidate: UpdateCandidate?,
    /** The release has more than one usable file: the person sets a file filter first. */
    val needsFilter: Boolean,
)

/**
 * The release to install: eligible under the pre-release opt-in, preferring one usable APK, then the
 * highest version (same order as [pickBestRelease], with nothing installed to be newer than).
 */
fun pickInstallRelease(
    releases: List<ResolvedRelease>,
    includePrereleases: Boolean,
    assetFilter: String?,
    supportedAbis: List<String>,
): ResolvedRelease? {
    val eligible = releases.mapNotNull { release ->
        if (!isEligibleRelease(release, includePrereleases)) return@mapNotNull null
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

/** The install offer of [source], or null when its last check found nothing installable. */
fun installOfferFor(source: AppSource, state: SourceState?, supportedAbis: List<String>): InstallOffer? {
    val releases = state?.releases ?: return null
    if (releases.isEmpty()) return null
    val release = pickInstallRelease(releases, source.includePrereleases, source.assetFilter, supportedAbis)
        ?: return null
    return when (val pick = pickAsset(release.assets, source.assetFilter, supportedAbis)) {
        is AssetPick.One -> InstallOffer(
            sourceId = source.id,
            versionName = release.versionName,
            versionCode = release.versionCode,
            page = release.page,
            candidate = UpdateCandidate(
                url = pick.asset.url,
                sha256 = pick.asset.sha256,
                size = pick.asset.size,
                versionCode = release.versionCode,
                pinnedSigners = source.pinnedSigners.ifEmpty { pick.asset.signers },
                requireChecksum = false,
            ),
            needsFilter = false,
        )
        is AssetPick.NeedsFilter -> InstallOffer(
            sourceId = source.id,
            versionName = release.versionName,
            versionCode = release.versionCode,
            page = release.page,
            candidate = null,
            needsFilter = true,
        )
        AssetPick.None -> null
    }
}
