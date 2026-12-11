package io.github.devjardins.sidespeed.storage

import io.github.devjardins.sidespeed.apps.AppEntry
import kotlinx.coroutines.CancellationException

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

/** Storage screen filters, matching My Apps plus the apps ticked to stay optimized. */
enum class StorageFilter { ALL, SIDELOADED, KEPT }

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
                StorageFilter.KEPT -> it.packageName in ticked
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

/**
 * True when [sourceDir] is on the TV's user storage (`/data/`), so its APK files
 * count toward the APK-only size. Built-in apps that were never updated live under
 * `/system`, `/product` and similar paths; those files are not this storage.
 * A null or blank path does not count.
 */
internal fun countsOnDataStorage(sourceDir: String?): Boolean =
    sourceDir != null && sourceDir.startsWith("/data/")

/**
 * What the Storage screen shows for the app list.
 * [Failed] is a read error. An empty [Loaded] is a real empty list, never a stand-in for a failure.
 */
sealed interface StorageLoad {
    data object Loading : StorageLoad
    data class Loaded(val apps: List<AppEntry>, val sizes: Map<String, AppSize>) : StorageLoad
    data object Failed : StorageLoad
}

/**
 * The list state a finished load may publish.
 * A stale [generation] (older than [latest]) publishes nothing, so a slow read
 * cannot overwrite a newer one. A failure is [StorageLoad.Failed], never an empty [StorageLoad.Loaded].
 */
fun storageLoadOutcome(
    generation: Int,
    latest: Int,
    failed: Boolean,
    apps: List<AppEntry> = emptyList(),
    sizes: Map<String, AppSize> = emptyMap(),
): StorageLoad? {
    if (generation != latest) return null
    if (failed) return StorageLoad.Failed
    return StorageLoad.Loaded(apps, sizes)
}

/**
 * The lifecycle observer delivers the current ON_RESUME as soon as it is added.
 * That delivery is the open, which already loads. A later resume (back from
 * the usage access page) loads again.
 */
class StorageResumeLoads {
    private var opened = false

    /** True when this resume should read sizes again. */
    fun onResume(): Boolean {
        if (!opened) {
            opened = true
            return false
        }
        return true
    }
}

/**
 * What a Clean up now call did. [Busy] is a null return (the lock is held).
 * [Failed] is any other error. [Finished] is a record, including a skip reason.
 */
sealed interface CleanCall<out T> {
    data object Busy : CleanCall<Nothing>
    data object Failed : CleanCall<Nothing>
    data class Finished<T>(val value: T) : CleanCall<T>
}

/** A null record from `tryCleanNow` means another cleanup holds the lock. */
fun <T> cleanCallResult(value: T?): CleanCall<T> =
    if (value == null) CleanCall.Busy else CleanCall.Finished(value)

/**
 * Maps a thrown cleanup error. [CancellationException] propagates so leaving
 * a coroutine is not reported as a failed cleanup.
 */
fun <T> cleanCallFailure(error: Throwable): CleanCall<T> {
    if (error is CancellationException) throw error
    return CleanCall.Failed
}
