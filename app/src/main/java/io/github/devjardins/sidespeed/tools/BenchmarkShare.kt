package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.remote.RemoteWire
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.roundToLong

private const val MIN_API = 21
private const val MAX_API = 99
internal const val MAX_TIME_MS = 600_000L
private const val MAX_COMPILE_MS = 1_800_000L
private const val MAX_MODEL_CHARS = 120
private const val MAX_SOC_CHARS = 80
private const val MIN_RUNS = 3
private const val MAX_RUNS = 20
private const val MAX_WARMUPS = 10
private const val MIN_METHOD_V = 1
private const val MAX_METHOD_V = 100
private const val MAX_THERMAL_STATUS = 6
private const val MIN_RAM_GB = 1
private const val MAX_RAM_GB = 64
private val APP_VERSION_RE = Regex("^[0-9A-Za-z.+-]{1,20}$")

/** ART compiler filters accepted by the benchmarks API; single-sourced in [RemoteWire]. */
val KNOWN_COMPILER_FILTERS: Set<String> = RemoteWire.KNOWN_COMPILER_FILTERS

/** One launch result ready to share: the exact fields the confirm view shows and the POST sends. */
data class BenchmarkSubmission(
    val removalId: String,
    val tvModel: String,
    val api: Int,
    val pkg: String,
    val versionCode: Long,
    val mode: CompileMode,
    val beforeFilter: String,
    val afterFilter: String,
    val beforeMs: Long,
    val afterMs: Long,
    val appVersion: String,
    val methodV: Int? = null,
    val warmups: Int? = null,
    val beforeRunsMs: List<Long>? = null,
    val afterRunsMs: List<Long>? = null,
    val compileMs: Long? = null,
    val thermalStatus: Int? = null,
    val lowMemory: Boolean? = null,
    val socModel: String? = null,
    val ramGb: Int? = null,
) {
    val isV3: Boolean
        get() = methodV != null && warmups != null && beforeRunsMs != null && afterRunsMs != null
}

/** Every field the confirm view shows, in display order; [BenchmarkShareTest.everySentKey_isShown] pins the set to the sent JSON. */
enum class BenchmarkField(val jsonKey: String, val v3Only: Boolean = false) {
    TV_MODEL("tv_model"),
    ANDROID("api"),
    SOC_MODEL("soc_model", v3Only = true),
    RAM_GB("ram_gb", v3Only = true),
    APP("package"),
    APP_VERSION("version_code"),
    MODE("mode"),
    BEFORE_FILTER("before_filter"),
    AFTER_FILTER("after_filter"),
    BEFORE("before_ms"),
    AFTER("after_ms"),
    BEFORE_RUNS("before_runs_ms", v3Only = true),
    AFTER_RUNS("after_runs_ms", v3Only = true),
    WARMUPS("warmups", v3Only = true),
    COMPILE_TIME("compile_ms", v3Only = true),
    THERMAL("thermal_status", v3Only = true),
    LOW_MEMORY("low_memory", v3Only = true),
    METHOD_VERSION("method_v", v3Only = true),
    SIDESPEED_VERSION("app_version"),
    REMOVAL_ID("removal_id"),
}

fun BenchmarkSubmission.shownFields(): List<BenchmarkField> =
    if (isV3) BenchmarkField.entries.toList() else BenchmarkField.entries.filter { !it.v3Only }

/** Control characters become spaces, then trim, then cap: the stored value matches the sent one. */
fun cleanTvModel(raw: String): String =
    raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(MAX_MODEL_CHARS).trim()

/** Same control-character cleanup as [cleanTvModel], capped at 80 chars for `soc_model`. */
fun cleanSocModel(raw: String): String =
    raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(MAX_SOC_CHARS).trim()

private fun medianLong(runs: List<Long>): Long {
    val sorted = runs.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) {
        sorted[mid]
    } else {
        ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToLong()
    }
}

/**
 * Builds the submission for [result], or null when it must not be shared: no
 * complete measurement yet, missing/invalid/unchanged compile states, out-of-range
 * times, a stale version, a bad package or model, an API level outside 21..99,
 * or an unexpected SideSpeed version. Emits v3 when per-run arrays and protocol
 * metadata are present and consistent, or v2 for legacy stored results.
 */
