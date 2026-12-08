package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 15_000

/** How many redirects are followed before giving up. */
internal const val MAX_REDIRECTS = 5

/** Whether another redirect may be followed after [redirectsDone] so far. */
internal fun mayFollowRedirect(redirectsDone: Int): Boolean = redirectsDone < MAX_REDIRECTS

/**
 * True for redirect statuses. 304 (not modified) is not one: conditional
 * checks rely on it reaching the resolvers, which map it to [ResolveOutcome.NotModified].
 */
internal fun isRedirect(code: Int): Boolean = code in 300..399 && code != 304

/**
 * Resolves [location] against [currentUrl]. Returns null when the target is
 * not an https URL or either side is malformed.
 */
internal fun resolveRedirect(currentUrl: String, location: String): String? {
    if (location.isBlank()) return null
    return try {
        val resolved = URL(URL(currentUrl), location).toString()
        if (resolved.startsWith("https://") && resolved.length > "https://".length) resolved else null
    } catch (_: IOException) {
        null
    }
}

private fun isHttpsUrl(url: String): Boolean {
    if (!url.startsWith("https://") || url.length <= "https://".length) return false
    return try {
        URL(url)
        true
    } catch (_: IOException) {
        false
    }
}

class UrlConnectionSourceHttp(private val userAgent: String = "SideSpeed") : SourceHttp {
    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? =
        withContext(Dispatchers.IO) { request(url, headers, maxBytes, readBody = true) }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? =
        withContext(Dispatchers.IO) { request(url, headers, 0L, readBody = false) }

    private fun request(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        readBody: Boolean,
    ): HttpResponse? {
        try {
            if (!isHttpsUrl(url)) return null
            var current = url
            var redirects = 0
            while (true) {
                val conn = URL(current).openConnection() as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = CONNECT_TIMEOUT_MS
                    conn.readTimeout = READ_TIMEOUT_MS
                    conn.setRequestProperty("User-Agent", userAgent)
                    for ((name, value) in headers) conn.setRequestProperty(name, value)
                    conn.requestMethod = if (readBody) "GET" else "HEAD"
                    val code = conn.responseCode
                    if (isRedirect(code)) {
                        if (!mayFollowRedirect(redirects)) return null
                        val next = conn.getHeaderField("Location")?.let { resolveRedirect(current, it) }
                            ?: return null
                        redirects++
                        current = next
                        continue
                    }
                    val outHeaders = conn.headerFields
                        .filterKeys { it != null }
                        .mapKeys { it.key.lowercase() }
                        .mapValues { it.value.firstOrNull().orEmpty() }
                    val body = if (readBody) {
                        readCapped(conn, code, maxBytes) ?: return null
                    } else {
                        ByteArray(0)
                    }
                    return HttpResponse(code, outHeaders, body)
                } finally {
                    conn.disconnect()
                }
            }
        } catch (_: Exception) {
            // IOException, and also IllegalArgumentException from a header value with a line
            // break (a stored etag comes from the server): every failure is a null, never a throw.
            return null
        }
    }

    private fun readCapped(conn: HttpURLConnection, code: Int, maxBytes: Long): ByteArray? {
        val stream = if (code >= 400) conn.errorStream ?: return ByteArray(0) else conn.inputStream
        stream.use {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxBytes) return null
            }
            return out.toByteArray()
        }
    }
}
