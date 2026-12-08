package io.github.devjardins.sidespeed.sources

enum class SourceUrlProblem { EMPTY, TOO_LONG, NOT_ASCII, NOT_HTTPS, HAS_CREDENTIALS, BAD_HOST, UNSUPPORTED, BAD_FINGERPRINT, BAD_PACKAGE }

sealed interface SourceUrlResult {
    data class Ok(val kind: SourceKind, val url: String, val packageName: String?) : SourceUrlResult
    data class Invalid(val problem: SourceUrlProblem) : SourceUrlResult
}

object SourceUrl {
    const val MAX_LENGTH = 2048

    private val schemePrefixes = listOf("github.com/", "gitlab.com/", "codeberg.org/")
    private val segmentChars = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('.', '_', '-')

    fun parse(raw: String): SourceUrlResult {
        val input = raw.trim()
        if (input.isEmpty()) return SourceUrlResult.Invalid(SourceUrlProblem.EMPTY)
        if (input.length > MAX_LENGTH) return SourceUrlResult.Invalid(SourceUrlProblem.TOO_LONG)
        for (c in input) {
            if (c < '!' || c > '~') return SourceUrlResult.Invalid(SourceUrlProblem.NOT_ASCII)
        }
        var rest = input
        val schemeEnd = rest.indexOf("://")
        if (schemeEnd < 0) {
            val lower = rest.lowercase()
            if (schemePrefixes.none { lower.startsWith(it) }) {
                return SourceUrlResult.Invalid(SourceUrlProblem.NOT_HTTPS)
            }
            rest = "https://$rest"
        } else {
            if (!rest.substring(0, schemeEnd).equals("https", ignoreCase = true)) {
                return SourceUrlResult.Invalid(SourceUrlProblem.NOT_HTTPS)
            }
            rest = "https://" + rest.substring(schemeEnd + 3)
        }
        var afterScheme = rest.substring("https://".length)
        val hashAt = afterScheme.indexOf('#')
        if (hashAt >= 0) afterScheme = afterScheme.substring(0, hashAt)
        val authEnd = afterScheme.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) afterScheme.length else it }
        val authority = afterScheme.substring(0, authEnd)
        val pathAndQuery = afterScheme.substring(authEnd)
        if ('@' in authority) return SourceUrlResult.Invalid(SourceUrlProblem.HAS_CREDENTIALS)
        val colonAt = authority.lastIndexOf(':')
        val hostRaw: String
        val portRaw: String?
        if (colonAt >= 0) {
            hostRaw = authority.substring(0, colonAt)
            portRaw = authority.substring(colonAt + 1)
        } else {
            hostRaw = authority
            portRaw = null
        }
        val host = hostRaw.lowercase()
        if (!isDnsName(host)) return SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST)
        var port: Int? = null
        if (portRaw != null) {
            port = portRaw.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: return SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST)
        }
        val queryAt = pathAndQuery.indexOf('?')
        val path = if (queryAt < 0) pathAndQuery else pathAndQuery.substring(0, queryAt)
        val query = if (queryAt < 0) "" else pathAndQuery.substring(queryAt + 1)
        val params = parseQuery(query)
        return when (host) {
            "github.com" -> {
                if (port != null) return SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST)
                forgeResult(SourceKind.GITHUB, "https://github.com", splitPath(path), keepFirst = 2)
            }
            "codeberg.org" -> {
                if (port != null) return SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST)
                forgeResult(SourceKind.FORGEJO, "https://codeberg.org", splitPath(path), keepFirst = 2)
            }
            "gitlab.com" -> {
                if (port != null) return SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST)
                val cut = splitPath(path).takeWhile { it != "-" }.toMutableList()
                if (cut.isNotEmpty() && cut.last().endsWith(".git") && cut.last().length > 4) {
                    cut[cut.lastIndex] = cut.last().dropLast(4)
                }
                if (cut.size < 2 || cut.size > 5 || cut.any { !isSegment(it) }) {
                    SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED)
                } else {
                    SourceUrlResult.Ok(SourceKind.GITLAB, "https://gitlab.com/" + cut.joinToString("/"), null)
                }
            }
            else -> {
                val fingerprint = params["fingerprint"]
                if (fingerprint != null) {
                    val hex = fingerprint.replace(":", "").replace(" ", "")
                    if (hex.length != 64 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
                        return SourceUrlResult.Invalid(SourceUrlProblem.BAD_FINGERPRINT)
                    }
                    val pkg = params["pkg"]
                    if (pkg == null || !isPackageName(pkg)) {
                        return SourceUrlResult.Invalid(SourceUrlProblem.BAD_PACKAGE)
                    }
                    val cleanPath = path.trimEnd('/')
                    val portPart = if (port != null) ":$port" else ""
                    SourceUrlResult.Ok(
                        SourceKind.FDROID_REPO,
                        "https://$host$portPart$cleanPath?fingerprint=${hex.lowercase()}&pkg=$pkg",
                        pkg,
                    )
                } else if (path.lowercase().endsWith(".apk")) {
                    val portPart = if (port != null) ":$port" else ""
                    val queryPart = if (query.isEmpty()) "" else "?$query"
                    SourceUrlResult.Ok(SourceKind.DIRECT_URL, "https://$host$portPart$path$queryPart", null)
                } else {
                    SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED)
                }
            }
        }
    }

    private fun forgeResult(kind: SourceKind, base: String, segments: List<String>, keepFirst: Int): SourceUrlResult {
        if (segments.size < keepFirst || segments.take(keepFirst).any { !isSegment(it) }) {
            return SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED)
        }
        val kept = segments.take(keepFirst).toMutableList()
        val last = kept.lastIndex
        if (kept[last].endsWith(".git") && kept[last].length > 4) {
            kept[last] = kept[last].dropLast(4)
        }
        return SourceUrlResult.Ok(kind, base + "/" + kept.joinToString("/"), null)
    }

    private fun splitPath(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

    private fun isSegment(s: String): Boolean =
        s.length in 1..100 && s != "." && s != ".." && s.all { it in segmentChars }

    private fun isDnsName(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host.matches(Regex("[0-9]+(\\.[0-9]+){3}"))) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        return labels.all { l ->
            l.length in 1..63 && l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } &&
                !l.startsWith('-') && !l.endsWith('-')
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            val name = if (eq < 0) part else part.substring(0, eq)
            val value = if (eq < 0) "" else part.substring(eq + 1)
            if (name.isNotEmpty() && name !in out) out[name] = value
        }
        return out
    }

    private fun isPackageName(pkg: String): Boolean {
        if (pkg.isEmpty() || pkg.length > 255) return false
        val parts = pkg.split('.')
        if (parts.size < 2) return false
        return parts.all { p ->
            p.isNotEmpty() && (p[0] in 'A'..'Z' || p[0] in 'a'..'z') &&
                p.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' }
        }
    }
}
