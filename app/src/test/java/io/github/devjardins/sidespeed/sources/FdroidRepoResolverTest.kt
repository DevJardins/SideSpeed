package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FdroidRepoResolverTest {
    @get:Rule val tmp = TemporaryFolder()

    private val abis = listOf("arm64-v8a", "armeabi-v7a")
    private val sdk = 34

    private fun resolver(http: SourceHttp) = FdroidRepoResolver(http, abis, sdk, tmp.root)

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

    @Test fun notFoundWhenTrackedPackageIsMissing() = runBlocking {
        val outcome = resolver(indexHttp())
            .resolve(testSource(fdroidUrl().substringBefore("&pkg="), packageName = "com.other.app"), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.NOT_FOUND), outcome)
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

    @Test fun fingerprintOnlyUsesTrackedPackage() = runBlocking {
        val url = fdroidUrl().substringBefore("&pkg=")
        val releases = releasesOf(resolver(indexHttp()).resolve(testSource(url), null))
        assertEquals(listOf(40L, 35L, 30L), releases.map { it.versionCode })
    }

    @Test fun missingIndexV1DoesNotRequestAnotherIndexFormat() = runBlocking {
        val http = indexHttp(code = 404)
        val outcome = resolver(http).resolve(testSource(fdroidUrl()), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.NOT_FOUND), outcome)
        assertEquals(1, http.requests.size)
    }

    @Test fun oversizedMetaEntryIsBadResponse() = runBlocking {
        val archive = withExtraMetadata(1, 1024 * 1024 + 1)
        val outcome = resolver(indexHttp(body = archive)).resolve(testSource(fdroidUrl()), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), outcome)
    }

    @Test fun archiveAtEntryLimitStillVerifies() = runBlocking {
        val archive = withExtraMetadata(59, 0)
        val outcome = resolver(indexHttp(body = archive)).resolve(testSource(fdroidUrl()), null)
        assertEquals(40L, releasesOf(outcome).first().versionCode)
    }

    @Test fun archiveOverEntryLimitIsBadResponse() = runBlocking {
        val archive = withExtraMetadata(60, 0)
        val outcome = resolver(indexHttp(body = archive)).resolve(testSource(fdroidUrl()), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), outcome)
    }

    @Test fun fdroidIndexIsReadFromAFile() = runBlocking {
        var written: File? = null
        val http = object : SourceHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? = null
            override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? = null
            override suspend fun getToFile(
                url: String,
                headers: Map<String, String>,
                maxBytes: Long,
                dest: File,
            ): HttpFileResponse? {
                assertEquals("https://example.com/fdroid/repo/index-v1.jar", url)
                val bytes = loadFixture("good.jar")
                assertTrue("the 48 MiB index cap must survive, asked $maxBytes", maxBytes >= bytes.size)
                dest.writeBytes(bytes)
                written = dest
                return HttpFileResponse(200, emptyMap(), dest.length())
            }
        }
        val outcome = resolver(http).resolve(testSource(fdroidUrl()), null)
        assertTrue(outcome is ResolveOutcome.Releases)
        assertEquals(
            listOf(40L, 35L, 30L),
            (outcome as ResolveOutcome.Releases).releases.map { it.versionCode },
        )
        assertFalse(checkNotNull(written).exists())
    }

    @Test fun fdroidIndexOverCapIsRefused() = runBlocking {
        val http = object : SourceHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? = null
            override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? = null
            override suspend fun getToFile(
                url: String,
                headers: Map<String, String>,
                maxBytes: Long,
                dest: File,
            ): HttpFileResponse? = null
        }
        assertEquals(
            ResolveOutcome.Failed(ResolveError.NETWORK),
            resolver(http).resolve(testSource(fdroidUrl()), null),
        )
    }

    @Test fun tempIndexFileIsDeletedAfterwards() = runBlocking {
        val good = indexHttp()
        assertTrue(resolver(good).resolve(testSource(fdroidUrl()), null) is ResolveOutcome.Releases)
        assertTrue("temp index must be deleted after success", tmp.root.listFiles()?.isEmpty() == true)
        val tampered = indexHttp(body = loadFixture("tampered.jar"))
        assertEquals(
            ResolveOutcome.Failed(ResolveError.BAD_SIGNATURE),
            resolver(tampered).resolve(testSource(fdroidUrl()), null),
        )
        assertTrue("temp index must be deleted after failure too", tmp.root.listFiles()?.isEmpty() == true)
    }

    private fun withExtraMetadata(count: Int, entrySize: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            // Exercise the expansion limit with ordinary, uncompressed fixture data.
            zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
            java.util.zip.ZipInputStream(loadFixture("good.jar").inputStream()).use { original ->
                while (true) {
                    val entry = original.nextEntry ?: break
                    zip.putNextEntry(java.util.zip.ZipEntry(entry.name))
                    original.copyTo(zip)
                    zip.closeEntry()
                }
            }
            val metadata = ByteArray(entrySize)
            repeat(count) {
                zip.putNextEntry(java.util.zip.ZipEntry("META-INF/NOTICE-$it"))
                zip.write(metadata)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
