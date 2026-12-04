package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_freed
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_down
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_outdated
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_queued
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_restored
import io.github.devjardins.sidespeed.companion.resources.tv_page_busy
import io.github.devjardins.sidespeed.companion.resources.tv_page_cant_reach
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.tv.ContentCallResult
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvSession
import io.github.devjardins.sidespeed.companion.tv.parseActivityRow
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long a per-action notice stays under its button. */
private const val NOTICE_MS = 4_000L

/** How often a running job is re-read from the TV's jobs topic. */
private const val JOB_POLL_MS = 3_000L

/** How long a still-loading check-up waits before re-reading. */
private const val LOADING_RETRY_MS = 3_000L

/** How many times a loading check-up is re-read before the page stops. */
private const val MAX_LOADING_RETRIES = 5

/**
 * Drives one per-TV page: one verified ADB session (opened through the view model's trusted-TV
 * gate) for status, Check-up and Box health reads plus Check-up actions. No remote logic lives in
 * the view model beyond building this with its gate.
 *
 * Jobs outlive the call that starts them, so after `ok job=<topic>` the action polls `jobs` until
 * its slot stops running, then shows the result code as a notice and re-reads both topics. A slot
 * the phone saw running that is gone reads as a TV restart, not as idle.
 */
class TvRemoteController(
    private val scope: CoroutineScope,
    private val open: suspend (tvId: String) -> TvSession?,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
) {
    private val _state = MutableStateFlow<TvPageState?>(null)
    val state: StateFlow<TvPageState?> = _state.asStateFlow()

    private var shown: Pair<String, String>? = null
    private var foreground = true
    private val active = mutableListOf<Job>()
    private var session: TvSession? = null

    /** Opens the session and reads status, Check-up and Box health; a failure reopens once. */
    fun show(tvId: String, tvName: String) {
        cancelActive()
        shown = tvId to tvName
        _state.value = TvPageState(tvId = tvId, tvName = tvName, loading = true)
        if (!foreground) return
        active += scope.launch { load() }
    }

    /** Closes the session and stops polling; the page reopens it through [show] on return. */
    fun hide() {
        shown = null
        cancelActive()
        _state.value = null
    }

    /**
     * Pauses polling when the app goes to the background (the session closes with it) and reopens
     * the page when it returns, on the same hook the Home poll uses.
     */
    fun setForeground(inForeground: Boolean) {
        if (foreground == inForeground) return
        foreground = inForeground
        if (!inForeground) {
            cancelActive()
            return
        }
        val (tvId, tvName) = shown ?: return
        _state.value = TvPageState(tvId = tvId, tvName = tvName, loading = true)
        active += scope.launch { load() }
    }

    /** Starts a Check-up refresh job, or reloads the page when there is no session. */
    fun refresh() {
        val current = _state.value ?: return
        if (session == null) {
            show(current.tvId, current.tvName)
            return
        }
        runAction(TvCommands.CALL_CHECKUP_REFRESH, RemoteWire.ACTION_REFRESH)
    }

    /** Starts one Check-up fix job. */
    fun fix(fix: String) {
        if (session == null) return
        runAction(TvCommands.callCheckupFix(fix), fix)
    }

    /** Starts Fix all. */
    fun fixAll() {
        if (session == null) return
        runAction(TvCommands.CALL_CHECKUP_FIX_ALL, RemoteWire.ACTION_FIX_ALL)
    }

    private fun cancelActive() {
        active.forEach { it.cancel() }
        active.clear()
        session?.let { runCatching { it.close() } }
        session = null
    }

    private suspend fun load() {
        val (tvId, _) = shown ?: return
        try {
            loadOnce(tvId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // One reopen, like the Home poll's single retry, then the page says what is true.
            cancelSessionOnly()
            try {
                loadOnce(tvId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cancelSessionOnly()
                updateError(UiText.Res(Res.string.tv_page_cant_reach))
            }
        }
    }

    private fun cancelSessionOnly() {
        session?.let { runCatching { it.close() } }
        session = null
    }

    private suspend fun loadOnce(tvId: String) {
        val peer = withContext(io) { open(tvId) }
        if (peer == null) {
            updateError(UiText.Res(Res.string.tv_page_cant_reach))
            return
        }
        session = peer
        val activity = parseActivityRow(withContext(io) { peer.run(TvCommands.STATUS_QUERY) })
        if (activity == null) {
            cancelSessionOnly()
            updateError(UiText.Res(Res.string.tv_page_cant_reach))
            return
        }
        if (activity.api < RemoteWire.API_LEVEL_CHECKUP) {
            cancelSessionOnly()
            _state.update { it?.copy(api = activity.api, loading = false, error = UiText.Res(Res.string.tv_page_needs_update)) }
            return
        }
        _state.update { it?.copy(api = activity.api) }
        val checkup = readCheckup(peer)
        val health = readHealth(peer)
        _state.update {
            it?.copy(
                checkup = checkup ?: it.checkup,
                health = health,
                loading = false,
                error = if (health == null) UiText.Res(Res.string.tv_page_cant_reach) else it.error,
            )
        }
    }

    /**
     * A TV whose SideSpeed was not running answers the first reads before it has finished
     * starting, with no health row: read again like a loading Check-up before giving up.
     */
    private suspend fun readHealth(peer: TvSession): RemoteHealth? {
        repeat(MAX_LOADING_RETRIES + 1) { attempt ->
            val rows = parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_HEALTH) })
            if (!rows.isNullOrEmpty()) return parseHealth(rows)
            if (attempt < MAX_LOADING_RETRIES) delay(LOADING_RETRY_MS)
        }
        return null
    }

    private suspend fun readCheckup(peer: TvSession): RemoteCheckup? {
        repeat(MAX_LOADING_RETRIES + 1) { attempt ->
            val parsed = parseCheckup(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_CHECKUP) }) ?: emptyList())
            if (parsed != RemoteCheckup.Loading) return parsed
            _state.update { it?.copy(checkup = RemoteCheckup.Loading) }
            if (attempt < MAX_LOADING_RETRIES) delay(LOADING_RETRY_MS)
        }
        return RemoteCheckup.Loading
    }

    private fun runAction(command: String, action: String) {
        active += scope.launch {
            val peer = session ?: return@launch
            val result = try {
                withContext(io) { TvCommands.parseContentCallResult(peer.run(command)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            when (result) {
                is ContentCallResult.Unsupported -> updateError(UiText.Res(Res.string.tv_page_needs_update))
                is ContentCallResult.Error -> when (result.error) {
                    RemoteWire.ERR_UNKNOWN_METHOD -> updateError(UiText.Res(Res.string.tv_page_needs_update))
                    RemoteWire.ERR_BUSY -> showNotice(action, UiText.Res(Res.string.tv_page_busy))
                    RemoteWire.ERR_NOT_SHOWING -> rereadTopics()
                    else -> showNotice(action, UiText.Res(Res.string.tv_page_failed))
                }
                is ContentCallResult.Ok -> {
                    if (result.job == null) {
                        rereadTopics()
                    } else {
                        _state.update { it?.copy(running = it.running + action) }
                        pollJob(peer, action)
                    }
                }
                null -> showNotice(action, UiText.Res(Res.string.tv_page_failed))
            }
        }
    }

    private suspend fun pollJob(peer: TvSession, action: String) {
        while (true) {
            delay(JOB_POLL_MS)
            val rows = try {
                val output = withContext(io) { peer.run(TvCommands.QUERY_JOBS) }
                // Jobs has no head row: blank output is an empty slot list, not a failure.
                parseJobs(parseRemoteRows(output) ?: emptyList())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            val slot = rows.firstOrNull { it.action == action }
            if (slot == null) {
                // The phone saw this job running (its call returned ok job), so a gone slot means
                // the process restarted and the result with it.
                _state.update { it?.copy(running = it.running - action) }
                showNotice(action, UiText.Res(Res.string.tv_page_restarted))
                rereadTopics()
                return
            }
            if (!slot.running) {
                _state.update { it?.copy(running = it.running - action) }
                doneNotice(slot.code, slot.bytes, slot.count)?.let { showNotice(action, it) }
                rereadTopics()
                return
            }
        }
    }

    private fun doneNotice(code: String, bytes: Long?, count: Int?): UiText? = when (code) {
        RemoteWire.CODE_FREED -> UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(bytes ?: 0L)))
        RemoteWire.CODE_QUEUED -> UiText.Plural(Res.plurals.tv_checkup_done_queued, count ?: 0, listOf(count ?: 0))
        RemoteWire.CODE_RESTORED -> UiText.Res(Res.string.tv_checkup_done_restored)
        RemoteWire.CODE_HELPER_DOWN -> UiText.Res(Res.string.tv_checkup_done_helper_down)
        RemoteWire.CODE_HELPER_OUTDATED -> UiText.Res(Res.string.tv_checkup_done_helper_outdated)
        RemoteWire.CODE_REFUSED -> UiText.Res(Res.string.tv_checkup_done_refused)
        RemoteWire.ERR_BUSY -> UiText.Res(Res.string.tv_page_busy)
        else -> null
    }

    private suspend fun rereadTopics() {
        val peer = session ?: return
        val checkup = try {
            parseCheckup(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_CHECKUP) }) ?: emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val health = try {
            parseHealth(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_HEALTH) }) ?: emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        _state.update {
            it?.copy(
                checkup = checkup ?: it.checkup,
                health = health ?: it.health,
            )
        }
    }

    private fun showNotice(action: String, notice: UiText) {
        _state.update { it?.copy(notices = it.notices + (action to notice)) }
        active += scope.launch {
            delay(NOTICE_MS)
            _state.update { it?.copy(notices = it.notices - action) }
        }
    }

    private fun updateError(error: UiText) {
        _state.update { it?.copy(loading = false, error = error) }
    }
}
