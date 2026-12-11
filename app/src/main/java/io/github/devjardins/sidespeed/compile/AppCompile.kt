package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecorder
import kotlinx.coroutines.CancellationException

/**
 * The compile pipeline one screen tap or one remote run performs, shared by the Compile screen
 * ([io.github.devjardins.sidespeed.ui.compile.CompileViewModel]) and remote runs
 * ([io.github.devjardins.sidespeed.remote.RemoteCalls]). Stateless: every start reports exactly
 * one onStart/onFinish pair ([CompileStatus]), records the last compile, and ends "left alone".
 * Screen state (log lines, badges, offers) stays with the caller.
 */
class AppCompile(
    private val runner: CompileRunner,
    private val prefs: Prefs,
    private val store: MaintenanceStore? = null,
    private val status: CompileStatus? = null,
    private val helperUp: suspend () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val beforeCompile: suspend () -> Unit = {},
    private val recordChoice: suspend (pkg: String, mode: CompileMode) -> Unit = { _, _ -> },
    /** Writes each compile to the per-app History with states and free space before and after. */
    private val recorder: OpRecorder? = null,
) {
    /** Records the person's compile choice as a manual pick; failures stay silent, cancellation propagates. */
    suspend fun record(pkg: String, mode: CompileMode) {
        try {
            recordChoice(pkg, mode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Tags real launch times with the pre-compile filter; a failed poll never blocks a compile. */
    suspend fun pollBeforeCompile() {
        try {
            beforeCompile()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /**
     * Runs one compile and returns its outcome. Reports through [CompileStatus] like every
     * screen-initiated compile; [onOutput] receives the log lines (attempts and output).
     */
    suspend fun compile(
        pkg: PackageName,
        mode: CompileMode,
        label: String,
        onOutput: (String) -> Unit = {},
    ): CompileEvent.Finished {
        // Compiling ends "left alone": maintenance may pick the app up again.
        try {
            store?.setLeftAlone(pkg.value, false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        status?.onStart(pkg.value, label, mode.arg)
        var finished: CompileEvent.Finished? = null
        try {
            val run = runner.run(pkg, mode)
            (recorder?.wrap(pkg.value, OpKind.COMPILE, mode.arg, run) ?: run).collect { e ->
                when (e) {
                    is CompileEvent.Attempt -> onOutput("$ ${e.command}")
                    is CompileEvent.Output -> onOutput(e.line)
                    is CompileEvent.Finished -> finished = e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finished = CompileEvent.Finished(false, false, CompileOutcome.Error(e.message))
        }
        val result = finished ?: CompileEvent.Finished(false, false, CompileOutcome.Failure)
        if (result.success) status?.onFinish(pkg.value, label, true)
        else if (!helperUp()) status?.onHelperLost()
        else status?.onFinish(pkg.value, label, false)
        if (result.success) {
            try {
                prefs.setLastCompile(pkg.value, LastCompile(clock(), mode))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // best effort: never leave a caller hanging on a store write
            }
        }
        return result
    }
}
