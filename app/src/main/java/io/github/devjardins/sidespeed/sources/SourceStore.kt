package io.github.devjardins.sidespeed.sources

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.SecureRandom
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** Last good check result for one source, newest releases first, at most 10. */
data class SourceState(
    val id: String,
    val etag: String? = null,
    val lastCheckMs: Long = 0L,
    val lastError: ResolveError? = null,
    val releases: List<ResolvedRelease> = emptyList(),
)

/** Rolling unauthenticated GitHub budget, shared by scheduled and manual checks. */
data class GithubBudget(
    val requestTimes: List<Long> = emptyList(),
    val blockedUntilMs: Long = 0L,
)

sealed interface AddResult {
    data class Added(val source: AppSource) : AddResult
    data object Duplicate : AddResult
    data object Full : AddResult
}

interface SourceStore {
    val sources: Flow<List<AppSource>>
    val states: Flow<Map<String, SourceState>>
    suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult
    suspend fun remove(id: String): Boolean
    suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource?
    /** Stores [state]; false when its source is gone, so nothing was written. */
    suspend fun putState(state: SourceState): Boolean
    suspend fun updateGithubBudget(change: (GithubBudget) -> GithubBudget)
}

private val Context.sourceDataStore by preferencesDataStore("sidespeed_sources")

private val sourcesKey = stringPreferencesKey("sources_json")
private val statesKey = stringPreferencesKey("states_json")
private val githubRequestsKey = stringPreferencesKey("github_request_times")
private val githubBlockedUntilKey = longPreferencesKey("github_blocked_until_ms")

private const val MAX_CACHED_RELEASES = 10
private const val MAX_CACHED_ASSETS = 20
private const val MAX_CACHED_STRING_CHARS = 2048
private const val MAX_STATE_BYTES = 64 * 1024
private const val MAX_STATES_BYTES = 4 * 1024 * 1024

private val sourceIdRegex = Regex("[0-9a-f]{12}")
private val signerRegex = Regex("[0-9a-f]{64}")

/** Own DataStore file (`sidespeed_sources`), so the existing stores stay untouched. */
class DataStoreSourceStore(
    private val store: DataStore<Preferences>,
    private val newId: () -> String = ::randomSourceId,
    /**
     * Device ABIs used to bound cached APK lists; empty keeps the previous
     * drop-over-[MAX_CACHED_ASSETS] rule.
     */
    private val supportedAbis: List<String> = emptyList(),
) : SourceStore {
    constructor(context: Context) : this(
        context.applicationContext.sourceDataStore,
        supportedAbis = android.os.Build.SUPPORTED_ABIS.toList(),
    )

    override val sources: Flow<List<AppSource>> =
        store.data.map { decodeSources(it[sourcesKey] ?: "[]") }

    override val states: Flow<Map<String, SourceState>> =
        store.data.map { decodeStates(it[statesKey] ?: "{}") }

    override suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult {
        var result: AddResult = AddResult.Full
        store.edit { prefs ->
            val current = decodeSources(prefs[sourcesKey] ?: "[]")
            if (isDuplicate(current, kind, url, packageName)) {
                result = AddResult.Duplicate
                return@edit
            }
            if (current.size >= MAX_SOURCES) {
                result = AddResult.Full
                return@edit
            }
            val taken = current.map { it.id }.toSet()
            var id = newId()
            while (id in taken) id = newId()
            val source = AppSource(
                id = id,
                kind = kind,
                url = url,
                packageName = packageName,
                addedAtMs = nowMs,
            )
            prefs[sourcesKey] = encodeSources(current + source)
            result = AddResult.Added(source)
        }
        return result
    }

    override suspend fun remove(id: String): Boolean {
        var removed = false
        store.edit { prefs ->
            val current = decodeSources(prefs[sourcesKey] ?: "[]")
            if (current.none { it.id == id }) return@edit
            prefs[sourcesKey] = encodeSources(current.filterNot { it.id == id })
            prefs[statesKey] = encodeStates(decodeStates(prefs[statesKey] ?: "{}") - id)
            removed = true
        }
        return removed
    }

    override suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource? {
        var result: AppSource? = null
        store.edit { prefs ->
            val current = decodeSources(prefs[sourcesKey] ?: "[]")
            val old = current.find { it.id == id } ?: return@edit
            val fixed = change(old).copy(id = old.id, kind = old.kind, url = old.url)
            prefs[sourcesKey] = encodeSources(current.map { if (it.id == id) fixed else it })
            result = fixed
        }
        return result
    }

    override suspend fun putState(state: SourceState): Boolean {
        var stored = false
        store.edit { prefs ->
            stored = false
            if (decodeSources(prefs[sourcesKey] ?: "[]").none { it.id == state.id }) return@edit
            prefs[statesKey] = encodeStates(
                decodeStates(prefs[statesKey] ?: "{}") + (state.id to state),
                supportedAbis,
            )
            stored = true
        }
        return stored
    }

    override suspend fun updateGithubBudget(change: (GithubBudget) -> GithubBudget) {
        store.edit { prefs ->
            val requestTimes = prefs[githubRequestsKey].orEmpty().split(',')
                .mapNotNull { it.toLongOrNull() }.takeLast(GITHUB_CALLS_PER_HOUR)
            val current = GithubBudget(requestTimes, prefs[githubBlockedUntilKey] ?: 0L)
            val next = change(current)
            if (next != current) {
                prefs[githubRequestsKey] = next.requestTimes.takeLast(GITHUB_CALLS_PER_HOUR).joinToString(",")
                prefs[githubBlockedUntilKey] = next.blockedUntilMs
            }
        }
    }
}

