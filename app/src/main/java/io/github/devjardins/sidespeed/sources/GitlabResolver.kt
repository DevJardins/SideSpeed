package io.github.devjardins.sidespeed.sources

import org.json.JSONArray
import org.json.JSONObject

private const val GITLAB_MAX_BYTES = 2 * 1024 * 1024L

internal fun encodeProjectPath(path: String): String {
    val out = StringBuilder()
    for (b in path.toByteArray(Charsets.UTF_8)) {
        val c = b.toInt() and 0xFF
        val ch = c.toChar()
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
            out.append(ch)
        } else {
            out.append('%')
            out.append("0123456789ABCDEF"[c ushr 4])
            out.append("0123456789ABCDEF"[c and 0x0F])
        }
    }
    return out.toString()
}

internal fun parseGitlabPath(url: String): String? {
    val uri = try {
        java.net.URI(url)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (uri.scheme != "https") return null
    if (!uri.host.equals("gitlab.com", ignoreCase = true)) return null
    if (uri.userInfo != null || uri.port != -1) return null
    if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) return null
    val parts = uri.path.split("/").filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    return parts.joinToString("%2F") { encodeProjectPath(it) }
}

class GitlabResolver(private val http: SourceHttp) : SourceResolver {
    override val kind: SourceKind = SourceKind.GITLAB

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        val encoded = parseGitlabPath(source.url)
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val rawPath = try {
            java.net.URI(source.url).path.split("/").filter { it.isNotEmpty() }.joinToString("/")
        } catch (_: IllegalArgumentException) {
            return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        }
        val headers = LinkedHashMap<String, String>()
        if (etag != null) headers["If-None-Match"] = etag
        val response = http.get(
            "https://gitlab.com/api/v4/projects/$encoded/releases?per_page=10",
            headers,
            GITLAB_MAX_BYTES,
        ) ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
        if (response.code == 304) return ResolveOutcome.NotModified
        if (response.code == 404) return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
        if (isRateLimited(response.code, response.headers, setOf(429))) {
            return ResolveOutcome.Failed(ResolveError.RATE_LIMITED)
        }
        if (response.code != 200) return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val array = releaseArrayOrNull(response.body)
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val releases = ArrayList<ResolvedRelease>(array.length())
        for (i in 0 until array.length()) {
            mapRelease(array.opt(i) as? JSONObject ?: continue, rawPath)?.let(releases::add)
        }
        if (releases.isEmpty()) return ResolveOutcome.Failed(ResolveError.NO_RELEASE)
        return ResolveOutcome.Releases(releases, response.headers["etag"])
    }

    private fun mapRelease(o: JSONObject, rawPath: String): ResolvedRelease? {
        val versionName = (o.opt("tag_name") as? String)?.takeIf { it.isNotBlank() } ?: return null
        val page = ((o.optJSONObject("_links")?.opt("self")) as? String)
            ?.takeIf { it.startsWith("https://gitlab.com/") }
            ?: "https://gitlab.com/$rawPath/-/releases"
        val assets = ArrayList<ResolvedAsset>()
        val links = o.optJSONObject("assets")?.opt("links")
        if (links is JSONArray) {
            for (i in 0 until links.length()) {
                val a = links.opt(i) as? JSONObject ?: continue
                val direct = a.opt("direct_asset_url") as? String
                val fallback = a.opt("url") as? String
                val url = httpsUrlOrNull(direct?.takeIf { it.isNotBlank() } ?: fallback) ?: continue
                val path = try {
                    java.net.URI(url).path
                } catch (_: java.net.URISyntaxException) {
                    continue
                }
                val name = path?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: continue
                assets += ResolvedAsset(name = name, url = url)
            }
        }
        return ResolvedRelease(
            versionName = versionName,
            prerelease = o.optBoolean("upcoming_release", false),
            assets = assets,
            page = page,
        )
    }
}
