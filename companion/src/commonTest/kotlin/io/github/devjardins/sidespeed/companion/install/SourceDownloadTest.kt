package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.remote.SourceOffer
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files

class SourceDownloadTest {
    private fun offer(
        size: Long? = 100L,
        sha256: String? = null,
        url: String = "https://example.com/app.apk",
    ) = SourceOffer(
        id = "abcdef012345",
        versionName = "1.5",
        versionCode = 42L,
        downloadUrl = url,
        sha256 = sha256,
        size = size,
        signers = emptySet(),
        pkg = "com.example.app",
    )

    private fun bytes(n: Int): ByteArray = ByteArray(n) { (it % 251).toByte() }

    private fun tmpFile(): File = Files.createTempFile("sidespeed-source-test-", ".apk").toFile().also { it.delete() }

    private fun shaOf(data: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(data).toHexString()

    @Test fun happyPathWritesFileAndReportsProgress() = runTest {
        val data = bytes(100)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        val progress = mutableListOf<Int>()
        val result = dl.download(offer(size = data.size.toLong(), sha256 = shaOf(data)), dest) { progress += it }
        assertTrue(result.isSuccess)
        assertEquals(data.toList(), dest.readBytes().toList())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
        dest.delete()
    }

    @Test fun httpFinalUrlIsRefusedAndDeletesDest() = runTest {
        val data = bytes(10)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("http://example.com/app.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmpFile().also { it.writeBytes(bytes(5)) }
        assertTrue(dl.download(offer(), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    @Test fun redirectToHttpIsRefused() = runTest {
        val dl = SourceDownload(open = {
            SourceDownload.Opened("http://example.com/other.apk", 10L, ByteArrayInputStream(bytes(10)))
        })
        val dest = tmpFile()
        assertTrue(dl.download(offer(), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    @Test fun overCapIsRefused() = runTest {
        val data = bytes(100)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        assertTrue(
            dl.download(offer(size = ApkInspector.MAX_INSTALL_BYTES + 1), dest) {}.isFailure,
        )
        assertFalse(dest.exists())
    }

    @Test fun sizeMismatchIsRefusedAndDeletesDest() = runTest {
        val data = bytes(50)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        assertTrue(dl.download(offer(size = 100L), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    @Test fun unknownLengthStillEnforcesKnownSize() = runTest {
        val data = bytes(50)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", -1L, ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        assertTrue(dl.download(offer(size = 100L), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    @Test fun shortBodyIsRefusedAndDeletesDest() = runTest {
        val data = bytes(10)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", 100L, ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        assertTrue(dl.download(offer(size = null), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    @Test fun shaMismatchIsRefusedAndDeletesDest() = runTest {
        val data = bytes(100)
        val dl = SourceDownload(open = {
            SourceDownload.Opened("https://example.com/app.apk", data.size.toLong(), ByteArrayInputStream(data))
        })
        val dest = tmpFile()
        assertTrue(
            dl.download(offer(size = data.size.toLong(), sha256 = "ab12".repeat(16)), dest) {}.isFailure,
        )
        assertFalse(dest.exists())
    }

    @Test fun deadlineExceededFailsAndDeletesDest() = runTest {
        val data = bytes(10_000)
        var calls = 0
        val dl = SourceDownload(
            open = {
                SourceDownload.Opened("https://example.com/app.apk", -1L, ByteArrayInputStream(data))
            },
            nowMs = { if (calls++ == 0) 0L else 60_000L },
            deadlineMs = 1_000L,
        )
        val dest = tmpFile()
        assertTrue(dl.download(offer(size = null), dest) {}.isFailure)
        assertFalse(dest.exists())
    }

    private class FakeConnection(url: URL, private val code: Int, private val location: String?) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String?): String? =
            if (name == "Location") location else null
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    @Test fun openerRefusesCleartextRedirectTarget() {
        val hops = mutableListOf<String>()
        val result = runCatching {
            SourceDownload.httpsOpen("https://example.com/app.apk") { url ->
                hops += url.toString()
                if (url.protocol == "https") {
                    FakeConnection(url, 302, "http://example.com/other.apk")
                } else {
                    FakeConnection(url, 200, null)
                }
            }.body.close()
        }
        assertTrue(result.isFailure)
        assertEquals(listOf("https://example.com/app.apk"), hops)
    }

    @Test fun openerRefusesTooManyRedirects() {
        val result = runCatching {
            SourceDownload.httpsOpen("https://example.com/app.apk") { url ->
                FakeConnection(url, 302, "https://example.com/next.apk")
            }.body.close()
        }
        assertTrue(result.isFailure)
    }

    @Test fun openerRefusesNonHttpsStart() {
        val result = runCatching {
            SourceDownload.httpsOpen("http://example.com/app.apk") { url ->
                FakeConnection(url, 200, null)
            }.body.close()
        }
        assertTrue(result.isFailure)
    }
}
