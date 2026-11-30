package io.github.devjardins.sidespeed.companion.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.view.View
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.notif_install_committing
import io.github.devjardins.sidespeed.companion.resources.notif_install_uploading
import io.github.devjardins.sidespeed.companion.ui.InstallTransferHost
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolveSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** What the ongoing notification shows. [percent] is -1 when the total is not known. */
data class InstallNotificationSnapshot(
    val tvName: String,
    val appName: String,
    val bytesSent: Long,
    val totalBytes: Long,
    val committing: Boolean,
    val percent: Int,
)

/**
 * The notification's state. Progress arrives from an IO thread and may trail a cancel, so every call is
 * synchronized and progress after [end] is dropped. Plain progress updates are throttled; a change to committing is not.
 */
class InstallNotificationModel(private val throttleMs: Long = 250, private val clock: () -> Long) {
    private var snapshot: InstallNotificationSnapshot? = null
    private var lastEmitAt = Long.MIN_VALUE

    @Synchronized
    fun start(tvName: String, appName: String) {
        snapshot = InstallNotificationSnapshot(tvName, appName, 0, 0, committing = false, percent = -1)
        lastEmitAt = Long.MIN_VALUE
    }

    /** The snapshot to show now, or null when nothing started or the update is throttled. */
    @Synchronized
    fun progress(bytesSent: Long, totalBytes: Long, committing: Boolean): InstallNotificationSnapshot? {
        val cur = snapshot ?: return null
        val now = clock()
        val phaseChanged = committing != cur.committing
        val next = cur.copy(
            bytesSent = bytesSent,
            totalBytes = totalBytes,
            committing = committing,
            percent = if (totalBytes > 0) (bytesSent * 100 / totalBytes).coerceIn(0, 100).toInt() else -1,
        )
        snapshot = next
        if (!phaseChanged && lastEmitAt != Long.MIN_VALUE && now - lastEmitAt < throttleMs) return null
        lastEmitAt = now
        return next
    }

    @Synchronized
    fun current(): InstallNotificationSnapshot? = snapshot

    @Synchronized
    fun end() {
        snapshot = null
    }
}

/**
 * Who stops the foreground service. A service started with startForegroundService must call startForeground before
 * it stops, or Android crashes the app, so the host never stops it from outside. When a transfer ends, [end] hands
 * back the service only if it is already in the foreground (with the start id to stop); otherwise the pending start
 * calls [foregrounded] after its startForeground, sees nothing running and stops itself. Every call is synchronized,
 * so an end and a start racing on different threads always agree on which side stops the service.
 */
class ForegroundHandoff<S : Any> {
    private var lastTransferId = Long.MIN_VALUE
    private var active: Transfer? = null
    private data class Transfer(val id: Long, val onTimeout: () -> Unit)
    private var live: S? = null
    private var liveStartId = 0

    @Synchronized
    fun begin(transferId: Long, onTimeout: () -> Unit = {}): Boolean {
        if (transferId <= lastTransferId) return false
        lastTransferId = transferId
        active = Transfer(transferId, onTimeout)
        return true
    }

    @Synchronized
    fun owns(transferId: Long): Boolean = active?.id == transferId

    /** Called by the service right after startForeground. True to keep running; false means stop now. */
    @Synchronized
    fun foregrounded(service: S, startId: Int): Boolean {
        if (active == null) return false
        live = service
        liveStartId = startId
        return true
    }

    /** Ends the transfer. Returns the foreground service and its start id for the host to stop, or null when none is up. */
    @Synchronized
    fun end(transferId: Long): Pair<S, Int>? {
        if (!owns(transferId)) return null
        active = null
        val s = live ?: return null
        live = null
        return s to liveStartId
    }

    /** Takes the cancellation callback for the current service start, if it still owns a transfer. */
    @Synchronized
    fun timedOut(service: S, startId: Int): (() -> Unit)? {
        if (live !== service || liveStartId != startId) return null
        val transfer = active ?: return null
        end(transfer.id)
        return transfer.onTimeout
    }

    /** The service in the foreground while a transfer runs, for notification updates. */
    @Synchronized
    fun current(): S? = live

    @Synchronized
    fun destroyed(service: S) {
        if (live === service) live = null
    }
}

/**
 * Sequence stamps that let an older async refresh drop itself once a newer one started.
 * Exactly one stamp is latest at a time; starting or ending an install invalidates in-flight ones.
 */
internal class RefreshStampGate {
    private val seq = AtomicLong(0)

    fun next(): Long = seq.incrementAndGet()

    fun invalidate() {
        seq.incrementAndGet()
    }

