package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlConnectionSourceHttpTest {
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
            val transport = UrlConnectionSourceHttp("SideSpeed") { url ->
                urls += url.toString()
                InMemoryHttpConnection(url, code, headers)
            }
            val address = "https://example.com/metadata"
            val response = checkNotNull(transport.get(address, emptyMap(), 0))
            assertEquals(code, response.code)
            assertEquals(0, response.body.size)
            assertEquals(listOf(address), urls)
        }
    }

    @Test fun validatorsAreKeptOnSameOriginAndDroppedAcrossOrigins() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<InMemoryHttpConnection>()
        val transport = UrlConnectionSourceHttp("SideSpeed") { url ->
            when (url.path) {
                "/original" -> InMemoryHttpConnection(url, 301, mapOf("Location" to "https://example.com:443/relative"))
                "/relative" -> InMemoryHttpConnection(url, 308, mapOf("Location" to "https://example.com:8443/final"))
                else -> InMemoryHttpConnection(url, 206)
            }.also(requests::add)
        }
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

    @Test fun slowBodyPastTheDeadlineIsRefused() = kotlinx.coroutines.runBlocking {
        var now = 0L
        // Each read hands back one byte and advances the clock 1 s: never silent, never done in time.
        val endless = object : java.io.InputStream() {
            override fun read(): Int { now += 1_000L; return 1 }
            override fun read(b: ByteArray, off: Int, len: Int): Int { now += 1_000L; b[off] = 1; return 1 }
        }
        val transport = UrlConnectionSourceHttp("SideSpeed", nowMs = { now }) { url ->
            InMemoryHttpConnection(url, 200, body = { endless })
        }
        assertNull(transport.get("https://example.com/index-v1.jar", emptyMap(), 48L * 1024 * 1024))
        assertTrue(now in REQUEST_DEADLINE_MS..REQUEST_DEADLINE_MS + 2_000L)
    }

    @Test fun bodyWithinTheDeadlineIsKept() = kotlinx.coroutines.runBlocking {
        val transport = UrlConnectionSourceHttp("SideSpeed", nowMs = { 0L }) { url ->
            InMemoryHttpConnection(url, 200, body = { "ok".toByteArray().inputStream() })
        }
        assertEquals("ok", String(checkNotNull(transport.get("https://example.com/a", emptyMap(), 10L)).body))
    }
}
