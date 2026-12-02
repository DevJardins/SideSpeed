package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.launch.LaunchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** Outcome of a sharing request: sent, or failed with the Send button kept. Nothing retries. */
sealed interface ShareOutcome {
    data object Sent : ShareOutcome
    data object Failed : ShareOutcome
}

/**
 * Sends one launch result and removes every result this TV shared. HTTPS
 * only, no redirects, short timeouts; any failure reports [ShareOutcome.Failed].
 */
class BenchmarkClient(
    private val baseUrl: String = BuildConfig.BENCHMARKS_URL,
    private val launchesUrl: String = BuildConfig.LAUNCHES_URL,
    private val http: suspend (method: String, url: String, body: String?) -> Int = ::httpCall,
) {
    /** POSTs the submission; 201 means the server stored it. */
    suspend fun send(s: BenchmarkSubmission): ShareOutcome = try {
        if (http("POST", baseUrl, s.toJson()) == HttpURLConnection.HTTP_CREATED) ShareOutcome.Sent
        else ShareOutcome.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ShareOutcome.Failed
    }

    /** POSTs the daily launch-time rows; 201 means the server stored them. */
    suspend fun sendLaunches(rows: List<LaunchRow>): ShareOutcome = try {
        val array = JSONArray()
        for (r in rows) {
            array.put(
                JSONObject()
                    .put("removal_id", r.removalId)
                    .put("tv_model", r.tvModel)
                    .put("api", r.api)
                    .put("package", r.pkg)
                    .put("version_code", r.versionCode)
                    .put("filter", r.filter)
                    .put("cold_count", r.coldCount)
                    .put("median_ms", r.medianMs)
                    .put("q1_ms", r.q1Ms)
                    .put("q3_ms", r.q3Ms)
                    .put("app_version", r.appVersion),
            )
        }
        val body = JSONObject().put("rows", array).toString()
        if (http("POST", launchesUrl, body) == HttpURLConnection.HTTP_CREATED) ShareOutcome.Sent
        else ShareOutcome.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ShareOutcome.Failed
    }

    /** DELETEs every row filed under [removalId], approved or not; 204 means done. */
    suspend fun removeAll(removalId: String): ShareOutcome = try {
        if (http("DELETE", "$baseUrl/$removalId", null) == HttpURLConnection.HTTP_NO_CONTENT) ShareOutcome.Sent
        else ShareOutcome.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ShareOutcome.Failed
    }
}

/** One request, no redirect following; exactly one response code back. HTTPS only. */
internal suspend fun httpCall(method: String, url: String, body: String?): Int =
    withContext(Dispatchers.IO) {
        require(url.startsWith("https://")) { "Non-https URL: $url" }
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.requestMethod = method
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }
