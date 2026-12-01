package io.github.devjardins.sidespeed.lab

/** The `memory` protocol: opens the app, lets it settle, and reads PSS/RSS. */
fun memory(adb: Adb, app: LabApp, settleMs: Long = 5_000): MemStats? {
    val activity = resolveActivity(adb, app)
        ?: throw IllegalStateException("Couldn't resolve a launch activity for ${app.pkg}.")
    val component = if ('/' in activity) activity else "${app.pkg}/$activity"
    adb.shell("am", "force-stop", app.pkg)
    adb.shell("am", "start", "-W", "-S", "-n", component)
    Thread.sleep(settleMs)
    return Probes.parseMeminfo(adb.shell("dumpsys", "meminfo", app.pkg).out)
}
