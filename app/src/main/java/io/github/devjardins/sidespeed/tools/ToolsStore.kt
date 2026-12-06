package io.github.devjardins.sidespeed.tools

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.ui.text.UiText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class CleanupThreshold(val bytes: Long?) {
    OFF(null),
    MB_500(500_000_000),
    GB_1(1_000_000_000),
    GB_2(2_000_000_000),
}

enum class SkipReason(@StringRes val res: Int) {
    HELPER_DOWN(R.string.tools_skip_helper_down),
    HELPER_OUTDATED(R.string.tools_skip_helper_outdated),
    REFUSED(R.string.tools_skip_refused),
}

data class CleanupRecord(val atMs: Long, val freedBytes: Long?, val skipped: String?)

/** Resolves a stored [CleanupRecord.skipped] key or legacy raw text for display. */
fun CleanupRecord.skipText(): UiText? = skipped?.let { raw ->
    SkipReason.entries.firstOrNull { it.name == raw }?.let { UiText.Res(it.res) } ?: UiText.Raw(raw)
}

data class LaunchResult(
    val pkg: String,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val beforeMs: Long?,
    val afterMs: Long,
    val atMs: Long,
    val benchmarkMode: CompileMode? = null,
    /** Engine verdict over the timed launches, or null for results measured before the engine. */
    val verdict: Verdict? = null,
    /** Shown range ends in percent (FASTER/SLOWER) or the raw rounded range (CANT_TELL). */
    val gainLowPct: Int? = null,
    val gainHighPct: Int? = null,
    /** Timed launches per side behind the verdict, or null for results measured before the engine. */
    val launchesEach: Int? = null,
    /** True when this result came from the home-compile experiment, not a plain timed compile. */
    val homeCompile: Boolean = false,
    /** App's compiler filter read from dexopt right before the before-timing, or null when not read. */
    val beforeFilter: String? = null,
    /** App's compiler filter read from dexopt right after compiling (before the after-timing), or null when not read. */
    val afterFilter: String? = null,
    /** Ordered individual cold-launch times in ms before compiling, empty for pre-v3 measurements. */
    val beforeRunsMs: List<Long> = emptyList(),
    /** Ordered individual cold-launch times in ms after compiling, empty for pre-v3 measurements. */
    val afterRunsMs: List<Long> = emptyList(),
    /** Number of discarded warm-up runs per side, or null for pre-v3 measurements. */
    val warmups: Int? = null,
    /** Compile duration in ms, or null when unavailable. */
    val compileMs: Long? = null,
    /** Benchmark measurement protocol version, or null for pre-v3 measurements. */
    val methodV: Int? = null,
    /** Coarse Android thermal status (0..6) sampled during the test, or null on older APIs. */
    val thermalStatus: Int? = null,
    /** True if Android reported low memory during the test, or null when unavailable. */
    val lowMemory: Boolean? = null,
)

data class AnimationOriginals(val window: String?, val transition: String?, val animator: String?)

data class DisabledRecord(val pkg: String, val atMs: Long)

/**
 * An app left in `verify` by an interrupted launch measurement: recompile it
 * to [mode] on the next start, service loop, or helper-up. [versionCode] is
 * provenance (which install was reset), not a match key.
 */
data class RestorePending(val pkg: String, val mode: CompileMode, val versionCode: Long)

/** How far an interrupted measured Home compile got; recovery undoes it per phase. */
enum class HomeCompilePhase {
    /** The default Home was switched away; the package is still in its pre-experiment filter. */
    SWITCHED,
    /** The speed compile started (the package may be at speed) and no keep decision was recorded yet. */
    COMPILED,
    /** A decision was recorded (speed kept or reverted); only the Home restore may be left. */
    KEEP,
}

/**
 * A Home package left mid-experiment by an interrupted measured compile: on the next
 * start, service loop, or helper-up, undo it per [phase] — recompile back to
 * speed-profile when it was left at speed without a keep decision, then restore the
 * original Home ([pkg]/[cls]) last.
 */
data class HomeCompilePending(val pkg: String, val cls: String, val phase: HomeCompilePhase)

