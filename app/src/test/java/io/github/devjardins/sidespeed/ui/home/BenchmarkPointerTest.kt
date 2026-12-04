package io.github.devjardins.sidespeed.ui.home

import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.tools.LaunchResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class BenchmarkPointerTest {
    private fun record(success: Boolean) = JobRecord(
        pkg = "com.example.tv",
        label = "Example",
        epochMs = 1L,
        success = success,
        message = "",
    )

    private fun measured() = LaunchResult(
        pkg = "com.example.tv",
        versionCode = 7,
        lastUpdateTime = 100,
        beforeMs = 1900,
        afterMs = 1100,
        atMs = 1L,
        benchmarkMode = CompileMode.SPEED,
    )

    private fun unmeasured() = LaunchResult(
        pkg = "com.example.tv",
        versionCode = 7,
        lastUpdateTime = 100,
        beforeMs = null,
        afterMs = 1100,
        atMs = 1L,
    )

    @Test fun pointer_showsAfterSuccessfulHistoryWithoutBenchmark() {
        assertTrue(shouldShowBenchmarkPointer(listOf(record(true)), emptyMap(), done = false))
    }

    @Test fun pointer_hiddenWhenDone() {
        assertFalse(shouldShowBenchmarkPointer(listOf(record(true)), emptyMap(), done = true))
    }

    @Test fun pointer_hiddenWithoutSuccessfulHistory() {
        assertFalse(shouldShowBenchmarkPointer(emptyList(), emptyMap(), done = false))
        assertFalse(shouldShowBenchmarkPointer(listOf(record(false)), emptyMap(), done = false))
    }

    @Test fun pointer_hiddenWhenAnyBenchmarkResultExists() {
        assertFalse(
            shouldShowBenchmarkPointer(
                listOf(record(true)),
                mapOf("com.example.tv" to measured()),
                done = false,
            ),
        )
        assertTrue(
            shouldShowBenchmarkPointer(
                listOf(record(true)),
                mapOf("com.example.tv" to unmeasured()),
                done = false,
            ),
        )
    }

    @Test fun pointer_hiddenAfterHomeCompileEvenWhenReverted() {
        // Home results always store SPEED now; a reverted one is still a measured launch.
        val revertedHome = measured().copy(homeCompile = true, verdict = Verdict.CANT_TELL)
        assertFalse(
            shouldShowBenchmarkPointer(
                listOf(record(true)),
                mapOf("com.example.tv" to revertedHome),
                done = false,
            ),
        )
    }

    @Test fun open_or_dismiss_setsDone() = runTest {
        val dir = Files.createTempDirectory("pointer-test").toFile()
        try {
            val store = io.github.devjardins.sidespeed.tools.DataStoreToolsStore(
                androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                    scope = kotlinx.coroutines.CoroutineScope(
                        kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob(),
                    ),
                    produceFile = { java.io.File(dir, "tools.preferences_pb") },
                ),
            )
            assertFalse(store.benchmarkPointerDone.first())
            store.setBenchmarkPointerDone()
            assertTrue(store.benchmarkPointerDone.first())
        } finally {
            dir.deleteRecursively()
        }
    }
}
