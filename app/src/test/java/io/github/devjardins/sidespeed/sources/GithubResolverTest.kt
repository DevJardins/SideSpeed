package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class ForgeFakeHttp(
    private val handler: (url: String, headers: Map<String, String>) -> HttpResponse?,
) : SourceHttp {
    data class Call(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val maxBytes: Long?,
    )

    val calls = mutableListOf<Call>()

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? {
        calls += Call("GET", url, headers, maxBytes)
        return handler(url, headers)
    }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? {
        calls += Call("HEAD", url, headers, null)
        return handler(url, headers)
    }

    override suspend fun getToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
    ): HttpFileResponse? = null
}

private fun resp(code: Int, body: String = "", headers: Map<String, String> = emptyMap()) =
    HttpResponse(code, headers, body.toByteArray(Charsets.UTF_8))

private fun githubSource(url: String = "https://github.com/acme/widget") =
    AppSource(id = "0123456789ab", kind = SourceKind.GITHUB, url = url, addedAtMs = 0)

private fun fixture(name: String): String =
    checkNotNull(object {}.javaClass.classLoader!!.getResource("sources/$name")) { name }.readText()

class GithubResolverTest {
    @Test fun requestsReleasesWithHeaders() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, "[]") }
        val out = GithubResolver(http).resolve(githubSource(), etag = null)
        assertEquals(ResolveOutcome.Failed(ResolveError.NO_RELEASE), out)
        assertEquals(1, http.calls.size)
        val call = http.calls.single()
        assertEquals("https://api.github.com/repos/acme/widget/releases?per_page=10", call.url)
        assertEquals("application/vnd.github+json", call.headers["Accept"])
        assertEquals("2022-11-28", call.headers["X-GitHub-Api-Version"])
        assertNull(call.headers["If-None-Match"])
        assertEquals(2 * 1024 * 1024L, call.maxBytes)
    }

    @Test fun sendsIfNoneMatchWhenEtagGiven() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, "[]") }
        GithubResolver(http).resolve(githubSource(), etag = "W/\"abc\"")
        assertEquals("W/\"abc\"", http.calls.single().headers["If-None-Match"])
    }

    @Test fun mapsReleasesAndSkipsDrafts() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, fixture("github-releases.json")) }
        val out = GithubResolver(http).resolve(githubSource(), etag = null)
        val releases = (out as ResolveOutcome.Releases).releases
        assertEquals(listOf("v2.0.0-beta1", "v1.9.0"), releases.map { it.versionName })
        assertTrue(releases[0].prerelease)
        assertEquals(
            "https://github.com/acme/widget/releases/tag/v2.0.0-beta1",
            releases[0].page,
        )
        assertEquals(
            listOf("app-arm64-v8a.apk", "app-armeabi-v7a.apk", "app-universal.apk", "checksums.txt"),
            releases[1].assets.map { it.name },
        )
        assertEquals(
            "https://github.com/acme/widget/releases/download/v1.9.0/app-arm64-v8a.apk",
            releases[1].assets[0].url,
        )
        assertEquals(8000L, releases[1].assets[0].size)
    }

    private suspend fun assetsWithDigest(vararg digests: Pair<String, String>): List<ResolvedAsset> {
        val assets = digests.joinToString(",") { (name, digestField) ->
            """{"name":"$name","browser_download_url":"https://example.com/$name","size":10$digestField}"""
        }
        val body = """[{"tag_name":"v1.0","html_url":"https://github.com/acme/widget/releases/tag/v1.0","assets":[$assets]}]"""
        val out = GithubResolver(ForgeFakeHttp { _, _ -> resp(200, body) }).resolve(githubSource(), null)
        return (out as ResolveOutcome.Releases).releases.single().assets
    }

    @Test fun normalizesValidSha256Digest() = runTest {
        val hash = "Ab12".repeat(16)
        val assets = assetsWithDigest("good.apk" to ",\"digest\":\"sha256:$hash\"")
        assertEquals(hash.lowercase(), assets.single().sha256)
    }

    @Test fun retainsAssetsWithMissingOrNullDigest() = runTest {
        val assets = assetsWithDigest("missing.apk" to "", "null.apk" to ""","digest":null""")
        assertEquals(listOf("missing.apk", "null.apk"), assets.map { it.name })
        assertTrue(assets.all { it.sha256 == null })
    }

    @Test fun dropsAssetsWithMalformedDigest() = runTest {
        val assets = assetsWithDigest(
            "prefix.apk" to ",\"digest\":\"sha512:${"a".repeat(64)}\"",
            "length.apk" to ",\"digest\":\"sha256:${"a".repeat(63)}\"",
            "nonhex.apk" to ",\"digest\":\"sha256:${"g".repeat(64)}\"",
            "number.apk" to ""","digest":123""",
            "empty.apk" to ",\"digest\":\"\"",
            "missing.apk" to "",
        )
        assertEquals(listOf("missing.apk"), assets.map { it.name })
    }

    @Test fun notModifiedOn304() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(304) }
        assertEquals(ResolveOutcome.NotModified, GithubResolver(http).resolve(githubSource(), "e"))
    }

    @Test fun notFoundOn404() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(404, "{}") }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.NOT_FOUND),
            GithubResolver(http).resolve(githubSource(), null),
        )
    }

    @Test fun rateLimitedOn403WithZeroRemaining() = runTest {
        val limited = ForgeFakeHttp { _, _ ->
            resp(403, "{}", mapOf("x-ratelimit-remaining" to "0"))
        }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.RATE_LIMITED),
            GithubResolver(limited).resolve(githubSource(), null),
        )
        val forbidden = ForgeFakeHttp { _, _ -> resp(403, "{}") }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.BAD_RESPONSE),
            GithubResolver(forbidden).resolve(githubSource(), null),
        )
    }

    @Test fun badResponseOnGarbage() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, "not json{{") }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.BAD_RESPONSE),
            GithubResolver(http).resolve(githubSource(), null),
        )
    }

    @Test fun networkOnNull() = runTest {
        val http = ForgeFakeHttp { _, _ -> null }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.NETWORK),
            GithubResolver(http).resolve(githubSource(), null),
        )
    }

    @Test fun noReleaseWhenEmpty() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, "[]") }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.NO_RELEASE),
            GithubResolver(http).resolve(githubSource(), null),
        )
    }

    @Test fun dropsNonHttpsAssets() = runTest {
        val body = """[{"tag_name":"v1.0","draft":false,"prerelease":false,"html_url":"https://github.com/acme/widget/releases/tag/v1.0","assets":[{"name":"plain.apk","browser_download_url":"http://example.com/plain.apk","size":10},{"name":"good.apk","browser_download_url":"https://example.com/good.apk","size":10}]}]"""
        val http = ForgeFakeHttp { _, _ -> resp(200, body) }
        val out = GithubResolver(http).resolve(githubSource(), null) as ResolveOutcome.Releases
        assertEquals(listOf("good.apk"), out.releases.single().assets.map { it.name })
    }

    @Test fun badUrlFailsWithoutRequest() = runTest {
        val http = ForgeFakeHttp { _, _ -> resp(200, "[]") }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.BAD_RESPONSE),
            GithubResolver(http).resolve(githubSource("https://example.com/acme/widget"), null),
        )
        assertTrue(http.calls.isEmpty())
    }

    @Test fun returnsEtag() = runTest {
        val http = ForgeFakeHttp { _, _ ->
            resp(200, "[]", mapOf("etag" to "W/\"v1\""))
        }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.NO_RELEASE),
            GithubResolver(http).resolve(githubSource(), null),
        )
        val withRelease = ForgeFakeHttp { _, _ ->
            resp(200, fixture("github-releases.json"), mapOf("etag" to "W/\"v2\""))
        }
        val out = GithubResolver(withRelease).resolve(githubSource(), null) as ResolveOutcome.Releases
        assertEquals("W/\"v2\"", out.etag)
    }

    @Test fun jsonAboveNestingLimitIsBadResponse() = runTest {
        val body = "[".repeat(65) + "0" + "]".repeat(65)
        val http = FakeSourceHttp { _, _, _ -> resp(200, body) }
        val result = GithubResolver(http).resolve(githubSource(), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), result)
    }

    @Test fun decodedStringDelimitersDoNotCountTowardDepth() = runTest {
        val brackets = "[".repeat(70)
        val body = """[{"tag_name":"quoted\"$brackets\\","html_url":"https://github.com/o/r/releases/tag/v1"}]"""
        val result = GithubResolver(FakeSourceHttp { _, _, _ -> resp(200, body) })
            .resolve(githubSource(), null) as ResolveOutcome.Releases
        assertEquals("quoted\"$brackets\\", result.releases.single().versionName)
    }
}
