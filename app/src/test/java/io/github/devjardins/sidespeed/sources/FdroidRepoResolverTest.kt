package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FdroidRepoResolverTest {
    private val abis = listOf("arm64-v8a", "armeabi-v7a")
    private val sdk = 34

    private fun resolver(http: SourceHttp) = FdroidRepoResolver(http, abis, sdk)

    private fun indexHttp(
        body: ByteArray = loadFixture("good.jar"),
        code: Int = 200,
        headers: Map<String, String> = emptyMap(),
    ) = FakeSourceHttp { _, _, _ -> FakeSourceHttp.ok(code, headers, body) }

    private fun releasesOf(outcome: ResolveOutcome): List<ResolvedRelease> {
        assertTrue(outcome is ResolveOutcome.Releases)
        return (outcome as ResolveOutcome.Releases).releases
    }

    @Test fun requestsIndexJarWithEtag() = runBlocking {
        val http = indexHttp(headers = mapOf("etag" to "\"v1\""))
        val outcome = resolver(http).resolve(testSource(fdroidUrl()), "\"v1\"")
        val req = http.requests.single()
        assertEquals("GET", req.first)
        assertEquals("https://example.com/fdroid/repo/index-v1.jar", req.second)
        assertEquals("\"v1\"", req.third["if-none-match"])
        assertTrue(outcome is ResolveOutcome.Releases)
        assertEquals("\"v1\"", (outcome as ResolveOutcome.Releases).etag)
    }

    @Test fun mapsVersionsNewestFirst() = runBlocking {
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(fdroidUrl()), null))
        assertEquals(listOf(40L, 35L, 30L), releases.map { it.versionCode })
        assertEquals(listOf("4.0", "3.5", "3.0"), releases.map { it.versionName })
        val first = releases.first()
        assertEquals("org.example.app_40.apk", first.assets.single().name)
        assertEquals(
            "https://example.com/fdroid/repo/org.example.app_40.apk",
            first.assets.single().url,
        )
        assertEquals("org.example.app", first.packageName)
        assertEquals("https://example.com/fdroid/repo", first.page)
    }

    @Test fun dropsTooNewMinSdk() = runBlocking {
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(fdroidUrl()), null))
        assertTrue(releases.none { it.versionCode == 20L })
    }

    @Test fun dropsUnsupportedNativecode() = runBlocking {
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(fdroidUrl()), null))
        assertTrue(releases.none { it.versionCode == 10L })
    }

    @Test fun badSignatureOnTamper() = runBlocking {
        val outcome = resolver(indexHttp(body = loadFixture("tampered.jar")))
            .resolve(testSource(fdroidUrl()), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_SIGNATURE), outcome)
    }

    @Test fun noReleaseWhenPackageMissing() = runBlocking {
        val outcome = resolver(indexHttp())
            .resolve(testSource(fdroidUrl(pkg = "com.other.app"), packageName = null), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.NO_RELEASE), outcome)
    }

    @Test fun notModifiedOn304() = runBlocking {
        val http = indexHttp(code = 304)
        val outcome = resolver(http).resolve(testSource(fdroidUrl()), "\"v1\"")
        assertEquals(ResolveOutcome.NotModified, outcome)
    }

    @Test fun apkNameWithSlashDropped() = runBlocking {
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(fdroidUrl()), null))
        assertTrue(releases.none { it.versionCode == 50L })
    }

    @Test fun nonSha256HashGivesNullChecksum() = runBlocking {
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(fdroidUrl()), null))
        val md5 = releases.single { it.versionCode == 35L }
        assertEquals(null, md5.assets.single().sha256)
        val sha256 = releases.single { it.versionCode == 40L }
        assertEquals(
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            sha256.assets.single().sha256,
        )
    }

    @Test fun malformedUrlFailsWithoutRequest() = runBlocking {
        val bad = listOf(
            "https://example.com/fdroid/repo",
            "https://example.com/fdroid/repo?pkg=org.example.app",
            "https://example.com/fdroid/repo?fingerprint=xyz&pkg=org.example.app",
            fdroidUrl(pkg = "com.other.app"),
        )
        for (url in bad) {
            val http = indexHttp()
            val outcome = resolver(http).resolve(testSource(url), null)
            assertEquals(url, ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), outcome)
            assertTrue(url, http.requests.isEmpty())
        }
    }
}
