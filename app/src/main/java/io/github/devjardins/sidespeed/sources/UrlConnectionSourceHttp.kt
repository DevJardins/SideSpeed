package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ScheduledExecutorService

private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 15_000

/**
 * Wall-clock cap on one request, redirects and body included.
 * The read timeout only bounds silence; this deadline also aborts a
 * connection that trickles bytes forever, via [IoDeadline].
 */
internal const val REQUEST_DEADLINE_MS = 60_000L

/** How many redirects are followed before giving up. */
internal const val MAX_REDIRECTS = 5

/** Whether another redirect may be followed after [redirectsDone] so far. */
internal fun mayFollowRedirect(redirectsDone: Int): Boolean = redirectsDone < MAX_REDIRECTS

/**
 * Resolves [location] against [currentUrl]. Returns null when the target is
 * not an https URL or either side is malformed.
 */
internal fun resolveRedirect(currentUrl: String, location: String): String? {
    if (location.isBlank()) return null
    return try {
        URL(URL(currentUrl), location).toString().takeIf(::isHttpsUrl)
    } catch (_: IOException) {
        null
    }
}

private val redirectStatuses = setOf(301, 302, 303, 307, 308)

private fun sameOrigin(from: URL, to: URL): Boolean =
    from.protocol == to.protocol &&
        from.host.equals(to.host, ignoreCase = true) &&
        (if (from.port == -1) from.defaultPort else from.port) ==
        (if (to.port == -1) to.defaultPort else to.port)

private fun isHttpsUrl(url: String): Boolean {
    if (!url.startsWith("https://") || url.length <= "https://".length) return false
    return try {
        val parsed = URL(url)
        parsed.host.isNotEmpty() && parsed.userInfo == null
    } catch (_: IOException) {
        false
    }
}

private fun HttpURLConnection.lowerHeaders(): Map<String, String> =
    headerFields
        .filterKeys { it != null }
        .mapKeys { it.key.lowercase() }
        .mapValues { it.value.firstOrNull().orEmpty() }

class UrlConnectionSourceHttp internal constructor(
    private val userAgent: String,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val connect: (URL) -> HttpURLConnection,
    private val requestDeadlineMs: Long = REQUEST_DEADLINE_MS,
    private val scheduler: ScheduledExecutorService = ioDeadlineScheduler,
) : SourceHttp {
    constructor(userAgent: String = "SideSpeed") : this(userAgent, connect = { it.openConnection() as HttpURLConnection })

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse? =
        withContext(Dispatchers.IO) {
            withinDeadline { request(url, headers, maxBytes, readBody = true, deadline = it) }
        }

    override suspend fun head(url: String, headers: Map<String, String>): HttpResponse? =
        withContext(Dispatchers.IO) {
            withinDeadline { request(url, headers, 0L, readBody = false, deadline = it) }
        }

    override suspend fun getToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
    ): HttpFileResponse? = withContext(Dispatchers.IO) {
        withinDeadline(onTimeout = { dest.delete() }) { requestToFile(url, headers, maxBytes, dest, it) }
    }

    private inline fun <T> withinDeadline(onTimeout: () -> Unit = {}, request: (IoDeadline) -> T?): T? {
        val deadline = IoDeadline(requestDeadlineMs, nowMs, scheduler)
        deadline.arm()
        val finishedInTime: Boolean
        val response = try {
            request(deadline)
        } finally {
            finishedInTime = deadline.cancel()
        }
        if (finishedInTime) return response
        if (response != null) onTimeout()
        return null
    }

    private fun request(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        readBody: Boolean,
        deadline: IoDeadline,
    ): HttpResponse? {
        try {
            if (!isHttpsUrl(url)) return null
            var current = url
            var redirects = 0
            var requestHeaders = headers
            while (true) {
                if (deadline.hasExpired()) return null
                val currentUrl = URL(current)
                val conn = connect(currentUrl)
                deadline.watch(conn)
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = CONNECT_TIMEOUT_MS
                    conn.readTimeout = READ_TIMEOUT_MS
                    conn.setRequestProperty("User-Agent", userAgent)
                    for ((name, value) in requestHeaders) conn.setRequestProperty(name, value)
                    conn.requestMethod = if (readBody) "GET" else "HEAD"
                    val code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    if (code in redirectStatuses && location != null) {
                        if (!mayFollowRedirect(redirects)) return null
                        val next = resolveRedirect(current, location) ?: return null
                        if (!sameOrigin(currentUrl, URL(next))) {
                            requestHeaders = requestHeaders.filterKeys { !it.startsWith("if-", ignoreCase = true) }
                        }
                        redirects++
                        current = next
                        continue
                    }
                    val outHeaders = conn.lowerHeaders()
                    val body = if (readBody && code !in 300..399) {
                        readCapped(conn, code, maxBytes, deadline) ?: return null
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

    private fun requestToFile(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long,
        dest: java.io.File,
        deadline: IoDeadline,
    ): HttpFileResponse? {
        try {
            if (!isHttpsUrl(url)) return null
            var current = url
            var redirects = 0
            var requestHeaders = headers
            while (true) {
                if (deadline.hasExpired()) return null
                val currentUrl = URL(current)
                val conn = connect(currentUrl)
                deadline.watch(conn)
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = CONNECT_TIMEOUT_MS
                    conn.readTimeout = READ_TIMEOUT_MS
                    conn.setRequestProperty("User-Agent", userAgent)
                    for ((name, value) in requestHeaders) conn.setRequestProperty(name, value)
                    conn.requestMethod = "GET"
                    val code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    if (code in redirectStatuses && location != null) {
                        if (!mayFollowRedirect(redirects)) return null
                        val next = resolveRedirect(current, location) ?: return null
                        if (!sameOrigin(currentUrl, URL(next))) {
                            requestHeaders = requestHeaders.filterKeys { !it.startsWith("if-", ignoreCase = true) }
                        }
                        redirects++
                        current = next
                        continue
                    }
                    val outHeaders = conn.lowerHeaders()
                    if (code in 300..399) return HttpFileResponse(code, outHeaders, 0L)
                    val written = copyCapped(conn, code, maxBytes, deadline, dest) ?: run {
                        dest.delete()
                        return null
                    }
                    return HttpFileResponse(code, outHeaders, written)
                } finally {
                    conn.disconnect()
                }
            }
        } catch (_: Exception) {
            dest.delete()
            return null
        }
    }

    private fun readCapped(
        conn: HttpURLConnection,
        code: Int,
        maxBytes: Long,
        deadline: IoDeadline,
    ): ByteArray? {
        if (deadline.hasExpired()) return null
        val stream = if (code >= 400) conn.errorStream ?: return ByteArray(0) else conn.inputStream
        deadline.watch(stream)
        stream.use {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxBytes) return null
                if (deadline.hasExpired()) return null
            }
            return out.toByteArray()
        }
    }

    private fun copyCapped(
        conn: HttpURLConnection,
        code: Int,
        maxBytes: Long,
        deadline: IoDeadline,
        dest: java.io.File,
    ): Long? {
        if (deadline.hasExpired()) return null
        val stream = if (code >= 400) conn.errorStream ?: return 0L else conn.inputStream
        deadline.watch(stream)
        stream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    if (deadline.hasExpired()) return null
                    out.write(buf, 0, n)
                }
                return total
            }
        }
    }
}
