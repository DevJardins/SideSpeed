package io.github.devjardins.sidespeed.sources

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val GITHUB_MAX_BYTES = 2 * 1024 * 1024L

internal fun parseOwnerRepo(url: String, host: String): Pair<String, String>? {
    val uri = try {
        java.net.URI(url)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (uri.scheme != "https") return null
    if (!uri.host.equals(host, ignoreCase = true)) return null
    if (uri.userInfo != null || uri.port != -1) return null
    if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) return null
    val parts = uri.path.split("/").filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    return parts[0] to parts[1]
}

internal fun isRateLimited(code: Int, headers: Map<String, String>, codes: Set<Int>): Boolean {
    if (code !in codes) return false
    if (headers["x-ratelimit-remaining"]?.trim() == "0") return true
    return headers.containsKey("retry-after")
}

internal fun httpsUrlOrNull(raw: Any?): String? {
    val s = raw as? String ?: return null
    if (!s.startsWith("https://") || s.length <= "https://".length) return null
    return s
}

internal fun positiveSizeOrNull(raw: Any?): Long? =
    (raw as? Number)?.toLong()?.takeIf { it > 0 }

internal fun releaseArrayOrNull(body: ByteArray): JSONArray? {
    if (!jsonDepthOk(body)) return null
    return try {
        JSONArray(String(body, Charsets.UTF_8))
    } catch (_: JSONException) {
        null
    }
}

class GithubResolver(private val http: SourceHttp) : SourceResolver {
    override val kind: SourceKind = SourceKind.GITHUB

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        val (owner, repo) = parseOwnerRepo(source.url, "github.com")
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/vnd.github+json"
        headers["X-GitHub-Api-Version"] = "2022-11-28"
        if (etag != null) headers["If-None-Match"] = etag
        val response = http.get(
            "https://api.github.com/repos/$owner/$repo/releases?per_page=10",
            headers,
            GITHUB_MAX_BYTES,
        ) ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
        if (response.code == 304) return ResolveOutcome.NotModified
        if (response.code == 404) return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
        if (isRateLimited(response.code, response.headers, setOf(403, 429))) {
            return ResolveOutcome.Failed(ResolveError.RATE_LIMITED)
        }
        if (response.code != 200) return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val array = releaseArrayOrNull(response.body)
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val releases = ArrayList<ResolvedRelease>(array.length())
        for (i in 0 until array.length()) {
            mapRelease(array.opt(i) as? JSONObject ?: continue)?.let(releases::add)
        }
        if (releases.isEmpty()) return ResolveOutcome.Failed(ResolveError.NO_RELEASE)
        return ResolveOutcome.Releases(releases, response.headers["etag"])
    }

    private fun mapRelease(o: JSONObject): ResolvedRelease? {
        if (o.optBoolean("draft", false)) return null
        val tag = o.opt("tag_name") as? String
        val name = o.opt("name") as? String
        val versionName = tag?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() } ?: return null
        val page = (o.opt("html_url") as? String)?.takeIf { it.startsWith("https://github.com/") }
            ?: return null
        val assets = ArrayList<ResolvedAsset>()
        val rawAssets = o.opt("assets")
        if (rawAssets is JSONArray) {
            for (i in 0 until rawAssets.length()) {
                val a = rawAssets.opt(i) as? JSONObject ?: continue
                val url = httpsUrlOrNull(a.opt("browser_download_url")) ?: continue
                val digest = a.opt("digest")
                val sha256 = if (digest == null || digest === JSONObject.NULL) {
                    null
                } else {
                    if (digest !is String || !digest.startsWith("sha256:")) continue
                    digest.removePrefix("sha256:").toSha256() ?: continue
                }
                assets += ResolvedAsset(
                    name = (a.opt("name") as? String).orEmpty(),
                    url = url,
                    size = positiveSizeOrNull(a.opt("size")),
                    sha256 = sha256,
                )
            }
        }
        return ResolvedRelease(
            versionName = versionName,
            prerelease = o.optBoolean("prerelease", false),
            assets = assets,
            page = page,
        )
    }
}