    fun isLatest(stamp: Long): Boolean = stamp == seq.get()
}

/** The host and service coordinate ownership and notification updates on the main thread. */
internal object InstallTransferState {
    val model = InstallNotificationModel { System.currentTimeMillis() }
    val handoff = ForegroundHandoff<InstallTransferService>()
    val refreshGate = RefreshStampGate()
}

/**
 * Keeps the process in the foreground while a remote install transfers, so a long upload survives the app
 * going to the background. Started and stopped by [AndroidInstallTransferHost].
 */
class InstallTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        // Must be called promptly after startForegroundService: show a plain notice first.
        // Names wait for refresh(), which renders them through the localized uploading/committing
        // string with RTL isolates; nothing here hard-codes a separator.
        val first = InstallTransferState.model.current()
        val placeholder = build(first, getString(R.string.app_name))
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, placeholder, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, placeholder)
        }
        if (first == null || !InstallTransferState.handoff.foregrounded(this, startId)) {
            // The install ended before the service came up: startForeground has run, so stopping is now safe.
            stopFromHost(startId)
            return START_NOT_STICKY
        }
        refresh(first)
        return START_NOT_STICKY
    }

    /** Leaves the foreground and stops, unless a newer start has arrived since [startId]. */
    internal fun stopFromHost(startId: Int) {
        if (stopSelfResult(startId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val cancelTransfer = InstallTransferState.handoff.timedOut(this, startId)
        if (cancelTransfer != null) {
            InstallTransferState.model.end()
            InstallTransferState.refreshGate.invalidate()
        }
        // Android gives the service only a few seconds to stop. The transfer cleans up separately.
        stopFromHost(startId)
        cancelTransfer?.invoke()
    }

    override fun onDestroy() {
        InstallTransferState.handoff.destroyed(this)
        scope.cancel()
        super.onDestroy()
    }

    /** Resolves the localized text off the caller's thread, then updates the notification. */
    internal fun refresh(snapshot: InstallNotificationSnapshot) {
        val stamp = InstallTransferState.refreshGate.next()
        scope.launch {
            val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val args = listOf(UiText.Fsi(snapshot.appName), UiText.Fsi(snapshot.tvName))
            val text = UiText.Res(
                if (snapshot.committing) Res.string.notif_install_committing else Res.string.notif_install_uploading,
                args,
            ).resolveSuspend(rtl)
            withContext(Dispatchers.Main.immediate) {
                // Check and post on the same thread that changes the transfer owner.
                if (!InstallTransferState.refreshGate.isLatest(stamp)) return@withContext
                if (InstallTransferState.model.current() == null) return@withContext
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(snapshot, text))
            }
        }
    }

    private fun build(snapshot: InstallNotificationSnapshot?, text: String): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (snapshot != null) {
            val indeterminate = snapshot.committing || snapshot.percent < 0
            b.setProgress(100, snapshot.percent.coerceAtLeast(0), indeterminate)
        }
        return b.build()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_installs), NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        const val CHANNEL_ID = "installs"
        private const val NOTIFICATION_ID = 0x5D01
    }
}

/** Bridges the view model's install progress to [InstallTransferService]. Safe to call from any thread. */
class AndroidInstallTransferHost(private val context: Context) : InstallTransferHost {
    private val model = InstallTransferState.model
    private val handoff = InstallTransferState.handoff

    private val main = ContextCompat.getMainExecutor(context)

    override fun onStart(transferId: Long, tvName: String, appName: String, onTimeout: () -> Unit) {
        main.execute {
            if (!handoff.begin(transferId, onTimeout)) return@execute
            model.start(tvName, appName)
            InstallTransferState.refreshGate.invalidate()
            val service = handoff.current()
            if (service != null) {
                model.current()?.let { service.refresh(it) }
            } else {
                // The install can still run if Android refuses the foreground service start.
                runCatching {
                    ContextCompat.startForegroundService(context, Intent(context, InstallTransferService::class.java))
                }
            }
        }
    }

    override fun onProgress(transferId: Long, bytesSent: Long, totalBytes: Long, committing: Boolean) {
        main.execute {
            if (!handoff.owns(transferId)) return@execute
            val snapshot = model.progress(bytesSent, totalBytes, committing) ?: return@execute
            handoff.current()?.refresh(snapshot)
        }
    }

    override fun onEnd(transferId: Long) {
        main.execute {
            if (!handoff.owns(transferId)) return@execute
            model.end()
            InstallTransferState.refreshGate.invalidate()
            // A pending start must enter the foreground before it can stop itself.
            val (service, startId) = handoff.end(transferId) ?: return@execute
            service.stopFromHost(startId)
        }
    }
}
