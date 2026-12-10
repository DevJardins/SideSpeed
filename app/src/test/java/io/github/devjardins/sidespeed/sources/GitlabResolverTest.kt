package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeGitlabHttp(
    private val handler: (url: String, headers: Map<String, String>) -> HttpResponse?,
) : SourceHttp {
    data class Call(val url: String, val headers: Map<String, String>)

    val calls = mutableListOf<Call>()

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? {
        calls += Call(url, headers)
        return handler(url, headers)
    }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? {
        calls += Call(url, headers)
        return handler(url, headers)
    }

    override suspend fun getToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
    ): HttpFileResponse? = null
}

private fun gitlabResp(code: Int, body: String = "", headers: Map<String, String> = emptyMap()) =
    HttpResponse(code, headers, body.toByteArray(Charsets.UTF_8))

private fun gitlabSource(url: String = "https://gitlab.com/g/sub/proj") =
    AppSource(id = "0123456789ab", kind = SourceKind.GITLAB, url = url, addedAtMs = 0)

private fun gitlabFixture(name: String): String =
    checkNotNull(object {}.javaClass.classLoader!!.getResource("sources/$name")) { name }.readText()

class GitlabResolverTest {
    @Test fun encodesProjectPath() = runTest {
        val http = FakeGitlabHttp { _, _ -> gitlabResp(200, "[]") }
        GitlabResolver(http).resolve(gitlabSource(), etag = null)
        assertEquals(
            "https://gitlab.com/api/v4/projects/g%2Fsub%2Fproj/releases?per_page=10",
            http.calls.single().url,
        )
    }

    @Test fun upcomingIsPrerelease() = runTest {
        val http = FakeGitlabHttp { _, _ -> gitlabResp(200, gitlabFixture("gitlab-releases.json")) }
        val out = GitlabResolver(http).resolve(gitlabSource(), null) as ResolveOutcome.Releases
        assertEquals(2, out.releases.size)
        assertTrue(out.releases[0].prerelease)
        assertEquals("v3.0.0-rc1", out.releases[0].versionName)
        assertFalse(out.releases[1].prerelease)
    }

    @Test fun prefersDirectAssetUrl() = runTest {
        val http = FakeGitlabHttp { _, _ -> gitlabResp(200, gitlabFixture("gitlab-releases.json")) }
        val out = GitlabResolver(http).resolve(gitlabSource(), null) as ResolveOutcome.Releases
        assertEquals(
            "https://gitlab.com/g/sub/proj/-/releases/v3.0.0-rc1/downloads/app-rc.apk",
            out.releases[0].assets.single().url,
        )
        assertEquals(
            "https://gitlab.example.invalid/fallback/app-arm64.apk",
            out.releases[1].assets.single().url,
        )
        assertEquals(
            "https://gitlab.com/g/sub/proj/-/releases/v2.5.0",
            out.releases[1].page,
        )
    }

    @Test fun notModifiedOn304() = runTest {
        val http = FakeGitlabHttp { _, _ -> gitlabResp(304) }
        assertEquals(ResolveOutcome.NotModified, GitlabResolver(http).resolve(gitlabSource(), "e"))
    }

    @Test fun jsonAboveNestingLimitIsBadResponse() = runTest {
        val body = "[".repeat(65) + "0" + "]".repeat(65)
        val http = FakeSourceHttp { _, _, _ -> gitlabResp(200, body) }
        val result = GitlabResolver(http).resolve(gitlabSource(), null)
        assertEquals(ResolveOutcome.Failed(ResolveError.BAD_RESPONSE), result)
    }

    @Test fun assetNameComesFromDownloadUrlPath() = runTest {
        val body = """
            [{"tag_name":"v1","assets":{"links":[
                {"name":"Android download","url":"https://files.example.com/app-arm.apk?download=1"}
            ]}}]
        """.trimIndent()
        val http = FakeSourceHttp { _, _, _ -> gitlabResp(200, body) }
        val outcome = GitlabResolver(http).resolve(gitlabSource(), null) as ResolveOutcome.Releases
        assertEquals("app-arm.apk", outcome.releases.single().assets.single().name)
    }
}
