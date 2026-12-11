package io.github.devjardins.sidespeed.update

import io.github.devjardins.sidespeed.sources.InMemoryHttpConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A body that blocks until it is closed, like a trickling socket read. */
private class BlockingDownloadStream : java.io.InputStream() {
    @Volatile var closed = false
    override fun read(): Int {
        while (!closed) Thread.sleep(20)
        throw java.net.SocketException("closed")
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int = read()
    override fun close() {
        closed = true
    }
}

class UpdateDownloadTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun asset_url_for_valid_tag() {
        assertEquals(
            "https://github.com/DevJardins/SideSpeed/releases/download/v0.5.0/SideSpeed.apk",
            releaseAssetUrl("v0.5.0", "SideSpeed.apk"),
        )
    }

    @Test fun asset_url_rejects_bad_tag() {
        assertEquals(null, releaseAssetUrl("v0.5.0/../x", "SideSpeed.apk"))
        assertEquals(null, releaseAssetUrl("", "SideSpeed.apk"))
        assertEquals(null, releaseAssetUrl("latest", "SideSpeed.apk"))
    }

    @Test fun debug_http_base_allowed_only_for_emulator_host() {
        // Unit tests run the debug variant, so the debug hook is active here.
        assertEquals(
            "http://10.0.2.2:8000/v0.5.0/SideSpeed.apk",
            releaseAssetUrl("v0.5.0", "SideSpeed.apk", "http://10.0.2.2:8000"),
        )
        assertEquals(null, releaseAssetUrl("v0.5.0", "SideSpeed.apk", "http://evil.example:8000"))
        assertEquals(null, releaseAssetUrl("v0.5.0", "SideSpeed.apk", "http://10.0.2.2.evil.example:8000"))
        assertEquals(null, releaseAssetUrl("v0.5.0", "SideSpeed.apk", "http://10.0.2.2.evil.example:8000/v0.5.0"))
    }

    private fun bytes(n: Int): ByteArray = ByteArray(n) { (it % 251).toByte() }

