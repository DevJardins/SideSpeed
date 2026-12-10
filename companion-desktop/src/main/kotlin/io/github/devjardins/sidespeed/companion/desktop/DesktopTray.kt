package io.github.devjardins.sidespeed.companion.desktop

/**
 * Which tray the desktop app shows. Java's tray (Compose's `Tray`) speaks only the old XEmbed protocol on
 * Linux: GNOME has no host for it and KDE Plasma only proxies it, so its right-click menu may never open
 * and Quit is out of reach. Linux therefore uses a StatusNotifierItem tray over D-Bus instead.
 */
internal enum class TrayBackend { JAVA, LINUX_NATIVE }

internal fun trayBackendFor(osName: String): TrayBackend {
    val os = osName.lowercase()
    return if (os.startsWith("mac") || os.startsWith("darwin") || os.startsWith("windows")) {
        TrayBackend.JAVA
    } else {
        TrayBackend.LINUX_NATIVE
    }
}

/** Whether a Linux desktop is running a StatusNotifierItem host, so a tray icon can be shown and reached. */
internal object LinuxTrayHost {
    private const val WATCHER = "org.kde.StatusNotifierWatcher"

    /**
     * Asks the session bus whether the tray host's name has an owner, with gdbus (GLib) or dbus-send.
     * Blocks up to 5 s per command, so call it off the UI thread. Unknown counts as no host.
     */
    fun available(): Boolean =
        parseNameHasOwner(
            runCommand(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.DBus",
                "--object-path", "/org/freedesktop/DBus",
                "--method", "org.freedesktop.DBus.NameHasOwner", WATCHER,
            ),
        ) || parseNameHasOwner(
            runCommand(
                "dbus-send", "--session", "--print-reply",
                "--dest=org.freedesktop.DBus", "/org/freedesktop/DBus",
                "org.freedesktop.DBus.NameHasOwner", "string:$WATCHER",
            ),
        )

    /** True only for a whole-line yes from gdbus (`(true,)`) or dbus-send (`boolean true`). */
    fun parseNameHasOwner(output: String): Boolean =
        output.lineSequence().map { it.trim() }.any { it == "(true,)" || it == "boolean true" }
}

/**
 * The fixed `notify-send` command for one desktop notification. Java's tray notifications need Java's
 * tray, which Linux does not use. `--` ends the options, so a TV name starting with "-" stays text.
 */
internal fun notifySendArgv(appName: String, title: String, body: String): List<String> =
    listOf("notify-send", "--app-name=$appName", "--", title, body)
