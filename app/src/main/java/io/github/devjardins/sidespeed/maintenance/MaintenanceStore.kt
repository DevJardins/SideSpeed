package io.github.devjardins.sidespeed.maintenance

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.tools.CleanupThreshold
import io.github.devjardins.sidespeed.tools.ToolsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * What the auto-optimize engine keeps compiled. Apps the user ticked are kept in every mode: a tick is an explicit
 * request (the Compile screen's "Keep this app optimized" must stay true), and changing mode never erases the ticks.
 */
enum class AutoOptimizeMode {
    /** Only the ticked apps. */
    SELECTED,
    /** Apps not installed from a store, plus the ticked ones. */
    SIDELOADED,
    /** Every app that is not preinstalled, plus the ticked ones. */
    ALL,
}

/**
 * The least free space Auto-optimize keeps: below it, a speed compile is skipped and its history
 * says "Skipped: not enough free space". 512 MiB by default.
 */
enum class CompileFloor(val bytes: Long) {
    MB_512(512L * 1024 * 1024),
    GB_1(1024L * 1024 * 1024),
    GB_2(2048L * 1024 * 1024),
    ;

    companion object {
        val DEFAULT = MB_512

        /** The stored floor; an unknown or missing name falls back to [DEFAULT]. */
        fun fromSaved(name: String?): CompileFloor = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** The stored mode; without one, the pre-mode boolean `optimize_sideloaded` (which meant "all") keeps its behavior. */
fun resolveMode(stored: String?, legacyAll: Boolean?): AutoOptimizeMode =
    AutoOptimizeMode.entries.firstOrNull { it.name == stored }
        ?: if (legacyAll == true) AutoOptimizeMode.ALL else AutoOptimizeMode.SELECTED

/** True when anything is maintained: a ticked app, or a mode that covers apps by itself. The service runs only then. */
fun isArmed(mode: AutoOptimizeMode, ticked: Set<String>): Boolean = mode != AutoOptimizeMode.SELECTED || ticked.isNotEmpty()

/**
 * True when the service must stay running: compile maintenance armed, automatic
 * cleanup set, or a launch measurement in flight ([measuring]). The service
 * stops itself again once the sequence ends.
 */
fun isServiceNeeded(
    mode: AutoOptimizeMode,
    ticked: Set<String>,
    threshold: CleanupThreshold,
    measuring: Boolean = false,
): Boolean = isArmed(mode, ticked) || threshold != CleanupThreshold.OFF || measuring

interface MaintenanceStore {
    /** Packages the user ticked. */
    val maintained: Flow<Set<String>>
    suspend fun setMaintained(pkg: String, on: Boolean)

    /** Apps SideSpeed leaves alone after a reset, until they are compiled again from the Compile screen. */
    val leftAlone: Flow<Set<String>>
    suspend fun setLeftAlone(pkg: String, on: Boolean)

    /** Which apps are kept optimized besides the ticked ones; [AutoOptimizeMode.SELECTED] by default. */
    val mode: Flow<AutoOptimizeMode>
    suspend fun setMode(mode: AutoOptimizeMode)

    val history: Flow<List<JobRecord>>
    suspend fun addHistory(record: JobRecord)

    /** The person's own compile choice per package; empty when it matches the automatic pick. */
    val manualModes: Flow<Map<String, CompileMode>>
    suspend fun setManualMode(pkg: String, mode: CompileMode)
    suspend fun clearManualMode(pkg: String)

    /** The free-space floor for Auto-optimize's speed compiles; [CompileFloor.DEFAULT] when unset. */
    val compileFloor: Flow<CompileFloor>
    suspend fun setCompileFloor(floor: CompileFloor)

    /** Whether compiles use learned picks; on by default. */
    val learnedPicks: Flow<Boolean>
    suspend fun setLearnedPicks(on: Boolean)

    /** True once the one-time seed from last compiles has run. */
    val manualModesSeeded: Flow<Boolean>

    /** One-time migration: keeps `speed-profile` last compiles as manual choices. No-op once seeded. */
    suspend fun seedManualModes(fromLastCompiles: Map<String, CompileMode>)
}

private val Context.maintenanceDataStore by preferencesDataStore("sidespeed_maintenance")

/** Own DataStore file, so the existing `Prefs` interface and its test fakes stay untouched. */
class DataStoreMaintenanceStore(private val store: DataStore<Preferences>) : MaintenanceStore {
    constructor(context: Context) : this(context.applicationContext.maintenanceDataStore)

    private val maintainedKey = stringSetPreferencesKey("maintained")
    private val leftAloneKey = stringSetPreferencesKey("left_alone")
    private val legacyAllKey = booleanPreferencesKey("optimize_sideloaded")
    private val modeKey = stringPreferencesKey("auto_optimize_mode")
    private val historyKey = stringPreferencesKey("history")

    override val maintained: Flow<Set<String>> = store.data.map { it[maintainedKey] ?: emptySet() }
    override suspend fun setMaintained(pkg: String, on: Boolean) {
        store.edit { it[maintainedKey] = (it[maintainedKey] ?: emptySet()).let { s -> if (on) s + pkg else s - pkg } }
    }

    override val leftAlone: Flow<Set<String>> = store.data.map { it[leftAloneKey] ?: emptySet() }
    override suspend fun setLeftAlone(pkg: String, on: Boolean) {
        store.edit { it[leftAloneKey] = (it[leftAloneKey] ?: emptySet()).let { s -> if (on) s + pkg else s - pkg } }
    }

    override val mode: Flow<AutoOptimizeMode> = store.data.map { resolveMode(it[modeKey], it[legacyAllKey]) }
    override suspend fun setMode(mode: AutoOptimizeMode) { store.edit { it[modeKey] = mode.name } }

    override val history: Flow<List<JobRecord>> = store.data.map { decodeHistory(it[historyKey] ?: "") }
    override suspend fun addHistory(record: JobRecord) {
        store.edit { it[historyKey] = encodeHistory(appendHistory(decodeHistory(it[historyKey] ?: ""), record)) }
    }

    private val manualModesKey = stringSetPreferencesKey("manual_modes")
    private val manualModesSeededKey = booleanPreferencesKey("manual_modes_seeded")
    private val learnedPicksKey = booleanPreferencesKey("learned_picks")
    private val compileFloorKey = stringPreferencesKey("compile_floor")

    override val compileFloor: Flow<CompileFloor> = store.data.map { CompileFloor.fromSaved(it[compileFloorKey]) }
    override suspend fun setCompileFloor(floor: CompileFloor) { store.edit { it[compileFloorKey] = floor.name } }

    override val manualModes: Flow<Map<String, CompileMode>> = store.data.map { prefs ->
        (prefs[manualModesKey] ?: emptySet()).mapNotNull { entry ->
            val pkg = entry.substringBefore("=")
            val mode = CompileMode.entries.firstOrNull { it.name == entry.substringAfter("=") }
            if (PackageNames.isValid(pkg) && mode != null) pkg to mode else null
        }.toMap()
    }

    override suspend fun setManualMode(pkg: String, mode: CompileMode) {
        store.edit { prefs ->
            val kept = (prefs[manualModesKey] ?: emptySet()).filterNot { it.substringBefore("=") == pkg }
            prefs[manualModesKey] = (kept + "$pkg=${mode.name}").toSet()
        }
    }

    override suspend fun clearManualMode(pkg: String) {
        store.edit { prefs ->
            prefs[manualModesKey] = (prefs[manualModesKey] ?: emptySet())
                .filterNot { it.substringBefore("=") == pkg }.toSet()
        }
    }

    override val learnedPicks: Flow<Boolean> = store.data.map { it[learnedPicksKey] ?: true }

    override suspend fun setLearnedPicks(on: Boolean) { store.edit { it[learnedPicksKey] = on } }

    override val manualModesSeeded: Flow<Boolean> = store.data.map { it[manualModesSeededKey] ?: false }

    override suspend fun seedManualModes(fromLastCompiles: Map<String, CompileMode>) {
        store.edit { prefs ->
            if (prefs[manualModesSeededKey] == true) return@edit
            prefs[manualModesKey] = fromLastCompiles
                .filterValues { it == CompileMode.SPEED_PROFILE }
                .map { (pkg, mode) -> "$pkg=${mode.name}" }.toSet()
            prefs[manualModesSeededKey] = true
        }
    }
}

suspend fun isArmed(store: MaintenanceStore): Boolean = isArmed(store.mode.first(), store.maintained.first())

suspend fun isServiceNeeded(maintenance: MaintenanceStore, tools: ToolsStore, measuring: Boolean = false): Boolean =
    isServiceNeeded(maintenance.mode.first(), maintenance.maintained.first(), tools.cleanupThreshold.first(), measuring)
