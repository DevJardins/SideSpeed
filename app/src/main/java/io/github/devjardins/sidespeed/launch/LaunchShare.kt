package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.tools.cleanTvModel
import kotlin.math.roundToInt

/** One aggregated launch-time row, exactly the fields the server stores. */
data class LaunchRow(
    val removalId: String,
    val tvModel: String,
    val api: Int,
    val pkg: String,
    val versionCode: Long,
    val filter: String,
    val coldCount: Int,
    val medianMs: Int,
    val q1Ms: Int,
    val q3Ms: Int,
    val appVersion: String,
)

private const val MIN_SHARE_MS = 50
private const val MAX_SHARE_MS = 60_000
private const val MAX_ROWS = 200

/**
 * Groups [samples] by (package, versionCode, filter) into server rows.
 * Only groups with at least 3 samples are kept; quartiles come from
 * [BenchStats.quantile]. Groups whose quartile values fall outside
 * 50..60000 are dropped so one bad group never refuses the whole batch.
 * Ordered by newest sample first, at most 200 rows.
 */
fun launchRows(
    samples: List<LaunchSample>,
    tvModel: String,
    api: Int,
    appVersion: String,
    removalId: String,
): List<LaunchRow> {
    val model = cleanTvModel(tvModel)
    if (model.isEmpty()) return emptyList()
    return samples.groupBy { Triple(it.pkg, it.versionCode, it.filter) }
        .values
        .filter { it.size >= 3 }
        .mapNotNull { group ->
            val sorted = group.map { it.ms.toLong() }.sorted()
            val median = BenchStats.quantile(sorted, 0.5).roundToInt()
            val q1 = BenchStats.quantile(sorted, 0.25).roundToInt()
            val q3 = BenchStats.quantile(sorted, 0.75).roundToInt()
            if (median !in MIN_SHARE_MS..MAX_SHARE_MS ||
                q1 !in MIN_SHARE_MS..MAX_SHARE_MS ||
                q3 !in MIN_SHARE_MS..MAX_SHARE_MS
            ) {
                return@mapNotNull null
            }
            val newest = group.maxOf { it.epochMs }
            val first = group[0]
            newest to LaunchRow(
                removalId = removalId,
                tvModel = model,
                api = api,
                pkg = first.pkg,
                versionCode = first.versionCode,
                filter = first.filter,
                coldCount = group.size,
                medianMs = median,
                q1Ms = q1,
                q3Ms = q3,
                appVersion = appVersion,
            )
        }
        .sortedByDescending { (newest, _) -> newest }
        .take(MAX_ROWS)
        .map { (_, row) -> row }
}
