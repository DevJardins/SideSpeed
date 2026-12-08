package io.github.devjardins.sidespeed.sources

import org.json.JSONArray
import org.json.JSONObject

private const val FORGEJO_MAX_BYTES = 2 * 1024 * 1024L

class ForgejoResolver(private val http: SourceHttp) : SourceResolver {
    override val kind: SourceKind = SourceKind.FORGEJO

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        val (owner, repo) = parseOwnerRepo(source.url, "codeberg.org")
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val headers = LinkedHashMap<String, String>()
        if (etag != null) headers["If-None-Match"] = etag
        val response = http.get(
            "https://codeberg.org/api/v1/repos/$owner/$repo/releases?limit=10",
            headers,
            FORGEJO_MAX_BYTES,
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
        val page = (o.opt("html_url") as? String)?.takeIf { it.startsWith("https://codeberg.org/") }
            ?: return null
        val assets = ArrayList<ResolvedAsset>()
        val rawAssets = o.opt("assets")
        if (rawAssets is JSONArray) {
            for (i in 0 until rawAssets.length()) {
                val a = rawAssets.opt(i) as? JSONObject ?: continue
                val url = httpsUrlOrNull(a.opt("browser_download_url")) ?: continue
                assets += ResolvedAsset(
                    name = (a.opt("name") as? String).orEmpty(),
                    url = url,
                    size = positiveSizeOrNull(a.opt("size")),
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
