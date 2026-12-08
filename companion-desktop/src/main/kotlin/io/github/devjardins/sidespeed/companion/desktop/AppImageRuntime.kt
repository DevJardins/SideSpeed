package io.github.devjardins.sidespeed.companion.desktop

import java.nio.file.Path

/**
 * Detects whether the process is currently running from its own Linux AppImage bundle.
 * Requires `jpackage.app-path` to reside strictly inside `APPDIR` so inherited `APPIMAGE`
 * / `APPDIR` variables from an AppImage terminal or IDE never hijack non-AppImage runs.
 */
object AppImageRuntime {
    fun currentAppImagePath(
        osName: String = System.getProperty("os.name").orEmpty(),
        jpackageAppPath: String? = System.getProperty("jpackage.app-path"),
        appDir: String? = System.getenv("APPDIR"),
        appImage: String? = System.getenv("APPIMAGE"),
    ): String? {
        val os = osName.lowercase()
        if (!os.contains("linux") && !os.contains("nix") && !os.contains("nux")) return null

        val rawLauncher = jpackageAppPath?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rawDir = appDir?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rawImage = appImage?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        return runCatching {
            val launcherPath = Path.of(rawLauncher).normalize()
            val dirPath = Path.of(rawDir).normalize()
            val imagePath = Path.of(rawImage).normalize()
            if (!launcherPath.isAbsolute || !dirPath.isAbsolute || !imagePath.isAbsolute) return null
            if (dirPath.nameCount == 0 || launcherPath == dirPath) return null
            if (!launcherPath.startsWith(dirPath)) return null
            imagePath.toString()
        }.getOrNull()
    }

    fun isRunningAsAppImage(
        osName: String = System.getProperty("os.name").orEmpty(),
        jpackageAppPath: String? = System.getProperty("jpackage.app-path"),
        appDir: String? = System.getenv("APPDIR"),
        appImage: String? = System.getenv("APPIMAGE"),
    ): Boolean = currentAppImagePath(osName, jpackageAppPath, appDir, appImage) != null
}
