package io.github.devjardins.sidespeed.sources

import java.io.Closeable
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Shared daemon scheduler for deadline aborts; never blocks JVM exit. */
internal val ioDeadlineScheduler: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "IoDeadline").apply { isDaemon = true }
    }
}

/**
 * Aborts in-flight blocking network I/O when a wall-clock deadline passes.
 * Coroutine timeouts cannot interrupt a thread parked in a socket read, so the
 * deadline disconnects the live connection (which unblocks the read) and
 * closes the open stream. Armed once per request and cancelled when it
 * finishes; firing is one-shot and idempotent.
 */
internal class IoDeadline(
    deadlineMs: Long,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val scheduler: ScheduledExecutorService = ioDeadlineScheduler,
) {
    private val targetMs = clock() + deadlineMs
    private val lock = Any()
    private val actions = mutableListOf<() -> Unit>()
    private var future: ScheduledFuture<*>? = null
    private var fired = false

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

    private fun add(action: () -> Unit) {
        val runNow = synchronized(lock) {
            if (fired) true else {
                actions += action
                false
            }
        }
        if (runNow) action()
    }

    private fun fire() {
        val pending = synchronized(lock) {
            fired = true
            future = null
            actions.toList().also { actions.clear() }
        }
        pending.forEach { it() }
    }

    /** Stops the countdown; a request that finished needs no abort. */
    fun cancel() {
        synchronized(lock) {
            future?.cancel(false)
            future = null
            actions.clear()
        }
    }
}