interface ToolsStore {
    val cleanupThreshold: Flow<CleanupThreshold>
    suspend fun setCleanupThreshold(t: CleanupThreshold)
    val lastCleanup: Flow<CleanupRecord?>
    suspend fun setLastCleanup(r: CleanupRecord)
    fun launchResult(pkg: String): Flow<LaunchResult?>
    fun launchResults(): Flow<Map<String, LaunchResult>>
    suspend fun setLaunchResult(r: LaunchResult)
    val animationOriginals: Flow<AnimationOriginals?>
    suspend fun setAnimationOriginals(o: AnimationOriginals?)
    val restorePending: Flow<RestorePending?>
    suspend fun setRestorePending(r: RestorePending?)
    /** A measured Home compile left mid-experiment by a crash or cancel; undone per its phase. */
    val homeCompilePending: Flow<HomeCompilePending?>
    suspend fun setHomeCompilePending(r: HomeCompilePending?)
    val updateDismissedVersion: Flow<String?>
    suspend fun setUpdateDismissedVersion(v: String)
    suspend fun clearUpdateDismissedVersion()
    val updateLastCheckMs: Flow<Long>
    val updateLatestVersion: Flow<String?>
    suspend fun setUpdateCheck(atMs: Long, latest: String?)
    /** The original Home (`pkg/cls`) recorded before SideSpeed's first Home change, or null. */
    val originalHome: Flow<String?>
    suspend fun setOriginalHome(v: String?)
    /** Packages SideSpeed disabled from Turn off extras, newest appended in the store. */
    val extrasDisabled: Flow<List<DisabledRecord>>
    suspend fun addExtrasDisabled(record: DisabledRecord)
    suspend fun removeExtrasDisabled(pkg: String)
    /** Suggested extras list ids the user rejected with "Not my TV". */
    val extrasDismissedSuggestions: Flow<Set<String>>
    suspend fun addExtrasDismissedSuggestion(folderId: String)
    /** Suggested extras list ids the user accepted with "Use this list". */
    val extrasAcceptedSuggestions: Flow<Set<String>>
    suspend fun addExtrasAcceptedSuggestion(folderId: String)
    /** The random ID shared results are filed under, once the first Send creates it. */
    val benchmarkRemovalId: Flow<String?>
    suspend fun ensureBenchmarkRemovalId(): String
    /** Persists the exact ID the confirm view showed, so the shown and sent IDs match. */
    suspend fun setBenchmarkRemovalId(id: String)
    suspend fun clearBenchmarkRemovalId()
    /** `atMs` of the `LaunchResult` already shared for [pkg], if any; sharing needs a new measurement. */
    fun benchmarkSharedAt(pkg: String): Flow<Long?>
    suspend fun setBenchmarkSharedAt(pkg: String, atMs: Long)
    /** The Home pointer to Measure now was shown or dismissed; it appears once ever. */
    val benchmarkPointerDone: Flow<Boolean>
    suspend fun setBenchmarkPointerDone()
}

/** `"<atMs>|<freedBytes>|<skipped>"`; empty middle/last fields decode as null. */
internal fun encodeCleanupRecord(r: CleanupRecord): String =
    "${r.atMs}|${r.freedBytes?.toString().orEmpty()}|${r.skipped.orEmpty()}"

internal fun parseCleanupRecord(raw: String?): CleanupRecord? {
    val parts = raw?.split("|", limit = 3)?.takeIf { it.size == 3 } ?: return null
    val atMs = parts[0].toLongOrNull() ?: return null
    val freed = parts[1].ifEmpty { null }?.let { it.toLongOrNull() ?: return null }
    return CleanupRecord(atMs = atMs, freedBytes = freed, skipped = parts[2].ifEmpty { null })
}

private val FILTER_TOKEN = Regex("^[A-Za-z-]+$")

/**
 * 5 fields, 6 with a mode arg, 10 with the engine verdict appended as
 * `|<mode arg or empty>|<verdict name>|<low>|<high>|<launches each>`, 11 with
 * `h` when the result came from the home-compile experiment, 13 with
 * `|<beforeFilter or empty>|<afterFilter or empty>`, or 20 with v3 quality fields
 * `|<beforeRuns>|<afterRuns>|<warmups>|<compileMs>|<methodV>|<thermal>|<lowMem>`.
 * Old 5-, 6-, 10-, 11-, and 13-field records still parse; unknown verdict names
 * or bad filter tokens decode as null.
 */
