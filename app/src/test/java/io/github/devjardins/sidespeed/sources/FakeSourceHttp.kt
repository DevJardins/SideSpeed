package io.github.devjardins.sidespeed.sources

/** Throwaway test certificate SHA-256, see `resources/sources/fdroid/README.md`. */
const val TEST_FINGERPRINT = "a4236e8a40ccc74c89b586ba21b367bc7b9c347c8c1036618e9c7c0814d0eb1b"

fun loadFixture(name: String): ByteArray =
    FakeSourceHttp::class.java.getResourceAsStream("/sources/fdroid/$name")!!.readBytes()

fun fdroidUrl(
    repo: String = "https://example.com/fdroid/repo",
    fingerprint: String = TEST_FINGERPRINT,
    pkg: String = "org.example.app",
): String = "$repo?fingerprint=$fingerprint&pkg=$pkg"

/** Canned [SourceHttp]: responses keyed by method + url, every request recorded. */
class FakeSourceHttp(
    private val handler: (method: String, url: String, headers: Map<String, String>) -> HttpResponse?,
) : SourceHttp {
    val requests = mutableListOf<Triple<String, String, Map<String, String>>>()

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? {
        requests += Triple("GET", url, headers)
        return handler("GET", url, headers)
    }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? {
        requests += Triple("HEAD", url, headers)
        return handler("HEAD", url, headers)
    }

    override suspend fun getToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
    ): HttpFileResponse? {
        requests += Triple("GET", url, headers)
        val response = handler("GET", url, headers) ?: return null
        if (response.body.size > maxBytes) return null
        dest.writeBytes(response.body)
        return HttpFileResponse(response.code, response.headers, response.body.size.toLong())
    }

    companion object {
        fun ok(code: Int = 200, headers: Map<String, String> = emptyMap(), body: ByteArray = ByteArray(0)) =
            HttpResponse(code, headers, body)
    }
}

fun testSource(url: String, packageName: String? = "org.example.app"): AppSource =
    AppSource(
        id = "0123456789ab",
        kind = SourceKind.FDROID_REPO,
        url = url,
        packageName = packageName,
        addedAtMs = 0L,
    )
