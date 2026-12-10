package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A body that blocks until it is closed, like a trickling socket read. */
private class BlockingBodyStream : InputStream() {
    @Volatile var closed = false
    override fun read(): Int {
        while (!closed) Thread.sleep(20)
        throw SocketException("closed")
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int = read()
    override fun close() {
        closed = true
    }
}

/** Headers that never arrive until disconnect, like a trickling status line. */
private class HangingHeadersConnection(url: URL) : HttpURLConnection(url) {
    @Volatile var disconnected = false
    override fun connect() = Unit
    override fun disconnect() {
        disconnected = true
    }
    override fun usingProxy(): Boolean = false
    override fun getResponseCode(): Int {
        while (!disconnected) Thread.sleep(20)
        throw SocketException("disconnected")
    }
    override fun getInputStream(): InputStream = ByteArray(0).inputStream()
}

class UrlConnectionSourceHttpTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun relativeLocationResolvesAgainstCurrentUrl() {
        assertEquals(
            "https://example.com/c",
            resolveRedirect("https://example.com/a/b", "../c"),
        )
        assertEquals(
            "https://example.com/other.apk",
            resolveRedirect("https://example.com/a/b", "/other.apk"),
        )
    }

    @Test fun httpsToHttpRedirectIsRefused() {
        assertNull(resolveRedirect("https://example.com/a", "http://example.com/b"))
    }

    @Test fun absoluteHttpsRedirectIsKept() {
        assertEquals(
            "https://cdn.example.com/f.apk",
            resolveRedirect("https://example.com/a", "https://cdn.example.com/f.apk"),
        )
    }

    @Test fun sixthRedirectIsRefused() {
        assertTrue(mayFollowRedirect(4))
        assertFalse(mayFollowRedirect(5))
    }

    @Test fun returnsEmptyBodiesForNonRedirect3xxResponses() = kotlinx.coroutines.runBlocking {
        for ((code, headers) in listOf(
            304 to mapOf("ETag" to "v1", "Location" to "/unused"),
            300 to emptyMap(),
            302 to emptyMap(),
            305 to mapOf("Location" to "/unused"),
        )) {
            val urls = mutableListOf<String>()
            val transport = UrlConnectionSourceHttp("SideSpeed", connect = { url ->
                urls += url.toString()
                InMemoryHttpConnection(url, code, headers)
            })
            val address = "https://example.com/metadata"
            val response = checkNotNull(transport.get(address, emptyMap(), 0))
            assertEquals(code, response.code)
            assertEquals(0, response.body.size)
            assertEquals(listOf(address), urls)
        }
    }

