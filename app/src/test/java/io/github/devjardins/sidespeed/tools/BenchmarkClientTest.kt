package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.CompileMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class BenchmarkClientTest {
    private fun submission() = BenchmarkSubmission(
        removalId = "0".repeat(32),
        tvModel = "Example TV",
        api = 34,
        pkg = "com.example.tv",
        versionCode = 10,
        mode = CompileMode.SPEED,
        beforeFilter = "verify",
        afterFilter = "speed",
        beforeMs = 800,
        afterMs = 1000,
        appVersion = "0.9.0",
    )

    @Test fun send_201_isSent() = runTest {
        val client = BenchmarkClient(baseUrl = "https://example.invalid", http = { _, _, _ -> 201 })
        assertEquals(ShareOutcome.Sent, client.send(submission()))
    }

    @Test fun send_500_isFailed() = runTest {
        val client = BenchmarkClient(baseUrl = "https://example.invalid", http = { _, _, _ -> 500 })
        assertEquals(ShareOutcome.Failed, client.send(submission()))
    }

    @Test fun send_ioException_isFailed() = runTest {
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            http = { _, _, _ -> throw IOException("offline") },
        )
        assertEquals(ShareOutcome.Failed, client.send(submission()))
    }

    @Test fun send_postsExactJsonToBaseUrl() = runTest {
        val seen = mutableListOf<Triple<String, String, String?>>()
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            http = { method, url, body -> seen += Triple(method, url, body); 201 },
        )
        val s = submission()
        client.send(s)
        assertEquals(listOf(Triple("POST", "https://example.invalid", s.toJson())), seen)
    }

    @Test fun removeAll_deletesBaseUrlSlashId() = runTest {
        val seen = mutableListOf<Pair<String, String>>()
        val client = BenchmarkClient(
            baseUrl = "https://example.invalid",
            http = { method, url, _ -> seen += method to url; 204 },
        )
        client.removeAll("a".repeat(32))
        assertEquals(listOf("DELETE" to "https://example.invalid/" + "a".repeat(32)), seen)
    }

    @Test fun removeAll_204_isSent() = runTest {
        val client = BenchmarkClient(baseUrl = "https://example.invalid", http = { _, _, _ -> 204 })
        assertEquals(ShareOutcome.Sent, client.removeAll("a".repeat(32)))
    }
}
