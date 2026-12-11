package io.github.devjardins.sidespeed.apps

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import io.github.devjardins.sidespeed.compile.ActivityClassName

/** Installed version identity used to match a stored launch-time result. */
data class PkgVersion(val versionCode: Long, val lastUpdateTime: Long)

/**
 * One installed package as read from PackageManager, launchable or not.
 * [versionName], [versionCode] and [lastUpdateTime] stay at the [AppEntry] defaults
 * (null, 0, 0) when the package info read fails. No [AppEntry] field exists only
 * for apps that have a launcher activity.
 */
internal data class InstalledPackageFacts(
    val packageName: String,
    val label: String,
    val installer: String?,
    val lastUpdateTime: Long,
    val isSystem: Boolean,
    val versionName: String? = null,
    val versionCode: Long = 0L,
)

/**
 * One [AppEntry] per package, first facts win. A blank label becomes the package name,
 * the same fallback [InstalledApps.list] uses.
 */
internal fun entriesForInstalled(packages: List<InstalledPackageFacts>): List<AppEntry> =
    packages
        .distinctBy { it.packageName }
        .map { facts ->
            AppEntry(
                facts.packageName,
                facts.label.takeIf { it.isNotBlank() } ?: facts.packageName,
                facts.installer,
                facts.lastUpdateTime,
                isSystem = facts.isSystem,
                versionName = facts.versionName,
                versionCode = facts.versionCode,
            )
        }

/** True for a preinstalled app, including one that was later updated onto `/data`. */
internal fun isInstalledSystem(flags: Int): Boolean =
    (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

class InstalledApps(context: Context) : AppSource {
    private val ownPackage = context.packageName
    private val pm: PackageManager = context.packageManager

    /** Launchable apps (LEANBACK_LAUNCHER or LAUNCHER), de-duplicated by package, excluding SideSpeed itself. */
    override fun list(): List<AppEntry> =
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { queryLaunchable(it) }
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != ownPackage }
            .mapNotNull { ri ->
                val pkg = ri.activityInfo.packageName
                packageInfo(pkg)?.let { entry(pkg, ri.loadLabel(pm).toString(), it) }
            }

    /**
     * Every installed package, including ones with no launcher entry, for the Storage screen.
     * SideSpeed itself is included: this is a size list, not My Apps.
     * The label comes from [ApplicationInfo.loadLabel]. System and sideload flags use the
     * same rules as [list]. Version name, version code and last-update time come from
     * [PackageInfo] the same way; when that read fails they stay at the [AppEntry] defaults.
     */
    @SuppressLint("QueryPermissionsNeeded")
    fun listAll(): List<AppEntry> {
        val installed = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
        val facts = installed.map { info ->
            val pkg = info.packageName
            val pi = packageInfo(pkg)
            InstalledPackageFacts(
                packageName = pkg,
                label = info.loadLabel(pm).toString(),
                installer = installerOf(pkg),
                lastUpdateTime = pi?.lastUpdateTime ?: 0L,
                isSystem = isInstalledSystem(info.flags),
                versionName = pi?.versionName,
                versionCode = pi?.let { versionCodeOf(it) } ?: 0L,
            )
        }
        return entriesForInstalled(facts)
    }

    /**
     * Any installed package, launchable or not, so manual entry can accept packages
     * without a launcher activity. The label falls back to the package name.
     * Null if the package is not installed.
     */
    override fun find(pkg: String): AppEntry? {
        val info = packageInfo(pkg) ?: return null
        val label = info.applicationInfo?.loadLabel(pm)?.toString()
        return entry(pkg, label, info)
    }

    private fun entry(pkg: String, label: String?, info: PackageInfo) =
        AppEntry(
            pkg,
            label?.takeIf { it.isNotBlank() } ?: pkg,
            installerOf(pkg),
            info.lastUpdateTime,
            isSystem = isSystem(info),
            versionName = info.versionName,
            versionCode = if (Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            },
            isDebuggable = ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
        )

    private fun isSystem(info: PackageInfo): Boolean {
        val flags = info.applicationInfo?.flags ?: return false
        return isInstalledSystem(flags)
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun queryLaunchable(category: String): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        return query(intent)
    }

    private fun query(intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

    /** Installed version identity for launch-result matching, or null when the package is gone. */
    fun versionOf(pkg: String): PkgVersion? {
        val info = packageInfo(pkg) ?: return null
        val versionCode = if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return PkgVersion(versionCode, info.lastUpdateTime)
    }

    /**
     * Fully-qualified launch activity class for [pkg], leanback first then
     * normal launcher, or null when SideSpeed cannot open the app. Short names
     * (`".Main"`, `"Main"`) are resolved against the package; anything that is
     * not a valid binary class name ([ActivityClassName], including nested
     * `Outer$Inner` activities) is rejected so the helper allowlist holds.
     */
    fun launchActivity(pkg: String): String? {
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(pkg)
            val matches = try {
                query(intent)
            } catch (_: Exception) {
                continue
            }
            val name = matches.firstOrNull { it.activityInfo?.packageName == pkg }?.activityInfo?.name
                ?: continue
            val qualified = when {
                name.startsWith(".") -> pkg + name
                "." !in name -> "$pkg.$name"
                else -> name
            }
            ActivityClassName.parse(qualified)?.let { return it.value }
        }
        return null
    }

    private fun packageInfo(pkg: String): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun installerOf(pkg: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) {
            pm.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(pkg)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