    @Test fun download_writes_file_and_reports_progress_to_100() = runBlocking {
        val data = bytes(100_000)
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("https://example.com/SideSpeed.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmp.root.resolve("SideSpeed.apk")
        val progress = mutableListOf<Int>()
        val result = dl.downloadTo("https://example.com/SideSpeed.apk", dest, onProgress = { progress += it })
        assertTrue(result.isSuccess)
        assertEquals(data.toList(), dest.readBytes().toList())
        assertFalse(tmp.root.resolve("SideSpeed.apk.tmp").exists())
        assertTrue(progress.isNotEmpty())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun download_over_cap_fails_and_deletes_partial() = runBlocking {
        val data = bytes(100)
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("https://example.com/SideSpeed.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmp.root.resolve("SideSpeed.apk")
        val result = dl.downloadTo("https://example.com/SideSpeed.apk", dest, maxBytes = 10)
        assertTrue(result.isFailure)
        assertFalse("dest must not exist", dest.exists())
        assertFalse("partial must not exist", tmp.root.resolve("SideSpeed.apk.tmp").exists())
    }

    @Test fun download_body_shorter_than_content_length_fails_and_deletes() = runBlocking {
        val data = bytes(10)
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("https://example.com/SideSpeed.apk", 100L, ByteArrayInputStream(data))
        })
        val dest = tmp.root.resolve("SideSpeed.apk")
        assertTrue(dl.downloadTo("https://example.com/SideSpeed.apk", dest).isFailure)
        assertFalse(dest.exists())
    }

    @Test fun download_non_https_final_url_fails() = runBlocking {
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("http://example.com/SideSpeed.apk", 10L, ByteArrayInputStream(bytes(10)))
        })
        val dest = tmp.root.resolve("SideSpeed.apk")
        assertTrue(dl.downloadTo("http://example.com/SideSpeed.apk", dest).isFailure)
        assertFalse(dest.exists())
    }

    @Test fun fetch_text_reads_body() = runBlocking {
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("https://example.com/SHA256SUMS.txt", 3L, ByteArrayInputStream("abc".toByteArray()))
        })
        assertEquals("abc", dl.fetchText("https://example.com/SHA256SUMS.txt").getOrThrow())
    }

    @Test fun fetch_text_over_cap_fails() = runBlocking {
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("https://example.com/x", 100L, ByteArrayInputStream(bytes(100)))
        })
        try {
            dl.fetchText("https://example.com/x", maxBytes = 10).getOrThrow()
            fail("expected failure")
        } catch (_: IllegalStateException) {
        }
    }

    @Test fun ordinaryDownloadsRejectDebugCleartextFinalUrls() = runBlocking {
        val dl = UpdateDownload(open = {
            UpdateDownload.Opened("http://10.0.2.2:8000/app.apk", 10L, bytes(10).inputStream())
        })
        val dest = tmp.root.resolve("app.apk")
        assertTrue(dl.downloadTo("https://example.com/app.apk", dest).isFailure)
        assertFalse(dest.exists())
    }

    @Test(timeout = 30_000) fun slowFetchTextHitsTheFetchDeadline() = runBlocking {
        val stream = BlockingDownloadStream()
        var aborted = false
        val dl = UpdateDownload(
            open = {
                UpdateDownload.Opened("https://example.com/SHA256SUMS.txt", -1L, stream) { aborted = true }
            },
            downloadDeadlineMs = 60_000L,
            fetchDeadlineMs = 1_000L,
        )
        val start = System.currentTimeMillis()
        val result = dl.fetchText("https://example.com/SHA256SUMS.txt")
        val elapsed = System.currentTimeMillis() - start
        assertTrue(result.isFailure)
        assertTrue("blocked fetch must abort near the deadline (elapsed=${elapsed}ms)", elapsed < 10_000L)
        assertTrue("the open stream must be closed", stream.closed)
        assertTrue("the connection must be aborted", aborted)
    }

    @Test(timeout = 30_000) fun slowDownloadHitsTheDownloadDeadline() = runBlocking {
        val stream = BlockingDownloadStream()
        var aborted = false
        val dl = UpdateDownload(
            open = {
                UpdateDownload.Opened("https://example.com/SideSpeed.apk", -1L, stream) { aborted = true }
            },
            downloadDeadlineMs = 1_000L,
        )
        val dest = tmp.root.resolve("SideSpeed.apk")
        val start = System.currentTimeMillis()
        val result = dl.downloadTo("https://example.com/SideSpeed.apk", dest)
        val elapsed = System.currentTimeMillis() - start
        assertTrue(result.isFailure)
        assertTrue("blocked download must abort near the deadline (elapsed=${elapsed}ms)", elapsed < 10_000L)
        assertTrue("the open stream must be closed", stream.closed)
        assertTrue("the connection must be aborted", aborted)
        assertFalse(dest.exists())
        assertFalse(tmp.root.resolve("SideSpeed.apk.tmp").exists())
    }

    @Test fun fastDownloadIsUnaffected() = runBlocking {
        val data = bytes(1_000)
        val dl = UpdateDownload(
            open = {
                UpdateDownload.Opened("https://example.com/SideSpeed.apk", data.size.toLong(), ByteArrayInputStream(data))
            },
            downloadDeadlineMs = 5_000L,
        )
        val dest = tmp.root.resolve("SideSpeed.apk")
        assertTrue(dl.downloadTo("https://example.com/SideSpeed.apk", dest).isSuccess)
        assertEquals(data.toList(), dest.readBytes().toList())
    }

    @Test fun resultAfterTheDeadlineIsAFailure() = runBlocking {
        val aborted = CountDownLatch(1)
        val stream = object : InputStream() {
            override fun read(): Int {
                check(aborted.await(5, TimeUnit.SECONDS))
                return -1
            }
        }
        val url = "https://example.com/SideSpeed.apk"
        val download = UpdateDownload(
            open = { UpdateDownload.Opened(url, 0L, stream, aborted::countDown) },
            downloadDeadlineMs = 250L,
        )
        val dest = tmp.root.resolve("SideSpeed.apk")

        assertTrue(download.downloadTo(url, dest).exceptionOrNull() is SocketTimeoutException)
        assertEquals(0L, aborted.count)
        assertFalse(dest.exists())
        assertFalse(tmp.root.resolve("SideSpeed.apk.tmp").exists())
    }

    @Test fun ordinaryOpenerRefusesCleartextBeforeFollowingTheRedirect() {
        val hops = mutableListOf<String>()
        val result = runCatching {
            UpdateDownload.httpOpen("https://example.com/app.apk", connect = { url ->
                hops += url.toString()
                if (url.protocol == "https") {
                    InMemoryHttpConnection(url, 302, mapOf("Location" to "http://10.0.2.2:8000/app.apk"))
                } else {
                    InMemoryHttpConnection(url, 200)
                }
            }).body.close()
        }
        assertTrue(result.isFailure)
        assertEquals(listOf("https://example.com/app.apk"), hops)
    }
}