internal fun encodeLaunchResult(r: LaunchResult): String {
    val bf = r.beforeFilter?.takeIf { FILTER_TOKEN.matches(it) }
    val af = r.afterFilter?.takeIf { FILTER_TOKEN.matches(it) }
    val core = "${r.versionCode}|${r.lastUpdateTime}|${r.beforeMs?.toString().orEmpty()}|${r.afterMs}|${r.atMs}"
    val hasV3 = r.beforeRunsMs.isNotEmpty() || r.afterRunsMs.isNotEmpty() || r.methodV != null ||
        r.warmups != null || r.compileMs != null || r.thermalStatus != null || r.lowMemory != null
    if (hasV3) {
        val lowMem = when (r.lowMemory) {
            true -> "1"
            false -> "0"
            null -> ""
        }
        return "$core|${r.benchmarkMode?.arg.orEmpty()}|${r.verdict?.name.orEmpty()}" +
            "|${r.gainLowPct?.toString().orEmpty()}|${r.gainHighPct?.toString().orEmpty()}" +
            "|${r.launchesEach?.toString().orEmpty()}|${if (r.homeCompile) "h" else ""}" +
            "|${bf.orEmpty()}|${af.orEmpty()}" +
            "|${r.beforeRunsMs.joinToString(",")}|${r.afterRunsMs.joinToString(",")}" +
            "|${r.warmups?.toString().orEmpty()}|${r.compileMs?.toString().orEmpty()}" +
            "|${r.methodV?.toString().orEmpty()}|${r.thermalStatus?.toString().orEmpty()}|$lowMem"
    }
    if (bf != null || af != null) {
        return "$core|${r.benchmarkMode?.arg.orEmpty()}|${r.verdict?.name.orEmpty()}" +
            "|${r.gainLowPct?.toString().orEmpty()}|${r.gainHighPct?.toString().orEmpty()}" +
            "|${r.launchesEach?.toString().orEmpty()}|${if (r.homeCompile) "h" else ""}" +
            "|${bf.orEmpty()}|${af.orEmpty()}"
    }
    return core + if (r.verdict != null) {
        "|${r.benchmarkMode?.arg.orEmpty()}|${r.verdict.name}" +
            "|${r.gainLowPct?.toString().orEmpty()}|${r.gainHighPct?.toString().orEmpty()}" +
            "|${r.launchesEach?.toString().orEmpty()}" +
            if (r.homeCompile) "|h" else ""
    } else {
        (r.benchmarkMode?.let { "|${it.arg}" } ?: "")
    }
}

private fun parseRunsList(raw: String?): List<Long> {
    if (raw.isNullOrEmpty()) return emptyList()
    val parsed = raw.split(",").map { it.toLongOrNull() ?: return emptyList() }
    return if (parsed.all { it > 0L }) parsed else emptyList()
}

internal fun parseLaunchResult(pkg: String, raw: String?): LaunchResult? {
    val parts = raw?.split("|", limit = 21)
        ?.takeIf { it.size == 5 || it.size == 6 || it.size == 10 || it.size == 11 || it.size == 13 || it.size == 20 }
        ?: return null
    val lowMem = when (parts.getOrNull(19)) {
        "1" -> true
        "0" -> false
        else -> null
    }
    return LaunchResult(
        pkg = pkg,
        versionCode = parts[0].toLongOrNull() ?: return null,
        lastUpdateTime = parts[1].toLongOrNull() ?: return null,
        beforeMs = parts[2].ifEmpty { null }?.let { it.toLongOrNull() ?: return null },
        afterMs = parts[3].toLongOrNull() ?: return null,
        atMs = parts[4].toLongOrNull() ?: return null,
        benchmarkMode = if (parts.size >= 10) {
            parts[5].ifEmpty { null }
                ?.let { arg -> CompileMode.entries.firstOrNull { it.arg == arg } }
        } else {
            CompileMode.entries.firstOrNull { it.arg == parts.getOrNull(5) }
        },
        verdict = parts.getOrNull(6)?.ifEmpty { null }
            ?.let { name -> Verdict.entries.firstOrNull { it.name == name } },
        gainLowPct = parts.getOrNull(7)?.ifEmpty { null }?.toIntOrNull(),
        gainHighPct = parts.getOrNull(8)?.ifEmpty { null }?.toIntOrNull(),
        launchesEach = parts.getOrNull(9)?.ifEmpty { null }?.toIntOrNull(),
        homeCompile = parts.getOrNull(10) == "h",
        beforeFilter = parts.getOrNull(11)?.takeIf { FILTER_TOKEN.matches(it) },
        afterFilter = parts.getOrNull(12)?.takeIf { FILTER_TOKEN.matches(it) },
        beforeRunsMs = parseRunsList(parts.getOrNull(13)),
        afterRunsMs = parseRunsList(parts.getOrNull(14)),
        warmups = parts.getOrNull(15)?.ifEmpty { null }?.toIntOrNull(),
        compileMs = parts.getOrNull(16)?.ifEmpty { null }?.toLongOrNull(),
        methodV = parts.getOrNull(17)?.ifEmpty { null }?.toIntOrNull(),
        thermalStatus = parts.getOrNull(18)?.ifEmpty { null }?.toIntOrNull(),
        lowMemory = lowMem,
    )
}

