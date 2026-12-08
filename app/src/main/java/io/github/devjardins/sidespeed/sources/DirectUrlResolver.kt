package io.github.devjardins.sidespeed.sources

/**
 * Resolves DIRECT_URL sources: a fixed `https` APK link. The file has no
 * version metadata, so a check only reports whether it changed since the
 * stored etag. A blank [ResolvedRelease.versionName] means "changed, the
 * version is known only after download"; callers handle it.
 *
 * Stored etag format: `e:<etag>` or `m:<last-modified>`, joined by newline
 * when both are present; `l:<content-length>` when neither header exists.
 */
class DirectUrlResolver(private val http: SourceHttp) : SourceResolver {
    override val kind = SourceKind.DIRECT_URL

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        if (!source.url.startsWith("https://")) {
            return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        }
        val conditional = conditionalHeaders(etag)
        val head = http.head(source.url, conditional)
            ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
        val response = if (head.code == 405 || head.code == 501) {
            http.get(source.url, conditional + mapOf("range" to "bytes=0-0"), 1L)
                ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
        } else {
            head
        }
        when (response.code) {
            304 -> return ResolveOutcome.NotModified
            404, 410 -> return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
        }
        if (response.code !in 200..299) return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val token = tokenOf(response.headers)
        if (token != null && token == etag) return ResolveOutcome.NotModified
        val name = source.url.substringBefore('?').substringBefore('#')
            .substringAfterLast('/').ifBlank { "download.apk" }
        val release = ResolvedRelease(
            versionName = "",
            assets = listOf(
                ResolvedAsset(
                    name = name,
                    url = source.url,
                    size = response.headers["content-length"]?.toLongOrNull()?.takeIf { it >= 0 },
                ),
            ),
            page = source.url,
        )
        return ResolveOutcome.Releases(listOf(release), token)
    }

    private fun conditionalHeaders(etag: String?): Map<String, String> {
        if (etag == null) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (line in etag.split('\n')) {
            when {
                line.startsWith("e:") -> out["if-none-match"] = line.removePrefix("e:")
                line.startsWith("m:") -> out["if-modified-since"] = line.removePrefix("m:")
            }
        }
        return out
    }

    private fun tokenOf(headers: Map<String, String>): String? {
        val etag = headers["etag"]?.takeIf { it.isNotEmpty() }
        val lastModified = headers["last-modified"]?.takeIf { it.isNotEmpty() }
        val parts = listOfNotNull(
            etag?.let { "e:$it" },
            lastModified?.let { "m:$it" },
        )
        if (parts.isNotEmpty()) return parts.joinToString("\n")
        val length = headers["content-length"]?.takeIf { it.isNotEmpty() }
        if (length != null) return "l:$length"
        return null
    }
}
