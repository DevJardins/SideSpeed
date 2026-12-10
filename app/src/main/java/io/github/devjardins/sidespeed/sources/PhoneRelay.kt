package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** A relay slot: the code shown to the person and the bearer token that keeps it private. */
data class RelaySlot(val code: String, val token: String)

/** One poll answer from the relay. [Url] is only ever a validated https address. */
sealed interface RelayPoll {
    data object Empty : RelayPoll
    data class Url(val url: String) : RelayPoll
    data object Gone : RelayPoll
    data object Failed : RelayPoll
}

/** How long a code works on the TV: ten minutes, the same as the relay keeps it. */
const val RELAY_CODE_LIFETIME_MS = 10 * 60_000L

/**
 * A poll's answer as the TV may use it: anything read once the code is [RELAY_CODE_LIFETIME_MS]
 * old counts as [RelayPoll.Gone], even an address. [openedAtMs] and [nowMs] are monotonic.
 */
fun acceptPoll(poll: RelayPoll, openedAtMs: Long, nowMs: Long): RelayPoll =
    if (nowMs - openedAtMs >= RELAY_CODE_LIFETIME_MS) RelayPoll.Gone else poll

/** One HTTP answer from the relay: status code and body (capped, UTF-8). */
data class RelayResponse(val code: Int, val body: String?)

private val CODE = Regex("^[0-9A-HJKMNP-TV-Z]{8}$")
private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")

/**
 * Lets the person send a source address from their phone to this TV. The TV opens a slot,
 * shows its code and QR link; the phone posts an address to it; the TV polls until it reads one.
 * HTTPS only, no redirects, short timeouts. Anything that is not a validated https address is
 * dropped ([RelayPoll.Gone]) and never shown.
 */