/** `"<pkg>|<mode-arg>|<versionCode>"`; unknown modes decode as null. */
internal fun encodeRestorePending(r: RestorePending): String =
    "${r.pkg}|${r.mode.arg}|${r.versionCode}"

internal fun parseRestorePending(raw: String?): RestorePending? {
    val parts = raw?.split("|", limit = 3)?.takeIf { it.size == 3 } ?: return null
    return RestorePending(
        pkg = parts[0].takeIf { it.isNotEmpty() } ?: return null,
        mode = CompileMode.entries.firstOrNull { it.arg == parts[1] } ?: return null,
        versionCode = parts[2].toLongOrNull() ?: return null,
    )
}

/** `"<pkg>|<cls>|<phase name>"`; unknown phases decode as null. */
internal fun encodeHomeCompilePending(r: HomeCompilePending): String =
    "${r.pkg}|${r.cls}|${r.phase.name}"

internal fun parseHomeCompilePending(raw: String?): HomeCompilePending? {
    val parts = raw?.split("|", limit = 3)?.takeIf { it.size == 3 } ?: return null
    return HomeCompilePending(
        pkg = parts[0].takeIf { it.isNotEmpty() } ?: return null,
        cls = parts[1].takeIf { it.isNotEmpty() } ?: return null,
        phase = HomeCompilePhase.entries.firstOrNull { it.name == parts[2] } ?: return null,
    )
}

/** `"<window>|<transition>|<animator>"`; empty fields decode as null. */
internal fun encodeAnimationOriginals(o: AnimationOriginals): String =
    "${o.window.orEmpty()}|${o.transition.orEmpty()}|${o.animator.orEmpty()}"

/** One `pkg:epochMs` per line. */
internal fun encodeExtrasDisabled(records: List<DisabledRecord>): String =
    records.joinToString("\n") { "${it.pkg}:${it.atMs}" }

internal fun parseExtrasDisabled(raw: String?): List<DisabledRecord> =
    raw?.lines()?.mapNotNull { line ->
        val parts = line.split(":", limit = 2)
        if (parts.size != 2) return@mapNotNull null
        val atMs = parts[1].toLongOrNull() ?: return@mapNotNull null
        DisabledRecord(pkg = parts[0], atMs = atMs)
    }.orEmpty()

internal fun parseAnimationOriginals(raw: String?): AnimationOriginals? {
    val parts = raw?.split("|", limit = 3)?.takeIf { it.size == 3 } ?: return null
    return AnimationOriginals(
        window = parts[0].ifEmpty { null },
        transition = parts[1].ifEmpty { null },
        animator = parts[2].ifEmpty { null },
    )
}

private const val LAUNCH_PREFIX = "launch_"
private const val SHARED_AT_PREFIX = "benchmark_shared_"

private val Context.toolsDataStore by preferencesDataStore("sidespeed_tools")

/** Own DataStore file (`sidespeed_tools`), so the existing `Prefs` store stays untouched. */
class DataStoreToolsStore(private val store: DataStore<Preferences>) : ToolsStore {
    constructor(context: Context) : this(context.applicationContext.toolsDataStore)

