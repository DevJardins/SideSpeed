package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.testing.english
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsStoreTest {
    @Test fun cleanupRecordRoundTrip() {
        val full = CleanupRecord(atMs = 1_764_000_000_000, freedBytes = 840_000_000, skipped = null)
        assertEquals(full, parseCleanupRecord(encodeCleanupRecord(full)))

        val skipped = CleanupRecord(atMs = 42, freedBytes = null, skipped = SkipReason.HELPER_DOWN.name)
        assertEquals(skipped, parseCleanupRecord(encodeCleanupRecord(skipped)))
    }

    @Test fun old_cleanup_record_shows_stored_reason() {
        val legacy = CleanupRecord(atMs = 42, freedBytes = null, skipped = "Helper not running")
        assertEquals("Helper not running", legacy.skipText()?.english())

        val enumRecord = CleanupRecord(atMs = 42, freedBytes = null, skipped = SkipReason.HELPER_DOWN.name)
        assertEquals("Helper not running", enumRecord.skipText()?.english())
        assertEquals(
            "Restart the helper to use this",
            CleanupRecord(atMs = 42, freedBytes = null, skipped = SkipReason.HELPER_OUTDATED.name).skipText()?.english(),
        )
        assertEquals(
            "Helper refused the command",
            CleanupRecord(atMs = 42, freedBytes = null, skipped = SkipReason.REFUSED.name).skipText()?.english(),
        )

        val custom = CleanupRecord(atMs = 42, freedBytes = null, skipped = "exit 1")
        assertEquals("exit 1", custom.skipText()?.english())
    }

    @Test fun cleanupRecordMalformedIsNull() {
        assertNull(parseCleanupRecord(null))
        assertNull(parseCleanupRecord(""))
        assertNull(parseCleanupRecord("not-a-record"))
        assertNull(parseCleanupRecord("12|34"))
    }

    @Test fun launchResultRoundTrip() {
        val withBefore = LaunchResult(
            pkg = "com.x.y",
            versionCode = 12,
            lastUpdateTime = 345,
            beforeMs = 1900,
            afterMs = 1100,
            atMs = 678,
        )
        assertEquals(withBefore, parseLaunchResult("com.x.y", encodeLaunchResult(withBefore)))

        val withoutBefore = withBefore.copy(beforeMs = null)
        assertEquals(withoutBefore, parseLaunchResult("com.x.y", encodeLaunchResult(withoutBefore)))
    }

    @Test fun launchResultMalformedIsNull() {
        assertNull(parseLaunchResult("com.x.y", null))
        assertNull(parseLaunchResult("com.x.y", ""))
        assertNull(parseLaunchResult("com.x.y", "1|2|3"))
    }

    @Test fun encodesAndParsesVerdict() {
        val faster = LaunchResult(
            pkg = "com.x.y",
            versionCode = 12,
            lastUpdateTime = 345,
            beforeMs = 1900,
            afterMs = 1100,
            atMs = 678,
            benchmarkMode = CompileMode.SPEED,
            verdict = Verdict.FASTER,
            gainLowPct = 25,
            gainHighPct = 34,
            launchesEach = 7,
        )
        assertEquals(faster, parseLaunchResult("com.x.y", encodeLaunchResult(faster)))
        val unclear = faster.copy(verdict = Verdict.CANT_TELL, gainLowPct = -3, gainHighPct = 4)
        assertEquals(unclear, parseLaunchResult("com.x.y", encodeLaunchResult(unclear)))
        // Unknown verdict names decode as null while the rest of the record survives.
        assertEquals(
            faster.copy(verdict = null),
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|BOGUS|25|34|7"),
        )
    }

    @Test fun encodesAndParsesHomeCompileMarker() {
        val faster = LaunchResult(
            pkg = "com.x.y",
            versionCode = 12,
            lastUpdateTime = 345,
            beforeMs = 1900,
            afterMs = 1100,
            atMs = 678,
            benchmarkMode = CompileMode.SPEED,
            verdict = Verdict.FASTER,
            gainLowPct = 25,
            gainHighPct = 34,
            launchesEach = 7,
        )
        // The experiment marks its own result with an 11th field; plain results stay at 10.
        assertEquals(
            "12|345|1900|1100|678|speed|FASTER|25|34|7|h",
            encodeLaunchResult(faster.copy(homeCompile = true)),
        )
        assertEquals(
            "12|345|1900|1100|678|speed|FASTER|25|34|7",
            encodeLaunchResult(faster),
        )
        val home = faster.copy(homeCompile = true)
        assertEquals(home, parseLaunchResult("com.x.y", encodeLaunchResult(home)))
        // A 10-field record is never a home-compile result.
        assertEquals(
            faster,
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|FASTER|25|34|7"),
        )
        // A non-marker 11th field is ignored, not an error.
        assertEquals(
            faster,
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|FASTER|25|34|7|x"),
        )
    }

    @Test fun encodesAndParsesBeforeAndAfterFilters() {
        val base = LaunchResult(
            pkg = "com.x.y",
            versionCode = 12,
            lastUpdateTime = 345,
            beforeMs = 1900,
            afterMs = 1100,
            atMs = 678,
            benchmarkMode = CompileMode.SPEED,
            verdict = Verdict.FASTER,
            gainLowPct = 25,
            gainHighPct = 34,
            launchesEach = 7,
            beforeFilter = "verify",
            afterFilter = "speed",
        )
        assertEquals(
            "12|345|1900|1100|678|speed|FASTER|25|34|7||verify|speed",
            encodeLaunchResult(base),
        )
        assertEquals(base, parseLaunchResult("com.x.y", encodeLaunchResult(base)))

        val home = base.copy(
            homeCompile = true,
            beforeFilter = "speed-profile",
            afterFilter = "speed",
        )
        assertEquals(
            "12|345|1900|1100|678|speed|FASTER|25|34|7|h|speed-profile|speed",
            encodeLaunchResult(home),
        )
        assertEquals(home, parseLaunchResult("com.x.y", encodeLaunchResult(home)))

        val partial = base.copy(beforeFilter = "verify", afterFilter = null)
        assertEquals(partial, parseLaunchResult("com.x.y", encodeLaunchResult(partial)))

        // Malformed filter tokens decode as null while preserving the record.
        assertEquals(
            base.copy(beforeFilter = null, afterFilter = "speed"),
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|FASTER|25|34|7||bad 1|speed"),
        )
        // Legacy 10- and 11-field records decode null filters.
        assertEquals(
            base.copy(beforeFilter = null, afterFilter = null),
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|FASTER|25|34|7"),
        )
        assertEquals(
            base.copy(homeCompile = true, beforeFilter = null, afterFilter = null),
            parseLaunchResult("com.x.y", "12|345|1900|1100|678|speed|FASTER|25|34|7|h"),
        )
    }

    @Test fun encodesAndParsesV3RunsAndConditions() {
        val v3 = LaunchResult(
            pkg = "com.x.y",
            versionCode = 12,
            lastUpdateTime = 345,
            beforeMs = 1900,
            afterMs = 1100,
            atMs = 678,
            benchmarkMode = CompileMode.SPEED,
            verdict = Verdict.FASTER,
            gainLowPct = 25,
            gainHighPct = 34,
            launchesEach = 7,
            beforeFilter = "verify",
            afterFilter = "speed",
            beforeRunsMs = listOf(1850, 1880, 1890, 1900, 1910, 1920, 1940),
            afterRunsMs = listOf(1070, 1080, 1090, 1100, 1110, 1120, 1130),
            warmups = 1,
            compileMs = 14200,
            methodV = 2,
            thermalStatus = 0,
            lowMemory = false,
        )
        assertEquals(v3, parseLaunchResult("com.x.y", encodeLaunchResult(v3)))
        val withNulls = v3.copy(compileMs = null, thermalStatus = null, lowMemory = null)
        assertEquals(withNulls, parseLaunchResult("com.x.y", encodeLaunchResult(withNulls)))
    }

    @Test fun parsesLegacyLaunchResult() {
        // 5-field records from 0.9.x have no mode and no verdict.
        assertEquals(
            LaunchResult("com.x.y", 7, 100, 1900, 1100, 1),
            parseLaunchResult("com.x.y", "7|100|1900|1100|1"),
        )
        // 6-field records from 0.9.x have a mode but no verdict.
        assertEquals(
            LaunchResult("com.x.y", 7, 100, 1900, 1100, 678, CompileMode.SPEED),
            parseLaunchResult("com.x.y", "7|100|1900|1100|678|speed"),
        )
    }

    @Test fun animationOriginalsRoundTrip() {
        val full = AnimationOriginals(window = "1", transition = "0.5", animator = "1.5")
        assertEquals(full, parseAnimationOriginals(encodeAnimationOriginals(full)))

        val empty = AnimationOriginals(window = null, transition = null, animator = null)
        assertEquals(empty, parseAnimationOriginals(encodeAnimationOriginals(empty)))
    }

    @Test fun restorePendingRoundTrip() {
        val full = RestorePending(pkg = "com.x.y", mode = CompileMode.SPEED, versionCode = 12)
        assertEquals(full, parseRestorePending(encodeRestorePending(full)))
    }

    @Test fun restorePendingMalformedIsNull() {
        assertNull(parseRestorePending(null))
        assertNull(parseRestorePending(""))
        assertNull(parseRestorePending("com.x.y|speed"))
        assertNull(parseRestorePending("com.x.y|warp|12"))
    }

    @Test fun homeCompilePendingRoundTrip() {
        for (phase in HomeCompilePhase.entries) {
            val r = HomeCompilePending(pkg = "com.x.y", cls = "com.x.y.Main", phase = phase)
            assertEquals(r, parseHomeCompilePending(encodeHomeCompilePending(r)))
        }
    }

    @Test fun homeCompilePendingMalformedIsNull() {
        assertNull(parseHomeCompilePending(null))
        assertNull(parseHomeCompilePending(""))
        assertNull(parseHomeCompilePending("com.x.y"))
        assertNull(parseHomeCompilePending("com.x.y|com.x.y.Main"))
        assertNull(parseHomeCompilePending("|com.x.y.Main|SWITCHED"))
        assertNull(parseHomeCompilePending("com.x.y||SWITCHED"))
        assertNull(parseHomeCompilePending("com.x.y|com.x.y.Main|BOGUS"))
    }

    @Test fun extrasDisabledRoundTrip() {
        val records = listOf(
            DisabledRecord("com.a", 100),
            DisabledRecord("com.b", 200),
        )
        assertEquals(records, parseExtrasDisabled(encodeExtrasDisabled(records)))
    }

    @Test fun cleanupThresholdBytes() {
        assertEquals(null, CleanupThreshold.OFF.bytes)
        assertEquals(500_000_000L, CleanupThreshold.MB_500.bytes)
        assertEquals(1_000_000_000L, CleanupThreshold.GB_1.bytes)
        assertEquals(2_000_000_000L, CleanupThreshold.GB_2.bytes)
    }

    private fun dataStoreToolsStore(dir: java.io.File): DataStoreToolsStore {
        val dataStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> =
            androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                scope = kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob(),
                ),
                produceFile = { java.io.File(dir, "tools.preferences_pb") },
            )
        return DataStoreToolsStore(dataStore)
    }

    @Test fun ensureRemovalId_isStable_untilCleared() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("tools-store-test").toFile()
        try {
            val store = dataStoreToolsStore(dir)
            assertNull(store.benchmarkRemovalId.first())
            val id = store.ensureBenchmarkRemovalId()
            assertTrue(Regex("[0-9a-f]{32}").matches(id))
            assertEquals(id, store.benchmarkRemovalId.first())
            assertEquals(id, store.ensureBenchmarkRemovalId())
            store.clearBenchmarkRemovalId()
            assertNull(store.benchmarkRemovalId.first())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun clearRemovalId_clearsSharedAt() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("tools-store-test").toFile()
        try {
            val store = dataStoreToolsStore(dir)
            store.ensureBenchmarkRemovalId()
            assertNull(store.benchmarkSharedAt("com.example.tv").first())
            store.setBenchmarkSharedAt("com.example.tv", 456L)
            assertEquals(456L, store.benchmarkSharedAt("com.example.tv").first())
            store.clearBenchmarkRemovalId()
            assertNull(store.benchmarkSharedAt("com.example.tv").first())
        } finally {
            dir.deleteRecursively()
        }
    }
}
