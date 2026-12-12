package io.github.devjardins.sidespeed.status

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import io.github.devjardins.sidespeed.AppContainer
import io.github.devjardins.sidespeed.SideSpeedApp
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.compile.resetApp
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.launch.LaunchLog
import io.github.devjardins.sidespeed.launch.LaunchTuple
import io.github.devjardins.sidespeed.data.DataStorePrefs
import io.github.devjardins.sidespeed.maintenance.MaintenanceService
import io.github.devjardins.sidespeed.maintenance.RemoteCompileJob
import io.github.devjardins.sidespeed.remote.RemoteCalls
import io.github.devjardins.sidespeed.remote.RemoteReads
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Result of a shell-only [CompileStatusProvider.call] dispatch. */
data class RemoteCallResult(
    val ok: Boolean,
    val queued: Int = 0,
    val reqSeq: Long = 0L,
    val error: String? = null,
    val job: String? = null,
)

/**
 * Shell-only live compile status and remote control endpoint, for the Companion.
 *
 * The `/now` row has 18 columns, all strings, empty when absent: `v state pkg label mode
 * started_ms queue last_pkg last_label last_result last_ms self version req_seq remote retrying
 * helper api` (`helper` is `up` or `down`, `api` is [RemoteWire.API_LEVEL]). Labels are
 * percent-encoded ([encodeStatusLabel]); see [StatusRow.toWireMap].
 *
 * The provider is exported so ADB shell can reach it. The shell is not this app, so
 * `exported="false"` would hide it from `content`. The manifest sets both read and write
 * permission to `android.permission.DUMP` (the shell holds DUMP; a normal app cannot, and a
 * signature permission would block the shell):
 * - [query] on `/now` (or empty path) is gated by that read permission.
 * - [query] on every other path and all [call] requests enforce
 *   `Binder.getCallingUid() == SHELL_UID` before reading parameters or touching state.
 *   This refuses non-shell callers, including apps and root.
 * - [insert], [delete], and [update] require the write permission and always throw
 *   [UnsupportedOperationException], so the status row cannot be forged through ContentValues.
 *
 * The row normally comes from the in-process [CompileStatus] (which restored the
 * persisted in-progress compile as interrupted at startup). Before the app container
 * exists it falls back to the persisted record directly: a stored in-progress compile
 * then reads as `interrupted`, never `compiling`.
 */
class CompileStatusProvider : ContentProvider() {
    internal data class QueryTable(val columns: List<String>, val rows: List<List<String>>)

    internal interface CallTarget {
        val ownPackage: String
        fun isInstalled(pkg: String): Boolean
        fun currentReqSeq(): Long
        suspend fun requestCompile(pkg: String, keepOptimized: Boolean): Boolean
        suspend fun requestOptimizeNow(): Int
        suspend fun requestReset(pkg: String): Boolean
        suspend fun requestAddLaunches(tuples: List<LaunchTuple>): Int
        fun startWorker()
    }

    /** Latest snapshot; an idle row until the background collector's first pass. Never blocks. */
    @Volatile private var cached: List<Pair<String, String>> = idleRows()

    /** Serializes [refreshOnce] writers; the req_seq stamp decides which snapshot wins. */
    private val refreshMutex = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var collectorStarted = false

    /** Test seam: replaces the live/persisted row source read by [refreshOnce]. */
    internal var refreshSource: (suspend () -> List<Pair<String, String>>?)? = null

    /** Test seam: replaces [Binder.getCallingUid] for JVM unit tests. */
    internal var callingUid: () -> Int = { Binder.getCallingUid() }

    /** Test seam: replaces the whole call handler inside [dispatchCall]. */
    internal var callHandler: (suspend (String, String?, Boolean) -> RemoteCallResult)? = null

    /** Test seam: replaces the production [SideSpeedApp.container] target used by [defaultCall]. */
    internal var callTarget: (() -> CallTarget?)? = null

    /** Test seam: replaces the production [RemoteReads] used by topic queries. */
    internal var remoteReads: (() -> RemoteReads?)? = null

    /** Test seam: replaces the production [RemoteCalls] used by remote-control calls. */
    internal var remoteCalls: (() -> RemoteCalls?)? = null

