package io.github.devjardins.sidespeed.lab

import java.util.concurrent.TimeUnit

private const val REMOTE_TRACE = "/data/misc/perfetto-traces/sslab.pftrace"

/** The `trace` protocol: one perfetto system trace of a launch, pulled to [localDir]. */
fun trace(adb: Adb, app: LabApp, localDir: java.io.File): java.io.File {
    localDir.mkdirs()
    val local = java.io.File(localDir, "sslab.pftrace")
    val process = adb.startShell(
        "perfetto",
        "-o", REMOTE_TRACE,
        "-t", "10s",
        "sched", "freq", "am", "wm", "view", "dalvik",
    )
    try {
        Thread.sleep(1_000)
        val activity = resolveActivity(adb, app)
            ?: throw IllegalStateException("Couldn't resolve a launch activity for ${app.pkg}.")
        val component = if ('/' in activity) activity else "${app.pkg}/$activity"
        adb.shell("am", "force-stop", app.pkg)
        adb.shell("am", "start", "-W", "-S", "-n", component)
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IllegalStateException("perfetto did not finish for ${app.pkg}.")
        }
        if (adb.host("pull", REMOTE_TRACE, local.absolutePath).exit != 0) {
            throw IllegalStateException("Couldn't pull the trace for ${app.pkg}.")
        }
    } finally {
        try {
            adb.shell("rm", REMOTE_TRACE)
        } catch (_: Exception) {
        }
    }
    return local
}
