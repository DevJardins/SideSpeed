package io.github.devjardins.sidespeed.lab

private const val SCROLL_GAP_MS = 400L

/**
 * The `smooth` protocol: opens the app, runs its D-pad scroll script, and reads
 * frame statistics. Only meaningful on real TVs; the emulator's software GPU
 * reports every frame as janky.
 */
fun smooth(adb: Adb, app: LabApp, settleMs: Long = 3_000): FrameStats? {
    launchForMeasure(adb, app, settleMs)
    adb.shell("dumpsys", "gfxinfo", app.pkg, "reset")
    for (key in app.scroll) {
        adb.shell("input", "keyevent", key)
        Thread.sleep(SCROLL_GAP_MS)
    }
    return Probes.parseGfxinfo(adb.shell("dumpsys", "gfxinfo", app.pkg).out)
}

private fun launchForMeasure(adb: Adb, app: LabApp, settleMs: Long) {
    adb.shell("am", "force-stop", app.pkg)
    adb.shell("am", "start", "-W", "-S", "-n", componentOf(adb, app))
    Thread.sleep(settleMs)
}

private fun componentOf(adb: Adb, app: LabApp): String {
    val activity = resolveActivity(adb, app)
        ?: throw IllegalStateException("Couldn't resolve a launch activity for ${app.pkg}.")
    return if ('/' in activity) activity else "${app.pkg}/$activity"
}