    /** Test seam: overrides the 5 s [dispatchCall] timeout. */
    internal var callTimeoutMs: Long = CALL_TIMEOUT_MS

    override fun onCreate(): Boolean {
        ensureCollector()
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (callingUid() != SHELL_UID && !isNow(querySegment(uri))) {
            throw SecurityException("Shell only")
        }
        val params = uri.encodedQuery?.split('&')?.map {
            it.substringBefore('=') to it.substringAfter('=', missingDelimiterValue = "")
        }.orEmpty()
        val table = dispatchQuery(querySegment(uri), params) ?: return null
        return MatrixCursor(table.columns.toTypedArray()).apply {
            for (row in table.rows) {
                addRow(row.toTypedArray())
            }
        }
    }

    private fun querySegment(uri: Uri): String? {
        val path = uri.encodedPath.orEmpty()
        if (path.isEmpty()) return ""
        return path.removePrefix("/").takeUnless { '/' in it }
    }

    private fun isNow(segment: String?): Boolean = segment == "" || segment == RemoteWire.PATH_NOW

    internal fun dispatchQuery(
        segment: String?,
        queryParams: List<Pair<String, String>> = emptyList(),
    ): QueryTable? {
        if (callingUid() != SHELL_UID && !isNow(segment)) throw SecurityException("Shell only")
        val appPkg = if (queryParams.isEmpty()) null else when (segment) {
            RemoteWire.TOPIC_EXTRAS -> {
                val (key, value) = queryParams.singleOrNull() ?: return null
                if (key != RemoteWire.QUERY_PARAM_VARIANT || !RemoteWire.isValidExtrasVariant(value)) return null
                value
            }
            RemoteWire.TOPIC_APP, RemoteWire.TOPIC_OPS -> {
                val (key, value) = queryParams.singleOrNull() ?: return null
                if (key != RemoteWire.QUERY_PARAM_PKG || !PackageNames.isValid(value)) return null
                value
            }
            RemoteWire.TOPIC_SOURCE_OFFER -> {
                val (key, value) = queryParams.singleOrNull() ?: return null
                if (key != RemoteWire.QUERY_PARAM_ID || !RemoteWire.isValidSourceId(value)) return null
                value
            }
            else -> return null
        }
        val variant = appPkg.takeIf { segment == RemoteWire.TOPIC_EXTRAS }
        val pkg = appPkg.takeIf { segment == RemoteWire.TOPIC_APP || segment == RemoteWire.TOPIC_OPS }
        val offerId = appPkg.takeIf { segment == RemoteWire.TOPIC_SOURCE_OFFER }
        return when (segment) {
            "", RemoteWire.PATH_NOW -> {
                // Served from memory: no runBlocking, no disk, so a binder thread never waits here.
                ensureCollector()
                val pairs = currentRows()
                QueryTable(
                    columns = pairs.map { it.first },
                    rows = listOf(pairs.map { it.second }),
                )
            }
            RemoteWire.TOPIC_CHECKUP -> {
                val rows = remoteReadsTarget()?.checkupRows() ?: listOf(RemoteReads.loadingCheckupRow())
                QueryTable(RemoteWire.checkupColumns, rows)
            }
            RemoteWire.TOPIC_HEALTH -> {
                val reads = remoteReadsTarget() ?: return null
                QueryTable(RemoteWire.healthColumns, reads.healthRows())
            }
            RemoteWire.TOPIC_JOBS -> {
                val rows = remoteReadsTarget()?.jobsRows().orEmpty()
                QueryTable(RemoteWire.jobsColumns, rows)
            }
            RemoteWire.TOPIC_SPACE ->
                QueryTable(RemoteWire.spaceColumns, remoteReadsTarget()?.spaceRows() ?: return null)
            RemoteWire.TOPIC_ANIMATIONS ->
                QueryTable(RemoteWire.animationsColumns, remoteReadsTarget()?.animationsRows() ?: return null)
            RemoteWire.TOPIC_HOME ->
                QueryTable(RemoteWire.homeColumns, remoteReadsTarget()?.homeRows() ?: return null)
            RemoteWire.TOPIC_EXTRAS ->
                QueryTable(RemoteWire.extrasColumns, remoteReadsTarget()?.extrasRows(variant) ?: return null)
            RemoteWire.TOPIC_RECOVERY ->
                QueryTable(RemoteWire.recoveryColumns, remoteReadsTarget()?.recoveryRows() ?: return null)
            RemoteWire.TOPIC_APPS ->
                QueryTable(RemoteWire.appsColumns, remoteReadsTarget()?.appsRows() ?: return null)
            RemoteWire.TOPIC_HISTORY ->
                QueryTable(RemoteWire.historyColumns, remoteReadsTarget()?.historyRows().orEmpty())
            RemoteWire.TOPIC_APP ->
                QueryTable(RemoteWire.appColumns, remoteReadsTarget()?.appRow(pkg ?: return null) ?: return null)
            RemoteWire.TOPIC_OPS ->
                QueryTable(RemoteWire.opsColumns, remoteReadsTarget()?.opsRows(pkg ?: return null) ?: return null)
            RemoteWire.TOPIC_STORAGE ->
                QueryTable(
                    RemoteWire.storageColumns,
                    remoteReadsTarget()?.storageRows() ?: listOf(RemoteReads.loadingStorageRow()),
                )
            RemoteWire.TOPIC_ABOUT ->
                QueryTable(RemoteWire.aboutColumns, remoteReadsTarget()?.aboutRows() ?: return null)
            RemoteWire.TOPIC_SOURCES ->
                // A TV app still starting has no reads yet: say loading, never "no sources".
                QueryTable(RemoteWire.sourcesColumns, remoteReadsTarget()?.sourcesRows() ?: listOf(RemoteReads.loadingSourcesRow()))
            RemoteWire.TOPIC_SOURCE_OFFER ->
                // A TV app still starting has no reads yet: say loading, never "nothing to install".
                QueryTable(
                    RemoteWire.offerColumns,
                    remoteReadsTarget()?.sourceOfferRows(offerId ?: return null)
                        ?: listOf(RemoteReads.loadingOfferRow()),
                )
            else -> null
        }
    }

