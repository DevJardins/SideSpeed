package io.github.devjardins.sidespeed.tools

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns the sharing ID and orders sends and removals across screens. */
class BenchmarkShareRepository(
    private val store: ToolsStore,
    private val client: BenchmarkClient = BenchmarkClient(),
) {
    private val operations = Mutex()
    private var previewId: String? = null

    val removalId = store.benchmarkRemovalId

    fun sharedAt(pkg: String) = store.benchmarkSharedAt(pkg)

    /** The ID shown in the confirmation is only persisted once Send is pressed. */
    suspend fun previewRemovalId(): String = operations.withLock {
        removalId.first() ?: previewId ?: newRemovalId().also { previewId = it }
    }

    suspend fun send(submission: BenchmarkSubmission, measuredAtMs: Long): ShareOutcome = operations.withLock {
        val storedId = removalId.first()
        // Removal may have invalidated a confirmation on another screen.
        if (submission.removalId != (storedId ?: previewId)) return@withLock ShareOutcome.Failed

        // Once started, finish the request and its store changes even if the screen goes away.
        withContext(NonCancellable) {
            if (storedId == null) {
                store.setBenchmarkRemovalId(submission.removalId)
                previewId = null
            }
            val outcome = client.send(submission)
            if (outcome == ShareOutcome.Sent) store.setBenchmarkSharedAt(submission.pkg, measuredAtMs)
            outcome
        }
    }

    suspend fun removeAll(): ShareOutcome = operations.withLock {
        val id = removalId.first() ?: return@withLock ShareOutcome.Sent
        withContext(NonCancellable) {
            val outcome = client.removeAll(id)
            if (outcome == ShareOutcome.Sent) {
                store.clearBenchmarkRemovalId()
                previewId = null
            }
            outcome
        }
    }
}
