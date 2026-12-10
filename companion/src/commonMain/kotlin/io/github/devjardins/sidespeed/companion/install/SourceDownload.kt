package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.remote.SourceOffer
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ScheduledExecutorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

private const val MAX_REDIRECTS = 5
private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 30_000

/** Wall-clock cap on one source download, connect and header phase included. */
internal const val SOURCE_DOWNLOAD_DEADLINE_MS = 10 * 60_000L

/**
 * Downloads a source offer's file over HTTPS, checking it against the offer before anything
 * is sent to the TV. Mirrors `app/.../update/UpdateDownload.kt`'s rules: HTTPS on every hop,
 * a redirect cap, a size cap, a short-body check, a deadline and cancellation.
 * [dest] is a temp file the caller owns; any failure deletes it.
 *
 * The deadline starts before the first connection and covers the connect, redirect and
 * header phase too: a daemon scheduler disconnects the live connection when it passes, and
 * cancelling the waiting coroutine fires the same abort. A result after the deadline fails.
 */
class SourceDownload(
    private val open: ((String) -> Opened)? = null,
    private val connect: (URL) -> HttpURLConnection = { url -> url.openConnection() as HttpURLConnection },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val deadlineMs: Long = SOURCE_DOWNLOAD_DEADLINE_MS,
    private val scheduler: ScheduledExecutorService = sourceDeadlineScheduler,
) {
    data class Opened(val finalUrl: String, val contentLength: Long, val body: InputStream, val abort: () -> Unit = {})

    /** Downloads [offer]'s file to [dest], checking its size and checksum against the offer. */
    suspend fun download(offer: SourceOffer, dest: File, onProgress: (Int) -> Unit): Result<File> {
        val cap = minOf(ApkInspector.MAX_INSTALL_BYTES, offer.size ?: ApkInspector.MAX_INSTALL_BYTES)
        fun fail(e: Throwable): Result<File> {
            dest.delete()
            return Result.failure(e)
        }
        if (offer.size != null && offer.size > ApkInspector.MAX_INSTALL_BYTES) {
            return fail(IllegalStateException("Offer size ${offer.size} exceeds cap $cap"))
        }
        // Coroutine cancellation cannot interrupt a thread parked in a socket read, so the
        // deadline disconnects the live connection and closes the open stream on cancel too.
        val deadline = SourceIoDeadline(deadlineMs, nowMs, scheduler)
        deadline.arm()
        // onCancelling: fires as soon as the wait is cancelled, while this thread may still be
        // parked in a socket call; a plain completion handler would only run after it returns.
        @OptIn(InternalCoroutinesApi::class)
        val abortOnCancel = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) deadline.fire()
        }
        try {
            val opened: Opened = try {
                val custom = open
                if (custom != null) custom(offer.downloadUrl) else httpsOpen(offer.downloadUrl, connect, deadline)
            } catch (e: CancellationException) {
                dest.delete()
                throw e
            } catch (e: Exception) {
                // A disconnect fired by a cancelled wait reads as a socket error: still cancelled.
                currentCoroutineContext().ensureActive()
                return fail(e)
            }
            if (deadline.isExpired) {
                opened.abort()
                opened.body.close()
                return fail(IllegalStateException("Download exceeded its deadline"))
            }
            if (!opened.finalUrl.startsWith("https://")) {
                opened.body.close()
                return fail(IllegalStateException("Non-https final URL: ${opened.finalUrl}"))
            }
            if (opened.contentLength > cap) {
                opened.body.close()
                return fail(IllegalStateException("Content length ${opened.contentLength} exceeds cap $cap"))
            }
            if (offer.size != null && opened.contentLength >= 0 && opened.contentLength != offer.size) {
                opened.body.close()
                return fail(IllegalStateException("Content length ${opened.contentLength} differs from offer size ${offer.size}"))
            }
            deadline.onFire { opened.abort() }
            deadline.watch(opened.body)
            return try {
                val digest = offer.sha256?.let { MessageDigest.getInstance("SHA-256") }
                opened.body.use { body ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        var lastPercent = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (deadline.isExpired) {
                                return fail(IllegalStateException("Download exceeded its deadline"))
                            }
                            val n = body.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > cap) return fail(IllegalStateException("Download exceeds cap $cap"))
                            digest?.update(buf, 0, n)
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
                        if (offer.size != null && total != offer.size) {
                            return fail(IllegalStateException("Short body: got $total of ${offer.size}"))
                        }
                        if (lastPercent != 100) onProgress(100)
                    }
                }
                if (digest != null && digest.digest().toHexString() != offer.sha256) {
                    return fail(IllegalStateException("Checksum mismatch"))
                }
                currentCoroutineContext().ensureActive()
                if (deadline.isExpired) {
                    return fail(IllegalStateException("Download exceeded its deadline"))
                }
                Result.success(dest)
            } catch (e: CancellationException) {
                dest.delete()
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        } finally {
            abortOnCancel.dispose()
            deadline.cancel()
        }
    }

    companion object {
        /**
         * Production opener: follows redirects manually, HTTPS only, at most [MAX_REDIRECTS] hops.
         * Throws on a non-HTTPS hop or too many hops.
         */
        fun httpsOpen(url: String): Opened = httpsOpen(url, connect = ::openConnection)

        private fun openConnection(url: URL): HttpURLConnection = url.openConnection() as HttpURLConnection

        internal fun httpsOpen(
            url: String,
            connect: (URL) -> HttpURLConnection,
            openDeadlineMs: Long = SOURCE_DOWNLOAD_DEADLINE_MS,
            clock: () -> Long = { System.nanoTime() / 1_000_000L },
            scheduler: ScheduledExecutorService = sourceDeadlineScheduler,
        ): Opened {
            // Bounds the connect, redirect and header phase; the body phase is bounded by the
            // download's own deadline through Opened.abort.
            val deadline = SourceIoDeadline(openDeadlineMs, clock, scheduler)
            deadline.arm()
            try {
                return httpsOpen(url, connect, deadline)
            } finally {
                deadline.cancel()
            }
        }

        private fun httpsOpen(
            url: String,
            connect: (URL) -> HttpURLConnection,
            deadline: SourceIoDeadline,
        ): Opened {
            var current = url
            repeat(MAX_REDIRECTS + 1) {
                if (!current.startsWith("https://")) {
                    throw IllegalStateException("Non-https URL: $current")
                }
                val conn = connect(URL(current))
                deadline.watch(conn)
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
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
                if (deadline.isExpired) {
                    conn.disconnect()
                    throw IllegalStateException("Download exceeded its deadline")
                }
                return Opened(current, conn.contentLengthLong, conn.inputStream) {
                    runCatching { conn.disconnect() }
                }
            }
            throw IllegalStateException("Too many redirects from $url")
        }
    }
}
