package io.github.devjardins.sidespeed.history

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.compile.CompileEvent
import io.github.devjardins.sidespeed.compile.CompileOutcome
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.status.CompileState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What SideSpeed did to an app. */
enum class OpKind { COMPILE, RESET }

/**
 * How it ended. [UNCERTAIN] means SideSpeed lost track mid-run (the helper or ADB link dropped,
 * an error, a reboot): Android may or may not have finished. It is never replayed from History;
 * the person reads the state again with Refresh.
 * [NOT_APPLIED] means the compile reported success, but Android's records are a known state other
 * than the one that mode should leave. An unknown after-state stays [OK].
 */
enum class OpResult { OK, FAILED, UNCERTAIN, NOT_APPLIED }

/**
 * One operation, kept only on the TV. States are re-read from Android's records before and
 * after; null means the read failed. Free space is `/data` free bytes before and after: a net
 * reading that also moves with other apps' caches, logs and so on, so [freeDelta] is approximate
 * and never the exact size of compiled code.
 */
data class OpRecord(
    val pkg: String,
    val atMs: Long,
    val kind: OpKind,
    /** Compile filter argument (`speed`, `speed-profile`); null for a reset. */
    val mode: String?,
    val result: OpResult,
    val elapsedMs: Long,
    val before: CompileState?,
    val after: CompileState?,
    val freeBefore: Long?,
    val freeAfter: Long?,
) {
    /** Free-space change in bytes (negative: less free space), or null when either reading is missing. */
    val freeDelta: Long? get() = if (freeBefore != null && freeAfter != null) freeAfter - freeBefore else null
}

/** The outcome of a finished compile or reset: success, a clean failure, or lost track. */
fun opResult(finished: CompileEvent.Finished?): OpResult = when {
    finished == null -> OpResult.UNCERTAIN
    finished.success -> OpResult.OK
    finished.outcome is CompileOutcome.ConnectionLost || finished.outcome is CompileOutcome.Error -> OpResult.UNCERTAIN
    else -> OpResult.FAILED
}

/**
 * [opResult], then [OpResult.NOT_APPLIED] when a compile succeeded but the re-read state is known
 * and is not the state [mode] should leave (`speed` → full, `speed-profile` → profile-guided).
 * A missing or [CompileState.UNKNOWN] after-state stays [OpResult.OK]. Other modes and resets
 * stay on [opResult].
 */
fun recordedResult(
    kind: OpKind,
    mode: String?,
    finished: CompileEvent.Finished?,
    after: CompileState?,
): OpResult {
    val base = opResult(finished)
    if (base != OpResult.OK || kind != OpKind.COMPILE) return base
    val expected = when (mode) {
        "speed" -> CompileState.FULL
        "speed-profile" -> CompileState.PROFILE_GUIDED
        else -> return base
    }
    if (after == null || after == CompileState.UNKNOWN) return OpResult.OK
    return if (after == expected) OpResult.OK else OpResult.NOT_APPLIED
}

/** How close a History compile's time must be to the stored last-compile time to show its cost. */
const val COMPILE_COST_WINDOW_MS = 120_000L

/**
 * The free-space change to show on a My Apps row, or null. The newest record for [pkg] must be
 * an OK compile in [lastMode] whose time is within [COMPILE_COST_WINDOW_MS] of [lastAtMs].
 * A newer reset, a not-applied compile, a different mode, or a time further away hides the cost.
 */
fun costFor(records: List<OpRecord>, pkg: String, lastAtMs: Long, lastMode: String): Long? {
    val newest = records.filter { it.pkg == pkg }.maxByOrNull { it.atMs } ?: return null
    if (newest.kind != OpKind.COMPILE || newest.result != OpResult.OK) return null
    if (newest.mode != lastMode) return null
    if (kotlin.math.abs(newest.atMs - lastAtMs) > COMPILE_COST_WINDOW_MS) return null
    return newest.freeDelta
}

const val OP_HISTORY_PER_APP = 10
const val OP_HISTORY_TOTAL = 300
private const val ALLOWED_MODES = "speed speed-profile verify"

/** Newest first; keeps at most [perApp] records per app and [total] overall. */
fun appendOp(
    history: List<OpRecord>,
    record: OpRecord,
    perApp: Int = OP_HISTORY_PER_APP,
    total: Int = OP_HISTORY_TOTAL,
): List<OpRecord> {
    val counts = HashMap<String, Int>()
    return (listOf(record) + history)
        .filter { r -> (counts.merge(r.pkg, 1, Int::plus) ?: 0) <= perApp }
        .take(total)
}

/** The most recent successful compile per app, for the My Apps row. */
fun lastCompiles(history: List<OpRecord>): Map<String, OpRecord> =
    history.filter { it.kind == OpKind.COMPILE && it.result == OpResult.OK }
        .groupBy { it.pkg }
        .mapValues { (_, rs) -> rs.maxBy { it.atMs } }

private fun Long?.enc() = this?.toString() ?: ""
private fun CompileState?.enc() = this?.name ?: ""

/** One line per record, `|`-separated. Every field is a number, an enum name or a package name. */
fun encodeOps(list: List<OpRecord>): String = list.joinToString("\n") {
    listOf(
        "1", it.pkg, it.atMs, it.kind.name, it.mode.orEmpty(), it.result.name, it.elapsedMs,
        it.before.enc(), it.after.enc(), it.freeBefore.enc(), it.freeAfter.enc(),
    ).joinToString("|")
}

/** Malformed or unknown lines are skipped. */
fun decodeOps(raw: String): List<OpRecord> = raw.lineSequence().mapNotNull { line ->
    val f = line.split("|")
    if (f.size != 11 || f[0] != "1") return@mapNotNull null
    val pkg = f[1].takeIf(PackageNames::isValid) ?: return@mapNotNull null
    val at = f[2].toLongOrNull() ?: return@mapNotNull null
    val kind = OpKind.entries.firstOrNull { it.name == f[3] } ?: return@mapNotNull null
    val mode = f[4].ifEmpty { null }?.also { if (it !in ALLOWED_MODES.split(' ')) return@mapNotNull null }
    val result = OpResult.entries.firstOrNull { it.name == f[5] } ?: return@mapNotNull null
    val elapsed = f[6].toLongOrNull() ?: return@mapNotNull null
    fun state(s: String) = CompileState.entries.firstOrNull { it.name == s }
    OpRecord(pkg, at, kind, mode, result, elapsed, state(f[7]), state(f[8]), f[9].toLongOrNull(), f[10].toLongOrNull())
}.toList()

/** The per-app operation log. Local only: no upload, no background polling. */
interface OpHistoryStore {
    val records: Flow<List<OpRecord>>
    suspend fun add(record: OpRecord)

    /** Clears one app's records, or every record when [pkg] is null. */
    suspend fun clear(pkg: String? = null)
}

private val Context.opHistoryDataStore: DataStore<Preferences> by preferencesDataStore(name = "op_history")

class DataStoreOpHistory(private val store: DataStore<Preferences>) : OpHistoryStore {
    constructor(context: Context) : this(context.applicationContext.opHistoryDataStore)

    private val key = stringPreferencesKey("ops")

    override val records: Flow<List<OpRecord>> = store.data.map { decodeOps(it[key] ?: "") }

    override suspend fun add(record: OpRecord) {
        store.edit { it[key] = encodeOps(appendOp(decodeOps(it[key] ?: ""), record)) }
    }

    override suspend fun clear(pkg: String?) {
        store.edit { prefs ->
            prefs[key] = if (pkg == null) "" else encodeOps(decodeOps(prefs[key] ?: "").filter { it.pkg != pkg })
        }
    }
}