class PhoneRelay(
    private val baseUrl: String = BuildConfig.RELAY_URL,
    private val http: suspend (method: String, url: String, bearer: String?, timeoutMs: Int) -> RelayResponse = ::relayHttp,
) {
    /** Asks the relay for a fresh slot; null when it cannot be opened. */
    suspend fun open(): RelaySlot? = try {
        val r = http("POST", "$baseUrl/new", null, 10_000)
        if (r.code != HttpURLConnection.HTTP_CREATED) return null
        val json = r.body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val code = json.opt("code") as? String ?: return null
        val token = json.opt("token") as? String ?: return null
        if (!CODE.matches(code) || !TOKEN.matches(token)) return null
        RelaySlot(code, token)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Reads the slot once. 204 means still waiting; a bad or missing address reads as [RelayPoll.Gone]. */
    suspend fun poll(slot: RelaySlot, timeoutMs: Int = 10_000): RelayPoll = try {
        val r = http("GET", "$baseUrl/${slot.code}", slot.token, timeoutMs)
        when (r.code) {
            HttpURLConnection.HTTP_NO_CONTENT -> RelayPoll.Empty
            HttpURLConnection.HTTP_OK -> {
                val url = parseUrl(r.body)
                if (url != null) RelayPoll.Url(url) else RelayPoll.Gone
            }
            HttpURLConnection.HTTP_NOT_FOUND -> RelayPoll.Gone
            else -> RelayPoll.Failed
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        RelayPoll.Failed
    }

    /** Deletes the slot so its address is gone; errors are ignored. */
    suspend fun close(slot: RelaySlot) {
        try {
            http("DELETE", "$baseUrl/${slot.code}", slot.token, 10_000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** The 200 body must be JSON with a string `url`, 1–2048 printable chars, starting https://. */
    private fun parseUrl(body: String?): String? {
        val json = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val url = json.opt("url") as? String ?: return null
        if (url.length !in 1..2048) return null
        if (!url.startsWith("https://")) return null
        for (c in url) {
            if (c < '!' || c > '~') return null
        }
        return url
    }

    companion object {
        /** The link the phone opens: the site's add page with the code in its fragment. */
        fun phoneLink(code: String): String = BuildConfig.PHONE_PAGE_URL + "#" + code
    }
}

/** One code's life: open, poll within the code's remaining life, close exactly once. */
class RelayCodeRun(
    private val relay: PhoneRelay,
    private val scope: CoroutineScope, // the app scope: outlives the screen
    private val now: () -> Long,       // SystemClock::elapsedRealtime in the app
) {
    private val slotRef = AtomicReference<RelaySlot?>(null)
    private val openedAtMs = AtomicLong(0)
    private val closed = AtomicBoolean(false)

    /**
     * Opens a code on [scope], so cancelling the caller cannot lose the new slot: if [close]
     * was already called by the time the open answers, the slot is deleted here and null comes back.
     */
    suspend fun open(): RelaySlot? {
        val pending = scope.async {
            val s = relay.open() ?: return@async null
            // Recorded before the slot, so a poll never sees a slot with no opening time.
            openedAtMs.set(now())
            slotRef.set(s)
            if (closed.get()) {
                // The panel left while this open was in flight. Whoever takes the slot first
                // closes it ([close] may already have); either way this run shows no code.
                if (slotRef.compareAndSet(s, null)) relay.close(s)
                null
            } else {
                s
            }
        }
        return pending.await()
    }

    /** Reads once within the code's remaining life; a late answer reads as [RelayPoll.Gone]. */
    suspend fun poll(): RelayPoll {
        val s = slotRef.get() ?: return RelayPoll.Gone
        val openedAt = openedAtMs.get()
        val remaining = RELAY_CODE_LIFETIME_MS - (now() - openedAt)
        if (remaining <= 0) return RelayPoll.Gone
        // The request never runs past the code's life, so no I/O outlives it.
        val result = relay.poll(s, timeoutMs = minOf(10_000L, remaining).toInt())
        return acceptPoll(result, openedAt, now())
    }

    /** Ends this code's life: closes its slot exactly once, wherever the panel is. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Takes the slot so a late open cannot also close it; each slot is closed once.
        val s = slotRef.getAndSet(null) ?: return
        scope.launch { relay.close(s) }
    }
}

/** One request to the relay; exactly one [RelayResponse] back. HTTPS only, no redirects. */
internal suspend fun relayHttp(method: String, url: String, bearer: String?, timeoutMs: Int = 10_000): RelayResponse {
    require(url.startsWith("https://")) { "Non-https URL: $url" }
    val conn = withContext(Dispatchers.IO) { URL(url).openConnection() as HttpURLConnection }
    return relayExchange(conn, method, bearer, timeoutMs)
}

/**
 * Runs one request on [conn] within [timeoutMs] in total. Connect and read timeouts each
 * restart, so a reply that trickles in could otherwise outlive the code; disconnecting
 * aborts whatever call is blocked, at the deadline or when the caller is cancelled.
 */
internal suspend fun relayExchange(
    conn: HttpURLConnection,
    method: String,
    bearer: String?,
    timeoutMs: Int,
): RelayResponse = coroutineScope {
    val watchdog = launch {
        try {
            delay(timeoutMs.toLong())
        } finally {
            conn.disconnect()
        }
    }
    try {
        withContext(Dispatchers.IO) {
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.requestMethod = method
                if (bearer != null) conn.setRequestProperty("Authorization", "Bearer $bearer")
                conn.setRequestProperty("Cache-Control", "no-store")
                if (method == "POST") {
                    // An explicit empty body, so proxies that need a length never answer 411.
                    conn.doOutput = true
                    conn.setFixedLengthStreamingMode(0)
                    conn.outputStream.close()
                }
                val code = conn.responseCode
                var body: String? = null
                if (code in 200..299 && code != HttpURLConnection.HTTP_NO_CONTENT) {
                    body = conn.inputStream.use { input ->
                        val bytes = ByteArray(4_096)
                        var total = 0
                        while (total < bytes.size) {
                            val n = input.read(bytes, total, bytes.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        String(bytes, 0, total, Charsets.UTF_8)
                    }
                }
                RelayResponse(code, body)
            } finally {
                conn.disconnect()
            }
        }.also {
            // An answer that only completed because the deadline passed is not accepted.
            if (watchdog.isCompleted) throw IOException("relay request ran past its deadline")
        }
    } catch (e: IOException) {
        // Aborted because the caller left: report the cancellation, not the closed socket.
        ensureActive()
        throw e
    } finally {
        watchdog.cancel()
    }
}