    /** The typed extra keys `call()` lets through for each method; anything else is refused. */
    internal fun allowedCallKeys(method: String): Set<String> = when (method) {
        METHOD_COMPILE_PACKAGE -> setOf(RemoteWire.EXTRA_KEEP)
        RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON -> setOf(RemoteWire.EXTRA_VARIANT)
        RemoteWire.METHOD_KEEP_SET -> setOf(RemoteWire.EXTRA_KEEP)
        RemoteWire.METHOD_LAUNCH_COMPILE_TIMED, RemoteWire.METHOD_APP_MODE -> setOf(RemoteWire.EXTRA_MODE)
        RemoteWire.METHOD_SOURCE_ADD -> setOf(RemoteWire.EXTRA_URL)
        RemoteWire.METHOD_SOURCE_ADD_NEW -> setOf(RemoteWire.EXTRA_URL, RemoteWire.EXTRA_PKG)
        RemoteWire.METHOD_SOURCE_LINK -> setOf(RemoteWire.EXTRA_PKG, RemoteWire.EXTRA_VERSION_CODE)
        RemoteWire.METHOD_SOURCE_SET -> setOf(
            RemoteWire.EXTRA_PRERELEASE, RemoteWire.EXTRA_FILTER, RemoteWire.EXTRA_AUTO,
        )
        else -> emptySet()
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (callingUid() != SHELL_UID) throw SecurityException("Shell only")
        val parsed = try {
            val allowedKeys = allowedCallKeys(method)
            @Suppress("DEPRECATION")
            extras?.let { bundle ->
                val keys = bundle.keySet()
                if (keys.any { it !in allowedKeys }) {
                    return RemoteCallResult(ok = false, error = RemoteWire.ERR_INVALID_ARG).toBundle()
                }
                keys.associateWith { bundle.get(it) }
            }.orEmpty()
        } catch (_: Exception) {
            return RemoteCallResult(ok = false, error = RemoteWire.ERR_INVALID_ARG).toBundle()
        }
        return dispatchCall(method, arg, extras = parsed).toBundle()
    }

