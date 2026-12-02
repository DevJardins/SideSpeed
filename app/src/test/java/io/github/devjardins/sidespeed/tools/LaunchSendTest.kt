package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.launch.LaunchRow
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchSendTest {
    private fun row() = LaunchRow(
        removalId = "0".repeat(32),
        tvModel = "Example TV",
        api = 34,
        pkg = "com.example.tv",
        versionCode = 10L,
        filter = "speed",
        coldCount = 5,
        medianMs = 500,
        q1Ms = 450,
        q3Ms = 560,
        appVersion = "0.9.0",
    )

    @Test fun sendLaunchesPostsRowsJson() = runTest {
        val seen = mutableListOf<Triple<String, String, String?>>()
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            launchesUrl = "https://example.invalid/launches",
            http = { method, url, body -> seen += Triple(method, url, body); 201 },
        )
        client.sendLaunches(listOf(row()))
        assertEquals(1, seen.size)
        val (method, url, body) = seen[0]
        assertEquals("POST", method)
        assertEquals("https://example.invalid/launches", url)
        val json = JSONObject(body!!)
        assertEquals(setOf("rows"), json.keys().asSequence().toSet())
        val rows = json.getJSONArray("rows")
        assertEquals(1, rows.length())
        val sent = rows.getJSONObject(0)
        assertEquals(
            setOf(
                "removal_id", "tv_model", "api", "package", "version_code", "filter",
                "cold_count", "median_ms", "q1_ms", "q3_ms", "app_version",
            ),
            sent.keys().asSequence().toSet(),
        )
        assertEquals("0".repeat(32), sent.getString("removal_id"))
        assertEquals("Example TV", sent.getString("tv_model"))
        assertEquals(34, sent.getInt("api"))
        assertEquals("com.example.tv", sent.getString("package"))
        assertEquals(10, sent.getInt("version_code"))
        assertEquals("speed", sent.getString("filter"))
        assertEquals(5, sent.getInt("cold_count"))
        assertEquals(500, sent.getInt("median_ms"))
        assertEquals(450, sent.getInt("q1_ms"))
        assertEquals(560, sent.getInt("q3_ms"))
        assertEquals("0.9.0", sent.getString("app_version"))
    }

    @Test fun sendLaunches_201_isSent() = runTest {
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            launchesUrl = "https://example.invalid/launches",
            http = { _, _, _ -> 201 },
        )
        assertEquals(ShareOutcome.Sent, client.sendLaunches(listOf(row())))
    }

    @Test fun sendLaunches_500_isFailed() = runTest {
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            launchesUrl = "https://example.invalid/launches",
            http = { _, _, _ -> 500 },
        )
        assertEquals(ShareOutcome.Failed, client.sendLaunches(listOf(row())))
    }
}
