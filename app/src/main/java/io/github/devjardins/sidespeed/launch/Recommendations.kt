package io.github.devjardins.sidespeed.launch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.BuildConfig
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.tools.cleanTvModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * One pooled compile recommendation from `GET /recommendations`.
 * [forModel] is true when it came from `by_tv[thisModel]`, false when it is a confirmed `global` fallback.
 */
data class RemoteRecommendation(
    val pkg: String,
    val mode: CompileMode,
    val confirmed: Boolean,
    val devices: Int,
    val forModel: Boolean,
)

/** At most once per 24 hours. */
internal const val RECOMMENDATIONS_FETCH_INTERVAL_MS = 24 * 3_600_000L

private const val MAX_RECOMMENDATION_DEVICES = 1_000_000

private fun parseCompileMode(raw: String): CompileMode? = when (raw) {
    CompileMode.SPEED.arg -> CompileMode.SPEED
    CompileMode.SPEED_PROFILE.arg -> CompileMode.SPEED_PROFILE
    else -> null
}

private fun parseRecommendationEntry(
    pkg: String,
    obj: JSONObject,
    forModel: Boolean,
): RemoteRecommendation? {
    if (!PackageNames.isValid(pkg)) return null
    val mode = parseCompileMode(obj.optString("mode")) ?: return null
    val devices = obj.optInt("devices")
    if (devices !in 1..MAX_RECOMMENDATION_DEVICES) return null
    val confirmed = obj.optString("confidence") == "confirmed"
    if (!forModel && !confirmed) return null
    return RemoteRecommendation(
        pkg = pkg,
        mode = mode,
        confirmed = confirmed,
        devices = devices,
        forModel = forModel,
    )
}

/**
 * Parses `GET /recommendations` JSON for [tvModel] (already cleaned).
 * Keeps every valid `by_tv[tvModel]` entry and adds confirmed `global` entries for other packages.
 * Malformed entries are dropped; malformed JSON gives an empty list. Never throws.
 */
internal fun parseRecommendations(body: String, tvModel: String): List<RemoteRecommendation> {
    try {
        val root = JSONObject(body)
        val byPkg = linkedMapOf<String, RemoteRecommendation>()
        val byTv = root.optJSONObject("by_tv")
        val modelObj = if (tvModel.isNotEmpty()) byTv?.optJSONObject(tvModel) else null
        if (modelObj != null) {
            val keys = modelObj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val entry = modelObj.optJSONObject(pkg) ?: continue
                parseRecommendationEntry(pkg, entry, forModel = true)?.let { byPkg[pkg] = it }
            }
        }
        val globalObj = root.optJSONObject("global")
        if (globalObj != null) {
            val keys = globalObj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                if (byPkg.containsKey(pkg)) continue
                val entry = globalObj.optJSONObject(pkg) ?: continue
                parseRecommendationEntry(pkg, entry, forModel = false)?.let { byPkg[pkg] = it }
            }
        }
        return byPkg.values.sortedBy { it.pkg }
    } catch (_: Exception) {
        return emptyList()
    }
}

internal fun encodeRecommendations(items: List<RemoteRecommendation>): String {
    val array = JSONArray()
    for (item in items) {
        array.put(
            JSONObject()
                .put("package", item.pkg)
                .put("mode", item.mode.arg)
                .put("confirmed", item.confirmed)
                .put("devices", item.devices)
                .put("for_model", item.forModel),
        )
    }
    return array.toString()
}

internal fun parseStoredRecommendations(raw: String?): List<RemoteRecommendation> {
    if (raw.isNullOrBlank()) return emptyList()
    try {
        val array = JSONArray(raw)
        val out = mutableListOf<RemoteRecommendation>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val pkg = o.optString("package")
            if (!PackageNames.isValid(pkg)) continue
            val mode = parseCompileMode(o.optString("mode")) ?: continue
            val devices = o.optInt("devices")
            if (devices !in 1..MAX_RECOMMENDATION_DEVICES) continue
            val confirmed = o.optBoolean("confirmed", false)
            val forModel = o.optBoolean("for_model", false)
            if (!forModel && !confirmed) continue
            out += RemoteRecommendation(
                pkg = pkg,
                mode = mode,
                confirmed = confirmed,
                devices = devices,
                forModel = forModel,
            )
        }
        return out
    } catch (_: Exception) {
        return emptyList()
    }
}

interface RecommendationsStore {
    val items: Flow<List<RemoteRecommendation>>
    val fetchedAtMs: Flow<Long>
    suspend fun save(items: List<RemoteRecommendation>, atMs: Long)
}

object EmptyRecommendationsStore : RecommendationsStore {
    override val items: Flow<List<RemoteRecommendation>> = flowOf(emptyList())
    override val fetchedAtMs: Flow<Long> = flowOf(0L)
    override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) = Unit
}

private val Context.recommendationsDataStore by preferencesDataStore("sidespeed_recommendations")

/** Cached compile recommendations from `GET /recommendations`, in its own DataStore file. */
class DataStoreRecommendationsStore(private val store: DataStore<Preferences>) : RecommendationsStore {
    constructor(context: Context) : this(context.applicationContext.recommendationsDataStore)

    private val itemsKey = stringPreferencesKey("recommendations_items")
    private val fetchedKey = longPreferencesKey("recommendations_fetched_at_ms")

    override val items: Flow<List<RemoteRecommendation>> =
        store.data.map { parseStoredRecommendations(it[itemsKey]) }

    override val fetchedAtMs: Flow<Long> = store.data.map { it[fetchedKey] ?: 0L }

    override suspend fun save(items: List<RemoteRecommendation>, atMs: Long) {
        store.edit {
            it[itemsKey] = encodeRecommendations(items)
            it[fetchedKey] = atMs
        }
    }
}

class RecommendationsClient(
    private val store: RecommendationsStore,
    private val now: () -> Long,
    private val tvModel: () -> String,
    private val get: suspend (url: String) -> String?,
    private val url: String = BuildConfig.RECOMMENDATIONS_URL,
) {
    /** Fetches at most once per 24 h. Returns true when it saved a new snapshot. Failures save nothing. */
    suspend fun maybeFetch(): Boolean {
        val atMs = now()
        val last = store.fetchedAtMs.first()
        if (last != 0L && atMs - last < RECOMMENDATIONS_FETCH_INTERVAL_MS) return false
        val body = try {
            get(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        store.save(parseRecommendations(body, cleanTvModel(tvModel())), atMs)
        return true
    }
}
