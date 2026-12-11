package io.github.devjardins.sidespeed.sources

import android.content.SharedPreferences
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import org.json.JSONObject

private const val NOTICES_KEY = "notified"
private const val AUTO_FAILED_KEY = "auto_failed"
private const val AUTO_INSTALL_TIMES_KEY = "auto_install_times"
internal const val MAX_AUTO_INSTALLS_PER_DAY = 3

/**
 * Which update version was last notified per package, so each version notifies once.
 * Stored as one JSON object string under [NOTICES_KEY] in the `source_notices` file.
 * A corrupt body reads as an empty map, and the next record rewrites it cleanly.
 *
 * A second map under [AUTO_FAILED_KEY] tracks the last version an unattended install
 * failed for, so a failed version is not retried while a newer one still is.
 */
class SourceNotices(private val prefs: SharedPreferences) {
    @Synchronized
    internal fun hasAutoInstallSlot(now: Long): Boolean =
        recentAutoInstalls(now).size < MAX_AUTO_INSTALLS_PER_DAY

    /** Persists a slot before handing off, since the install can finish after the process stops. */
    @Synchronized
    internal fun reserveAutoInstall(now: Long): Boolean {
        val recent = recentAutoInstalls(now)
        if (recent.size >= MAX_AUTO_INSTALLS_PER_DAY) return false
        return prefs.edit().putString(AUTO_INSTALL_TIMES_KEY, (recent + now).joinToString(",")).commit()
    }

    private fun recentAutoInstalls(now: Long): List<Long> =
        prefs.getString(AUTO_INSTALL_TIMES_KEY, null).orEmpty().split(',')
            .mapNotNull { it.toLongOrNull() }
            .filter { it > now - SOURCE_CHECK_INTERVAL_MS }

    /** The last notified version per package; empty when nothing was recorded yet. */
    fun notified(): Map<String, String> = decode(prefs.getString(NOTICES_KEY, null))

    @Synchronized
    fun record(pkg: String, versionName: String) {
        val next = notified() + (pkg to versionName)
        prefs.edit().putString(NOTICES_KEY, JSONObject(next).toString()).apply()
    }

    /** The last auto-update version that failed per package; empty when nothing failed yet. */
    fun autoFailed(): Map<String, String> = decode(prefs.getString(AUTO_FAILED_KEY, null))

    @Synchronized
    fun recordAutoFailed(pkg: String, versionName: String) {
        val next = autoFailed() + (pkg to versionName)
        prefs.edit().putString(AUTO_FAILED_KEY, JSONObject(next).toString()).apply()
    }

    /** Drops packages no longer followed, keeping the store bounded. */
    @Synchronized
    fun prune(keep: Set<String>) {
        val pruned = notified().filterKeys { it in keep }
            .toList().sortedBy { it.first }.take(MAX_SOURCES).toMap()
        prefs.edit().putString(NOTICES_KEY, JSONObject(pruned).toString()).apply()
        val prunedFailed = autoFailed().filterKeys { it in keep }
            .toList().sortedBy { it.first }.take(MAX_SOURCES).toMap()
        prefs.edit().putString(AUTO_FAILED_KEY, JSONObject(prunedFailed).toString()).apply()
    }

    private fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return emptyMap()
        }
        val out = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = if (obj.isNull(key)) null else obj.opt(key)
            if (value is String) out[key] = value
        }
        return out
    }
}

/**
 * Badge-worthy updates whose version differs from the last one notified for that package,
 * oldest package first. SideSpeed's own packages never appear.
 */
fun updatesToNotify(updates: Map<String, SourceUpdate>, notified: Map<String, String>): List<SourceUpdate> =
    updates.values
        .filter {
            it.badgeWorthy && it.packageName !in SideSpeedPackages.ALL &&
                notified[it.packageName] != it.versionName
        }
        .sortedBy { it.packageName }
