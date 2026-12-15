package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecorder
import kotlinx.coroutines.CancellationException

/**
 * Drops [pkg]'s compiled code with [runner] and, only on success, marks the app as left alone in
 * [store], unticks its keep box and forgets the stored last-compile record via
 * [forgetLastCompile]. On failure or error nothing is changed and `false` is returned;
 * cancellation propagates to the caller.
 */
suspend fun resetApp(
    runner: CompileRunner,
    store: MaintenanceStore,
    pkg: PackageName,
    recorder: OpRecorder? = null,
    forgetLastCompile: suspend (String) -> Unit,
): Boolean {
    var finished: CompileEvent.Finished? = null
    try {
        val run = runner.reset(pkg)
        (recorder?.wrap(pkg.value, OpKind.RESET, null, run) ?: run).collect { e ->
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
        forgetLastCompile(pkg.value)
    }
    return ok
}

/**
 * Resets [pkg] after a compile that didn't make it open faster, but only when the status shows
 * Android applied that compile (speed or speed-profile). Not compiled, unknown or an unreadable
 * status leaves the app as it is. Returns true only when the reset ran and succeeded.
 */
suspend fun resetAfterNoGain(
    pkg: PackageName,
    badgeOf: suspend (String) -> StatusBadge,
    reset: suspend (PackageName) -> Boolean,
): Boolean {
    val badge = try {
        badgeOf(pkg.value)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return false
    }
    if (badge != StatusBadge.SPEED_OK && badge != StatusBadge.SPEED_PROFILE) return false
    return reset(pkg)
}