    private val thresholdKey = stringPreferencesKey("cleanup_threshold")
    private val restorePendingKey = stringPreferencesKey("restore_pending")
    private val homeCompilePendingKey = stringPreferencesKey("home_compile_pending")
    private val lastCleanupKey = stringPreferencesKey("last_cleanup")
    private val originalsKey = stringPreferencesKey("animation_originals")
    private val dismissedKey = stringPreferencesKey("update_dismissed_version")
    private val lastCheckKey = longPreferencesKey("update_last_check_ms")
    private val latestKey = stringPreferencesKey("update_latest_version")
    private val originalHomeKey = stringPreferencesKey("original_home")
    private val extrasDisabledKey = stringPreferencesKey("extras_disabled")
    private val extrasDismissedKey = stringSetPreferencesKey("extras_suggested_dismissed")
    private val extrasAcceptedKey = stringSetPreferencesKey("extras_suggested_accepted")
    private val removalIdKey = stringPreferencesKey("benchmark_removal_id")
    private val pointerDoneKey = booleanPreferencesKey("benchmark_pointer_done")

    private fun launchKey(pkg: String) = stringPreferencesKey("$LAUNCH_PREFIX$pkg")

    override val cleanupThreshold: Flow<CleanupThreshold> = store.data.map { prefs ->
        prefs[thresholdKey]?.let { raw -> CleanupThreshold.entries.firstOrNull { it.name == raw } }
            ?: CleanupThreshold.OFF
    }

    override suspend fun setCleanupThreshold(t: CleanupThreshold) {
        store.edit { it[thresholdKey] = t.name }
    }

    override val lastCleanup: Flow<CleanupRecord?> = store.data.map { prefs ->
        parseCleanupRecord(prefs[lastCleanupKey])
    }

    override suspend fun setLastCleanup(r: CleanupRecord) {
        store.edit { it[lastCleanupKey] = encodeCleanupRecord(r) }
    }

    override fun launchResult(pkg: String): Flow<LaunchResult?> = store.data.map { prefs ->
        parseLaunchResult(pkg, prefs[launchKey(pkg)])
    }

    override fun launchResults(): Flow<Map<String, LaunchResult>> = store.data.map { prefs ->
        buildMap {
            for ((key, value) in prefs.asMap()) {
                if (key.name.startsWith(LAUNCH_PREFIX) && value is String) {
                    val pkg = key.name.removePrefix(LAUNCH_PREFIX)
                    parseLaunchResult(pkg, value)?.let { put(pkg, it) }
                }
            }
        }
    }

    override suspend fun setLaunchResult(r: LaunchResult) {
        store.edit { it[launchKey(r.pkg)] = encodeLaunchResult(r) }
    }

    override val animationOriginals: Flow<AnimationOriginals?> = store.data.map { prefs ->
        prefs[originalsKey]?.let(::parseAnimationOriginals)
    }

    override suspend fun setAnimationOriginals(o: AnimationOriginals?) {
        store.edit {
            if (o == null) it.remove(originalsKey) else it[originalsKey] = encodeAnimationOriginals(o)
        }
    }

    override val restorePending: Flow<RestorePending?> = store.data.map { prefs ->
        prefs[restorePendingKey]?.let(::parseRestorePending)
    }

    override suspend fun setRestorePending(r: RestorePending?) {
        store.edit {
            if (r == null) it.remove(restorePendingKey) else it[restorePendingKey] = encodeRestorePending(r)
        }
    }

    override val homeCompilePending: Flow<HomeCompilePending?> = store.data.map { prefs ->
        prefs[homeCompilePendingKey]?.let(::parseHomeCompilePending)
    }

    override suspend fun setHomeCompilePending(r: HomeCompilePending?) {
        store.edit {
            if (r == null) it.remove(homeCompilePendingKey) else it[homeCompilePendingKey] = encodeHomeCompilePending(r)
        }
    }

    override val updateDismissedVersion: Flow<String?> = store.data.map { prefs -> prefs[dismissedKey] }

    override suspend fun setUpdateDismissedVersion(v: String) {
        store.edit { it[dismissedKey] = v }
    }