    internal fun dispatchCall(
        method: String,
        arg: String?,
        extras: Map<String, Any?> = emptyMap(),
    ): RemoteCallResult {
        if (callingUid() != SHELL_UID) throw SecurityException("Shell only")
        val error = when (method) {
            in RemoteWire.METHODS -> RemoteCalls.validateCall(method, arg, extras)
            METHOD_COMPILE_PACKAGE -> {
                if (extras.any { (key, value) -> key != RemoteWire.EXTRA_KEEP || value !is Boolean }) {
                    RemoteWire.ERR_INVALID_ARG
                } else null
            }
            else -> if (extras.isEmpty()) null else RemoteWire.ERR_INVALID_ARG
        }
        if (error != null) return RemoteCallResult(ok = false, error = error)
        val keepOptimized = extras[RemoteWire.EXTRA_KEEP] as? Boolean ?: false
        return try {
            runBlocking(Dispatchers.Default) {
                withTimeout(callTimeoutMs) {
                    val result = callHandler?.invoke(method, arg, keepOptimized)
                        ?: defaultCall(method, arg, keepOptimized, extras)
                    if (result.ok && method !in RemoteWire.METHODS) refreshOnce()
                    result
                }
            }
        } catch (_: TimeoutCancellationException) {
            RemoteCallResult(ok = false, error = "timeout")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            RemoteCallResult(ok = false, error = "interrupted")
        } catch (_: Exception) {
            RemoteCallResult(ok = false, error = "internal_error")
        }
    }

    private suspend fun defaultCall(
        method: String,
        arg: String?,
        keep: Boolean,
        extras: Map<String, Any?>,
    ): RemoteCallResult = when (method) {
        METHOD_COMPILE_PACKAGE -> {
            val pkg = PackageName.parse(arg ?: "")?.value
                ?: return RemoteCallResult(ok = false, error = "invalid_package")
            val target = callTarget?.invoke() ?: appTarget()
                ?: return RemoteCallResult(ok = false, error = "not_ready")
            if (pkg == target.ownPackage) {
                RemoteCallResult(ok = true, queued = 0, reqSeq = target.currentReqSeq())
            } else if (!target.isInstalled(pkg)) {
                RemoteCallResult(ok = false, error = "not_installed")
            } else {
                val queued = if (target.requestCompile(pkg, keep)) {
                    target.startWorker()
                    1
                } else {
                    0
                }
                RemoteCallResult(ok = true, queued = queued, reqSeq = target.currentReqSeq())
            }
        }
        METHOD_OPTIMIZE_NOW -> {
            val target = callTarget?.invoke() ?: appTarget()
                ?: return RemoteCallResult(ok = false, error = "not_ready")
            val queued = target.requestOptimizeNow()
            if (queued > 0) target.startWorker()
            RemoteCallResult(ok = true, queued = queued, reqSeq = target.currentReqSeq())
        }
        METHOD_RESET_PACKAGE -> {
            val pkg = PackageName.parse(arg ?: "")?.value
                ?: return RemoteCallResult(ok = false, error = "invalid_package")
            val target = callTarget?.invoke() ?: appTarget()
                ?: return RemoteCallResult(ok = false, error = "not_ready")
            if (pkg == target.ownPackage) {
                RemoteCallResult(ok = false, error = "own_package")
            } else if (!target.isInstalled(pkg)) {
                RemoteCallResult(ok = false, error = "not_installed")
            } else if (target.requestReset(pkg)) {
                RemoteCallResult(ok = true, queued = 0, reqSeq = target.currentReqSeq())
            } else {
                RemoteCallResult(ok = false, error = "reset_failed")
            }
        }
        METHOD_ADD_LAUNCHES -> {
            val tuples = parseAddLaunches(arg)
                ?: return RemoteCallResult(ok = false, error = "invalid_launches")
            val target = callTarget?.invoke() ?: appTarget()
                ?: return RemoteCallResult(ok = false, error = "not_ready")
            val added = target.requestAddLaunches(tuples)
            RemoteCallResult(ok = true, queued = added, reqSeq = target.currentReqSeq())
        }
        in RemoteWire.METHODS -> {
            val remote = remoteCalls?.invoke() ?: appRemoteCalls()
                ?: return RemoteCallResult(ok = false, error = RemoteWire.ERR_NOT_READY)
            remote.call(method, arg, extras)
        }
        else -> RemoteCallResult(ok = false, error = "unknown_method")
    }

