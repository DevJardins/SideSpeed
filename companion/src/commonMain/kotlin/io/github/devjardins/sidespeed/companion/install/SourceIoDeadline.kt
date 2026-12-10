package io.github.devjardins.sidespeed.companion.install

import java.io.Closeable
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Shared daemon scheduler for download deadline aborts; never blocks JVM exit. */
internal val sourceDeadlineScheduler: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "SourceDeadline").apply { isDaemon = true }
    }
}

/**
 * Aborts in-flight blocking network I/O when a wall-clock deadline passes or the waiting
 * coroutine is cancelled. Coroutine timeouts cannot interrupt a thread parked in a socket
 * read, so the deadline disconnects the live connection (which unblocks the read) and
 * closes the open stream. Armed once per download and cancelled when it finishes; firing is
 * one-shot and idempotent.
 */
internal class SourceIoDeadline(
    deadlineMs: Long,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val scheduler: ScheduledExecutorService = sourceDeadlineScheduler,
) {
    private val targetMs = clock() + deadlineMs
    private val lock = Any()
    private val actions = mutableListOf<() -> Unit>()
    private var future: ScheduledFuture<*>? = null
    private var fired = false

    /** True once the wall-clock deadline has passed. */
    val isExpired: Boolean get() = clock() >= targetMs

    /** Starts the countdown. */
    fun arm() {
        synchronized(lock) {
            if (fired || future != null) return
            val delayMs = (targetMs - clock()).coerceAtLeast(0L)
            future = scheduler.schedule({ fire() }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    /** Disconnects [conn] if the deadline fires while it is live. */
    fun watch(conn: HttpURLConnection) {
        add {
            runCatching { conn.disconnect() }
        }
    }

    /** Closes [stream] if the deadline fires while it is open. */
    fun watch(stream: Closeable?) {
        if (stream != null) {
            add {
                runCatching { stream.close() }
            }
        }
    }

    /** Runs [action] if the deadline fires. */
    fun onFire(action: () -> Unit) {
        add {
            runCatching { action() }
        }
    }

    /** Fires now: disconnects the live connection first, then closes the open stream. */
    internal fun fire() {
        val pending = synchronized(lock) {
            if (fired) return
            fired = true
            future = null
            actions.toList().also { actions.clear() }
        }
        pending.forEach { it() }
    }

    private fun add(action: () -> Unit) {
        val runNow = synchronized(lock) {
            if (fired) true else {
                actions += action
                false
            }
        }
        if (runNow) action()
    }

    /** Stops the countdown; a download that finished needs no abort. */
    fun cancel() {
        synchronized(lock) {
            future?.cancel(false)
            future = null
            actions.clear()
        }
    }
}
