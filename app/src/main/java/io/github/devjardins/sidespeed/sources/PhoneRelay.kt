package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
    private val http: suspend (method: String, url: String, bearer: String?) -> RelayResponse = ::relayHttp,
) {
    /** Asks the relay for a fresh slot; null when it cannot be opened. */
    suspend fun open(): RelaySlot? = try {
        val r = http("POST", "$baseUrl/new", null)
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
    suspend fun poll(slot: RelaySlot): RelayPoll = try {
        val r = http("GET", "$baseUrl/${slot.code}", slot.token)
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
            http("DELETE", "$baseUrl/${slot.code}", slot.token)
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

/** One request to the relay; exactly one [RelayResponse] back. HTTPS only, no redirects. */
internal suspend fun relayHttp(method: String, url: String, bearer: String?): RelayResponse =
    withContext(Dispatchers.IO) {
        require(url.startsWith("https://")) { "Non-https URL: $url" }
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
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
    }
