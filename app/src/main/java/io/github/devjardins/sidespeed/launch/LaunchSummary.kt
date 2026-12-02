package io.github.devjardins.sidespeed.launch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.tools.cleanTvModel
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException

/** One pooled row for this TV model: the median cold-open time under one compile filter. */
data class ModelGroup(val pkg: String, val filter: String, val tvs: Int, val medianMs: Int)

/** At most once per 24 hours. */
internal const val SUMMARY_FETCH_INTERVAL_MS = 24 * 3_600_000L

/** Production download cap: the summary body is small; anything larger is dropped. */
internal const val MAX_SUMMARY_BYTES = 2 * 1024 * 1024

private const val MIN_GROUP_TVS = 5
private const val MIN_MEDIAN_MS = 1
private const val MAX_MEDIAN_MS = 60_000

/**
 * Parses the pooled launch-time summary body; keeps only groups for [tvModel] (already cleaned)
 * that pass checks. Malformed JSON gives an empty list. Never throws.
 */
internal fun parseSummary(body: String, tvModel: String): List<ModelGroup> {
    try {
        val groups = JSONObject(body).optJSONArray("groups") ?: return emptyList()
        val out = mutableListOf<ModelGroup>()
        for (i in 0 until groups.length()) {
            val o = groups.optJSONObject(i) ?: continue
            val model = o.optString("tv_model")
            if (model.isEmpty() || model != tvModel) continue
            val pkg = o.optString("package")
            if (!PackageNames.isValid(pkg)) continue
            val filter = o.optString("filter")
            if (filter != "speed" && filter != "speed-profile") continue
            val tvs = o.optInt("tvs")
            if (tvs < MIN_GROUP_TVS) continue
            val median = o.optInt("median_ms")
            if (median !in MIN_MEDIAN_MS..MAX_MEDIAN_MS) continue
            out += ModelGroup(pkg, filter, tvs, median)
        }
        return out
    } catch (_: Exception) {
        return emptyList()
    }
}

/** Encodes [groups] as a JSON array string. */
internal fun encodeModelGroups(groups: List<ModelGroup>): String {
    val array = JSONArray()
    for (g in groups) {
        array.put(
            JSONObject()
                .put("package", g.pkg)
                .put("filter", g.filter)
                .put("tvs", g.tvs)
                .put("median_ms", g.medianMs),
        )
    }
    return array.toString()
}

/** Decodes [encodeModelGroups]; malformed entries are dropped, malformed input is empty. Never throws. */
internal fun parseModelGroups(raw: String?): List<ModelGroup> {
    if (raw.isNullOrBlank()) return emptyList()
    try {
        val array = JSONArray(raw)
        val out = mutableListOf<ModelGroup>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val pkg = o.optString("package")
            if (!PackageNames.isValid(pkg)) continue
            val filter = o.optString("filter")
            if (filter != "speed" && filter != "speed-profile") continue
            val tvs = o.optInt("tvs")
            if (tvs < MIN_GROUP_TVS) continue
            val median = o.optInt("median_ms")
            if (median !in MIN_MEDIAN_MS..MAX_MEDIAN_MS) continue
            out += ModelGroup(pkg, filter, tvs, median)
        }
        return out
    } catch (_: Exception) {
        return emptyList()
    }
}

interface LaunchSummaryStore {
    val groups: Flow<List<ModelGroup>>
    val fetchedAtMs: Flow<Long>
    suspend fun save(groups: List<ModelGroup>, atMs: Long)
}

private val Context.launchSummaryDataStore by preferencesDataStore("sidespeed_launch_summary")

/** Pooled launch-time summary, in its own DataStore file. */
class DataStoreLaunchSummaryStore(private val store: DataStore<Preferences>) : LaunchSummaryStore {
    constructor(context: Context) : this(context.applicationContext.launchSummaryDataStore)

    private val groupsKey = stringPreferencesKey("summary_groups")
    private val fetchedKey = longPreferencesKey("summary_fetched_at_ms")

    override val groups: Flow<List<ModelGroup>> = store.data.map { parseModelGroups(it[groupsKey]) }

    override val fetchedAtMs: Flow<Long> = store.data.map { it[fetchedKey] ?: 0L }

    override suspend fun save(groups: List<ModelGroup>, atMs: Long) {
        store.edit {
            it[groupsKey] = encodeModelGroups(groups)
            it[fetchedKey] = atMs
        }
    }
}

/** Production download: body on HTTP 200 only, at most 2 MiB, else null. Never throws except on cancellation. */
internal suspend fun summaryHttpGet(url: String): String? = withContext(Dispatchers.IO) {
    try {
        require(url.startsWith("https://"))
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.requestMethod = "GET"
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8_192)
            var total = 0
            conn.inputStream.use { stream ->
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_SUMMARY_BYTES) return@withContext null
                    out.write(buf, 0, n)
                }
            }
            out.toString(Charsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

class LaunchSummaryClient(
    private val store: LaunchSummaryStore,
    private val now: () -> Long,
    private val tvModel: () -> String,
    private val get: suspend (url: String) -> String?,
    private val url: String = BuildConfig.LAUNCHES_SUMMARY_URL,
) {
    /** Fetches at most once per 24 h. Returns true when it saved a new summary. Failures save nothing. */
    suspend fun maybeFetch(): Boolean {
        val atMs = now()
        val last = store.fetchedAtMs.first()
        if (last != 0L && atMs - last < SUMMARY_FETCH_INTERVAL_MS) return false
        val body = try {
            get(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        store.save(parseSummary(body, cleanTvModel(tvModel())), atMs)
        return true
    }
}