    private fun remoteReadsTarget(): RemoteReads? {
        remoteReads?.invoke()?.let { return it }
        val app = context?.applicationContext as? SideSpeedApp ?: return null
        return runCatching { app.container.remoteReads }.getOrNull()
    }

    private suspend fun appRemoteCalls(): RemoteCalls? {
        val app = context?.applicationContext as? SideSpeedApp ?: return null
        return awaitContainer(app)?.remoteCalls
    }

    private suspend fun appTarget(): CallTarget? {
        val app = context?.applicationContext as? SideSpeedApp ?: return null
        val container = awaitContainer(app) ?: return null
        return object : CallTarget {
            override val ownPackage: String get() = app.packageName
            override fun isInstalled(pkg: String): Boolean = container.installedApps.find(pkg) != null
            override fun currentReqSeq(): Long = container.compileStatus.requestSeq()
            override suspend fun requestCompile(pkg: String, keepOptimized: Boolean): Boolean =
                container.maintenance.requestCompile(pkg, keepOptimized)
            override suspend fun requestOptimizeNow(): Int = container.maintenance.requestOptimizeNow()
            // Runs in the app scope, so the call's timeout can't cancel it between the reset and
            // the left-alone write (which would let maintenance quietly recompile the app).
            override suspend fun requestReset(pkg: String): Boolean =
                container.appScope.async {
                    resetApp(
                        container.compileRunner,
                        container.maintenanceStore,
                        PackageName.parse(pkg)!!,
                        recorder = container.opRecorder,
                        forgetLastCompile = container.prefs::clearLastCompile,
                    )
                }.await()
            // Runs in the app scope, so the call's timeout can't cut a store write in half.
            override suspend fun requestAddLaunches(tuples: List<LaunchTuple>): Int =
                container.appScope.async { container.launchPoller.addExternal(tuples) }.await()
            override fun startWorker() {
                MaintenanceService.start(app)
                runCatching { RemoteCompileJob.schedule(app) }
            }
        }
    }

    /** Cold `content call` binder IPC can arrive before `Application.onCreate()` sets `container`. */
    private suspend fun awaitContainer(app: SideSpeedApp): AppContainer? {
        repeat(CONTAINER_WAIT_ATTEMPTS) {
            runCatching { app.container }.getOrNull()?.let { return it }
            delay(CONTAINER_WAIT_STEP_MS)
        }
        return runCatching { app.container }.getOrNull()
    }

    /** The snapshot [query] serves: the latest collector pass, or the idle row before the first. */
    internal fun currentRows(): List<Pair<String, String>> = cached

