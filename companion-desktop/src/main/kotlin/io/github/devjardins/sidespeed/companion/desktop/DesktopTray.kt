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
    private const val WATCHER_PATH = "/StatusNotifierWatcher"
    private const val HOST_REGISTERED = "IsStatusNotifierHostRegistered"
    private val dbusSendTrue = Regex("variant\\s+boolean\\s+true")

    /**
     * Asks the watcher whether a host is registered, with gdbus (GLib) or dbus-send.
     * Blocks up to 5 s per command, so call it off the UI thread. Unknown counts as no host.
     */
    fun available(): Boolean =
        parseHostRegistered(
            runCommand(
                "gdbus", "call", "--session",
                "--dest", WATCHER,
                "--object-path", WATCHER_PATH,
                "--method", "org.freedesktop.DBus.Properties.Get", WATCHER, HOST_REGISTERED,
            ),
        ) || parseHostRegistered(
            runCommand(
                "dbus-send", "--session", "--print-reply",
                "--dest=$WATCHER", WATCHER_PATH,
                "org.freedesktop.DBus.Properties.Get", "string:$WATCHER", "string:$HOST_REGISTERED",
            ),
        )

    /** Properties.Get wraps the boolean in a variant in both command outputs. */
    fun parseHostRegistered(output: String): Boolean =
        output.lineSequence().map { it.trim() }.any { it == "(<true>,)" || dbusSendTrue.matches(it) }
}

/**
 * The fixed `notify-send` command for one desktop notification. Java's tray notifications need Java's
 * tray, which Linux does not use. `--` ends the options, so a TV name starting with "-" stays text.
 */
internal fun notifySendArgv(appName: String, title: String, body: String): List<String> =
    listOf("notify-send", "--app-name=$appName", "--", title, body)
