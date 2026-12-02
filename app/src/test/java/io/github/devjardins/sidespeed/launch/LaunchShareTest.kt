package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.bench.BenchStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchShareTest {
    private fun sample(pkg: String = "a.b", version: Long = 1L, filter: String = "speed", epoch: Long = 1_000L, ms: Int = 500) =
        LaunchSample(pkg, version, filter, epoch, ms)

    @Test fun rowsNeedThreeSamples() {
        val samples = listOf(
            sample(epoch = 1_000L, ms = 500),
            sample(epoch = 2_000L, ms = 520),
        )
        assertTrue(launchRows(samples, "Model", 34, "0.7.0", "r").isEmpty())
        val three = samples + sample(epoch = 3_000L, ms = 510)
        assertEquals(1, launchRows(three, "Model", 34, "0.7.0", "r").size)
    }

    @Test fun rowsQuartilesMatchBenchStats() {
        val ms = listOf(100, 200, 300, 400, 500)
        val samples = ms.mapIndexed { i, m -> sample(epoch = 1_000L + i, ms = m) }
        val rows = launchRows(samples, "Model", 34, "0.7.0", "removal-1")
        assertEquals(1, rows.size)
        val row = rows[0]
        val sorted = ms.map { it.toLong() }.sorted()
        assertEquals(BenchStats.quantile(sorted, 0.5).toInt(), row.medianMs)
        assertEquals(BenchStats.quantile(sorted, 0.25).toInt(), row.q1Ms)
        assertEquals(BenchStats.quantile(sorted, 0.75).toInt(), row.q3Ms)
        assertEquals(5, row.coldCount)
        assertEquals("removal-1", row.removalId)
        assertEquals("Model", row.tvModel)
        assertEquals(34, row.api)
        assertEquals("a.b", row.pkg)
        assertEquals(1L, row.versionCode)
        assertEquals("speed", row.filter)
        assertEquals("0.7.0", row.appVersion)
    }

    @Test fun rowsCapAt200() {
        val samples = (0 until 250).flatMap { g ->
            listOf(
                sample(pkg = "p.$g", epoch = 1_000L + g, ms = 500),
                sample(pkg = "p.$g", epoch = 2_000L + g, ms = 520),
                sample(pkg = "p.$g", epoch = 3_000L + g, ms = 510),
            )
        }
        val rows = launchRows(samples, "Model", 34, "0.7.0", "r")
        assertEquals(200, rows.size)
    }

    @Test fun rowsNewestFirst() {
        val old = listOf(
            sample(pkg = "old.pkg", epoch = 1_000L, ms = 500),
            sample(pkg = "old.pkg", epoch = 1_001L, ms = 520),
            sample(pkg = "old.pkg", epoch = 1_002L, ms = 510),
        )
        val new = listOf(
            sample(pkg = "new.pkg", epoch = 9_000L, ms = 500),
            sample(pkg = "new.pkg", epoch = 9_001L, ms = 520),
            sample(pkg = "new.pkg", epoch = 9_002L, ms = 510),
        )
        val rows = launchRows(old + new, "Model", 34, "0.7.0", "r")
        assertEquals(listOf("new.pkg", "old.pkg"), rows.map { it.pkg })
    }

    @Test fun rowsDropOutOfRange() {
        val tiny = listOf(
            sample(pkg = "tiny.pkg", epoch = 1_000L, ms = 10),
            sample(pkg = "tiny.pkg", epoch = 1_001L, ms = 12),
            sample(pkg = "tiny.pkg", epoch = 1_002L, ms = 11),
        )
        val huge = listOf(
            sample(pkg = "huge.pkg", epoch = 1_000L, ms = 61_000),
            sample(pkg = "huge.pkg", epoch = 1_001L, ms = 62_000),
            sample(pkg = "huge.pkg", epoch = 1_002L, ms = 61_500),
        )
        val ok = listOf(
            sample(pkg = "ok.pkg", epoch = 1_000L, ms = 500),
            sample(pkg = "ok.pkg", epoch = 1_001L, ms = 520),
            sample(pkg = "ok.pkg", epoch = 1_002L, ms = 510),
        )
        val rows = launchRows(tiny + huge + ok, "Model", 34, "0.7.0", "r")
        assertEquals(listOf("ok.pkg"), rows.map { it.pkg })
    }
}
