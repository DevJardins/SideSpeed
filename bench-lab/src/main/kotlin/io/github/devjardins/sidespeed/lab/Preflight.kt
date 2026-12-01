package io.github.devjardins.sidespeed.lab

/** Device facts the lab needs before a run. */
data class DeviceInfo(val model: String, val release: String, val sdk: Int, val abi: String)

/** Outcome of the pre-run checks: either ready to measure, or a refusal with a plain-English reason. */
sealed interface Preflight {
    data class Ready(val info: DeviceInfo, val thermal: Int?, val filter: String, val freeBytes: Long?) : Preflight
    data class Refused(val reason: String) : Preflight
}

/** Whole megabytes, decimal: 300_000_000 bytes of required space reads as "300 MB". */
private fun mb(bytes: Long): Long = bytes / 1_000_000L

/**
 * Pre-run checks, in order: nothing playing, TV not warm, app installed, enough free
 * space for the compile under test, and the app's current compile state readable.
 * A missing thermal service (Fire OS, old Android) is recorded as null, not a refusal.
 */
fun preflight(adb: Adb, app: LabApp, needBytes: Long = 300_000_000L): Preflight {
    if (Probes.isPlaying(adb.shell("dumpsys", "media_session").out)) {
        return Preflight.Refused("Something is playing on the TV.")
    }
    val thermal = Probes.parseThermalStatus(adb.shell("dumpsys", "thermalservice").out)
    if (thermal != null && thermal != 0) {
        return Preflight.Refused("The TV is warm (thermal status $thermal).")
    }
    if (!adb.shell("pm", "path", app.pkg).out.lineSequence().any { it.trim().startsWith("package:") }) {
        return Preflight.Refused("${app.pkg} is not installed.")
    }
    val freeBytes = Probes.parseFreeBytes(adb.shell("df", "-k", "/data").out)
    if (freeBytes != null && freeBytes < needBytes) {
        return Preflight.Refused("Not enough free space: ${mb(freeBytes)} MB free, ${mb(needBytes)} MB needed.")
    }
    val filter = Probes.parseDexoptFilter(adb.shell("dumpsys", "package", "dexopt").out, app.pkg)
        ?: return Preflight.Refused("Couldn't read ${app.pkg}'s compile state.")
    fun prop(name: String): String = adb.shell("getprop", name).out.trim()
    return Preflight.Ready(
        info = DeviceInfo(
            model = prop("ro.product.model"),
            release = prop("ro.build.version.release"),
            sdk = prop("ro.build.version.sdk").toIntOrNull() ?: 0,
            abi = prop("ro.product.cpu.abi"),
        ),
        thermal = thermal,
        filter = filter,
        freeBytes = freeBytes,
    )
}

/**
 * The launch component for [app]: its declared activity, else the last line of the
 * leanback resolve query, else the same query with the plain launcher category, else null.
 */
fun resolveActivity(adb: Adb, app: LabApp): String? {
    app.activity?.let { return it }
    for (category in listOf("android.intent.category.LEANBACK_LAUNCHER", "android.intent.category.LAUNCHER")) {
        val result = adb.shell(
            "cmd", "package", "resolve-activity", "--brief",
            "-a", "android.intent.action.MAIN",
            "-c", category,
            app.pkg,
        )
        if (result.exit == 0) {
            result.out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.lastOrNull()
                ?.let { return it }
        }
    }
    return null
}