private fun isDuplicate(
    existing: List<AppSource>,
    kind: SourceKind,
    url: String,
    packageName: String?,
): Boolean = existing.any {
    it.kind == kind && it.url == url &&
        (kind != SourceKind.FDROID_REPO || it.packageName == packageName)
}

/** 12 lowercase hex chars from SecureRandom. */
fun randomSourceId(): String {
    val bytes = ByteArray(6)
    SecureRandom().nextBytes(bytes)
    val digits = "0123456789abcdef".toCharArray()
    val chars = CharArray(12)
    bytes.forEachIndexed { i, byte ->
        chars[i * 2] = digits[(byte.toInt() ushr 4) and 0x0f]
        chars[i * 2 + 1] = digits[byte.toInt() and 0x0f]
    }
    return String(chars)
}

internal fun encodeSources(sources: List<AppSource>): String {
    val array = JSONArray()
    for (source in sources) {
        val obj = JSONObject()
        obj.put("id", source.id)
        obj.put("kind", source.kind.name)
        obj.put("url", source.url)
        if (source.packageName != null) obj.put("packageName", source.packageName)
        obj.put("includePrereleases", source.includePrereleases)
        if (source.assetFilter != null) obj.put("assetFilter", source.assetFilter)
        obj.put("autoUpdate", source.autoUpdate)
        val signers = JSONArray()
        for (signer in source.pinnedSigners) signers.put(signer)
        obj.put("pinnedSigners", signers)
        obj.put("addedAtMs", source.addedAtMs)
        array.put(obj)
    }
    return array.toString()
}

internal fun decodeSources(json: String): List<AppSource> {
    val array = try {
        JSONArray(json)
    } catch (_: Exception) {
        return emptyList()
    }
    val out = mutableListOf<AppSource>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        decodeSource(obj)?.let { out += it }
    }
    return out
}

private fun decodeSource(obj: JSONObject): AppSource? = try {
    val id = obj.optString("id")
    if (!sourceIdRegex.matches(id)) return null
    val kind = try {
        SourceKind.valueOf(obj.optString("kind"))
    } catch (_: IllegalArgumentException) {
        return null
    }
    val url = obj.optString("url")
    if (!url.startsWith("https://")) return null
    AppSource(
        id = id,
        kind = kind,
        url = url,
        packageName = obj.optStringOrNull("packageName"),
        includePrereleases = obj.optBoolean("includePrereleases", false),
        assetFilter = obj.optStringOrNull("assetFilter"),
        autoUpdate = obj.optBoolean("autoUpdate", false),
        pinnedSigners = decodeSigners(obj.optJSONArray("pinnedSigners")) ?: return null,
        addedAtMs = obj.optLong("addedAtMs", 0L),
    )
} catch (_: Exception) {
    null
}