fun benchmarkSubmission(
    result: LaunchResult,
    installedVersionCode: Long,
    tvModel: String,
    api: Int,
    appVersion: String,
    removalId: String,
    socModel: String? = null,
    ramGb: Int? = null,
): BenchmarkSubmission? {
    val mode = result.benchmarkMode ?: return null
    val beforeFilter = result.beforeFilter?.takeIf { it in KNOWN_COMPILER_FILTERS } ?: return null
    val afterFilter = result.afterFilter?.takeIf { it in KNOWN_COMPILER_FILTERS } ?: return null
    if (beforeFilter == afterFilter || afterFilter != mode.arg) return null
    val before = result.beforeMs ?: return null
    if (before !in 1..MAX_TIME_MS || result.afterMs !in 1..MAX_TIME_MS) return null
    if (result.versionCode < 1 || installedVersionCode != result.versionCode) return null
    val pkg = PackageName.parse(result.pkg) ?: return null
    val model = cleanTvModel(tvModel).takeIf { it.isNotEmpty() } ?: return null
    if (api !in MIN_API..MAX_API) return null
    if (!APP_VERSION_RE.matches(appVersion)) return null

    val beforeRuns = result.beforeRunsMs.takeIf {
        it.size in MIN_RUNS..MAX_RUNS && it.all { ms -> ms in 1..MAX_TIME_MS } &&
            abs(before - medianLong(it)) <= 1L
    }
    val afterRuns = result.afterRunsMs.takeIf {
        it.size in MIN_RUNS..MAX_RUNS && it.all { ms -> ms in 1..MAX_TIME_MS } &&
            abs(result.afterMs - medianLong(it)) <= 1L
    }
    val methodV = result.methodV?.takeIf { it in MIN_METHOD_V..MAX_METHOD_V }
    val warmups = result.warmups?.takeIf { it in 0..MAX_WARMUPS }
    val v3Ready = beforeRuns != null && afterRuns != null && methodV != null && warmups != null

    return BenchmarkSubmission(
        removalId = removalId,
        tvModel = model,
        api = api,
        pkg = pkg.value,
        versionCode = result.versionCode,
        mode = mode,
        beforeFilter = beforeFilter,
        afterFilter = afterFilter,
        beforeMs = before,
        afterMs = result.afterMs,
        appVersion = appVersion,
        methodV = if (v3Ready) methodV else null,
        warmups = if (v3Ready) warmups else null,
        beforeRunsMs = if (v3Ready) beforeRuns else null,
        afterRunsMs = if (v3Ready) afterRuns else null,
        compileMs = if (v3Ready) result.compileMs?.takeIf { it in 1..MAX_COMPILE_MS } else null,
        thermalStatus = if (v3Ready) result.thermalStatus?.takeIf { it in 0..MAX_THERMAL_STATUS } else null,
        lowMemory = if (v3Ready) result.lowMemory else null,
        socModel = if (v3Ready) socModel?.let(::cleanSocModel)?.takeIf { it.isNotEmpty() } else null,
        ramGb = if (v3Ready) ramGb?.takeIf { it in MIN_RAM_GB..MAX_RAM_GB } else null,
    )
}

/** Exactly the POST contract keys, nothing else. */
fun BenchmarkSubmission.toJson(): String {
    val obj = JSONObject()
        .put("v", if (isV3) 3 else 2)
        .put("removal_id", removalId)
        .put("tv_model", tvModel)
        .put("api", api)
        .put("package", pkg)
        .put("version_code", versionCode)
        .put("mode", mode.arg)
        .put("before_filter", beforeFilter)
        .put("after_filter", afterFilter)
        .put("before_ms", beforeMs)
        .put("after_ms", afterMs)
        .put("app_version", appVersion)
    if (isV3) {
        obj.put("method_v", methodV)
            .put("warmups", warmups)
            .put("before_runs_ms", JSONArray(beforeRunsMs))
            .put("after_runs_ms", JSONArray(afterRunsMs))
            .put("compile_ms", compileMs ?: JSONObject.NULL)
            .put("thermal_status", thermalStatus ?: JSONObject.NULL)
            .put("low_memory", lowMemory ?: JSONObject.NULL)
            .put("soc_model", socModel ?: JSONObject.NULL)
            .put("ram_gb", ramGb ?: JSONObject.NULL)
    }
    return obj.toString()
}

/** 128 random bits as 32 lowercase hex chars. */
fun newRemovalId(random: SecureRandom = SecureRandom()): String {
    val bytes = ByteArray(16)
    random.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
