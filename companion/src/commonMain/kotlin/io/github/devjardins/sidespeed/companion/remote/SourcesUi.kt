package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_fingerprint
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_host
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_package
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_credentials
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_empty
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_not_ascii
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_not_https
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_too_long
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_unsupported
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_wrong_package
import io.github.devjardins.sidespeed.companion.resources.tv_sources_pill_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_sources_pill_file_link
import io.github.devjardins.sidespeed.companion.resources.tv_sources_pill_latest
import io.github.devjardins.sidespeed.companion.resources.tv_sources_pill_not_checked
import io.github.devjardins.sidespeed.companion.resources.tv_sources_pill_rate_limited
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceUrlProblem
import io.github.devjardins.sidespeed.sources.SourceUrlResult
import org.jetbrains.compose.resources.StringResource

/** The live problem line under the sources address field; null when the address can be added. */
fun sourceUrlProblemText(result: SourceUrlResult, pkg: String?): StringResource? = when (result) {
    is SourceUrlResult.Ok -> when {
        result.packageName != null && pkg != null && result.packageName != pkg ->
            Res.string.tv_sources_error_wrong_package
        '\'' in result.url -> Res.string.tv_sources_error_unsupported
        else -> null
    }
    is SourceUrlResult.Invalid -> when (result.problem) {
        SourceUrlProblem.EMPTY -> Res.string.tv_sources_error_empty
        SourceUrlProblem.TOO_LONG -> Res.string.tv_sources_error_too_long
        SourceUrlProblem.NOT_ASCII -> Res.string.tv_sources_error_not_ascii
        SourceUrlProblem.NOT_HTTPS -> Res.string.tv_sources_error_not_https
        SourceUrlProblem.HAS_CREDENTIALS -> Res.string.tv_sources_error_credentials
        SourceUrlProblem.BAD_HOST -> Res.string.tv_sources_error_bad_host
        SourceUrlProblem.UNSUPPORTED -> Res.string.tv_sources_error_unsupported
        SourceUrlProblem.BAD_FINGERPRINT -> Res.string.tv_sources_error_bad_fingerprint
        SourceUrlProblem.BAD_PACKAGE -> Res.string.tv_sources_error_bad_package
    }
}

/**
 * A source's title when the TV names no app: its address's host and path, without scheme,
 * query, fragment or trailing slash, at most 48 characters with an ellipsis. The address
 * itself reads as-is when it has no host.
 */
fun sourceTitle(url: String): String {
    val hostAndPath = hostPathOf(url) ?: return url.take(MAX_SOURCE_TITLE_CHARS)
    if (hostAndPath.length <= MAX_SOURCE_TITLE_CHARS) return hostAndPath
    return hostAndPath.take(MAX_SOURCE_TITLE_CHARS - 1) + "…"
}

private const val MAX_SOURCE_TITLE_CHARS = 48

private fun hostPathOf(url: String): String? {
    val afterScheme = url.substringAfter("://", "")
    if (afterScheme.isEmpty()) return null
    val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    if (host.isEmpty() || '.' !in host) return null
    val path = afterScheme.substringAfter('/', "").substringBefore('?').substringBefore('#').trimEnd('/')
    return if (path.isEmpty()) host else "$host/$path"
}

/** The state pill of one source row: not checked, failed, rate-limited, latest release, or file link. */
fun sourcePill(source: RemoteSource): UiText = when {
    source.state == RemoteWire.SOURCE_UNCHECKED -> UiText.Res(Res.string.tv_sources_pill_not_checked)
    source.state == RemoteWire.SOURCE_ERROR ->
        if (source.error == ResolveError.RATE_LIMITED.code) {
            UiText.Res(Res.string.tv_sources_pill_rate_limited)
        } else {
            UiText.Res(Res.string.tv_sources_pill_check_failed)
        }
    source.latest != null ->
        UiText.Res(Res.string.tv_sources_pill_latest, listOf(UiText.Ltr(source.latest)))
    source.sourceKind == SourceKind.DIRECT_URL.name.lowercase() ->
        UiText.Res(Res.string.tv_sources_pill_file_link)
    else -> UiText.Res(Res.string.tv_sources_pill_not_checked)
}