    @Test fun validatorsAreKeptOnSameOriginAndDroppedAcrossOrigins() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<InMemoryHttpConnection>()
        val transport = UrlConnectionSourceHttp("SideSpeed", connect = { url ->
            when (url.path) {
                "/original" -> InMemoryHttpConnection(url, 301, mapOf("Location" to "https://example.com:443/relative"))
                "/relative" -> InMemoryHttpConnection(url, 308, mapOf("Location" to "https://example.com:8443/final"))
                else -> InMemoryHttpConnection(url, 206)
            }.also(requests::add)
        })
        val validators = mapOf(
            "If-None-Match" to "v1",
            "if-modified-since" to "Wed, 21 Oct 2015 07:28:00 GMT",
            "If-Match" to "v1",
            "if-unmodified-since" to "Wed, 21 Oct 2015 07:28:00 GMT",
            "If-Range" to "v1",
        )
        val response = transport.get("https://example.com/original", validators + ("Range" to "bytes=0-0"), 1)
        assertEquals(206, response?.code)
        assertEquals(listOf("/original", "/relative", "/final"), requests.map { it.url.path })
        for ((name, value) in validators) {
            assertEquals(value, requests[0].getRequestProperty(name))
            assertEquals(value, requests[1].getRequestProperty(name))
            assertNull(requests[2].getRequestProperty(name))
        }
        assertEquals("bytes=0-0", requests[2].getRequestProperty("Range"))
    }

    @Test fun validatorsAreDroppedWhenARedirectFromNoPortAddsOne() = kotlinx.coroutines.runBlocking {
        // A URL with no port must not match a redirect to another port on the same host.
        val requests = mutableListOf<InMemoryHttpConnection>()
        val transport = UrlConnectionSourceHttp("SideSpeed", connect = { url ->
            when (url.path) {
                "/original" -> InMemoryHttpConnection(url, 302, mapOf("Location" to "https://example.com:8443/final"))
                else -> InMemoryHttpConnection(url, 200)
            }.also(requests::add)
        })
        transport.get("https://example.com/original", mapOf("If-None-Match" to "v1"), 1)
        assertEquals(listOf("/original", "/final"), requests.map { it.url.path })
        assertNull(requests[1].getRequestProperty("If-None-Match"))
    }

    @Test fun slowBodyPastTheDeadlineIsRefused() = kotlinx.coroutines.runBlocking {
        var now = 0L
        // Each read hands back one byte and advances the clock 1 s: never silent, never done in time.
        val endless = object : java.io.InputStream() {
            override fun read(): Int { now += 1_000L; return 1 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { now += 1_000L; b[off] = 1; return 1 }
        }
        val transport = UrlConnectionSourceHttp("SideSpeed", nowMs = { now }, connect = { url ->
            InMemoryHttpConnection(url, 200, body = { endless })
        })
        assertNull(transport.get("https://example.com/index-v1.jar", emptyMap(), 48L * 1024 * 1024))
        assertTrue(now in REQUEST_DEADLINE_MS..REQUEST_DEADLINE_MS + 2_000L)
    }

    @Test fun bodyWithinTheDeadlineIsKept() = kotlinx.coroutines.runBlocking {
        val transport = UrlConnectionSourceHttp("SideSpeed", nowMs = { 0L }, connect = { url ->
            InMemoryHttpConnection(url, 200, body = { "ok".toByteArray().inputStream() })
        })
        assertEquals("ok", String(checkNotNull(transport.get("https://example.com/a", emptyMap(), 10L)).body))
    }

    @Test(timeout = 30_000) fun slowHeadersHitTheRequestDeadline() = kotlinx.coroutines.runBlocking {
        val conns = mutableListOf<HangingHeadersConnection>()
        val transport = UrlConnectionSourceHttp("SideSpeed", requestDeadlineMs = 1_000L, connect = { url ->
            HangingHeadersConnection(url).also(conns::add)
        })
        val start = System.currentTimeMillis()
        val response = transport.get("https://example.com/a", emptyMap(), 1024L)
        val elapsed = System.currentTimeMillis() - start
        assertNull(response)
        assertTrue("hanging headers must abort near the deadline (elapsed=${elapsed}ms)", elapsed < 10_000L)
        assertTrue(conns.isNotEmpty() && conns.all { it.disconnected })
    }

    @Test(timeout = 30_000) fun slowBodyHitsTheRequestDeadline() = kotlinx.coroutines.runBlocking {
        val streams = mutableListOf<BlockingBodyStream>()
        val conns = mutableListOf<InMemoryHttpConnection>()
        val transport = UrlConnectionSourceHttp("SideSpeed", requestDeadlineMs = 1_000L, connect = { url ->
            InMemoryHttpConnection(url, 200, body = { BlockingBodyStream().also(streams::add) })
                .also(conns::add)
        })
        val start = System.currentTimeMillis()
        val response = transport.get("https://example.com/a", emptyMap(), 1024L)
        val elapsed = System.currentTimeMillis() - start
        assertNull(response)
        assertTrue("blocked body must abort near the deadline (elapsed=${elapsed}ms)", elapsed < 10_000L)
        assertTrue(conns.isNotEmpty() && conns.all { it.disconnected })
        assertTrue(streams.isNotEmpty() && streams.all { it.closed })
    }

    @Test(timeout = 30_000) fun slowBodyInFileHitsTheRequestDeadline() = kotlinx.coroutines.runBlocking {
        val streams = mutableListOf<BlockingBodyStream>()
        val transport = UrlConnectionSourceHttp("SideSpeed", requestDeadlineMs = 1_000L, connect = { url ->
            InMemoryHttpConnection(url, 200, body = { BlockingBodyStream().also(streams::add) })
        })
        val dest = tmp.root.resolve("index-v1.jar")
        val start = System.currentTimeMillis()
        val response = transport.getToFile("https://example.com/index-v1.jar", emptyMap(), 1024L, dest)
        val elapsed = System.currentTimeMillis() - start
        assertNull(response)
        assertTrue("blocked file body must abort near the deadline (elapsed=${elapsed}ms)", elapsed < 10_000L)
        assertTrue(streams.isNotEmpty() && streams.all { it.closed })
        assertFalse(dest.exists())
    }

    @Test fun getToFileStreamsBodyToDest() = kotlinx.coroutines.runBlocking {
        val transport = UrlConnectionSourceHttp("SideSpeed", connect = { url ->
            InMemoryHttpConnection(
                url,
                200,
                headers = mapOf("Etag" to "\"v1\""),
                body = { "hello".toByteArray().inputStream() },
            )
        })
        val dest = tmp.root.resolve("index-v1.jar")
        val response = checkNotNull(
            transport.getToFile("https://example.com/index-v1.jar", emptyMap(), 1024L, dest),
        )
        assertEquals(200, response.code)
        assertEquals("\"v1\"", response.headers["etag"])
        assertEquals(5L, response.bytes)
        assertEquals("hello", dest.readText())
    }

    @Test fun getToFileRefusesOverCap() = kotlinx.coroutines.runBlocking {
        val transport = UrlConnectionSourceHttp("SideSpeed", connect = { url ->
            InMemoryHttpConnection(url, 200, body = { ByteArray(100).inputStream() })
        })
        val dest = tmp.root.resolve("index-v1.jar")
        assertNull(transport.getToFile("https://example.com/index-v1.jar", emptyMap(), 10L, dest))
        assertFalse(dest.exists())
    }

    @Test fun fastResponseIsUnaffected() = kotlinx.coroutines.runBlocking {
        val transport = UrlConnectionSourceHttp("SideSpeed", requestDeadlineMs = 5_000L, connect = { url ->
            InMemoryHttpConnection(url, 200, body = { "ok".toByteArray().inputStream() })
        })
        val response = checkNotNull(transport.get("https://example.com/a", emptyMap(), 10L))
        assertEquals("ok", String(response.body))
        val dest = tmp.root.resolve("index-v1.jar")
        val file = checkNotNull(transport.getToFile("https://example.com/a", emptyMap(), 10L, dest))
        assertEquals(2L, file.bytes)
    }

    @Test fun resultAfterTheDeadlineIsAFailure() = kotlinx.coroutines.runBlocking {
        val url = "https://example.com/a"
        val dest = tmp.root.resolve("index-v1.jar")
        val requests: List<suspend (UrlConnectionSourceHttp) -> Any?> = listOf(
            { it.head(url, emptyMap()) },
            { it.get(url, emptyMap(), 10L) },
            { it.getToFile(url, emptyMap(), 10L, dest) },
        )
        for (request in requests) {
            val aborted = CountDownLatch(1)
            val transport = UrlConnectionSourceHttp("SideSpeed", nowMs = { 0L }, requestDeadlineMs = 250L, connect = {
                object : HttpURLConnection(it) {
                    override fun connect() = Unit
                    override fun disconnect() = aborted.countDown()
                    override fun usingProxy() = false
                    override fun getResponseCode(): Int {
                        check(aborted.await(5, TimeUnit.SECONDS))
                        return 200
                    }
                    override fun getInputStream() = "ok".byteInputStream()
                }
            })
            assertNull(request(transport))
            assertFalse(dest.exists())
        }
    }
}