    /** One collector pass; keeps the previous snapshot when the source fails or has no row. */
    internal suspend fun refreshOnce() {
        val rows = try {
            refreshSource?.invoke() ?: liveRow() ?: context?.persistedRow()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (rows != null) {
            refreshMutex.withLock {
                // A tick that read before a call's req_seq bump must not overwrite the newer row.
                if (reqSeqOf(rows) >= reqSeqOf(cached)) cached = rows
            }
        }
    }

    private fun reqSeqOf(rows: List<Pair<String, String>>): Long =
        rows.firstOrNull { it.first == KEY_REQ_SEQ }?.second?.toLongOrNull()?.takeIf { it >= 0L } ?: 0L

    /** Starts the background collector once, from [onCreate] or lazily from [query]. */
    @Synchronized private fun ensureCollector() {
        if (collectorStarted) return
        collectorStarted = true
        scope.launch {
            while (true) {
                delay(STATUS_SNAPSHOT_REFRESH_MS)
                refreshOnce()
            }
        }
    }

    /** The restored in-process status; null before the app container exists. */
    private suspend fun liveRow(): List<Pair<String, String>>? {
        val app = context?.applicationContext as? SideSpeedApp ?: return null
        val status = runCatching { app.container.compileStatus }.getOrNull() ?: return null
        return status.snapshot().toWireMap()
    }

    /** Best-effort row from the persisted record alone, for queries before the container exists. */
    private suspend fun Context.persistedRow(): List<Pair<String, String>> {
        val saved = DataStoreCompileStatusStore(this).load()
        val debuggable = cachedDebuggable() ?: false
        val build = selfBuildIdentity()
        val selfOptimized = try {
            DataStorePrefs(this).selfCompile.first()?.let { record ->
                record.versionCode == build?.first && record.lastUpdateTime == build.second
            } ?: false
        } catch (_: Exception) {
            false
        }
        val self = if (debuggable) SelfState.DEBUG else if (selfOptimized) SelfState.OPTIMIZED else SelfState.PENDING
        val active = saved?.current
        return StatusRow(
            phase = if (active != null) CompilePhase.INTERRUPTED else CompilePhase.IDLE,
            activePkg = active?.pkg ?: "",
            activeLabel = active?.label ?: "",
            activeMode = active?.mode ?: "",
            activeStartedMs = active?.startedMs ?: 0L,
            queueWaiting = 0,
            last = saved?.last,
            self = self,
            version = selfBuildIdentity()?.third ?: "",
        ).toWireMap()
    }

    /**
     * The safe row served before the collector's first pass: idle, nothing in progress,
     * nothing finished, self not yet known, no version. Same wire shape as every other row.
     */
    private fun idleRows(): List<Pair<String, String>> = StatusRow(
        phase = CompilePhase.IDLE,
        activePkg = "",
        activeLabel = "",
        activeMode = "",
        activeStartedMs = 0L,
        queueWaiting = 0,
        last = null,
        self = SelfState.PENDING,
        version = "",
    ).toWireMap()

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")

    private fun RemoteCallResult.toBundle(): Bundle = Bundle().apply {
        putBoolean(KEY_OK, ok)
        putInt(KEY_QUEUED, queued)
        putLong(KEY_REQ_SEQ, reqSeq)
        if (error != null) putString(KEY_ERROR, error)
        if (job != null) putString(RemoteWire.KEY_JOB, job)
    }

    companion object {
        /** Collector cadence: fresh enough for companion polls, cheap enough to run always. */
        const val STATUS_SNAPSHOT_REFRESH_MS = 2_000L

        const val SHELL_UID = 2000
        const val METHOD_COMPILE_PACKAGE = "compile_package"
        const val METHOD_OPTIMIZE_NOW = "optimize_now"
        const val METHOD_RESET_PACKAGE = "reset_package"
        const val METHOD_ADD_LAUNCHES = "add_launches"
        const val EXTRA_KEEP = "keep"

        /** Most tuples one `add_launches` call carries; the whole call is refused past it. */
        const val MAX_ADD_LAUNCHES = 50

        /**
         * Parses an `add_launches` argument (`;`-joined [LaunchLog.format] lines) into tuples,
         * or null when it is empty, over [MAX_ADD_LAUNCHES], or any line is invalid. One bad
         * line refuses the whole call, so a corrupt buffer can never store a wrong launch.
         */
        internal fun parseAddLaunches(arg: String?): List<LaunchTuple>? {
            if (arg.isNullOrEmpty()) return null
            val parts = arg.split(';')
            if (parts.isEmpty() || parts.size > MAX_ADD_LAUNCHES) return null
            return parts.map { LaunchLog.parseTuple(it) ?: return null }
        }

        private const val KEY_OK = "ok"
        private const val KEY_QUEUED = "queued"
        private const val KEY_REQ_SEQ = "req_seq"
        private const val KEY_ERROR = "error"
        private const val CALL_TIMEOUT_MS = 5_000L
        private const val CONTAINER_WAIT_STEP_MS = 10L
        private const val CONTAINER_WAIT_ATTEMPTS = 200

        @Volatile private var debuggableCache: Boolean? = null

        private fun Context.cachedDebuggable(): Boolean? {
            debuggableCache?.let { return it }
            return try {
                val flags = if (Build.VERSION.SDK_INT >= 33) {
                    packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0)).flags
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getApplicationInfo(packageName, 0).flags
                }
                (((flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0).also { debuggableCache = it })
            } catch (_: Exception) {
                null
            }
        }

        private fun Context.selfBuildIdentity(): Triple<Long, Long, String>? = try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            Triple(versionCode, info.lastUpdateTime, info.versionName ?: "")
        } catch (_: Exception) {
            null
        }
    }
}
