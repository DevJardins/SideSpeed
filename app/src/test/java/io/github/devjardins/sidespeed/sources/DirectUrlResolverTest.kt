package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectUrlResolverTest {
    private val url = "https://example.com/app.apk"

    private fun source() = AppSource(
        id = "0123456789ab",
        kind = SourceKind.DIRECT_URL,
        url = url,
        addedAtMs = 0L,
    )

    private fun headHttp(
        code: Int = 200,
        headers: Map<String, String> = emptyMap(),
    ) = FakeSourceHttp { method, _, _ ->
        if (method == "HEAD") FakeSourceHttp.ok(code, headers) else null
    }

    private fun releasesOf(outcome: ResolveOutcome): ResolveOutcome.Releases {
        assertTrue(outcome is ResolveOutcome.Releases)
        return outcome as ResolveOutcome.Releases
    }

    @Test fun firstCheckReportsChange() = runBlocking {
        val http = headHttp(headers = mapOf("etag" to "\"a1\"", "content-length" to "1024"))
        val outcome = releasesOf(DirectUrlResolver(http).resolve(source(), null))
        assertEquals("e:\"a1\"", outcome.etag)
        val release = outcome.releases.single()
        assertEquals("", release.versionName)
        assertEquals(url, release.page)
        assertEquals("app.apk", release.assets.single().name)
        assertEquals(url, release.assets.single().url)
        assertEquals(1024L, release.assets.single().size)
    }

    @Test fun sameEtagIsNotModified() = runBlocking {
        val http = headHttp(headers = mapOf("etag" to "\"a1\""))
        val outcome = DirectUrlResolver(http).resolve(source(), "e:\"a1\"")
        assertEquals(ResolveOutcome.NotModified, outcome)
    }

    @Test fun server304IsNotModified() = runBlocking {
        val http = headHttp(code = 304)
        val outcome = DirectUrlResolver(http).resolve(source(), "e:\"a1\"")
        assertEquals(ResolveOutcome.NotModified, outcome)
    }

    @Test fun lastModifiedUsedWithoutEtag() = runBlocking {
        val http = headHttp(headers = mapOf("last-modified" to "Wed, 21 Oct 2015 07:28:00 GMT"))
        val outcome = releasesOf(DirectUrlResolver(http).resolve(source(), null))
        assertEquals("m:Wed, 21 Oct 2015 07:28:00 GMT", outcome.etag)
    }

    @Test fun contentLengthFallback() = runBlocking {
        val http = headHttp(headers = mapOf("content-length" to "2048"))
        val outcome = releasesOf(DirectUrlResolver(http).resolve(source(), null))
        assertEquals("l:2048", outcome.etag)
        assertEquals(ResolveOutcome.NotModified, DirectUrlResolver(http).resolve(source(), "l:2048"))
    }

    @Test fun headNotAllowedFallsBackToRangeGet() = runBlocking {
        val http = FakeSourceHttp { method, _, headers ->
            when (method) {
                "HEAD" -> FakeSourceHttp.ok(405)
                "GET" -> {
                    assertEquals("bytes=0-0", headers["range"])
                    FakeSourceHttp.ok(206, mapOf("etag" to "\"b2\""))
                }
                else -> null
            }
        }
        val outcome = releasesOf(DirectUrlResolver(http).resolve(source(), null))
        assertEquals("e:\"b2\"", outcome.etag)
        assertEquals(listOf("HEAD", "GET"), http.requests.map { it.first })
    }

    @Test fun notFoundIsNotFound() = runBlocking {
        for (code in listOf(404, 410)) {
            val outcome = DirectUrlResolver(headHttp(code = code)).resolve(source(), null)
            assertEquals(ResolveOutcome.Failed(ResolveError.NOT_FOUND), outcome)
        }
    }

    @Test fun httpUrlRefusedWithoutRequest() = runBlocking {
        val http = headHttp()
        val bad = source().copy(url = "http://example.com/app.apk")
        val outcome = DirectUrlResolver(http).resolve(bad, null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), outcome)
        assertTrue(http.requests.isEmpty())
    }

    @Test fun rangeProbeUsesTotalSizeFromContentRange() = runBlocking {
        val http = FakeSourceHttp { method, _, _ ->
            if (method == "HEAD") FakeSourceHttp.ok(405)
            else FakeSourceHttp.ok(206, mapOf("content-length" to "1", "content-range" to "bytes 0-0/2048"))
        }
        val resolver = DirectUrlResolver(http)
        val outcome = releasesOf(resolver.resolve(source(), "l:1024"))
        assertEquals(2048L, outcome.releases.single().assets.single().size)
        assertEquals("l:2048", outcome.etag)
        assertEquals(ResolveOutcome.NotModified, resolver.resolve(source(), "l:2048"))
    }

    @Test fun rangeProbeWithUnknownTotalProvidesNoSizeOrEvidenceOfChange() = runBlocking {
        for (contentRange in listOf(null, "bytes 0-0/*", "bytes 1-1/1024")) {
            val http = FakeSourceHttp { method, _, _ ->
                if (method == "HEAD") FakeSourceHttp.ok(501)
                else FakeSourceHttp.ok(206, buildMap {
                    put("content-length", "1")
                    if (contentRange != null) put("content-range", contentRange)
                })
            }
            val resolver = DirectUrlResolver(http)
            assertEquals(null, releasesOf(resolver.resolve(source(), null)).releases.single().assets.single().size)
            assertEquals(ResolveOutcome.NotModified, resolver.resolve(source(), "l:2048"))
        }
    }
}
