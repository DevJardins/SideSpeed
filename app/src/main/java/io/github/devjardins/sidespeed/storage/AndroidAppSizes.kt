package io.github.devjardins.sidespeed.storage

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Reads app sizes with no helper involvement.
 *
 * Usage access is granted only by the person, in the TV's own settings page
 * ([usageAccessIntent]); SideSpeed never grants it to itself (no `appops set`, no helper form).
 * Must verify on device: whether Fire OS exposes the usage access page at all.
 */
class AndroidAppSizes(private val context: Context) : AppSizeSource {
    private val pm: PackageManager = context.packageManager

    override fun usageAccessGranted(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
        }.getOrNull() ?: return false
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    override fun usageAccessPageExists(): Boolean = try {
        // startActivity only matches CATEGORY_DEFAULT, so the check must too.
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            pm.resolveActivity(
                usageAccessIntent(),
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(usageAccessIntent(), PackageManager.MATCH_DEFAULT_ONLY)
        }
        resolved != null
    } catch (_: Exception) {
        false
    }

    override fun sizes(pkgs: Collection<String>, tier: SizeTier): Map<String, AppSize> =
        pkgs.associateWith { pkg ->
            val info = appInfo(pkg)
            when {
                info == null -> AppSize(null, null, null)
                tier == SizeTier.FULL && Build.VERSION.SDK_INT >= STORAGE_STATS_MIN_SDK ->
                    statsSize(info) ?: AppSize(apkSize(info), null, null)
                else -> AppSize(apkSize(info), null, null)
            }
        }

    @RequiresApi(26)
    private fun statsSize(info: ApplicationInfo): AppSize? = runCatching {
        val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val stats = ssm.queryStatsForPackage(info.storageUuid, info.packageName, Process.myUserHandle())
        AppSize(
            appBytes = stats.appBytes,
            dataBytes = dataWithoutCache(stats.dataBytes, stats.cacheBytes),
            cacheBytes = stats.cacheBytes,
        )
    }.getOrNull()

    /**
     * The base and split APK files' lengths, or null when any of them can't be read.
     * Built-in apps that were never updated keep their files off `/data/`; those
     * sizes are unknown here, so the row shows "—".
     */
    private fun apkSize(info: ApplicationInfo): Long? {
        if (!countsOnDataStorage(info.sourceDir)) return null
        val paths = listOfNotNull(info.sourceDir) + (info.splitSourceDirs?.toList() ?: emptyList())
        return apkTotal(paths.map { path -> File(path).takeIf { it.isFile && it.canRead() }?.length() })
    }

    @SuppressLint("QueryPermissionsNeeded")
    private fun appInfo(pkg: String): ApplicationInfo? = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    companion object {
        /** The TV's own usage access settings page; the person grants access there. */
        fun usageAccessIntent(): Intent =
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
