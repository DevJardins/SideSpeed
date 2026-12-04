package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.status.RemoteCallResult
import io.github.devjardins.sidespeed.tools.CheckupResult
import io.github.devjardins.sidespeed.tools.CheckupSource
import io.github.devjardins.sidespeed.tools.FixAction
import io.github.devjardins.sidespeed.tools.FixOutcome
import io.github.devjardins.sidespeed.tools.SkipReason

/**
 * Handles remote-control `CompileStatusProvider.call()` methods for [RemoteWire.METHODS].
 * Every method validates its argument before touching state and runs long work in [RemoteJobs].
 */
class RemoteCalls(
    private val checkup: CheckupSource,
    private val jobs: RemoteJobs,
) {
    suspend fun call(method: String, arg: String?): RemoteCallResult {
        validateArg(method, arg)?.let { err ->
            return RemoteCallResult(ok = false, error = err)
        }
        return when (method) {
            RemoteWire.METHOD_CHECKUP_REFRESH -> startRefresh()
            RemoteWire.METHOD_CHECKUP_FIX -> startFix(arg!!)
            RemoteWire.METHOD_CHECKUP_FIX_ALL -> startFixAll()
            else -> RemoteCallResult(ok = false, error = RemoteWire.ERR_UNKNOWN_METHOD)
        }
    }

    private fun startRefresh(): RemoteCallResult {
        if (checkup.isBusy) return RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        val started = jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_REFRESH) {
            val ran = checkup.tryRefresh()
            JobSlot(
                topic = RemoteWire.TOPIC_CHECKUP,
                action = RemoteWire.ACTION_REFRESH,
                running = false,
                code = if (ran) RemoteWire.CODE_OK else RemoteWire.ERR_BUSY,
                startedMs = 0L,
            )
        }
        return if (started) {
            RemoteCallResult(ok = true, job = RemoteWire.TOPIC_CHECKUP)
        } else {
            RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        }
    }

    private fun startFix(fixToken: String): RemoteCallResult {
        val action = parseRunnableFix(fixToken)
            ?: return RemoteCallResult(ok = false, error = RemoteWire.ERR_INVALID_ARG)
        val current = checkup.result.value as? CheckupResult.Findings
            ?: return RemoteCallResult(ok = false, error = RemoteWire.ERR_NOT_SHOWING)
        if (current.items.none { it.fix == action }) {
            return RemoteCallResult(ok = false, error = RemoteWire.ERR_NOT_SHOWING)
        }
        if (checkup.isBusy) return RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        val started = jobs.start(RemoteWire.TOPIC_CHECKUP, fixToken) {
            outcomeSlot(RemoteWire.TOPIC_CHECKUP, fixToken, checkup.tryFix(action))
        }
        return if (started) {
            RemoteCallResult(ok = true, job = RemoteWire.TOPIC_CHECKUP)
        } else {
            RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        }
    }

    private fun startFixAll(): RemoteCallResult {
        if (checkup.isBusy) return RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        val started = jobs.start(RemoteWire.TOPIC_CHECKUP, RemoteWire.ACTION_FIX_ALL) { report ->
            val outcomes = checkup.tryFixAll { fixAction, outcome ->
                report(outcomeSlot(RemoteWire.TOPIC_CHECKUP, fixAction.name.lowercase(), outcome))
            }
            JobSlot(
                topic = RemoteWire.TOPIC_CHECKUP,
                action = RemoteWire.ACTION_FIX_ALL,
                running = false,
                code = if (outcomes == null) RemoteWire.ERR_BUSY else RemoteWire.CODE_OK,
                startedMs = 0L,
            )
        }
        return if (started) {
            RemoteCallResult(ok = true, job = RemoteWire.TOPIC_CHECKUP)
        } else {
            RemoteCallResult(ok = false, error = RemoteWire.ERR_BUSY)
        }
    }

    private fun outcomeSlot(topic: String, action: String, outcome: FixOutcome?): JobSlot = when (outcome) {
        null, FixOutcome.Busy -> JobSlot(topic = topic, action = action, running = false, code = RemoteWire.ERR_BUSY, startedMs = 0L)
        is FixOutcome.Freed -> JobSlot(
            topic = topic,
            action = action,
            running = false,
            code = RemoteWire.CODE_FREED,
            bytes = outcome.bytes,
            startedMs = 0L,
        )
        is FixOutcome.Queued -> JobSlot(
            topic = topic,
            action = action,
            running = false,
            code = RemoteWire.CODE_QUEUED,
            count = outcome.count,
            startedMs = 0L,
        )
        FixOutcome.Restored -> JobSlot(
            topic = topic,
            action = action,
            running = false,
            code = RemoteWire.CODE_RESTORED,
            startedMs = 0L,
        )
        FixOutcome.HelperDown -> JobSlot(
            topic = topic,
            action = action,
            running = false,
            code = RemoteWire.CODE_HELPER_DOWN,
            startedMs = 0L,
        )
        is FixOutcome.Failed -> {
            val code = when (outcome.code) {
                SkipReason.HELPER_OUTDATED.name -> RemoteWire.CODE_HELPER_OUTDATED
                SkipReason.REFUSED.name -> RemoteWire.CODE_REFUSED
                else -> RemoteWire.CODE_FAILED
            }
            JobSlot(topic = topic, action = action, running = false, code = code, startedMs = 0L)
        }
        FixOutcome.Opened -> JobSlot(
            topic = topic,
            action = action,
            running = false,
            code = RemoteWire.CODE_OK,
            startedMs = 0L,
        )
    }

    companion object {
        /** Validates [arg] for a known [RemoteWire.METHODS] token before any state is read. */
        fun validateArg(method: String, arg: String?): String? = when (method) {
            RemoteWire.METHOD_CHECKUP_REFRESH,
            RemoteWire.METHOD_CHECKUP_FIX_ALL,
            -> if (arg.isNullOrEmpty()) null else RemoteWire.ERR_INVALID_ARG
            RemoteWire.METHOD_CHECKUP_FIX ->
                if (arg != null && arg in RemoteWire.RUNNABLE_FIXES) null else RemoteWire.ERR_INVALID_ARG
            else -> RemoteWire.ERR_UNKNOWN_METHOD
        }

        private fun parseRunnableFix(token: String): FixAction? = when (token) {
            RemoteWire.FIX_CLEAN_UP -> FixAction.CLEAN_UP
            RemoteWire.FIX_OPTIMIZE_NOW -> FixAction.OPTIMIZE_NOW
            RemoteWire.FIX_RETRY_FAILED -> FixAction.RETRY_FAILED
            RemoteWire.FIX_RESTORE_APP -> FixAction.RESTORE_APP
            else -> null
        }
    }
}
