package io.github.devjardins.sidespeed.sources

/** Where a source's releases come from. */
enum class SourceKind { GITHUB, GITLAB, FORGEJO, FDROID_REPO, DIRECT_URL }

/** Most sources one TV keeps. */
const val MAX_SOURCES = 200

/**
 * One source the person added: a release page SideSpeed checks for an app.
 * Stored on the TV only. [packageName] is null until a resolve or a download
 * proves which app the source serves.
 */
data class AppSource(
    /** 12 lowercase hex chars, made on the TV. */
    val id: String,
    val kind: SourceKind,
    /** Normalised https URL: repo page, F-Droid repo address with `?fingerprint=`, or APK URL. */
    val url: String,
    val packageName: String? = null,
    val includePrereleases: Boolean = false,
    /** Glob over asset file names, `*` and `?` only. */
    val assetFilter: String? = null,
    val autoUpdate: Boolean = false,
    /** SHA-256 of the signing certificates, lowercase hex, pinned at first install. */
    val pinnedSigners: Set<String> = emptySet(),
    val addedAtMs: Long,
)

/** One release a resolver found. */
data class ResolvedRelease(
    val versionName: String,
    /** Known for F-Droid repos; forges usually don't give one. */
    val versionCode: Long? = null,
    val prerelease: Boolean = false,
    val assets: List<ResolvedAsset>,
    /** Human page for this release, https. */
    val page: String,
    /** Package name when the source states it up front (F-Droid repos). */
    val packageName: String? = null,
)

/** One downloadable file of a release. */
data class ResolvedAsset(
    val name: String,
    /** https only. */
    val url: String,
    val size: Long? = null,
    /** 64 lowercase hex chars when the source gives one. */
    val sha256: String? = null,
    /** Signer SHA-256 set when the source gives it (F-Droid repos). */
    val signers: Set<String> = emptySet(),
)

/** Stable failure codes, also sent to the Companion as `error:<code>`. */
enum class ResolveError(val code: String) {
    NETWORK("network"),
    NOT_FOUND("not_found"),
    RATE_LIMITED("rate_limited"),
    BAD_RESPONSE("bad_response"),
    BAD_SIGNATURE("bad_signature"),
    NO_RELEASE("no_release"),
}

/** The result of checking one source once. */
sealed interface ResolveOutcome {
    /** Newest first; already filtered for pre-releases by the caller's rule. */
    data class Releases(val releases: List<ResolvedRelease>, val etag: String?) : ResolveOutcome
    data object NotModified : ResolveOutcome
    data class Failed(val error: ResolveError) : ResolveOutcome
}
