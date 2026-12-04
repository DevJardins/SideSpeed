package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.compile.PackageName
import org.json.JSONObject
import java.security.SecureRandom

private const val MIN_API = 21
private const val MAX_API = 99
internal const val MAX_TIME_MS = 600_000L
private const val MAX_MODEL_CHARS = 120
private val APP_VERSION_RE = Regex("^[0-9A-Za-z.+-]{1,20}$")

/** ART compiler filters accepted by the benchmarks API (excludes `unknown` and `error`). */
val KNOWN_COMPILER_FILTERS: Set<String> = setOf(
    "speed",
    "speed-profile",
    "verify",
    "quicken",
    "run-from-apk",
    "run-from-apk-fallback",
    "run-from-vdex-fallback",
    "extract",
    "assume-verified",
    "everything",
    "everything-profile",
    "space-profile",
    "space",
)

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
)

/** Every field the confirm view shows, in display order; [BenchmarkShareTest.everySentKey_isShown] pins the set to the sent JSON. */
enum class BenchmarkField(val jsonKey: String) {
    TV_MODEL("tv_model"),
    ANDROID("api"),
    APP("package"),
    APP_VERSION("version_code"),
    MODE("mode"),
    BEFORE_FILTER("before_filter"),
    AFTER_FILTER("after_filter"),
    BEFORE("before_ms"),
    AFTER("after_ms"),
    SIDESPEED_VERSION("app_version"),
    REMOVAL_ID("removal_id"),
}

fun BenchmarkSubmission.shownFields(): List<BenchmarkField> = BenchmarkField.entries.toList()

/** Control characters become spaces, then trim, then cap: the stored value matches the sent one. */
fun cleanTvModel(raw: String): String =
    raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(MAX_MODEL_CHARS).trim()

/**
 * Builds the submission for [result], or null when it must not be shared: no
 * complete measurement yet, missing/invalid/unchanged compile states, out-of-range
 * times, a stale version, a bad package or model, an API level outside 21..99,
 * or an unexpected SideSpeed version.
 */
fun benchmarkSubmission(
    result: LaunchResult,
    installedVersionCode: Long,
    tvModel: String,
    api: Int,
    appVersion: String,
    removalId: String,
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
    )
}

/** Exactly the POST contract keys, nothing else. */
fun BenchmarkSubmission.toJson(): String = JSONObject()
    .put("v", 2)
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
    .toString()

/** 128 random bits as 32 lowercase hex chars. */
fun newRemovalId(random: SecureRandom = SecureRandom()): String {
    val bytes = ByteArray(16)
    random.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