    override suspend fun clearUpdateDismissedVersion() {
        store.edit { it.remove(dismissedKey) }
    }

    override val updateLastCheckMs: Flow<Long> = store.data.map { prefs -> prefs[lastCheckKey] ?: 0L }

    override val updateLatestVersion: Flow<String?> = store.data.map { prefs -> prefs[latestKey] }

    override suspend fun setUpdateCheck(atMs: Long, latest: String?) {
        store.edit {
            it[lastCheckKey] = atMs
            if (latest == null) it.remove(latestKey) else it[latestKey] = latest
        }
    }

    override val originalHome: Flow<String?> = store.data.map { prefs -> prefs[originalHomeKey] }

    override suspend fun setOriginalHome(v: String?) {
        store.edit {
            if (v == null) it.remove(originalHomeKey) else it[originalHomeKey] = v
        }
    }

    override val extrasDisabled: Flow<List<DisabledRecord>> = store.data.map { prefs ->
        parseExtrasDisabled(prefs[extrasDisabledKey])
    }

    override suspend fun addExtrasDisabled(record: DisabledRecord) {
        store.edit { prefs ->
            val next = parseExtrasDisabled(prefs[extrasDisabledKey]).filterNot { it.pkg == record.pkg } + record
            prefs[extrasDisabledKey] = encodeExtrasDisabled(next)
        }
    }

    override suspend fun removeExtrasDisabled(pkg: String) {
        store.edit { prefs ->
            val next = parseExtrasDisabled(prefs[extrasDisabledKey]).filterNot { it.pkg == pkg }
            if (next.isEmpty()) prefs.remove(extrasDisabledKey) else prefs[extrasDisabledKey] = encodeExtrasDisabled(next)
        }
    }

    override val extrasDismissedSuggestions: Flow<Set<String>> = store.data.map { prefs ->
        prefs[extrasDismissedKey].orEmpty()
    }

    override suspend fun addExtrasDismissedSuggestion(folderId: String) {
        store.edit { prefs ->
            prefs[extrasDismissedKey] = prefs[extrasDismissedKey].orEmpty() + folderId
        }
    }

    override val extrasAcceptedSuggestions: Flow<Set<String>> = store.data.map { prefs ->
        prefs[extrasAcceptedKey].orEmpty()
    }

    override fun benchmarkSharedAt(pkg: String): Flow<Long?> = store.data.map { prefs ->
        prefs[longPreferencesKey("$SHARED_AT_PREFIX$pkg")]
    }

    override suspend fun setBenchmarkSharedAt(pkg: String, atMs: Long) {
        store.edit { prefs ->
            prefs[longPreferencesKey("$SHARED_AT_PREFIX$pkg")] = atMs
        }
    }

    override suspend fun addExtrasAcceptedSuggestion(folderId: String) {
        store.edit { prefs ->
            prefs[extrasAcceptedKey] = prefs[extrasAcceptedKey].orEmpty() + folderId
        }
    }

    override val benchmarkRemovalId: Flow<String?> = store.data.map { prefs ->
        prefs[removalIdKey]
    }

    override suspend fun ensureBenchmarkRemovalId(): String {
        val existing = store.data.map { prefs -> prefs[removalIdKey] }.first()
        if (existing != null) return existing
        val created = newRemovalId()
        store.edit { prefs ->
            if (!prefs.contains(removalIdKey)) prefs[removalIdKey] = created
        }
        return store.data.map { prefs -> prefs[removalIdKey] }.first() ?: created
    }

    override suspend fun setBenchmarkRemovalId(id: String) {
        store.edit { prefs ->
            prefs[removalIdKey] = id
        }
    }

    override suspend fun clearBenchmarkRemovalId() {
        store.edit { prefs ->
            prefs.remove(removalIdKey)
            prefs.asMap().keys
                .filter { it.name.startsWith(SHARED_AT_PREFIX) }
                .forEach { prefs.remove(it) }
        }
    }

    override val benchmarkPointerDone: Flow<Boolean> = store.data.map { prefs ->
        prefs[pointerDoneKey] ?: false
    }

    override suspend fun setBenchmarkPointerDone() {
        store.edit { prefs ->
            prefs[pointerDoneKey] = true
        }
    }
}
