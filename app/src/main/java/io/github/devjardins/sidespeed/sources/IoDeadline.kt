package io.github.devjardins.sidespeed.sources

import java.io.Closeable
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Shared daemon scheduler that only signals deadlines. */
internal val ioDeadlineScheduler: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "IoDeadline").apply { isDaemon = true }
    }
}

private val ioDeadlineWorkers by lazy {
    Executors.newCachedThreadPool { task ->
        Thread(task, "IoDeadlineWorker").apply { isDaemon = true }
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
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val scheduler: ScheduledExecutorService = ioDeadlineScheduler,
) {
    private val targetMs = clock() + deadlineMs
    private val lock = Any()
    private val aborts = ArrayDeque<() -> Unit>()
    private val closes = ArrayDeque<() -> Unit>()
    private var future: ScheduledFuture<*>? = null
    private var cancelled = false
    private var workerRunning = false
    @Volatile private var fired = false

    fun hasExpired(): Boolean = fired || clock() >= targetMs

    /** Starts the countdown. */
    fun arm() {
        synchronized(lock) {
            if (cancelled || fired || future != null) return
            val delayMs = (targetMs - clock()).coerceAtLeast(0L)
            future = scheduler.schedule({ fire() }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    /** Disconnects [conn] if the deadline fires while it is live. */
    fun watch(conn: HttpURLConnection) = onFire(conn::disconnect)

    /** Closes [stream] if the deadline fires while it is open. */
    fun watch(stream: Closeable?) {
        if (stream != null) enqueue(closes, stream::close)
    }

    /** Registers a connection abort. Once armed, register the abort before watching its stream. */
    fun onFire(action: () -> Unit) = enqueue(aborts, action)

    private fun enqueue(queue: ArrayDeque<() -> Unit>, action: () -> Unit) {
        synchronized(lock) {
            if (cancelled) return
            queue.addLast(action)
            if (fired) startWorker()
        }
    }

    private fun fire() {
        synchronized(lock) {
            if (cancelled || fired) return
            fired = true
            future = null
            startWorker()
        }
    }

    /** Called with [lock] held. Each deadline has its own worker when it fires. */
    private fun startWorker() {
        if (workerRunning || (aborts.isEmpty() && closes.isEmpty())) return
        workerRunning = true
        ioDeadlineWorkers.execute(::drainActions)
    }

    private fun drainActions() {
        while (true) {
            val action = synchronized(lock) {
                val next = aborts.removeFirstOrNull() ?: closes.removeFirstOrNull()
                if (next == null) {
                    workerRunning = false
                    return
                }
                next
            }
            runCatching(action)
        }
    }

    /** Stops the countdown and returns whether the request finished in time. */
    fun cancel(): Boolean = synchronized(lock) {
        if (fired) return@synchronized false
        cancelled = true
        future?.cancel(false)
        future = null
        aborts.clear()
        closes.clear()
        !hasExpired()
    }
}
