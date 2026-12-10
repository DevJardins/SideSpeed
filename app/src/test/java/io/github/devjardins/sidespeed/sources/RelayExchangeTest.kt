package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RelayExchangeTest {
    /** A connection whose reply blocks until [disconnect], like a relay that answers too slowly. */
    private class SlowConnection(private val replyAfterMs: Long = Long.MAX_VALUE) :
        HttpURLConnection(URL("https://example.invalid/s/ABCDEFGH")) {
        val disconnected = CountDownLatch(1)
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() = disconnected.countDown()
        override fun getResponseCode(): Int {
            val gone = disconnected.await(minOf(replyAfterMs, 60_000L), TimeUnit.MILLISECONDS)
            if (gone) throw IOException("aborted")
            return 200
        }
        override fun getInputStream(): InputStream = ByteArrayInputStream("""{"url":"x"}""".toByteArray())
    }

    @Test fun slowReplyIsAbortedAtTheDeadline() = runBlocking {
        val conn = SlowConnection()
        val started = System.nanoTime()
        try {
            withTimeout(10_000) { relayExchange(conn, "GET", "t", timeoutMs = 200) }
            fail("a reply past the deadline must not succeed")
        } catch (_: IOException) {
        }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 5_000)
        assertEquals(0L, conn.disconnected.count)
    }

    @Test fun cancellingTheCallerAbortsTheRequest() = runBlocking {
        val conn = SlowConnection()
        val call = async(Dispatchers.Default) { relayExchange(conn, "GET", "t", timeoutMs = 60_000) }
        delay(100)
        call.cancel()
        withTimeout(5_000) { call.join() }
        assertTrue(conn.disconnected.await(1, TimeUnit.SECONDS))
    }

    @Test fun replyInTimeIsRead() = runBlocking {
        val conn = SlowConnection(replyAfterMs = 10)
        val r = relayExchange(conn, "GET", "t", timeoutMs = 5_000)
        assertEquals(200, r.code)
        assertEquals("""{"url":"x"}""", r.body)
    }
}
