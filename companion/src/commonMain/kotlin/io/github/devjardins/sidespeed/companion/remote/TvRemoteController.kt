package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_animations_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_freed
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_down
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_helper_outdated
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_queued
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_refused
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_done_restored
import io.github.devjardins.sidespeed.companion.resources.tv_extras_failed_count
import io.github.devjardins.sidespeed.companion.resources.tv_extras_outcome_with_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_protection_check_failed
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turned_back_on
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turned_off
import io.github.devjardins.sidespeed.companion.resources.tv_extras_turned_on
import io.github.devjardins.sidespeed.companion.resources.tv_home_changed
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change
import io.github.devjardins.sidespeed.companion.resources.tv_home_couldnt_change_google_tv
import io.github.devjardins.sidespeed.companion.resources.tv_home_fire_os
import io.github.devjardins.sidespeed.companion.resources.tv_home_no_original
import io.github.devjardins.sidespeed.companion.resources.tv_home_refused
import io.github.devjardins.sidespeed.companion.resources.tv_home_restored
import io.github.devjardins.sidespeed.companion.resources.tv_app_reset_done
import io.github.devjardins.sidespeed.companion.resources.tv_app_reset_failed
import io.github.devjardins.sidespeed.companion.resources.tv_home_stock_disabled_elsewhere
import io.github.devjardins.sidespeed.companion.resources.tv_learned_none
import io.github.devjardins.sidespeed.companion.resources.tv_page_busy
import io.github.devjardins.sidespeed.companion.resources.tv_page_cant_reach
import io.github.devjardins.sidespeed.companion.resources.tv_page_failed
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_page_lost_contact
import io.github.devjardins.sidespeed.companion.resources.tv_page_restarted
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_prompt
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_always_allow_toggle
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_grant_failed
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_location_off
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_need_wifi
import io.github.devjardins.sidespeed.companion.resources.tv_reboot_pair_first
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_done
import io.github.devjardins.sidespeed.companion.resources.tv_remove_shared_failed
import io.github.devjardins.sidespeed.companion.resources.tv_share_failed
import io.github.devjardins.sidespeed.companion.resources.tv_sources_add_refused
import io.github.devjardins.sidespeed.companion.resources.tv_sources_added
import io.github.devjardins.sidespeed.companion.resources.tv_sources_export_done
import io.github.devjardins.sidespeed.companion.resources.tv_sources_export_failed
import io.github.devjardins.sidespeed.companion.resources.tv_sources_export_list_skipped
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_list_bad_file
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_too_big
import io.github.devjardins.sidespeed.companion.resources.tv_sources_link_refused
import io.github.devjardins.sidespeed.companion.resources.tv_sources_check_none
import io.github.devjardins.sidespeed.companion.resources.tv_sources_checked
import io.github.devjardins.sidespeed.companion.tv.ContentCallResult
import io.github.devjardins.sidespeed.companion.tv.InstallStream
import io.github.devjardins.sidespeed.companion.tv.TvCommands
import io.github.devjardins.sidespeed.companion.tv.TvSession
import io.github.devjardins.sidespeed.companion.tv.parseActivityRow
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.sources.MAX_SOURCES
import io.github.devjardins.sidespeed.sources.SourceKind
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** How long a per-action notice stays under its button. */
private const val NOTICE_MS = 4_000L

/** How often a running job is re-read from the TV's jobs topic. */
private const val JOB_POLL_MS = 3_000L

/**
 * How many silent polls end a job: the TV stopped answering mid-job (it rebooted or the link
 * dropped), so the page stops polling like a gone slot instead of asking forever. A job that
 * keeps answering stays polled no matter how long it runs.
 */
private const val MAX_POLL_FAILURES = 10

/** How long a still-loading topic waits before being re-read. */
private const val LOADING_RETRY_MS = 3_000L

/** How many times a loading topic is re-read before the page stops. */
private const val MAX_LOADING_RETRIES = 5

/**
 * How long a passed trust check covers the reads after it. Actions always check again first.
 * The Home poll checks the network on the same cadence.
 */
internal const val TRUST_RECHECK_MS = 2_000L

/** The TV is no longer allowed from this network: the session was closed before the command was sent. */
class TvNoLongerTrusted : IOException()

/**
 * Drives one per-TV page: one verified ADB session (opened through the view model's trusted-TV
 * gate) for status, Check-up and Box health reads, Check-up actions, and the five Tools
 * (Auto-start helper, Free up space, Animations, Turn off extras, Home screen). No remote logic
 * lives in the view model beyond building this with its gate.
 *
 * Every command checks again that the TV is still allowed from here ([stillAllowed], the same gate
 * as [open]). Actions always check first; a read reuses a check made in the last [TRUST_RECHECK_MS].
 * When the check fails, the session closes before anything is sent and the page stops.
 *
 * Jobs outlive the call that starts them, so after `ok job=<topic>` the action polls `jobs` until
 * its slot stops running, then shows the result code as a notice and re-reads the topics that
 * action touches. A slot the phone saw running that is gone reads as a TV restart, except for
 * Auto-start helper off, whose synchronous acknowledgment is re-read cleanly instead.
 */
