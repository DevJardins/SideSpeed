package io.github.devjardins.sidespeed.storage

import io.github.devjardins.sidespeed.apps.AppEntry

/**
 * How much SideSpeed can learn about app sizes on this TV.
 *
 * [FULL]: Android 8+ (API 26) with usage access granted by the person. App, data and cache sizes
 * come from Android's `StorageStatsManager`.
 *
 * [APK_ONLY]: no usage access, or Android 7. Only the APK files' sizes are known; data and cache
 * stay unknown and are shown as "—", never as 0.
 */
enum class SizeTier { FULL, APK_ONLY }

/** The tier for an Android [sdk] level and whether the person granted usage access. */
fun sizeTier(sdk: Int, usageAccess: Boolean): SizeTier =
    if (sdk >= STORAGE_STATS_MIN_SDK && usageAccess) SizeTier.FULL else SizeTier.APK_ONLY

/** `StorageStatsManager` arrived in Android 8.0 (API 26). */
const val STORAGE_STATS_MIN_SDK = 26

/**
 * One app's sizes; null means unknown, never zero.
 *
 * [appBytes] is `StorageStats.getAppBytes()` on [SizeTier.FULL] (APKs, compiled code and native
 * libraries) and the APK files only on [SizeTier.APK_ONLY]. [dataBytes] excludes the cache
 * (Android's data figure includes it, so it is subtracted to avoid counting it twice).
 */
data class AppSize(
    val appBytes: Long?,
    val dataBytes: Long?,
    val cacheBytes: Long?,
) {
    /** The sum of the sizes that are known, or null when none is. */
    val knownTotal: Long? get() = listOfNotNull(appBytes, dataBytes, cacheBytes).takeIf { it.isNotEmpty() }?.sum()
}

/** Reads sizes on the TV. Implementations never fabricate: an unreadable value is null. */
interface AppSizeSource {
    /** Whether usage access is granted right now (re-read on every call). */
    fun usageAccessGranted(): Boolean

    /** True when this TV has a settings page where the person can grant usage access. */
    fun usageAccessPageExists(): Boolean

    /** Sizes for [pkgs] under [tier]; a package that can't be read maps to all-null sizes. */
    fun sizes(pkgs: Collection<String>, tier: SizeTier): Map<String, AppSize>
}

/** Storage screen filters, matching My Apps plus the apps ticked for Auto-optimize. */
enum class StorageFilter { ALL, SIDELOADED, SELECTED }

/** One row of the Storage screen. */
data class StorageRow(val app: AppEntry, val size: AppSize)

/**
 * The rows for [filter], largest known total first; apps with no known size go last,
 * then by label. [ticked] is the set of apps ticked for Auto-optimize.
 */
fun storageRows(
    apps: List<AppEntry>,
    sizes: Map<String, AppSize>,
    filter: StorageFilter,
    ticked: Set<String>,
): List<StorageRow> {
    val unknown = AppSize(null, null, null)
    return apps
        .filter {
            when (filter) {
                StorageFilter.ALL -> true
                StorageFilter.SIDELOADED -> it.isSideloaded
                StorageFilter.SELECTED -> it.packageName in ticked
            }
        }
        .map { StorageRow(it, sizes[it.packageName] ?: unknown) }
        .sortedWith(
            compareBy<StorageRow> { it.size.knownTotal == null }
                .thenByDescending { it.size.knownTotal ?: 0L }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.app.label },
        )
}

/** Data bytes without the cache, clamped at 0; null when either is unknown. */
fun dataWithoutCache(dataBytes: Long?, cacheBytes: Long?): Long? {
    if (dataBytes == null || cacheBytes == null) return null
    return (dataBytes - cacheBytes).coerceAtLeast(0)
}

/** The sum of APK file lengths, or null when any file could not be read (length null). */
fun apkTotal(lengths: List<Long?>): Long? {
    if (lengths.isEmpty() || lengths.any { it == null }) return null
    return lengths.sumOf { it!! }
}
