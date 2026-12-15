package io.github.devjardins.sidespeed.apps

import io.github.devjardins.sidespeed.helper.PackageNames

val STORE_INSTALLERS = PackageNames.STORE_INSTALLERS

data class AppEntry(
    val packageName: String,
    val label: String,
    val installer: String?,
    val lastUpdateTime: Long,
    /** Preinstalled (FLAG_SYSTEM or FLAG_UPDATED_SYSTEM_APP); such apps often report a null installer. */
    val isSystem: Boolean = false,
    /** From the PackageManager; null/0 when unknown. The version name powers the update-badge comparison. */
    val versionName: String? = null,
    val versionCode: Long = 0L,
    /** FLAG_DEBUGGABLE: Android 12+ may keep such builds at verify whatever is asked. */
    val isDebuggable: Boolean = false,
) {
    /**
     * True for non-system apps not installed by a known store; an unknown (null) installer counts as sideloaded.
     * System apps never count, since preinstalled Amazon/OEM apps have a null installer too.
     */
    val isSideloaded: Boolean get() = !isSystem && installer !in STORE_INSTALLERS
}

/** Sideloaded apps first, then by label (case-insensitive). */
fun sortForPicker(apps: List<AppEntry>): List<AppEntry> =
    apps.sortedWith(
        compareBy<AppEntry> { !it.isSideloaded }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
    )

/** Where the picker gets its apps; lets view models be tested without a PackageManager. */
interface AppSource {
    fun list(): List<AppEntry>
    fun find(pkg: String): AppEntry?
}
