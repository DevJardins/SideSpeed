package io.github.devjardins.sidespeed.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One row in the `/jobs` topic: either running or finished with a code and optional numbers. */
data class JobSlot(
    val topic: String,
    val action: String,
    val running: Boolean,
    val code: String = "",
    val bytes: Long? = null,
    val count: Int? = null,
    val startedMs: Long,
    val finishedMs: Long? = null,
    val failedCount: Int? = null,
)

/**
 * Tracks Companion-started background jobs across topics so the `/jobs` query stays
 * non-blocking and [MaintenanceService] stays alive while any job runs.
 */
class RemoteJobs(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onStart: () -> Unit = {},
) {
    private val lock = Any()
    private val slots = LinkedHashMap<Pair<String, String>, JobSlot>()
    private val activeLocks = mutableMapOf<String, Set<String>>()
    private val _anyRunning = MutableStateFlow(false)

    val anyRunning: StateFlow<Boolean> = _anyRunning.asStateFlow()

    /** Non-blocking snapshot for the `jobs` query; drops finished slots older than [FINISHED_TTL_MS]. */
    fun snapshot(): List<JobSlot> = synchronized(lock) {
        val now = clock()
        slots.entries.removeAll { (_, slot) ->
            !slot.running && slot.finishedMs != null && now - slot.finishedMs >= FINISHED_TTL_MS
        }
        slots.values.toList()
    }

    /** Reserves the topic and all effect locks until [block] completes. */
    fun start(
        topic: String,
        action: String,
        locks: Set<String> = setOf(topic),
        block: suspend (report: (JobSlot) -> Unit) -> JobSlot,
    ): Boolean {
        val key = topic to action
        val startedMs = synchronized(lock) {
            if (topic in activeLocks || activeLocks.values.any { held -> held.any(locks::contains) }) {
                return false
            }
            activeLocks[topic] = locks.toSet()
            slots.entries.removeAll { (_, slot) -> slot.topic == topic && !slot.running }
            clock().also { now ->
                slots[key] = JobSlot(topic, action, running = true, startedMs = now)
                _anyRunning.value = true
            }
        }
        runCatching { onStart() }
        var result: JobSlot? = null
        scope.launch {
            try {
                result = block { extra ->
                    synchronized(lock) {
                        if (extra.topic == topic && extra.action != action) {
                            slots[topic to extra.action] = extra.copy(
                                running = false,
                                startedMs = if (extra.startedMs == 0L) startedMs else extra.startedMs,
                                finishedMs = extra.finishedMs ?: clock(),
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The completion handler records a terminal failure.
            }
        }.invokeOnCompletion { cause ->
            // Also runs when the scope cancels before the coroutine enters its body.
            synchronized(lock) {
                val outcome = result?.takeIf { cause == null }
                    ?: JobSlot(topic, action, running = false, code = RemoteWire.CODE_FAILED, startedMs = startedMs)
                slots[key] = outcome.copy(
                    topic = topic,
                    action = action,
                    running = false,
                    startedMs = startedMs,
                    finishedMs = outcome.finishedMs ?: clock(),
                )
                activeLocks.remove(topic)
                _anyRunning.value = activeLocks.isNotEmpty()
            }
        }
        return true
    }

    companion object {
        const val FINISHED_TTL_MS = 10 * 60 * 1_000L
    }
}
