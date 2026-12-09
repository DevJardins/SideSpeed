package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.remote.SourceOffer
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_REDIRECTS = 5
private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 30_000

/**
 * Downloads a source offer's file over HTTPS, checking it against the offer before anything
 * is sent to the TV. Mirrors `app/.../update/UpdateDownload.kt`'s rules: HTTPS on every hop,
 * a redirect cap, a size cap, a short-body check, a deadline and cancellation.
 * [dest] is a temp file the caller owns; any failure deletes it.
 */
class SourceDownload(
    private val open: (url: String) -> Opened = { url -> httpsOpen(url) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val deadlineMs: Long = 10 * 60_000L,
) {
    data class Opened(val finalUrl: String, val contentLength: Long, val body: InputStream)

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
        val opened: Opened = try {
            open(offer.downloadUrl)
        } catch (e: Exception) {
            return fail(e)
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
        return try {
            val digest = offer.sha256?.let { MessageDigest.getInstance("SHA-256") }
            val startedAtMs = nowMs()
            opened.body.use { body ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var lastPercent = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (nowMs() - startedAtMs > deadlineMs) {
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
            Result.success(dest)
        } catch (e: kotlinx.coroutines.CancellationException) {
            dest.delete()
            throw e
        } catch (e: Exception) {
            fail(e)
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
        ): Opened {
            var current = url
            repeat(MAX_REDIRECTS + 1) {
                if (!current.startsWith("https://")) {
                    throw IllegalStateException("Non-https URL: $current")
                }
                val conn = connect(URL(current))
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
                return Opened(current, conn.contentLengthLong, conn.inputStream)
            }
            throw IllegalStateException("Too many redirects from $url")
        }
    }
}

