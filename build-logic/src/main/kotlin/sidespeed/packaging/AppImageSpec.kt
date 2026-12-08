package sidespeed.packaging

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * Stages a jpackage Linux `app-image` distributable into an AppDir and builds the fixed-argv
 * `appimagetool` command. Keeps shell injection, relative symlinks, and AppDir permissions safe.
 */
object AppImageSpec {
    const val PACKAGE_ID = "sidespeed-companion"
    const val APP_NAME = "SideSpeed Companion"
    const val APP_COMMENT = "Control SideSpeed on your TVs"
    const val STARTUP_WM_CLASS = "io-github-devjardins-sidespeed-companion-desktop-MainKt"

    private val FORBIDDEN_LAUNCHER_CHARS = setOf('/', '$', '"', '`', '\\')

    /** Maps JVM `os.arch` to the AppImage architecture identifier. */
    fun appImageArch(osArch: String): String = when (osArch.trim().lowercase()) {
        "amd64", "x86_64" -> "x86_64"
        "aarch64", "arm64" -> "aarch64"
        else -> throw IllegalArgumentException("Unsupported Linux architecture for AppImage: '$osArch'")
    }

    /** Output file name for the built `.AppImage` artifact. */
    fun outputFileName(appVersion: String, arch: String): String {
        val version = validateSingleLine(appVersion, "appVersion")
        val validatedArch = validateSingleLine(arch, "arch")
        require(!validatedArch.contains('/') && !validatedArch.contains('\\')) {
            "arch must not contain path separators: '$arch'"
        }
        return "SideSpeed-Companion-$version-linux-$validatedArch.AppImage"
    }

    /** Contents of the desktop entry placed in both the AppDir root and `usr/share/applications/`. */
    fun desktopEntry(appVersion: String): String {
        val version = validateSingleLine(appVersion, "appVersion")
        return buildString {
            appendLine("[Desktop Entry]")
            appendLine("Type=Application")
            appendLine("Name=$APP_NAME")
            appendLine("Comment=$APP_COMMENT")
            appendLine("Exec=AppRun")
            appendLine("Icon=$PACKAGE_ID")
            appendLine("Terminal=false")
            appendLine("Categories=Utility;")
            appendLine("StartupWMClass=$STARTUP_WM_CLASS")
            appendLine("X-AppImage-Version=$version")
        }
    }

    /** POSIX shell `AppRun` script that delegates directly to `usr/bin/<launcherName>`. */
    fun appRunScript(launcherName: String): String {
        if (launcherName.isBlank()) {
            throw IllegalArgumentException("launcherName must not be blank")
        }
        if (launcherName.any { it in FORBIDDEN_LAUNCHER_CHARS || it.isControl() }) {
            throw IllegalArgumentException("launcherName contains forbidden characters: '$launcherName'")
        }
        return buildString {
            appendLine("#!/bin/sh")
            appendLine("set -eu")
            appendLine("HERE=\"\${APPDIR:-\$(dirname \"\$(readlink -f \"\$0\")\")}\"")
            appendLine("exec \"\$HERE/usr/bin/$launcherName\" \"\$@\"")
        }
    }

    /** Resolves an optional `--runtime-file` path; rejects relative or missing paths. */
    fun resolveRuntimeFile(configured: String?): File? {
        val trimmed = configured?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val file = File(trimmed)
        if (!file.isAbsolute) {
            throw IllegalStateException("AppImage runtime path '$trimmed' is not absolute.")
        }
        if (!file.isFile) {
            throw IllegalStateException("AppImage runtime file not found at ${file.absolutePath}.")
        }
        return file.absoluteFile
    }

