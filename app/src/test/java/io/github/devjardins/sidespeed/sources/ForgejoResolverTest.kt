package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeForgejoHttp(
    private val handler: (url: String, headers: Map<String, String>) -> HttpResponse?,
) : SourceHttp {
    val urls = mutableListOf<String>()

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? {
        urls += url
        return handler(url, headers)
    }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? {
        urls += url
        return handler(url, headers)
    }

    override suspend fun getToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
    ): HttpFileResponse? = null
}

private fun forgejoSource(url: String = "https://codeberg.org/acme/widget") =
    AppSource(id = "0123456789ab", kind = SourceKind.FORGEJO, url = url, addedAtMs = 0)

class ForgejoResolverTest {
    private fun fixture(): String =
        checkNotNull(
            object {}.javaClass.classLoader!!.getResource("sources/codeberg-releases.json"),
        ).readText()

    @Test fun mapsCodebergReleases() = runTest {
        val http = FakeForgejoHttp { _, _ ->
            HttpResponse(200, emptyMap(), fixture().toByteArray(Charsets.UTF_8))
        }
        val out = ForgejoResolver(http).resolve(forgejoSource(), etag = null)
        val releases = (out as ResolveOutcome.Releases).releases
        assertEquals(
            "https://codeberg.org/api/v1/repos/acme/widget/releases?limit=10",
            http.urls.single(),
        )
        assertEquals(listOf("v4.0.0-alpha1", "v3.9.0"), releases.map { it.versionName })
        assertTrue(releases[0].prerelease)
        assertEquals(
            listOf("app-arm64-v8a.apk", "app-universal.apk"),
            releases[1].assets.map { it.name },
        )
    }

    @Test fun skipsDrafts() = runTest {
        val http = FakeForgejoHttp { _, _ ->
            HttpResponse(200, emptyMap(), fixture().toByteArray(Charsets.UTF_8))
        }
        val out = ForgejoResolver(http).resolve(forgejoSource(), null) as ResolveOutcome.Releases
        assertTrue(out.releases.none { it.versionName == "v4.1.0" })
    }

    @Test fun jsonAboveNestingLimitIsBadResponse() = runTest {
        val body = "[".repeat(65) + "0" + "]".repeat(65)
        val http = FakeSourceHttp { _, _, _ -> HttpResponse(200, emptyMap(), body.toByteArray()) }
        val result = ForgejoResolver(http).resolve(forgejoSource(), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), result)
    }
}