class TvRemoteController(
    private val scope: CoroutineScope,
    private val open: suspend (tvId: String) -> TvSession?,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    /** Whether [tvId] may still be contacted from the current network, the same gate [open] passes. */
    private val stillAllowed: suspend (tvId: String) -> Boolean,
) {
    private val _state = MutableStateFlow<TvPageState?>(null)
    val state: StateFlow<TvPageState?> = _state.asStateFlow()

    private var shown: Pair<String, String>? = null
    private var foreground = true
    private val active = mutableListOf<Job>()
    private var session: TrustGatedSession? = null

    /**
     * The page's session, re-checking the trust gate before each command. A failed check closes
     * the connection, throws [TvNoLongerTrusted], and stays failed for this session.
     */
    private inner class TrustGatedSession(
        private val inner: TvSession,
        private val tvId: String,
        private val gen: Long,
    ) : TvSession by inner {
        private val refused = AtomicBoolean(false)

        /** When the last check passed, or [NEVER] when the next command must check. */
        private val checkedAt = AtomicLong(NEVER)

        private suspend fun ensureAllowed(fresh: Boolean) {
            if (refused.get()) throw TvNoLongerTrusted()
            val last = checkedAt.get()
            val now = clock()
            if (!fresh && last != NEVER && now >= last && now - last < TRUST_RECHECK_MS) return
            val allowed = try {
                stillAllowed(tvId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!allowed || refused.get()) {
                if (refused.compareAndSet(false, true)) {
                    runCatching { inner.close() }
                    scope.launch { onTrustLost(this@TrustGatedSession, gen, tvId) }
                }
                throw TvNoLongerTrusted()
            }
            checkedAt.set(now)
        }

        /** A read: covered by a check made in the last [TRUST_RECHECK_MS]. */
        override suspend fun run(command: String): String {
            ensureAllowed(fresh = false)
            return inner.run(command)
        }

        /** A command that changes the TV: always checks first. */
        suspend fun runAction(command: String): String {
            ensureAllowed(fresh = true)
            return inner.run(command)
        }

        override suspend fun openPackageCmd(vararg args: String): InstallStream {
            ensureAllowed(fresh = true)
            return inner.openPackageCmd(*args)
        }
    }

    /** Opens the page's session through [open] and wraps it in the trust gate. */
    private suspend fun openGated(tvId: String, gen: Long): TrustGatedSession? =
        withContext(io) { open(tvId) }?.let { TrustGatedSession(it, tvId, gen) }

    /** Stops the page once the trust gate refuses: closes the session, stops polling and says so. */
    private fun onTrustLost(gated: TrustGatedSession, gen: Long, tvId: String) {
        if (session !== gated || !isCurrent(gen, tvId)) return
        cancelActive()
        updateFor(tvId) {
            it.copy(loading = false, running = emptySet(), error = UiText.Res(Res.string.tv_page_cant_reach))
        }
    }

    companion object {
        /** Notice keys for the synchronous legacy app calls, which start no remote job. */
        const val ACTION_COMPILE = "compile"
        const val ACTION_RESET = "reset"

        /** Notice keys for the source list file import and export, which run outside remote jobs. */
        const val ACTION_SOURCE_LIST_IMPORT = "import"
        const val ACTION_SOURCE_LIST_EXPORT = "export"
        const val ACTION_SOURCE_LIST_EXPORT_SKIPPED = "export_skipped"

        private const val NEVER = Long.MIN_VALUE
    }

    /** Bumps on every show, hide and backgrounding, so a late reply never mutates another state. */
    private var generation = 0L

    private fun isCurrent(gen: Long, tvId: String): Boolean =
        gen == generation && shown?.first == tvId && _state.value?.tvId == tvId

    private inline fun updateFor(tvId: String, transform: (TvPageState) -> TvPageState) {
        _state.update { if (it?.tvId == tvId) transform(it) else it }
    }

    /** Opens the session and reads status, Check-up, Box health and the fast Tools; a failure reopens once. */
    fun show(tvId: String, tvName: String) {
        generation++
        cancelActive()
        shown = tvId to tvName
        _state.value = TvPageState(tvId = tvId, tvName = tvName, loading = true)
        if (!foreground) return
        val gen = generation
        active += scope.launch { load(gen) }
    }

    /** Closes the session and stops polling; the page reopens it through [show] on return. */
    fun hide() {
        generation++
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
            generation++
            cancelActive()
            return
        }
        val (tvId, tvName) = shown ?: return
        _state.value = TvPageState(tvId = tvId, tvName = tvName, loading = true)
        val gen = generation
        active += scope.launch { load(gen) }
    }

    /** Starts a Check-up refresh job, or reloads the page when there is no session. */
    fun refresh() {
        val current = _state.value ?: return
        if (session == null) {
            show(current.tvId, current.tvName)
            return
        }
        runJob(RemoteWire.TOPIC_CHECKUP, TvCommands.CALL_CHECKUP_REFRESH, RemoteWire.ACTION_REFRESH)
    }

    /** Starts one Check-up fix job. */
    fun fix(fix: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_CHECKUP, TvCommands.callCheckupFix(fix), fix)
    }

    /** Starts Fix all. */
    fun fixAll() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_CHECKUP, TvCommands.CALL_CHECKUP_FIX_ALL, RemoteWire.ACTION_FIX_ALL)
    }

    /**
     * Reads the Turn off extras list: the TV's default view, or one variant. Never runs on
     * an api 1 TV, which has no Extras topic.
     */
    fun showExtras(variant: String? = null) {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_TOOLS) return
        if (variant != null) updateFor(tvId) { it.copy(selectedExtrasVariant = variant) }
        val gen = generation
        active += scope.launch { readExtrasIntoState(variant, gen, tvId, clearInvalidated = variant != null) }
    }

    /**
     * Reads the Update sources rows. Never runs on a TV below api 4, which has no sources
     * topic. A blank answer is an empty list; a loading head row (cold TV) triggers retries;
     * a failed read keeps the previous rows.
     */
    fun showSources() {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        val gen = generation
        active += scope.launch {
            var parsed: List<RemoteSource>? = null
            var attempt = 0
            while (attempt <= MAX_LOADING_RETRIES) {
                parsed = readSources()
                if (parsed != null || !isCurrent(gen, tvId)) break
                // Rows already shown stay; only a page still loading waits and reads again.
                if (_state.value?.sources != null) break
                delay(LOADING_RETRY_MS)
                if (!isCurrent(gen, tvId)) break
                attempt++
            }
            if (!isCurrent(gen, tvId)) return@launch
            updateFor(tvId) { it.copy(sources = parsed ?: it.sources) }
        }
    }

    /** Re-reads Update sources only, without running Check-up refresh. */
    fun refreshSources() {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        val gen = generation
        active += scope.launch {
            val parsed = readSources()
            if (!isCurrent(gen, tvId)) return@launch
            updateFor(tvId) { it.copy(sources = parsed ?: it.sources) }
        }
    }

    /** One app's History. Blank or "No result found." is an empty list. A loading-style failure is null. */
    private suspend fun readOps(pkg: String): List<RemoteOp>? {
        val peer = session ?: return null
        return try {
            val output = withContext(io) { peer.run(TvCommands.queryOps(pkg)) }
            if (output.isBlank() || TvCommands.isNoResult(output)) return emptyList()
            parseRemoteRows(output)?.let(::parseOps)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The Storage list. A loading head is null so the caller keeps the previous rows.
     * A failed head is a parsed list with [RemoteWire.STORAGE_STATE_FAILED].
     */
    private suspend fun readStorage(): RemoteStorage? {
        val peer = session ?: return null
        return try {
            val output = withContext(io) { peer.run(TvCommands.QUERY_STORAGE) }
            val rows = parseRemoteRows(output) ?: return null
            if (isLoadingHead(rows)) return null
            parseStorage(rows)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Reads the Update sources rows: blank output is an empty list (no head row), like jobs. */
    private suspend fun readSources(): List<RemoteSource>? {
        val peer = session ?: return null
        return try {
            val output = withContext(io) { peer.run(TvCommands.QUERY_SOURCES) }
            sourceRows(output)?.let(::parseSources)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Re-reads Turn off extras only, without running Check-up refresh. */
    fun refreshExtras() {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_TOOLS) return
        val gen = generation
        active += scope.launch {
            readExtrasIntoState(_state.value?.selectedExtrasVariant, gen, tvId, clearInvalidated = false)
        }
    }

    /** Starts a Free up space run now. */
    fun cleanupNow() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_SPACE, TvCommands.CALL_CLEANUP_NOW, RemoteWire.ACTION_CLEANUP_NOW)
    }

    /** Sets the Automatic cleanup threshold. */
    fun setCleanupThreshold(threshold: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_SPACE, TvCommands.callCleanupThreshold(threshold), threshold)
    }

    /** Sets the TV's animation level. */
    fun setAnimations(level: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_ANIMATIONS, TvCommands.callAnimationsSet(level), RemoteWire.ACTION_ANIMATIONS_SET)
    }

    /** Restores the TV's animation scales. */
    fun restoreAnimations() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_ANIMATIONS, TvCommands.CALL_ANIMATIONS_RESTORE, RemoteWire.ACTION_ANIMATIONS_RESTORE)
    }

    /** Makes one launcher the TV's Home screen. */
    fun makeHome(component: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_HOME, TvCommands.callHomeMake(component), RemoteWire.ACTION_HOME_MAKE)
    }

    /** Returns the TV to its first Home screen. */
    fun backToStockHome() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_HOME, TvCommands.CALL_HOME_BACK, RemoteWire.ACTION_HOME_BACK)
    }

    /** Turns one Extras batch off; an invalidated variant resets the view instead of retrying. */
    fun extrasTurnOff(packages: List<String>, variant: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_EXTRAS, TvCommands.callExtrasOff(packages, variant), RemoteWire.ACTION_EXTRAS_OFF)
    }

    /** Turns one Extras batch on; an invalidated variant resets the view instead of retrying. */
    fun extrasTurnOn(packages: List<String>, variant: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_EXTRAS, TvCommands.callExtrasOn(packages, variant), RemoteWire.ACTION_EXTRAS_ON)
    }

    /** Restores everything Turn off extras changed. */
    fun extrasRestoreAll() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_EXTRAS, TvCommands.CALL_EXTRAS_RESTORE_ALL, RemoteWire.ACTION_EXTRAS_RESTORE_ALL)
    }

    /** Accepts or dismisses the currently shown Extras suggestion folder. */
    fun extrasDecideSuggestion(accept: Boolean, folder: String) {
        if (session == null) return
        runJob(
            RemoteWire.TOPIC_EXTRAS,
            TvCommands.callExtrasSuggestion(accept, folder),
            RemoteWire.METHOD_EXTRAS_SUGGESTION,
        )
    }

    /**
     * Adds one update source for a package; the TV refuses duplicates and a full list.
     * Never sent to a TV below api 4, which has no sources topic.
     */
    fun addSource(pkg: String, url: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        // The page sends SourceUrl's normal form, but normalising is not always stable
        // (".git.git"), and callSourceAdd refuses anything that changes on a second parse.
        try {
            TvCommands.callSourceAdd(pkg, url, TvCommands.SDK_ESCAPED_BINDINGS)
        } catch (_: IllegalArgumentException) {
            showNotice(
                remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD),
                UiText.Res(Res.string.tv_sources_add_refused),
            )
            return
        }
        // The URL's colons are written differently for Android 11 and up, so ask the TV first.
        runJob(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD) { peer ->
            TvCommands.parseSdkLevel(peer.run(TvCommands.PROP_SDK))?.let { TvCommands.callSourceAdd(pkg, url, it) }
        }
    }

    /**
     * Adds one update source for an app the TV doesn't have yet; the TV refuses duplicates
     * and a full list. Never sent to a TV below api 5, which has no install topics.
     */
    fun addSourceNew(url: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_INSTALLS) return
        // The page sends SourceUrl's normal form, like addSource.
        try {
            TvCommands.callSourceAddNew(url, TvCommands.SDK_ESCAPED_BINDINGS)
        } catch (_: IllegalArgumentException) {
            showNotice(
                sourceJobKey(RemoteWire.METHOD_SOURCE_ADD_NEW, "new"),
                UiText.Res(Res.string.tv_sources_add_refused),
            )
            return
        }
        // The URL's colons are written differently for Android 11 and up, so ask the TV first.
        runJob(
            RemoteWire.TOPIC_SOURCES,
            RemoteWire.METHOD_SOURCE_ADD_NEW,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_ADD_NEW, "new"),
        ) { peer ->
            TvCommands.parseSdkLevel(peer.run(TvCommands.PROP_SDK))?.let { TvCommands.callSourceAddNew(url, it) }
        }
    }

    /**
     * Reads one not-installed source's install offer over [peer], a verified session the
     * caller owns: the install screen leaves the TV page, which closes the page session.
     * Null when the TV has none; a TV too old to offer installs answers no cursor. A TV app
     * still starting answers one loading head row; that read is repeated, a few times at most.
     */
    suspend fun sourceOffer(peer: TvSession, id: String): SourceOffer? {
        return try {
            repeat(MAX_LOADING_RETRIES + 1) { attempt ->
                val rows = parseRemoteRows(withContext(io) { peer.run(TvCommands.querySourceOffer(id)) })
                    ?: return null
                if (!isLoadingHead(rows)) return parseSourceOffer(rows)
                if (attempt < MAX_LOADING_RETRIES) delay(LOADING_RETRY_MS)
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Links one not-installed source to its newly installed app; the TV pins the installed
     * app's signer set. Never sent to a TV below api 5.
     */
    fun linkSource(id: String, pkg: String, versionCode: Long) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_INSTALLS) return
        runJob(
            RemoteWire.TOPIC_SOURCES,
            TvCommands.callSourceLink(id, pkg, versionCode),
            RemoteWire.METHOD_SOURCE_LINK,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_LINK, id),
        )
    }

    /** Stops following one update source; the app stays installed. */
    fun removeSource(id: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        runJob(
            RemoteWire.TOPIC_SOURCES,
            TvCommands.callSourceRemove(id),
            RemoteWire.METHOD_SOURCE_REMOVE,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_REMOVE, id),
        )
    }

    /** Turns one source's pre-release switch on or off. */
    fun setSourcePrerelease(id: String, on: Boolean) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        runJob(
            RemoteWire.TOPIC_SOURCES,
            TvCommands.callSourceSet(id, prerelease = on, filter = null),
            RemoteWire.METHOD_SOURCE_SET,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_SET, id),
        )
    }

    /** Sets one source's file filter; an empty filter clears it. */
    fun setSourceFilter(id: String, filter: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        runJob(
            RemoteWire.TOPIC_SOURCES,
            TvCommands.callSourceSet(id, prerelease = null, filter = filter),
            RemoteWire.METHOD_SOURCE_SET,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_SET, id),
        )
    }

    /**
     * Turns one source's auto-update switch on or off. Never sent to a TV
     * below api 6, which has no auto-update switch.
     */
    fun setSourceAuto(id: String, on: Boolean) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_AUTO) return
        runJob(
            RemoteWire.TOPIC_SOURCES,
            TvCommands.callSourceSet(id, prerelease = null, filter = null, auto = on),
            RemoteWire.METHOD_SOURCE_SET,
            key = sourceJobKey(RemoteWire.METHOD_SOURCE_SET, id),
        )
    }

    /** Checks one update source now, or every due source when [id] is null. */
    fun checkSource(id: String?) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        runJob(RemoteWire.TOPIC_SOURCES, TvCommands.callSourceCheck(id), RemoteWire.ACTION_SOURCES_CHECK)
    }

    /**
     * Imports a source list file into this TV's sources, one call at a time. Installed
     * sideloaded apps are followed with `source_add`, everything else with `source_add_new`
     * on a TV new enough to install from a source; a remembered pre-release choice is
     * applied with `source_set` after the adds.
     */
    fun importSourceList(tvId: String, bytes: ByteArray) {
        if (!isCurrent(generation, tvId)) return
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) return
        val key = remoteJobKey(RemoteWire.TOPIC_SOURCES, ACTION_SOURCE_LIST_IMPORT)
        if (key in (_state.value?.running ?: emptySet())) return
        updateFor(tvId) { it.copy(running = it.running + key, sourcesImport = null) }
        val gen = generation
        active += scope.launch {
            try {
                importSourceListOnce(bytes, key, gen, tvId)
            } finally {
                if (isCurrent(gen, tvId)) {
                    updateFor(tvId) { it.copy(running = it.running - key) }
                }
            }
        }
    }

    private suspend fun importSourceListOnce(bytes: ByteArray, key: String, gen: Long, tvId: String) {
        val peer = session ?: return
        val api = _state.value?.api ?: 0
        val file = SourceListFile.parse(bytes)
        if (file == null) {
            showNotice(key, UiText.Res(Res.string.tv_sources_import_list_bad_file), gen, tvId)
            return
        }
        val sources = readSources()
        val apps = readTool(peer, TvCommands.QUERY_APPS, ::parseApps)
        if (sources == null || apps == null) {
            showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
            return
        }
        val followed = sources.map { importIdentityKey(rowKind(it), it.url, it.pkg) }.toSet()
        val sdk = try {
            withContext(io) { TvCommands.parseSdkLevel(peer.run(TvCommands.PROP_SDK)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (sdk == null) {
            showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
            return
        }
        var added = 0
        var alreadyFollowed = 0
        var skipped = 0
        val wantPrerelease = ArrayList<String>()
        for (entry in file.entries) {
            if (!isCurrent(gen, tvId)) return
            if (isFollowedEntry(entry.kind, entry.url, entry.pkg, followed)) {
                alreadyFollowed++
                continue
            }
            if (sources.size + added >= MAX_SOURCES) {
                skipped++
                continue
            }
            val appRow = entry.pkg?.let { pkg -> apps.rows.firstOrNull { it.pkg == pkg } }
            val command = when {
                appRow != null && appRow.sideloaded -> importAddCommand(entry, sdk)
                appRow != null -> null
                api >= RemoteWire.API_LEVEL_INSTALLS -> importAddNewCommand(entry, sdk)
                else -> null
            }
            if (command == null) {
                skipped++
                continue
            }
            val result = try {
                withContext(io) { TvCommands.parseContentCallResult(peer.runAction(command)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: TvNoLongerTrusted) {
                return
            } catch (_: Exception) {
                null
            }
            if (result is ContentCallResult.Ok) {
                added++
                if (entry.prerelease) wantPrerelease += importIdentityKey(entry.kind, entry.url, entry.pkg)
            } else {
                skipped++
            }
        }
        if (wantPrerelease.isNotEmpty()) {
            applyImportPrereleases(peer, readSources(), wantPrerelease)
            if (!isCurrent(gen, tvId)) return
        }
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) {
            it.copy(
                sourcesImport = SourcesImportSummary(
                    added = added,
                    alreadyFollowed = alreadyFollowed,
                    skipped = file.skipped + skipped,
                    filtersDropped = file.filtersDropped,
                ),
                sourcesAdded = it.sourcesAdded + added,
            )
        }
        val parsed = readSources()
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(sources = parsed ?: it.sources) }
    }

    /** `source_add` for an entry that names an installed sideloaded app; null when it can't be built. */
    private fun importAddCommand(entry: SourceListEntry, sdk: Int): String? {
        val pkg = entry.pkg ?: return null
        return try {
            TvCommands.callSourceAdd(pkg, entry.url, sdk)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * `source_add_new` for an entry that names no installed app; null when it can't be built.
     * The entry's package travels as the expected package when it is a valid
     * package name, so a release that ships another app is refused later
     * instead of linked. Anything else keeps the old behavior: no package.
     */
    private fun importAddNewCommand(entry: SourceListEntry, sdk: Int): String? {
        return try {
            TvCommands.callSourceAddNew(entry.url, sdk, entry.pkg?.takeIf { PackageNames.isValid(it) })
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** A followed row's kind, or null when this Companion doesn't know it yet (a newer TV). */
    private fun rowKind(row: RemoteSource): SourceKind? =
        SourceKind.entries.firstOrNull { it.name.equals(row.sourceKind, ignoreCase = true) }

    /**
     * True when [url]/[pkg] names an already followed source: F-Droid rows share one
     * URL across apps, so the package joins the comparison there. Direct links compare
     * without query and fragment, like the TV's rows.
     */
    private fun isFollowedEntry(kind: SourceKind?, url: String, pkg: String?, followed: Set<String>): Boolean {
        if (importIdentityKey(kind, url, pkg) in followed) return true
        if (kind != SourceKind.DIRECT_URL) return false
        val bare = url.substringBefore('?').substringBefore('#')
        return followed.any { it.substringBefore('?').substringBefore('#') == bare }
    }

    /** Applies a remembered pre-release choice to every re-read row that was just added. */
    private suspend fun applyImportPrereleases(
        peer: TrustGatedSession,
        sources: List<RemoteSource>?,
        keys: List<String>,
    ) {
        if (sources == null) return
        val wanted = keys.toSet()
        for (row in sources) {
            // A kind this Companion doesn't know yet (a newer TV) is left alone, never a crash.
            val kind = rowKind(row) ?: continue
            if (!isFollowedEntry(kind, row.url, row.pkg, wanted)) continue
            val command = try {
                TvCommands.callSourceSet(row.id, prerelease = true, filter = null)
            } catch (_: IllegalArgumentException) {
                continue
            }
            try {
                withContext(io) { peer.runAction(command) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: TvNoLongerTrusted) {
                return
            } catch (_: Exception) {
                // A failed pre-release switch changes no counts.
            }
        }
    }

    /** The TV's sources as a source list file, from the rows already shown; null before they are read. */
    fun sourceListExport(): SourceListExportFile? {
        val sources = _state.value?.sources ?: return null
        val labels = _state.value?.apps?.rows?.associate { it.pkg to it.label } ?: emptyMap()
        return SourceListFile.export(sources, labels)
    }

    /** Reports a file the page can't import: too big to read. */
    fun sourceListFileTooBig(tvId: String) {
        showNotice(
            remoteJobKey(RemoteWire.TOPIC_SOURCES, ACTION_SOURCE_LIST_IMPORT),
            UiText.Res(Res.string.tv_sources_import_too_big),
            tvId = tvId,
        )
    }

    /** Reports a finished export: how many sources were saved, and how many were left out. */
    fun sourceListSaved(tvId: String, saved: Int, skipped: Int) {
        showNotice(
            remoteJobKey(RemoteWire.TOPIC_SOURCES, ACTION_SOURCE_LIST_EXPORT),
            UiText.Res(Res.string.tv_sources_export_done, listOf(saved)),
            tvId = tvId,
        )
        if (skipped > 0) {
            showNotice(
                remoteJobKey(RemoteWire.TOPIC_SOURCES, ACTION_SOURCE_LIST_EXPORT_SKIPPED),
                UiText.Res(Res.string.tv_sources_export_list_skipped, listOf(skipped)),
                tvId = tvId,
            )
        }
    }

    /** Reports an export whose file couldn't be written. */
    fun sourceListSaveFailed(tvId: String) {
        showNotice(
            remoteJobKey(RemoteWire.TOPIC_SOURCES, ACTION_SOURCE_LIST_EXPORT),
            UiText.Res(Res.string.tv_sources_export_failed),
            tvId = tvId,
        )
    }

    /** Turns Auto-start helper on. */
    fun recoveryOn() {
        if (session == null) return
        runJob(RemoteWire.TOPIC_RECOVERY, TvCommands.CALL_RECOVERY_ON, RemoteWire.ACTION_RECOVERY_ON)
    }

    /**
     * Turns Auto-start helper off. The TV acknowledges synchronously (no job slot), so this
     * re-reads recovery itself and never shows a restart notice: when the TV process restarts
     * right after acknowledging OFF, the session reopens once and re-reads cleanly.
     */
    fun recoveryOff() {
        val tvId = shown?.first ?: return
        val gen = generation
        val key = remoteJobKey(RemoteWire.TOPIC_RECOVERY, RemoteWire.ACTION_RECOVERY_OFF)
        if (key in (_state.value?.running ?: emptySet())) return
        updateFor(tvId) { it.copy(running = it.running + key) }
        active += scope.launch {
            try {
                val peer = session ?: return@launch
                val result = try {
                    withContext(io) { TvCommands.parseContentCallResult(peer.runAction(TvCommands.CALL_RECOVERY_OFF)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                when (result) {
                    is ContentCallResult.Unsupported -> updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                    is ContentCallResult.Error -> when (result.error) {
                        RemoteWire.ERR_UNKNOWN_METHOD ->
                            updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                        RemoteWire.ERR_BUSY -> showNotice(key, UiText.Res(Res.string.tv_page_busy), gen, tvId)
                        else -> showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                    }
                    is ContentCallResult.Ok -> {
                        val clean = try {
                            rereadStrict(
                                refreshNamesFor(
                                    RemoteWire.TOPIC_RECOVERY,
                                    RemoteWire.ACTION_RECOVERY_OFF,
                                    _state.value?.api ?: 0,
                                ),
                                gen,
                                tvId,
                            )
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                        if (!clean) {
                            cancelSessionOnly()
                            val reopened = try {
                                shown?.let { openGated(it.first, gen) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (reopened == null || !isCurrent(gen, tvId)) {
                                if (isCurrent(gen, tvId)) {
                                    updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
                                }
                                return@launch
                            }
                            session = reopened
                            try {
                                rereadStrict(
                                    refreshNamesFor(
                                        RemoteWire.TOPIC_RECOVERY,
                                        RemoteWire.ACTION_RECOVERY_OFF,
                                        _state.value?.api ?: 0,
                                    ),
                                    gen,
                                    tvId,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                if (isCurrent(gen, tvId)) {
                                    updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
                                }
                            }
                        }
                    }
                    null -> showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                }
            } finally {
                if (isCurrent(gen, tvId)) {
                    updateFor(tvId) { it.copy(running = it.running - key) }
                }
            }
        }
    }

    /**
     * Opens one app's page: remembers the package and reads its row. Never runs on
     * an api 2 TV, which has no app topic.
     */
    fun openApp(pkg: String) {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_APPS) return
        updateFor(tvId) { it.copy(openApp = pkg, appDetail = null, ops = null) }
        val gen = generation
        active += scope.launch {
            readAppIntoState(pkg, gen, tvId)
            if (!isCurrent(gen, tvId) || _state.value?.openApp != pkg) return@launch
            if ((_state.value?.api ?: 0) >= RemoteWire.API_LEVEL_STORAGE) {
                refreshState(pkg)
                loadOps(pkg)
            }
        }
    }

    /** Leaves the app page; the per-TV page keeps its cached rows. */
    fun closeApp() {
        val tvId = shown?.first ?: return
        updateFor(tvId) { it.copy(openApp = null, appDetail = null, ops = null) }
    }

    /**
     * Reads one app's compile state again. Never sent below API 7.
     * Opening an app page calls this once.
     */
    fun refreshState(pkg: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_STORAGE) return
        runJob(
            RemoteWire.stateRefreshTopic(pkg),
            TvCommands.callStateRefresh(pkg),
            RemoteWire.ACTION_STATE_REFRESH,
        )
    }

    /** Reads one app's History. Never sent below API 7. */
    fun loadOps(pkg: String) {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_STORAGE) return
        val gen = generation
        active += scope.launch {
            val parsed = readOps(pkg)
            if (!isCurrent(gen, tvId) || _state.value?.openApp != pkg) return@launch
            updateFor(tvId) { it.copy(ops = parsed ?: it.ops) }
        }
    }

    /** Clears one app's History, then reads `/ops` again. Never sent below API 7. */
    fun clearOps(pkg: String) {
        if (session == null) return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_STORAGE) return
        runJob(RemoteWire.TOPIC_OPS, TvCommands.callOpsClear(pkg), RemoteWire.METHOD_OPS_CLEAR)
    }

    /**
     * Reads the Storage list. A loading head keeps the previous rows and, when none are
     * shown yet, reads again. Never sent below API 7.
     */
    fun loadStorage() {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_STORAGE) return
        val gen = generation
        active += scope.launch {
            var parsed: RemoteStorage? = null
            var attempt = 0
            while (attempt <= MAX_LOADING_RETRIES) {
                parsed = readStorage()
                if (parsed != null || !isCurrent(gen, tvId)) break
                if (_state.value?.storage != null) break
                delay(LOADING_RETRY_MS)
                if (!isCurrent(gen, tvId)) break
                attempt++
            }
            if (!isCurrent(gen, tvId)) return@launch
            updateFor(tvId) { it.copy(storage = parsed ?: it.storage) }
        }
    }

    /** Re-reads My Apps, its history and the settings, without running Check-up refresh. */
    fun refreshApps() {
        val tvId = shown?.first ?: return
        if ((_state.value?.api ?: 0) < RemoteWire.API_LEVEL_APPS) return
        val gen = generation
        active += scope.launch {
            val peer = session ?: return@launch
            val apps = readTool(peer, TvCommands.QUERY_APPS, ::parseApps)
            val history = readTool(peer, TvCommands.QUERY_HISTORY, ::parseHistory)
            val about = readTool(peer, TvCommands.QUERY_ABOUT, ::parseAbout)
            val app = readAppDetail(peer)
            if (!isCurrent(gen, tvId)) return@launch
            updateFor(tvId) {
                it.copy(
                    apps = apps ?: it.apps,
                    history = history ?: it.history,
                    about = about ?: it.about,
                    appDetail = app ?: it.appDetail,
                )
            }
        }
    }

    /** Ticks or unticks one app's keep box, like the TV's My Apps row. */
    fun keepToggle(pkg: String, keep: Boolean) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APPS, TvCommands.callKeepSet(pkg, keep), RemoteWire.METHOD_KEEP_SET)
    }

    /** Sets the Auto-optimize mode. */
    fun setAutoMode(mode: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APPS, TvCommands.callAutoMode(mode), RemoteWire.METHOD_AUTO_MODE)
    }

    /** Sets the Auto-optimize free-space floor, like the TV's picker. */
    fun setCompileFloor(floor: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APPS, TvCommands.callCompileFloor(floor), RemoteWire.METHOD_COMPILE_FLOOR)
    }

    /** Turns learned compile picks on or off, like the TV's Auto-optimize switch. */
    fun setAutoLearned(on: Boolean) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APPS, TvCommands.callAutoLearned(on), RemoteWire.METHOD_AUTO_LEARNED)
    }

    /** Sets or clears one app's manual compile-mode override (`auto`, `speed`, or `speed_profile`). */
    fun setAppMode(pkg: String, mode: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APP, TvCommands.callAppMode(pkg, mode), RemoteWire.METHOD_APP_MODE)
    }

    /** Measures one app's launch time now, resetting it first like the TV's Measure now. */
    fun measureLaunch(pkg: String) {
        if (session == null) return
        runJob(RemoteWire.JOB_TOPIC_LAUNCH, TvCommands.callLaunchMeasure(pkg), RemoteWire.ACTION_LAUNCH_MEASURE)
    }

    /** Times one app's launch before and after a compile, like the TV's timed Start compile. */
    fun timedCompile(pkg: String, mode: String) {
        if (session == null) return
        runJob(
            RemoteWire.JOB_TOPIC_LAUNCH,
            TvCommands.callLaunchCompileTimed(pkg, mode),
            RemoteWire.ACTION_LAUNCH_TIMED,
        )
    }

    /** Runs the measured speed experiment for the current Home holder. */
    fun trySpeed(pkg: String) {
        if (session == null) return
        runJob(RemoteWire.JOB_TOPIC_LAUNCH, TvCommands.callTrySpeed(pkg), RemoteWire.ACTION_TRY_SPEED)
    }

    /** Sends the stored launch result for one app. */
    fun shareLaunch(pkg: String) {
        if (session == null) return
        runJob(RemoteWire.JOB_TOPIC_SHARE, TvCommands.callShareLaunch(pkg), RemoteWire.ACTION_SHARE_SEND)
    }

    /**
     * Starts or stops reading launch times, like the TV's About toggle. Turning reading on
     * may need the READ_LOGS grant, which restarts the app; like Auto-start helper off, the
     * intent is already persisted, so the page reopens once and re-reads instead of failing.
     */
    fun setLaunchReading(on: Boolean) {
        val tvId = shown?.first ?: return
        val gen = generation
        val key = remoteJobKey(RemoteWire.TOPIC_ABOUT, RemoteWire.METHOD_LAUNCH_READING)
        if (key in (_state.value?.running ?: emptySet())) return
        updateFor(tvId) { it.copy(running = it.running + key) }
        active += scope.launch {
            try {
                val peer = session ?: return@launch
                val result = try {
                    withContext(io) {
                        TvCommands.parseContentCallResult(peer.runAction(TvCommands.callLaunchReading(on)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                when (result) {
                    is ContentCallResult.Unsupported -> updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                    is ContentCallResult.Error -> when (result.error) {
                        RemoteWire.ERR_UNKNOWN_METHOD ->
                            updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                        RemoteWire.ERR_BUSY -> showNotice(key, UiText.Res(Res.string.tv_page_busy), gen, tvId)
                        else -> showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                    }
                    is ContentCallResult.Ok -> rereadWithReopen(
                        refreshNamesFor(
                            RemoteWire.TOPIC_ABOUT,
                            RemoteWire.METHOD_LAUNCH_READING,
                            _state.value?.api ?: 0,
                        ),
                        gen,
                        tvId,
                    )
                    null -> showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                }
            } finally {
                if (isCurrent(gen, tvId)) {
                    updateFor(tvId) { it.copy(running = it.running - key) }
                }
            }
        }
    }

    /** Turns the daily launch-time sharing on or off, like the TV's About switch. */
    fun setShareLaunches(on: Boolean) {
        if (session == null) return
        runJob(
            RemoteWire.TOPIC_ABOUT,
            TvCommands.callShareLaunches(on),
            RemoteWire.METHOD_SHARE_LAUNCHES,
        )
    }

    /** Removes every result this TV shared. */
    fun removeShared() {
        if (session == null) return
        runJob(RemoteWire.JOB_TOPIC_SHARE, TvCommands.CALL_REMOVE_SHARED, RemoteWire.ACTION_SHARE_REMOVE)
    }

    /** Compiles one app without changing its keep flag, using the TV's effective compile target. */
    fun compileApp(pkg: String) {
        if (session == null) return
        runJob(
            RemoteWire.TOPIC_APP,
            TvCommands.callCompilePackage(pkg, keepOptimized = false),
            ACTION_COMPILE,
        )
    }

    /** Drops one app's compiled code; the page confirms first, like the TV. */
    fun resetApp(pkg: String) {
        if (session == null) return
        runJob(RemoteWire.TOPIC_APP, TvCommands.callResetPackage(pkg), ACTION_RESET)
    }

    /**
     * Re-reads topics with a reopen when the TV restarted mid-call: Auto-start helper off and
     * launch reading on both persist before the restart, so a gone session reopens once and
     * re-reads cleanly instead of reading as a lost job.
     */
    private suspend fun rereadWithReopen(names: Set<String>, gen: Long, tvId: String) {
        val clean = try {
            rereadStrict(names, gen, tvId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!clean) {
            cancelSessionOnly()
            val reopened = try {
                shown?.let { openGated(it.first, gen) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (reopened == null || !isCurrent(gen, tvId)) {
                if (isCurrent(gen, tvId)) {
                    updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
                }
                return
            }
            session = reopened
            try {
                rereadStrict(names, gen, tvId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isCurrent(gen, tvId)) {
                    updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
                }
            }
        }
    }

    private fun cancelActive() {
        active.forEach { it.cancel() }
        active.clear()
        session?.let { runCatching { it.close() } }
        session = null
    }

    private suspend fun load(gen: Long) {
        val (tvId, _) = shown ?: return
        try {
            loadOnce(tvId, gen)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // One reopen, like the Home poll's single retry, then the page says what is true.
            cancelSessionOnly()
            try {
                loadOnce(tvId, gen)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cancelSessionOnly()
                updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
            }
        }
    }

    private fun cancelSessionOnly() {
        session?.let { runCatching { it.close() } }
        session = null
    }

    private suspend fun loadOnce(tvId: String, gen: Long) {
        val peer = openGated(tvId, gen)
        if (peer == null) {
            updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
            return
        }
        session = peer
        val activity = parseActivityRow(withContext(io) { peer.run(TvCommands.STATUS_QUERY) })
        if (activity == null) {
            cancelSessionOnly()
            updateError(UiText.Res(Res.string.tv_page_cant_reach), gen, tvId)
            return
        }
        if (activity.api < RemoteWire.API_LEVEL_CHECKUP) {
            cancelSessionOnly()
            if (!isCurrent(gen, tvId)) return
            updateFor(tvId) {
                it.copy(api = activity.api, loading = false, error = UiText.Res(Res.string.tv_page_needs_update))
            }
            return
        }
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(api = activity.api) }
        val checkup = readCheckup(peer, tvId)
        if (!isCurrent(gen, tvId)) return
        val health = readHealth(peer)
        if (!isCurrent(gen, tvId)) return
        if (activity.api < RemoteWire.API_LEVEL_TOOLS) {
            // An api 1 TV has no Tools topics: keep its session, load only Check-up and health,
            // and never send a Tools query.
            updateFor(tvId) {
                it.copy(
                    checkup = checkup ?: it.checkup,
                    health = health,
                    loading = false,
                    error = if (health == null) UiText.Res(Res.string.tv_page_cant_reach) else it.error,
                )
            }
            return
        }
        val space = readTool(peer, TvCommands.QUERY_SPACE, ::parseSpace)
        val animations = readTool(peer, TvCommands.QUERY_ANIMATIONS, ::parseAnimations)
        val home = readTool(peer, TvCommands.QUERY_HOME, ::parseHome)
        val recovery = readTool(peer, TvCommands.QUERY_RECOVERY, ::parseRecovery)
        val apps = if (activity.api >= RemoteWire.API_LEVEL_APPS) {
            readTool(peer, TvCommands.QUERY_APPS, ::parseApps)
        } else null
        val history = if (activity.api >= RemoteWire.API_LEVEL_APPS) {
            readTool(peer, TvCommands.QUERY_HISTORY, ::parseHistory)
        } else null
        val about = if (activity.api >= RemoteWire.API_LEVEL_APPS) {
            readTool(peer, TvCommands.QUERY_ABOUT, ::parseAbout)
        } else null
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) {
            it.copy(
                checkup = checkup ?: it.checkup,
                health = health,
                space = space ?: it.space,
                animations = animations ?: it.animations,
                home = home ?: it.home,
                recovery = recovery ?: it.recovery,
                apps = apps ?: it.apps,
                history = history ?: it.history,
                about = about ?: it.about,
                loading = false,
                error = if (health == null) UiText.Res(Res.string.tv_page_cant_reach) else it.error,
            )
        }
        retryLoadingTools(peer, gen, tvId)
    }

    /**
     * A cold TV may still report a loading tool while it starts: re-read those topics without
     * ever failing the page. A malformed or failed topic stays null instead and never blanks
     * Check-up, Box health, or the other tools.
     */
    private suspend fun retryLoadingTools(peer: TvSession, gen: Long, tvId: String) {
        repeat(MAX_LOADING_RETRIES) {
            val current = _state.value
            if (current?.tvId != tvId) return
            val needAnimations = current.animations?.level == RemoteWire.ANIM_LOADING
            val needHome = current.home?.state == RemoteWire.STATE_LOADING
            val needApps = (current.api ?: 0) >= RemoteWire.API_LEVEL_APPS && current.apps == null
            val needAbout = (current.api ?: 0) >= RemoteWire.API_LEVEL_APPS && current.about == null
            if (!needAnimations && !needHome && !needApps && !needAbout) return
            delay(LOADING_RETRY_MS)
            if (!isCurrent(gen, tvId)) return
            val animations = if (needAnimations) readTool(peer, TvCommands.QUERY_ANIMATIONS, ::parseAnimations) else null
            val home = if (needHome) readTool(peer, TvCommands.QUERY_HOME, ::parseHome) else null
            val apps = if (needApps) readTool(peer, TvCommands.QUERY_APPS, ::parseApps) else null
            val history = if (needApps) readTool(peer, TvCommands.QUERY_HISTORY, ::parseHistory) else null
            val about = if (needAbout) readTool(peer, TvCommands.QUERY_ABOUT, ::parseAbout) else null
            if (!isCurrent(gen, tvId)) return
            updateFor(tvId) {
                it.copy(
                    animations = animations ?: it.animations,
                    home = home ?: it.home,
                    apps = apps ?: it.apps,
                    history = history ?: it.history,
                    about = about ?: it.about,
                )
            }
        }
    }

    /** Reads one app's row into state, retrying a cold TV like a loading tool. */
    private suspend fun readAppIntoState(pkg: String, gen: Long, tvId: String) {
        repeat(MAX_LOADING_RETRIES + 1) { attempt ->
            val peer = session
            val parsed = if (peer == null) {
                null
            } else {
                try {
                    val rows = parseRemoteRows(withContext(io) { peer.run(TvCommands.queryApp(pkg)) })
                    rows?.let(::parseAppDetail)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            if (!isCurrent(gen, tvId) || _state.value?.openApp != pkg) return
            if (parsed != null) {
                updateFor(tvId) { it.copy(appDetail = parsed) }
                return
            }
            if (attempt < MAX_LOADING_RETRIES) delay(LOADING_RETRY_MS)
        }
    }

    /** Reads the open app's row, or null when no app page is open. */
    private suspend fun readAppDetail(peer: TvSession): RemoteAppDetail? {
        val pkg = _state.value?.openApp ?: return null
        return try {
            val rows = parseRemoteRows(withContext(io) { peer.run(TvCommands.queryApp(pkg)) })
            rows?.let(::parseAppDetail)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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

    private suspend fun readCheckup(peer: TvSession, tvId: String): RemoteCheckup? {
        repeat(MAX_LOADING_RETRIES + 1) { attempt ->
            val parsed = parseCheckup(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_CHECKUP) }) ?: emptyList())
            if (parsed != RemoteCheckup.Loading) return parsed
            updateFor(tvId) { it.copy(checkup = RemoteCheckup.Loading) }
            if (attempt < MAX_LOADING_RETRIES) delay(LOADING_RETRY_MS)
        }
        return RemoteCheckup.Loading
    }

    /** Reads one Tools topic in isolation: transport or parse failure reads as null, never fatal. */
    private suspend fun <T> readTool(
        peer: TvSession,
        query: String,
        parse: (List<Map<String, String>>) -> T?,
    ): T? {
        return try {
            val rows = parseRemoteRows(withContext(io) { peer.run(query) }) ?: return null
            parse(rows)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun readCheckupOnce(peer: TvSession): RemoteCheckup? {
        return try {
            parseCheckup(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_CHECKUP) }) ?: emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun readHealthOnce(peer: TvSession): RemoteHealth? {
        return try {
            parseHealth(parseRemoteRows(withContext(io) { peer.run(TvCommands.QUERY_HEALTH) }) ?: emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Reads the Extras list into state. A null or unparseable answer to a non-null variant means
     * the TV rejected that invalidated variant: clear it, re-read the default view, and never
     * retry a write. A transport error keeps the previous list and stops loading.
     */
    private suspend fun readExtrasIntoState(queryVariant: String?, gen: Long, tvId: String, clearInvalidated: Boolean) {
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(extrasLoading = true) }
        val peer = session
        if (peer == null) {
            if (isCurrent(gen, tvId)) updateFor(tvId) { it.copy(extrasLoading = false) }
            return
        }
        val output = try {
            withContext(io) { peer.run(TvCommands.queryExtras(queryVariant)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (isCurrent(gen, tvId)) updateFor(tvId) { it.copy(extrasLoading = false) }
            return
        }
        val parsed = parseRemoteRows(output)?.let(::parseExtras)
        if (!isCurrent(gen, tvId)) return
        if (parsed == null) {
            if (clearInvalidated) {
                updateFor(tvId) { it.copy(selectedExtrasVariant = null) }
                readExtrasIntoState(null, gen, tvId, clearInvalidated = false)
            } else {
                updateFor(tvId) { it.copy(extrasLoading = false) }
            }
            return
        }
        updateFor(tvId) { it.copy(extras = parsed, extrasLoading = false) }
        if (parsed.match == RemoteWire.STATE_LOADING) {
            repeat(MAX_LOADING_RETRIES) {
                delay(LOADING_RETRY_MS)
                if (!isCurrent(gen, tvId)) return
                val again = try {
                    withContext(io) { session?.run(TvCommands.queryExtras(queryVariant)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val reread = again?.let { parseRemoteRows(it) }?.let(::parseExtras) ?: return
                if (!isCurrent(gen, tvId)) return
                updateFor(tvId) { it.copy(extras = reread) }
                if (reread.match != RemoteWire.STATE_LOADING) return
            }
        }
    }

    private fun runJob(
        topic: String,
        command: String,
        action: String,
        key: String = remoteJobKey(topic, action),
    ) = runJob(topic, action, key = key) { command }

    /** Runs one TV action; [command] builds it in the job's session, and null fails the job. */
    private fun runJob(
        topic: String,
        action: String,
        key: String = remoteJobKey(topic, action),
        command: suspend (TrustGatedSession) -> String?,
    ) {
        val gen = generation
        val tvId = shown?.first ?: return
        if (key in (_state.value?.running ?: emptySet())) return
        updateFor(tvId) { it.copy(running = it.running + key) }
        active += scope.launch {
            var polled = false
            try {
                val peer = session ?: return@launch
                val result = try {
                    withContext(io) { command(peer)?.let { TvCommands.parseContentCallResult(peer.runAction(it)) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                when (result) {
                    is ContentCallResult.Unsupported -> updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                    is ContentCallResult.Error -> when (result.error) {
                        RemoteWire.ERR_UNKNOWN_METHOD ->
                            updateError(UiText.Res(Res.string.tv_page_needs_update), gen, tvId)
                        RemoteWire.ERR_BUSY -> showNotice(key, UiText.Res(Res.string.tv_page_busy), gen, tvId)
                        RemoteWire.ERR_NOT_SHOWING -> onNotShowing(topic, action, gen, tvId)
                        RemoteWire.CODE_NO_LEARNED -> showNotice(key, UiText.Res(Res.string.tv_learned_none), gen, tvId)
                        else -> {
                            // The TV refuses a duplicate or a full list the same way, without saying why.
                            if (topic == RemoteWire.TOPIC_SOURCES &&
                                (action == RemoteWire.METHOD_SOURCE_ADD || action == RemoteWire.METHOD_SOURCE_ADD_NEW) &&
                                result.error == RemoteWire.ERR_INVALID_ARG
                            ) {
                                showNotice(key, UiText.Res(Res.string.tv_sources_add_refused), gen, tvId)
                            } else if (topic == RemoteWire.TOPIC_SOURCES &&
                                action == RemoteWire.METHOD_SOURCE_LINK &&
                                result.error == RemoteWire.ERR_INVALID_ARG
                            ) {
                                showNotice(key, UiText.Res(Res.string.tv_sources_link_refused), gen, tvId)
                            } else {
                                showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                            }
                        }
                    }
                    is ContentCallResult.Ok -> {
                        if (topic == RemoteWire.TOPIC_SOURCES &&
                            (action == RemoteWire.METHOD_SOURCE_ADD || action == RemoteWire.METHOD_SOURCE_ADD_NEW)
                        ) {
                            showNotice(key, UiText.Res(Res.string.tv_sources_added), gen, tvId)
                            if (isCurrent(gen, tvId)) updateFor(tvId) { it.copy(sourcesAdded = it.sourcesAdded + 1) }
                        }
                        if (result.job == null) {
                            rereadFor(topic, action, gen, tvId)
                        } else {
                            polled = true
                            pollJob(peer, topic, action, gen, tvId, key)
                        }
                    }
                    null -> showNotice(key, UiText.Res(Res.string.tv_page_failed), gen, tvId)
                }
            } finally {
                if (!polled && isCurrent(gen, tvId)) {
                    updateFor(tvId) { it.copy(running = it.running - key) }
                }
            }
        }
    }

    private suspend fun onNotShowing(topic: String, action: String, gen: Long, tvId: String) {
        if (topic == RemoteWire.TOPIC_EXTRAS) {
            updateFor(tvId) { it.copy(selectedExtrasVariant = null) }
            readExtrasIntoState(null, gen, tvId, clearInvalidated = false)
            rereadNames(setOf(RemoteWire.TOPIC_HOME), gen, tvId)
        } else {
            rereadFor(topic, action, gen, tvId)
        }
    }

    private suspend fun pollJob(
        peer: TvSession,
        topic: String,
        action: String,
        gen: Long,
        tvId: String,
        key: String,
    ) {
        var failures = 0
        while (true) {
            delay(JOB_POLL_MS)
            val rows = try {
                val output = withContext(io) { peer.run(TvCommands.QUERY_JOBS) }
                // Jobs has no head row: blank output is an empty slot list, not a failure.
                parseJobs(parseRemoteRows(output) ?: emptyList())
            } catch (e: CancellationException) {
                throw e
            } catch (_: TvNoLongerTrusted) {
                return
            } catch (_: Exception) {
                null
            }
            if (rows == null) {
                failures++
                if (failures < MAX_POLL_FAILURES) continue
                onJobGone(topic, action, gen, tvId, key, lostContact = true)
                return
            }
            failures = 0
            val slot = rows.firstOrNull { it.topic == topic && it.action == action }
            if (slot == null) {
                onJobGone(topic, action, gen, tvId, key)
                return
            }
            if (!slot.running) {
                if (!isCurrent(gen, tvId)) return
                updateFor(tvId) { it.copy(running = it.running - key) }
                if (slot.code == RemoteWire.ERR_NOT_SHOWING) {
                    onNotShowing(topic, action, gen, tvId)
                    return
                }
                doneNotice(topic, action, slot.code, slot.bytes, slot.count, slot.failedCount)
                    ?.let { showNotice(key, it, gen, tvId) }
                rereadFor(topic, action, gen, tvId)
                return
            }
        }
    }

    /**
     * A job the phone saw running is gone: its slot vanished, or the TV went silent for
     * [MAX_POLL_FAILURES] polls. Either way the process restarted (or the link did) and the
     * result with it, except for Auto-start helper off, whose synchronous acknowledgment is
     * re-read cleanly instead.
     */
    private suspend fun onJobGone(
        topic: String,
        action: String,
        gen: Long,
        tvId: String,
        key: String,
        lostContact: Boolean = false,
    ) {
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(running = it.running - key) }
        if (topic == RemoteWire.TOPIC_RECOVERY && action == RemoteWire.ACTION_RECOVERY_OFF) {
            rereadFor(topic, action, gen, tvId)
        } else {
            // A silent TV may only have dropped the link, so say just that.
            val notice = if (lostContact) Res.string.tv_page_lost_contact else Res.string.tv_page_restarted
            showNotice(key, UiText.Res(notice), gen, tvId)
            rereadFor(topic, action, gen, tvId)
        }
    }

    private fun doneNotice(
        topic: String,
        action: String,
        code: String,
        bytes: Long?,
        count: Int?,
        failedCount: Int?,
    ): UiText? {
        // Launch runs reread into the app page, which shows the new numbers; the Timed compile,
        // measure and Try speed notices would only repeat them.
        if (topic == RemoteWire.JOB_TOPIC_LAUNCH) return null
        // A sent result reads as Shared on the app page; a removed one gets one confirmation.
        if (topic == RemoteWire.JOB_TOPIC_SHARE && action == RemoteWire.ACTION_SHARE_SEND) {
            return if (code == RemoteWire.CODE_FAILED) {
                UiText.Res(Res.string.tv_share_failed)
            } else {
                null
            }
        }
        if (topic == RemoteWire.JOB_TOPIC_SHARE && action == RemoteWire.ACTION_SHARE_REMOVE &&
            code == RemoteWire.CODE_OK
        ) {
            return UiText.Res(Res.string.tv_remove_shared_done)
        }
        if (topic == RemoteWire.JOB_TOPIC_SHARE && action == RemoteWire.ACTION_SHARE_REMOVE) {
            return UiText.Res(Res.string.tv_remove_shared_failed)
        }
        if (topic == RemoteWire.TOPIC_APP && action == ACTION_RESET) {
            return if (code == RemoteWire.CODE_OK) {
                UiText.Res(Res.string.tv_app_reset_done)
            } else {
                UiText.Res(Res.string.tv_app_reset_failed)
            }
        }
        if (topic == RemoteWire.TOPIC_EXTRAS && code == RemoteWire.CODE_OK &&
            (action == RemoteWire.ACTION_EXTRAS_OFF ||
                action == RemoteWire.ACTION_EXTRAS_ON ||
                action == RemoteWire.ACTION_EXTRAS_RESTORE_ALL)
        ) {
            return extrasDoneNotice(action, count, failedCount)
        }
        if (topic == RemoteWire.TOPIC_HOME) {
            when (code) {
                RemoteWire.CODE_OK -> return if (action == RemoteWire.ACTION_HOME_BACK) {
                    UiText.Res(Res.string.tv_home_restored)
                } else {
                    UiText.Res(Res.string.tv_home_changed)
                }
                RemoteWire.CODE_COULDNT_CHANGE_GOOGLE_TV ->
                    return UiText.Res(Res.string.tv_home_couldnt_change_google_tv)
                RemoteWire.CODE_COULDNT_CHANGE -> return UiText.Res(Res.string.tv_home_couldnt_change)
                RemoteWire.CODE_NO_ORIGINAL -> return UiText.Res(Res.string.tv_home_no_original)
                RemoteWire.CODE_STOCK_DISABLED_ELSEWHERE ->
                    return UiText.Res(Res.string.tv_home_stock_disabled_elsewhere)
                RemoteWire.CODE_FIRE_OS -> return UiText.Res(Res.string.tv_home_fire_os)
                RemoteWire.CODE_REFUSED -> return UiText.Res(Res.string.tv_home_refused)
            }
        }
        if (topic == RemoteWire.TOPIC_SOURCES && action == RemoteWire.METHOD_SOURCE_LINK) {
            return if (code == RemoteWire.CODE_OK) {
                null
            } else {
                UiText.Res(Res.string.tv_sources_link_refused)
            }
        }
        if (topic == RemoteWire.TOPIC_SOURCES && action == RemoteWire.ACTION_SOURCES_CHECK &&
            code == RemoteWire.CODE_OK
        ) {
            val done = count ?: 0
            return if (done > 0) {
                UiText.Plural(Res.plurals.tv_sources_checked, done, listOf(done))
            } else {
                UiText.Res(Res.string.tv_sources_check_none)
            }
        }
        if (topic == RemoteWire.TOPIC_ANIMATIONS && code == RemoteWire.CODE_REFUSED) {
            return UiText.Res(Res.string.tv_animations_refused)
        }
        if (topic == RemoteWire.TOPIC_RECOVERY && action == RemoteWire.ACTION_RECOVERY_ON) {
            when (code) {
                RemoteWire.CODE_NEEDS_PAIRING -> return UiText.Res(Res.string.tv_reboot_pair_first)
                RemoteWire.CODE_NEEDS_LOCATION_SETTING -> return UiText.Res(Res.string.tv_reboot_location_off)
                RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_PROMPT ->
                    return UiText.Res(Res.string.tv_reboot_always_allow_prompt)
                RemoteWire.CODE_NEEDS_ALWAYS_ALLOW_TOGGLE ->
                    return UiText.Res(Res.string.tv_reboot_always_allow_toggle)
                RemoteWire.CODE_NO_WIFI_OR_OLD_ANDROID -> return UiText.Res(Res.string.tv_reboot_need_wifi)
                RemoteWire.CODE_GRANT_FAILED -> return UiText.Res(Res.string.tv_reboot_grant_failed)
            }
        }
        return when (code) {
            RemoteWire.CODE_FREED -> UiText.Res(Res.string.tv_checkup_done_freed, listOf(remoteBytes(bytes ?: 0L)))
            RemoteWire.CODE_QUEUED -> UiText.Plural(Res.plurals.tv_checkup_done_queued, count ?: 0, listOf(count ?: 0))
            RemoteWire.CODE_RESTORED -> UiText.Res(Res.string.tv_checkup_done_restored)
            RemoteWire.CODE_HELPER_DOWN -> UiText.Res(Res.string.tv_checkup_done_helper_down)
            RemoteWire.CODE_HELPER_OUTDATED -> UiText.Res(Res.string.tv_checkup_done_helper_outdated)
            RemoteWire.CODE_PROTECTION_FAILED -> UiText.Res(Res.string.tv_extras_protection_check_failed)
            RemoteWire.CODE_REFUSED -> UiText.Res(Res.string.tv_checkup_done_refused)
            RemoteWire.CODE_FAILED -> UiText.Res(Res.string.tv_page_failed)
            RemoteWire.ERR_BUSY -> UiText.Res(Res.string.tv_page_busy)
            else -> null
        }
    }

    private fun extrasDoneNotice(action: String, count: Int?, failedCount: Int?): UiText {
        val done = count ?: 0
        val base = when (action) {
            RemoteWire.ACTION_EXTRAS_ON -> UiText.Plural(Res.plurals.tv_extras_turned_on, done, listOf(done))
            RemoteWire.ACTION_EXTRAS_RESTORE_ALL ->
                UiText.Plural(Res.plurals.tv_extras_turned_back_on, done, listOf(done))
            else -> UiText.Plural(Res.plurals.tv_extras_turned_off, done, listOf(done))
        }
        val failed = failedCount ?: 0
        if (failed <= 0) return base
        return UiText.Res(
            Res.string.tv_extras_outcome_with_failed,
            listOf(base, UiText.Plural(Res.plurals.tv_extras_failed_count, failed, listOf(failed))),
        )
    }

    /**
     * Re-reads the topics one action touches. Check-up refresh also re-reads the fast Tools;
     * Extras is only ever re-read through [showExtras] / [refreshExtras], so the page stays fast.
     */
    private fun refreshNamesFor(topic: String, action: String, api: Int): Set<String> = when (topic) {
        RemoteWire.TOPIC_CHECKUP ->
            if (action == RemoteWire.ACTION_REFRESH && api >= RemoteWire.API_LEVEL_TOOLS) {
                setOf(
                    RemoteWire.TOPIC_CHECKUP,
                    RemoteWire.TOPIC_HEALTH,
                    RemoteWire.TOPIC_SPACE,
                    RemoteWire.TOPIC_ANIMATIONS,
                    RemoteWire.TOPIC_HOME,
                    RemoteWire.TOPIC_RECOVERY,
                )
            } else {
                setOf(RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_HEALTH)
            }
        RemoteWire.TOPIC_SPACE ->
            if (action == RemoteWire.ACTION_CLEANUP_NOW && api >= RemoteWire.API_LEVEL_STORAGE) {
                setOf(
                    RemoteWire.TOPIC_SPACE,
                    RemoteWire.TOPIC_HEALTH,
                    RemoteWire.TOPIC_CHECKUP,
                    RemoteWire.TOPIC_STORAGE,
                )
            } else if (action == RemoteWire.ACTION_CLEANUP_NOW) {
                setOf(RemoteWire.TOPIC_SPACE, RemoteWire.TOPIC_HEALTH, RemoteWire.TOPIC_CHECKUP)
            } else {
                setOf(RemoteWire.TOPIC_SPACE)
            }
        RemoteWire.TOPIC_ANIMATIONS -> setOf(RemoteWire.TOPIC_ANIMATIONS)
        RemoteWire.TOPIC_HOME -> setOf(RemoteWire.TOPIC_HOME)
        RemoteWire.TOPIC_EXTRAS -> setOf(RemoteWire.TOPIC_EXTRAS, RemoteWire.TOPIC_HOME)
        RemoteWire.TOPIC_RECOVERY ->
            setOf(RemoteWire.TOPIC_RECOVERY, RemoteWire.TOPIC_HEALTH, RemoteWire.TOPIC_CHECKUP)
        RemoteWire.JOB_TOPIC_LAUNCH -> setOf(RemoteWire.TOPIC_APPS, RemoteWire.TOPIC_APP)
        RemoteWire.JOB_TOPIC_SHARE -> setOf(RemoteWire.TOPIC_APPS, RemoteWire.TOPIC_APP)
        RemoteWire.TOPIC_APPS -> setOf(RemoteWire.TOPIC_APPS, RemoteWire.TOPIC_HISTORY, RemoteWire.TOPIC_APP)
        RemoteWire.TOPIC_ABOUT -> setOf(RemoteWire.TOPIC_ABOUT, RemoteWire.TOPIC_APP)
        RemoteWire.TOPIC_APP -> setOf(RemoteWire.TOPIC_APP, RemoteWire.TOPIC_APPS)
        RemoteWire.TOPIC_SOURCES -> setOf(RemoteWire.TOPIC_SOURCES)
        RemoteWire.TOPIC_OPS -> setOf(RemoteWire.TOPIC_OPS)
        else -> if (RemoteWire.isStateRefreshTopic(topic)) {
            setOf(RemoteWire.TOPIC_APP)
        } else {
            setOf(RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_HEALTH)
        }
    }

    private fun queryFor(topic: String): String = when (topic) {
        RemoteWire.TOPIC_CHECKUP -> TvCommands.QUERY_CHECKUP
        RemoteWire.TOPIC_HEALTH -> TvCommands.QUERY_HEALTH
        RemoteWire.TOPIC_SPACE -> TvCommands.QUERY_SPACE
        RemoteWire.TOPIC_ANIMATIONS -> TvCommands.QUERY_ANIMATIONS
        RemoteWire.TOPIC_HOME -> TvCommands.QUERY_HOME
        RemoteWire.TOPIC_RECOVERY -> TvCommands.QUERY_RECOVERY
        RemoteWire.TOPIC_APPS -> TvCommands.QUERY_APPS
        RemoteWire.TOPIC_HISTORY -> TvCommands.QUERY_HISTORY
        RemoteWire.TOPIC_ABOUT -> TvCommands.QUERY_ABOUT
        RemoteWire.TOPIC_APP -> TvCommands.queryApp(_state.value?.openApp ?: throw IllegalArgumentException())
        RemoteWire.TOPIC_OPS -> TvCommands.queryOps(_state.value?.openApp ?: throw IllegalArgumentException())
        RemoteWire.TOPIC_STORAGE -> TvCommands.QUERY_STORAGE
        RemoteWire.TOPIC_SOURCES -> TvCommands.QUERY_SOURCES
        else -> TvCommands.queryExtras(_state.value?.selectedExtrasVariant)
    }

    private suspend fun rereadFor(topic: String, action: String, gen: Long, tvId: String) {
        val names = refreshNamesFor(topic, action, _state.value?.api ?: 0)
        rereadNames(names, gen, tvId)
        if (topic == RemoteWire.TOPIC_HOME && _state.value?.extras != null) {
            readExtrasIntoState(_state.value?.selectedExtrasVariant, gen, tvId, clearInvalidated = false)
        }
    }

    private suspend fun rereadNames(names: Set<String>, gen: Long, tvId: String) {
        val peer = session ?: return
        val checkup = if (RemoteWire.TOPIC_CHECKUP in names) readCheckupOnce(peer) else null
        val health = if (RemoteWire.TOPIC_HEALTH in names) readHealthOnce(peer) else null
        val space = if (RemoteWire.TOPIC_SPACE in names) readTool(peer, TvCommands.QUERY_SPACE, ::parseSpace) else null
        val animations =
            if (RemoteWire.TOPIC_ANIMATIONS in names) readTool(peer, TvCommands.QUERY_ANIMATIONS, ::parseAnimations) else null
        val home = if (RemoteWire.TOPIC_HOME in names) readTool(peer, TvCommands.QUERY_HOME, ::parseHome) else null
        val recovery =
            if (RemoteWire.TOPIC_RECOVERY in names) readTool(peer, TvCommands.QUERY_RECOVERY, ::parseRecovery) else null
        val apps = if (RemoteWire.TOPIC_APPS in names) readTool(peer, TvCommands.QUERY_APPS, ::parseApps) else null
        val history =
            if (RemoteWire.TOPIC_HISTORY in names) readTool(peer, TvCommands.QUERY_HISTORY, ::parseHistory) else null
        val about = if (RemoteWire.TOPIC_ABOUT in names) readTool(peer, TvCommands.QUERY_ABOUT, ::parseAbout) else null
        val app = if (RemoteWire.TOPIC_APP in names) readAppDetail(peer) else null
        val opsPkg = _state.value?.openApp
        val ops = if (RemoteWire.TOPIC_OPS in names && opsPkg != null) readOps(opsPkg) else null
        val storage = if (RemoteWire.TOPIC_STORAGE in names) readStorage() else null
        val sources = if (RemoteWire.TOPIC_SOURCES in names) readSources() else null
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) {
            it.copy(
                checkup = checkup ?: it.checkup,
                health = health ?: it.health,
                space = space ?: it.space,
                animations = animations ?: it.animations,
                home = home ?: it.home,
                recovery = recovery ?: it.recovery,
                apps = apps ?: it.apps,
                history = history ?: it.history,
                about = about ?: it.about,
                appDetail = app ?: it.appDetail,
                ops = ops ?: it.ops,
                storage = storage ?: it.storage,
                sources = sources ?: it.sources,
            )
        }
        if (RemoteWire.TOPIC_EXTRAS in names) {
            readExtrasIntoState(_state.value?.selectedExtrasVariant, gen, tvId, clearInvalidated = true)
        }
        if (animations?.level == RemoteWire.ANIM_LOADING || home?.state == RemoteWire.STATE_LOADING) {
            retryLoadingTools(peer, gen, tvId)
        }
    }

    /**
     * Re-reads topics with strict transport: a dead session throws, so Auto-start helper off can
     * reopen once and re-read cleanly. Unparseable rows still read as null and keep the previous
     * value, like the lenient re-read.
     */
    private suspend fun rereadStrict(names: Set<String>, gen: Long, tvId: String) {
        val peer = session ?: throw IllegalStateException()
        val outputs = LinkedHashMap<String, String>()
        for (name in names) {
            val query = try {
                queryFor(name)
            } catch (_: IllegalArgumentException) {
                continue
            }
            outputs[name] = withContext(io) { peer.run(query) }
        }
        if (!isCurrent(gen, tvId)) return
        updateFor(tvId) {
            it.copy(
                checkup = outputs[RemoteWire.TOPIC_CHECKUP]?.let { parseRemoteRows(it) }?.let(::parseCheckup)
                    ?: it.checkup,
                health = outputs[RemoteWire.TOPIC_HEALTH]?.let { parseRemoteRows(it) }?.let(::parseHealth)
                    ?: it.health,
                space = outputs[RemoteWire.TOPIC_SPACE]?.let { parseRemoteRows(it) }?.let(::parseSpace)
                    ?: it.space,
                animations = outputs[RemoteWire.TOPIC_ANIMATIONS]?.let { parseRemoteRows(it) }?.let(::parseAnimations)
                    ?: it.animations,
                home = outputs[RemoteWire.TOPIC_HOME]?.let { parseRemoteRows(it) }?.let(::parseHome)
                    ?: it.home,
                recovery = outputs[RemoteWire.TOPIC_RECOVERY]?.let { parseRemoteRows(it) }?.let(::parseRecovery)
                    ?: it.recovery,
                extras = outputs[RemoteWire.TOPIC_EXTRAS]?.let { parseRemoteRows(it) }?.let(::parseExtras)
                    ?: it.extras,
                apps = outputs[RemoteWire.TOPIC_APPS]?.let { parseRemoteRows(it) }?.let(::parseApps)
                    ?: it.apps,
                history = outputs[RemoteWire.TOPIC_HISTORY]?.let { parseRemoteRows(it) }?.let(::parseHistory)
                    ?: it.history,
                about = outputs[RemoteWire.TOPIC_ABOUT]?.let { parseRemoteRows(it) }?.let(::parseAbout)
                    ?: it.about,
                appDetail = outputs[RemoteWire.TOPIC_APP]?.let { parseRemoteRows(it) }?.let(::parseAppDetail)
                    ?: it.appDetail,
                ops = outputs[RemoteWire.TOPIC_OPS]?.let { opsRows(it) } ?: it.ops,
                storage = outputs[RemoteWire.TOPIC_STORAGE]?.let { storageRows(it) } ?: it.storage,
                sources = outputs[RemoteWire.TOPIC_SOURCES]?.let { sourceRows(it)?.let(::parseSources) }
                    ?: it.sources,
            )
        }
    }

    private fun showNotice(actionKey: String, notice: UiText, gen: Long = generation, tvId: String? = shown?.first) {
        if (tvId == null || !isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(notices = it.notices + (actionKey to notice)) }
        active += scope.launch {
            delay(NOTICE_MS)
            if (!isCurrent(gen, tvId)) return@launch
            updateFor(tvId) { it.copy(notices = it.notices - actionKey) }
        }
    }

    private fun updateError(error: UiText, gen: Long = generation, tvId: String? = shown?.first) {
        if (tvId == null || !isCurrent(gen, tvId)) return
        updateFor(tvId) { it.copy(loading = false, error = error) }
    }

    /**
     * Rows of a sources read. An empty answer or "No result found." means no sources; a loading
     * head row (cold TV) is null so the page keeps its loading state; a provider error or any
     * other unreadable output is null, so the previous rows stay.
     */
    private fun sourceRows(output: String): List<Map<String, String>>? {
        if (output.isBlank() || TvCommands.isNoResult(output)) return emptyList()
        val rows = parseRemoteRows(output) ?: return null
        // Cold TV: one head row with state=loading means the snapshot is not ready yet.
        if (isLoadingHead(rows)) return null
        return rows
    }

    /** History rows. Blank or "No result found." is an empty list; unreadable output is null. */
    private fun opsRows(output: String): List<RemoteOp>? {
        if (output.isBlank() || TvCommands.isNoResult(output)) return emptyList()
        return parseRemoteRows(output)?.let(::parseOps)
    }

    /**
     * Storage rows. A loading head is null so the previous list stays. Anything else that
     * parses is the new list, including a failed head.
     */
    private fun storageRows(output: String): RemoteStorage? {
        val rows = parseRemoteRows(output) ?: return null
        if (isLoadingHead(rows)) return null
        return parseStorage(rows)
    }

    /** True for a cold TV's answer: one head row with state=loading. */
    private fun isLoadingHead(rows: List<Map<String, String>>): Boolean =
        rows.size == 1 && rows[0][RemoteWire.COL_KIND] == RemoteWire.KIND_HEAD &&
            rows[0][RemoteWire.COL_STATE] == RemoteWire.STATE_LOADING
}