private fun decodeSigners(array: JSONArray?): Set<String>? {
    if (array == null) return emptySet()
    val out = mutableSetOf<String>()
    for (i in 0 until array.length()) {
        val signer = array.optString(i)
        if (!signerRegex.matches(signer)) return null
        out += signer
    }
    return out
}

/**
 * Drops APKs this device could never install (wrong ABI) from an over-long
 * list, so a release with many per-device files still caches the files that
 * matter here. Neutral names (no ABI token) are always kept. With no ABI
 * info the list is returned unchanged and the encode backstop still drops it.
 */
internal fun trimApksForCache(apks: List<ResolvedAsset>, supportedAbis: List<String>): List<ResolvedAsset> {
    if (apks.size <= MAX_CACHED_ASSETS || supportedAbis.isEmpty()) return apks
    return apks.filter { asset ->
        val abis = abisInName(asset.name)
        abis.isEmpty() || abis.any { it in supportedAbis }
    }
}

internal fun encodeStates(states: Map<String, SourceState>, supportedAbis: List<String> = emptyList()): String {
    val entries = states.entries.asSequence()
        .filter { sourceIdRegex.matches(it.key) }
        .take(MAX_SOURCES)
        .toList()
    val encoded = entries.associateTo(linkedMapOf()) { (id, state) -> id to encodeState(state, supportedAbis) }
    // Braces, commas, quoted ASCII IDs and a colon per entry.
    var bytes = 2 + (encoded.size - 1).coerceAtLeast(0) +
        encoded.entries.sumOf { (id, json) -> id.length + 3 + json.utf8Bytes() }
    if (bytes > MAX_STATES_BYTES) {
        for ((id, state) in entries.sortedBy { it.value.lastCheckMs }) {
            if (state.releases.isEmpty()) continue
            // A dropped release cache needs a fresh response on its next check.
            val empty = encodeState(state.copy(etag = null, releases = emptyList()), supportedAbis)
            bytes -= encoded.getValue(id).utf8Bytes() - empty.utf8Bytes()
            encoded[id] = empty
            if (bytes <= MAX_STATES_BYTES) break
        }
    }
    return encoded.entries.joinToString(",", "{", "}") { (id, json) -> "${JSONObject.quote(id)}:$json" }
}

private fun encodeState(state: SourceState, supportedAbis: List<String>): String {
    val obj = JSONObject()
    state.etag?.takeIf { it.length <= MAX_CACHED_STRING_CHARS }?.let { obj.put("etag", it) }
    obj.put("lastCheckMs", state.lastCheckMs)
    if (state.lastError != null) obj.put("lastError", state.lastError.code)
    val releases = JSONArray()
    obj.put("releases", releases)
    var bytes = obj.toString().utf8Bytes()
    for (release in state.releases.asSequence().filter { it.hasBoundedStrings() }) {
        if (releases.length() >= MAX_CACHED_RELEASES) break
        val item = encodeRelease(release, supportedAbis) ?: continue
        val size = item.toString().utf8Bytes() + if (releases.length() == 0) 0 else 1
        if (bytes + size > MAX_STATE_BYTES) continue
        releases.put(item)
        bytes += size
    }
    if (releases.length() == 0 && state.releases.isNotEmpty()) obj.remove("etag")
    return obj.toString()
}

private fun String.utf8Bytes(): Int = toByteArray(Charsets.UTF_8).size

private fun ResolvedRelease.hasBoundedStrings(): Boolean =
    versionName.length <= MAX_CACHED_STRING_CHARS && page.length <= MAX_CACHED_STRING_CHARS &&
        (packageName?.length ?: 0) <= MAX_CACHED_STRING_CHARS

private fun ResolvedAsset.hasBoundedStrings(): Boolean =
    name.length <= MAX_CACHED_STRING_CHARS && url.length <= MAX_CACHED_STRING_CHARS &&
        (sha256?.length ?: 0) <= MAX_CACHED_STRING_CHARS &&
        signers.all { it.length <= MAX_CACHED_STRING_CHARS }

internal fun decodeStates(json: String): Map<String, SourceState> {
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return emptyMap()
    }
    val out = mutableMapOf<String, SourceState>()
    val keys = root.keys()
    while (keys.hasNext()) {
        val id = keys.next()
        if (!sourceIdRegex.matches(id)) continue
        val obj = root.optJSONObject(id) ?: continue
        decodeState(id, obj)?.let { out[id] = it }
    }
    return out
}

