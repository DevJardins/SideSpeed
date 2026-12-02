package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import kotlinx.coroutines.CancellationException

/**
 * Drops [pkg]'s compiled code with [runner] and, only on success, marks the app as left alone
 * in [store] and unticks its keep box. On failure or error nothing is changed and `false` is
 * returned; cancellation propagates to the caller.
 */
suspend fun resetApp(runner: CompileRunner, store: MaintenanceStore, pkg: PackageName): Boolean {
    var finished: CompileEvent.Finished? = null
    try {
        runner.reset(pkg).collect { e ->
            if (e is CompileEvent.Finished) finished = e
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // best effort: the missing Finished event below still reports failure
    }
    val ok = finished?.success == true
    if (ok) {
        store.setLeftAlone(pkg.value, true)
        store.setMaintained(pkg.value, false)
        store.clearManualMode(pkg.value)
    }
    return ok
}
