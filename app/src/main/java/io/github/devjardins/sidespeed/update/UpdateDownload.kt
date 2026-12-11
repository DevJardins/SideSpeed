package io.github.devjardins.sidespeed.update

import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.helper.CommandAllowlist
import io.github.devjardins.sidespeed.sources.IoDeadline
import io.github.devjardins.sidespeed.sources.ioDeadlineScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ScheduledExecutorService

private const val MAX_REDIRECTS = 5
private const val TAG_RE = "^v?[0-9]+(\\.[0-9]+){1,3}$"

/**
 * Release asset URL, or null when [tag] is not a plain version tag. Plain http is never allowed,
 * except the debug test hook: `http://10.0.2.2` (the emulator's host loopback) in debug builds.
 */
fun releaseAssetUrl(
    tag: String,
    asset: String,
    baseUrl: String = BuildConfig.UPDATE_BASE_URL,
): String? {
    if (!Regex(TAG_RE).matches(tag)) return null
    if (asset.isEmpty() || '/' in asset || asset == "." || asset == "..") return null
    val base = baseUrl.trimEnd('/')
    if (base.startsWith("https://")) return "$base/$tag/$asset"
    if (isDebugHttpUrl(base)) return "$base/$tag/$asset"
    return null
}

/**
 * Debug builds only: plain http whose host is the emulator host loopback (host-matched, so no
 * suffix tricks). Applies to bases and to full URLs, since the host parse drops any path.
 */
private fun isDebugHttpUrl(url: String): Boolean {
    if (!BuildConfig.DEBUG) return false
    if (!url.startsWith("http://")) return false
    return try {
        val parsed = URL(url)
        parsed.host == "10.0.2.2" && parsed.userInfo == null
    } catch (_: MalformedURLException) {
        false
    }
}

private fun isAllowedDownloadUrl(url: String, allowDebugHttp: Boolean): Boolean =
    url.startsWith("https://") || (allowDebugHttp && isDebugHttpUrl(url))

/** Wall-clock cap on one download, headers and body included; aborts the connection when it passes. */
internal const val DOWNLOAD_DEADLINE_MS = 15 * 60_000L

/** Wall-clock cap on one small text fetch (checksums, release metadata); aborts the connection when it passes. */
internal const val FETCH_DEADLINE_MS = 60_000L