    /**
     * Stages [distributableDir] into [appDir]/usr alongside AppRun, desktop metadata, icons, and
     * `.DirIcon`, preserving relative symlinks and enforcing world-readable `a+rX` permissions.
     */
    fun stageAppDir(
        distributableDir: File,
        iconFile: File,
        appDir: File,
        appVersion: String,
        launcherName: String = APP_NAME,
    ) {
        if (!distributableDir.isDirectory) {
            throw IllegalStateException("Distributable directory not found at ${distributableDir.absolutePath}")
        }
        val sourceLauncher = File(File(distributableDir, "bin"), launcherName)
        if (!sourceLauncher.isFile) {
            throw IllegalStateException("Launcher '$launcherName' not found at ${sourceLauncher.absolutePath}")
        }
        if (!iconFile.isFile) {
            throw IllegalStateException("AppImage icon not found at ${iconFile.absolutePath}")
        }

        val desktopText = desktopEntry(appVersion)
        val appRunText = appRunScript(launcherName)

        if (appDir.exists() && !appDir.deleteRecursively()) {
            throw IllegalStateException("Could not clean AppDir at ${appDir.absolutePath}")
        }
        val usrDir = File(appDir, "usr")
        if (!usrDir.mkdirs()) {
            throw IllegalStateException("Could not create AppDir at ${appDir.absolutePath}")
        }

        copyTreePreservingSymlinks(distributableDir.toPath(), usrDir.toPath())

        val appRunFile = File(appDir, "AppRun")
        appRunFile.writeText(appRunText, Charsets.UTF_8)

        val desktopFileName = "$PACKAGE_ID.desktop"
        File(appDir, desktopFileName).writeText(desktopText, Charsets.UTF_8)
        val applicationsDir = File(appDir, "usr/share/applications").apply { mkdirs() }
        File(applicationsDir, desktopFileName).writeText(desktopText, Charsets.UTF_8)

        val iconName = "$PACKAGE_ID.png"
        val rootIcon = File(appDir, iconName)
        iconFile.copyTo(rootIcon, overwrite = true)
        val hicolorDir = File(appDir, "usr/share/icons/hicolor/512x512/apps").apply { mkdirs() }
        iconFile.copyTo(File(hicolorDir, iconName), overwrite = true)

        Files.createSymbolicLink(appDir.toPath().resolve(".DirIcon"), Path.of(iconName))

        normalizePermissions(appDir.toPath(), appRunFile.toPath())
    }

    /** Builds the fixed argv passed to `appimagetool` (no shell, always `--no-appstream`). */
    fun buildAppImageToolCommand(
        appImageTool: File,
        runtimeFile: File?,
        appDir: File,
        outputFile: File,
    ): List<String> = buildList {
        add(appImageTool.absolutePath)
        add("--no-appstream")
        if (runtimeFile != null) {
            add("--runtime-file")
            add(runtimeFile.absolutePath)
        }
        add(appDir.absolutePath)
        add(outputFile.absolutePath)
    }

    /** Executes `appimagetool` with `ARCH` and `APPIMAGE_EXTRACT_AND_RUN=1` and verifies output. */
    fun runAppImageTool(
        appImageTool: File,
        runtimeFile: File?,
        appDir: File,
        outputFile: File,
        arch: String,
    ) {
        outputFile.parentFile?.mkdirs()
        val cmd = buildAppImageToolCommand(appImageTool, runtimeFile, appDir, outputFile)
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment()["ARCH"] = arch
        pb.environment()["APPIMAGE_EXTRACT_AND_RUN"] = "1"
        val process = pb.start()
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw IllegalStateException("appimagetool failed with exit code $exitCode:\n$output")
        }
        if (!outputFile.isFile) {
            throw IllegalStateException("appimagetool did not produce ${outputFile.absolutePath}:\n$output")
        }
        outputFile.setExecutable(true, false)
    }

    private fun copyTreePreservingSymlinks(source: Path, target: Path) {
        Files.walkFileTree(
            source,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val dest = target.resolve(source.relativize(dir))
                    Files.createDirectories(dest)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val dest = target.resolve(source.relativize(file))
                    if (Files.isSymbolicLink(file)) {
                        Files.createSymbolicLink(dest, Files.readSymbolicLink(file))
                    } else {
                        Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                    }
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    private fun normalizePermissions(appDir: Path, appRunPath: Path) {
        if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) {
            appRunPath.toFile().setExecutable(true, false)
            return
        }
        val dirPerms = PosixFilePermissions.fromString("rwxr-xr-x")
        val execFilePerms = PosixFilePermissions.fromString("rwxr-xr-x")
        val regularFilePerms = PosixFilePermissions.fromString("rw-r--r--")

        Files.walkFileTree(
            appDir,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.setPosixFilePermissions(dir, dirPerms)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!Files.isSymbolicLink(file)) {
                        val current = Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS)
                        val isExec = file == appRunPath || PosixFilePermission.OWNER_EXECUTE in current
                        Files.setPosixFilePermissions(file, if (isExec) execFilePerms else regularFilePerms)
                    }
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    private fun validateSingleLine(value: String, name: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("$name must not be blank")
        }
        if (trimmed.any { it.isControl() }) {
            throw IllegalArgumentException("$name must not contain control characters: '$value'")
        }
        return trimmed
    }

    private fun Char.isControl(): Boolean = code < 0x20 || code == 0x7F
}