private fun decodeState(id: String, obj: JSONObject): SourceState? = try {
    val releases = mutableListOf<ResolvedRelease>()
    val array = obj.optJSONArray("releases")
    var needsRefresh = false
    if (array != null) {
        for (i in 0 until array.length()) {
            if (releases.size == MAX_CACHED_RELEASES) break
            val item = array.optJSONObject(i) ?: continue
            // The original codec could stop at 20 assets without recording what was left out.
            if (!item.optBoolean("completeApkList") &&
                (item.optJSONArray("assets")?.length() ?: 0) >= MAX_CACHED_ASSETS
            ) {
                needsRefresh = true
                continue
            }
            decodeRelease(item)?.let { releases += it }
        }
    }
    val errorCode = obj.optStringOrNull("lastError")
    SourceState(
        id = id,
        etag = obj.optStringOrNull("etag")?.takeIf { !needsRefresh && it.length <= MAX_CACHED_STRING_CHARS },
        lastCheckMs = if (needsRefresh) 0L else obj.optLong("lastCheckMs", 0L),
        lastError = ResolveError.values().find { it.code == errorCode },
        releases = releases,
    )
} catch (_: Exception) {
    null
}

private fun encodeRelease(release: ResolvedRelease, supportedAbis: List<String>): JSONObject? {
    val allApks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    // Wrong-ABI files are trimmed first; a list that is still over the cap is
    // dropped whole, since a partial list can make several matching APKs look like one.
    val apks = trimApksForCache(allApks, supportedAbis)
    if (apks.size > MAX_CACHED_ASSETS || apks.any { !it.hasBoundedStrings() }) return null
    val obj = JSONObject()
    obj.put("completeApkList", true)
    obj.put("versionName", release.versionName)
    if (release.versionCode != null) obj.put("versionCode", release.versionCode)
    obj.put("prerelease", release.prerelease)
    val assets = JSONArray()
    for (asset in apks) {
        val item = JSONObject()
        item.put("name", asset.name)
        item.put("url", asset.url)
        if (asset.size != null) item.put("size", asset.size)
        if (asset.sha256 != null) item.put("sha256", asset.sha256)
        val signers = JSONArray()
        for (signer in asset.signers) signers.put(signer)
        item.put("signers", signers)
        assets.put(item)
    }
    obj.put("assets", assets)
    obj.put("page", release.page)
    if (release.packageName != null) obj.put("packageName", release.packageName)
    return obj
}

private fun decodeRelease(obj: JSONObject): ResolvedRelease? = try {
    // Blank is valid: a direct-URL source that changed, version known only after download.
    val versionName = obj.optStringOrNull("versionName") ?: return null
    val page = obj.optStringOrNull("page")
    if (page == null || !page.startsWith("https://")) return null
    val assets = mutableListOf<ResolvedAsset>()
    val array = obj.optJSONArray("assets")
    if (array != null) {
        if (array.length() > MAX_CACHED_ASSETS) return null
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: return null
            assets += decodeAsset(item) ?: return null
        }
    }
    ResolvedRelease(
        versionName = versionName,
        versionCode = if (obj.has("versionCode") && !obj.isNull("versionCode")) obj.optLong("versionCode") else null,
        prerelease = obj.optBoolean("prerelease", false),
        assets = assets,
        page = page,
        packageName = obj.optStringOrNull("packageName"),
    ).takeIf { it.hasBoundedStrings() }
} catch (_: Exception) {
    null
}

private fun decodeAsset(obj: JSONObject): ResolvedAsset? = try {
    val name = obj.optStringOrNull("name")
    if (name.isNullOrEmpty()) return null
    val url = obj.optStringOrNull("url")
    if (url == null || !url.startsWith("https://")) return null
    val sha256 = obj.optStringOrNull("sha256")
    if (sha256 != null && !signerRegex.matches(sha256)) return null
    ResolvedAsset(
        name = name,
        url = url,
        size = if (obj.has("size") && !obj.isNull("size")) obj.optLong("size") else null,
        sha256 = sha256,
        signers = decodeSigners(obj.optJSONArray("signers")) ?: return null,
    ).takeIf { it.hasBoundedStrings() }
} catch (_: Exception) {
    null
}

private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key)
}