/** Downloads release files over HTTPS with redirect, cap and cleanup handling. */
class UpdateDownload private constructor(
    private val open: (url: String) -> Opened,
    private val allowDebugHttp: Boolean,
    private val downloadDeadlineMs: Long = DOWNLOAD_DEADLINE_MS,
    private val fetchDeadlineMs: Long = FETCH_DEADLINE_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val scheduler: ScheduledExecutorService = ioDeadlineScheduler,
) {
    constructor(open: (url: String) -> Opened) : this(open, allowDebugHttp = false)

    constructor(open: (url: String) -> Opened, downloadDeadlineMs: Long) :
        this(open, allowDebugHttp = false, downloadDeadlineMs = downloadDeadlineMs)

    constructor(open: (url: String) -> Opened, downloadDeadlineMs: Long, fetchDeadlineMs: Long) :
        this(open, allowDebugHttp = false, downloadDeadlineMs = downloadDeadlineMs, fetchDeadlineMs = fetchDeadlineMs)

    data class Opened(
        val finalUrl: String,
        val contentLength: Long,
        val body: InputStream,
        val abort: () -> Unit = {},
    )

    /** Downloads [url] to [dest] via `<dest>.tmp`, renamed only on complete success. */
    suspend fun downloadTo(
        url: String,
        dest: File,
        maxBytes: Long = CommandAllowlist.MAX_INSTALL_BYTES,
        onProgress: (Int) -> Unit = {},
    ): Result<File> {
        val part = File(dest.path + ".tmp")
        fun fail(e: Throwable): Result<File> {
            part.delete()
            dest.delete()
            return Result.failure(e)
        }
        // Coroutine cancellation cannot interrupt a thread parked in a socket
        // read, so the deadline aborts the connection before closing the stream.
        val deadline = IoDeadline(downloadDeadlineMs, clock, scheduler)
        deadline.arm()
        val opened: Opened = try {
            open(url)
        } catch (e: Exception) {
            deadline.cancel()
            return fail(e)
        }
        deadline.onFire { opened.abort() }
        deadline.watch(opened.body)
        try {
            return downloadBody(opened, dest, part, maxBytes, deadline, onProgress, ::fail)
        } finally {
            deadline.cancel()
        }
    }

    private suspend fun downloadBody(
        opened: Opened,
        dest: File,
        part: File,
        maxBytes: Long,
        deadline: IoDeadline,
        onProgress: (Int) -> Unit,
        fail: (Throwable) -> Result<File>,
    ): Result<File> {
        if (!isAllowedDownloadUrl(opened.finalUrl, allowDebugHttp)) {
            opened.body.close()
            return fail(IllegalStateException("Non-https final URL: ${opened.finalUrl}"))
        }
        if (opened.contentLength > maxBytes) {
            opened.body.close()
            return fail(IllegalStateException("Content length ${opened.contentLength} exceeds cap $maxBytes"))
        }
        return try {
            opened.body.use { body ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var lastPercent = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (deadline.hasExpired()) throw SocketTimeoutException()
                        val n = body.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) return fail(IllegalStateException("Download exceeds cap $maxBytes"))
                        out.write(buf, 0, n)
                        if (opened.contentLength > 0) {
                            val percent = ((total * 100) / opened.contentLength).toInt().coerceAtMost(100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    if (opened.contentLength >= 0 && total != opened.contentLength) {
                        return fail(IllegalStateException("Short body: got $total of ${opened.contentLength}"))
                    }
                    if (lastPercent != 100) onProgress(100)
                }
            }
            if (!deadline.cancel()) throw SocketTimeoutException()
            if (!part.renameTo(dest)) {
                return fail(IllegalStateException("Could not move download into place"))
            }
            Result.success(dest)
        } catch (e: CancellationException) {
            part.delete()
            dest.delete()
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    /** Fetches a small text file (checksums), capped at [maxBytes] and [fetchDeadlineMs]. */
    suspend fun fetchText(url: String, maxBytes: Long = 65_536): Result<String> {
        // Coroutine cancellation cannot interrupt a thread parked in a socket
        // read, so the deadline aborts the connection before closing the stream.
        val deadline = IoDeadline(fetchDeadlineMs, clock, scheduler)
        deadline.arm()
        val opened: Opened = try {
            open(url)
        } catch (e: Exception) {
            deadline.cancel()
            return Result.failure(e)
        }
        deadline.onFire { opened.abort() }
        deadline.watch(opened.body)
        try {
            if (!isAllowedDownloadUrl(opened.finalUrl, allowDebugHttp)) {
                opened.body.close()
                return Result.failure(IllegalStateException("Non-https final URL: ${opened.finalUrl}"))
            }
            if (opened.contentLength > maxBytes) {
                opened.body.close()
                return Result.failure(IllegalStateException("Text length ${opened.contentLength} exceeds cap $maxBytes"))
            }
            opened.body.use { body ->
                val out = StringBuilder()
                val buf = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (deadline.hasExpired()) throw SocketTimeoutException()
                    val n = body.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return Result.failure(IllegalStateException("Text exceeds cap $maxBytes"))
                    out.append(String(buf, 0, n, Charsets.UTF_8))
                }
                if (!deadline.cancel()) throw SocketTimeoutException()
                return Result.success(out.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        } finally {
            deadline.cancel()
        }
    }

    companion object {
        /**
         * Production opener: follows redirects manually, HTTPS only, at most [MAX_REDIRECTS] hops.
         * Throws on a non-https hop or too many hops.
         */
        fun httpOpen(url: String): Opened = httpOpen(url, connect = ::openConnection)

        internal fun forSelfUpdate(): UpdateDownload =
            UpdateDownload({ httpOpen(it, allowDebugHttp = true, connect = ::openConnection) }, allowDebugHttp = true)

        private fun openConnection(url: URL): HttpURLConnection = url.openConnection() as HttpURLConnection

        internal fun httpOpen(
            url: String,
            allowDebugHttp: Boolean = false,
            connect: (URL) -> HttpURLConnection,
            openDeadlineMs: Long = DOWNLOAD_DEADLINE_MS,
            clock: () -> Long = { System.nanoTime() / 1_000_000L },
            scheduler: ScheduledExecutorService = ioDeadlineScheduler,
        ): Opened {
            // Bounds the connect, redirect and header phase; the body phase is
            // bounded by downloadTo's own deadline through Opened.abort.
            val deadline = IoDeadline(openDeadlineMs, clock, scheduler)
            deadline.arm()
            try {
                var current = url
                repeat(MAX_REDIRECTS + 1) {
                    if (!isAllowedDownloadUrl(current, allowDebugHttp)) {
                        throw IllegalStateException("Non-https URL: $current")
                    }
                    val conn = connect(URL(current))
                    deadline.watch(conn)
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (loc == null) throw IllegalStateException("Redirect without Location from $current")
                        current = URL(URL(current), loc).toString()
                        return@repeat
                    }
                    if (code !in 200..299) {
                        conn.disconnect()
                        throw IllegalStateException("HTTP $code from $current")
                    }
                    return Opened(
                        current,
                        conn.contentLengthLong,
                        conn.inputStream,
                        abort = { runCatching { conn.disconnect() } },
                    )
                }
                throw IllegalStateException("Too many redirects from $url")
            } finally {
                deadline.cancel()
            }
        }
    }
}
