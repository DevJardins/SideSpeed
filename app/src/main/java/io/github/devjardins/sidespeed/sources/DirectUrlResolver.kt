package io.github.devjardins.sidespeed.sources

private val oneByteRange = Regex("bytes 0-0/([0-9]+)", RegexOption.IGNORE_CASE)

/**
 * Resolves DIRECT_URL sources: a fixed `https` APK link. The file has no
 * version metadata, so a check only reports whether it changed since the
 * stored etag. A blank [ResolvedRelease.versionName] means "changed, the
 * version is known only after download"; callers handle it.
 *
 * Stored etag format: `e:<etag>` or `m:<last-modified>`, joined by newline
 * when both are present. Without either validator, `l:<size>` records an
 * observed length and `l:` records an unknown length.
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
        val rangeProbe = head.code == 405 || head.code == 501
        val response = if (rangeProbe) {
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
        val size = if (rangeProbe) {
            val contentRange = response.headers["content-range"].orEmpty()
            oneByteRange.matchEntire(contentRange)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
        } else {
            response.headers["content-length"]?.toLongOrNull()?.takeIf { it >= 0 }
        }
        val validator = validatorOf(response.headers)
        val token = validator ?: "l:${size?.toString().orEmpty()}"
        if (etag != null) {
            val changed = if (validator != null) {
                validator != etag
            } else {
                val previousSize = etag.takeIf { it.startsWith("l:") }?.substring(2)?.toLongOrNull()
                size != null && previousSize != null && size != previousSize
            }
            if (!changed) return ResolveOutcome.NotModified
        }
        val name = source.url.substringBefore('?').substringBefore('#')
            .substringAfterLast('/').ifBlank { "download.apk" }
        val release = ResolvedRelease(
            versionName = "",
            assets = listOf(
                ResolvedAsset(
                    name = name,
                    url = source.url,
                    size = size,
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

    private fun validatorOf(headers: Map<String, String>): String? {
        val etag = headers["etag"]?.takeIf { it.isNotEmpty() }
        val lastModified = headers["last-modified"]?.takeIf { it.isNotEmpty() }
        val parts = listOfNotNull(
            etag?.let { "e:$it" },
            lastModified?.let { "m:$it" },
        )
        if (parts.isNotEmpty()) return parts.joinToString("\n")
        return null
    }
}
