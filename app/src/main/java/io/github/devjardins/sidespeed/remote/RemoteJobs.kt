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

    /** Starts [block] in [scope] under slot ([topic], [action]); false if that topic has a running slot. */
    fun start(
        topic: String,
        action: String,
        block: suspend (report: (JobSlot) -> Unit) -> JobSlot,
    ): Boolean {
        val startedMs: Long
        synchronized(lock) {
            if (slots.values.any { it.topic == topic && it.running }) return false
            slots.entries.removeAll { (_, slot) -> slot.topic == topic && !slot.running }
            startedMs = clock()
            slots[topic to action] = JobSlot(
                topic = topic,
                action = action,
                running = true,
                startedMs = startedMs,
            )
            _anyRunning.value = true
        }
        runCatching { onStart() }
        scope.launch {
            try {
                val result = block { extra ->
                    synchronized(lock) {
                        val now = clock()
                        val stamped = extra.copy(
                            startedMs = if (extra.startedMs == 0L) startedMs else extra.startedMs,
                            finishedMs = if (!extra.running && extra.finishedMs == null) now else extra.finishedMs,
                        )
                        slots[stamped.topic to stamped.action] = stamped
                        _anyRunning.value = slots.values.any { it.running }
                    }
                }
                synchronized(lock) {
                    slots[topic to action] = result.copy(
                        topic = topic,
                        action = action,
                        running = false,
                        startedMs = startedMs,
                        finishedMs = result.finishedMs ?: clock(),
                    )
                    _anyRunning.value = slots.values.any { it.running }
                }
            } catch (e: CancellationException) {
                finishFailed(topic, action, startedMs)
                throw e
            } catch (_: Exception) {
                finishFailed(topic, action, startedMs)
            }
        }
        return true
    }

    private fun finishFailed(topic: String, action: String, startedMs: Long) {
        synchronized(lock) {
            slots[topic to action] = JobSlot(
                topic = topic,
                action = action,
                running = false,
                code = RemoteWire.CODE_FAILED,
                startedMs = startedMs,
                finishedMs = clock(),
            )
            _anyRunning.value = slots.values.any { it.running }
        }
    }

    companion object {
        const val FINISHED_TTL_MS = 10 * 60 * 1_000L
    }
}
