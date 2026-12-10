package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText

/** Apps that can take an update source: sideloaded, not SideSpeed itself, by label. */
fun eligibleApps(apps: List<AppEntry>, ownPkg: String): List<AppEntry> =
    apps.filter { it.isSideloaded && it.packageName != ownPkg && it.packageName !in SideSpeedPackages.ALL }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

/** The state pill of one source row, using the same release pick as the Companion's row. */
fun sourceRowPill(source: AppSource, state: SourceState?): UiText {
    if (state == null || (state.lastCheckMs == 0L && state.lastError == null && state.releases.isEmpty())) {
        return UiText.Res(R.string.sources_pill_not_checked)
    }
    state.lastError?.let { error ->
        return if (error == ResolveError.RATE_LIMITED) {
            UiText.Res(R.string.sources_pill_rate_limited)
        } else {
            UiText.Res(R.string.sources_pill_check_failed)
        }
    }
    val picked = pickRelease(state.releases, source.includePrereleases)
    if (picked != null && picked.versionName.isNotBlank()) {
        return uiText(R.string.sources_pill_latest, UiText.Ltr(picked.versionName))
    }
    if (source.kind == SourceKind.DIRECT_URL) return UiText.Res(R.string.sources_pill_file_link)
    return UiText.Res(R.string.sources_pill_not_checked)
}

/** What the Add flow shows for [outcome]: null when the source was added. */
fun addOutcomeMessage(outcome: SourceAddOutcome): UiText? = when (outcome) {
    is SourceAddOutcome.Added -> null
    is SourceAddOutcome.Invalid -> when (outcome.problem) {
        SourceUrlProblem.EMPTY -> UiText.Res(R.string.sources_error_empty)
        SourceUrlProblem.TOO_LONG -> UiText.Res(R.string.sources_error_too_long)
        SourceUrlProblem.NOT_ASCII -> UiText.Res(R.string.sources_error_not_ascii)
        SourceUrlProblem.NOT_HTTPS -> UiText.Res(R.string.sources_error_not_https)
        SourceUrlProblem.HAS_CREDENTIALS -> UiText.Res(R.string.sources_error_credentials)
        SourceUrlProblem.BAD_HOST,
        SourceUrlProblem.UNSUPPORTED,
        -> UiText.Res(R.string.sources_error_unsupported)
        SourceUrlProblem.BAD_FINGERPRINT -> UiText.Res(R.string.sources_error_bad_fingerprint)
        SourceUrlProblem.BAD_PACKAGE -> UiText.Res(R.string.sources_error_bad_package)
    }
    SourceAddOutcome.WrongPackage -> UiText.Res(R.string.sources_error_wrong_package)
    SourceAddOutcome.NotEligible -> UiText.Res(R.string.sources_error_not_eligible)
    SourceAddOutcome.NeedsPackage -> UiText.Res(R.string.sources_error_needs_package)
    SourceAddOutcome.AlreadyInstalled -> UiText.Res(R.string.sources_error_already_installed)
    SourceAddOutcome.Duplicate -> UiText.Res(R.string.sources_error_duplicate)
    SourceAddOutcome.Full -> UiText.Plural(
        R.plurals.sources_error_full,
        MAX_SOURCES,
        listOf(UiText.Integer(MAX_SOURCES.toLong())),
    )
}

/** The file-filter error line, or null when [filter] is empty (clears) or valid. */
fun assetFilterMessage(filter: String): UiText? =
    if (filter.isEmpty() || AssetGlob.isValid(filter)) null
    else UiText.Res(R.string.sources_filter_error)

/** The host and path of [url] without its query, or [url] when it has no host. */
fun sourceHostPath(url: String): String {
    val afterScheme = url.substringAfter("://", "")
    if (afterScheme.isEmpty()) return url
    val host = afterScheme.substringBefore('/').substringBefore('?')
    if (host.isEmpty() || '.' !in host) return url
    val path = afterScheme.substringAfter('/', "").substringBefore('?').trimEnd('/')
    return if (path.isEmpty()) host else "$host/$path"
}

/**
 * What Check now says when its check stored nothing new: a check under a
 * minute old, or one skipped (GitHub's hourly budget spent, or no resolver).
 */
fun checkResultNotice(result: SourceCheckResult): UiText? = when (result) {
    SourceCheckResult.CHECKED -> null
    SourceCheckResult.FRESH -> UiText.Res(R.string.sources_check_fresh)
    SourceCheckResult.SKIPPED -> UiText.Res(R.string.sources_check_skipped)
}
