package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class IoDeadlineTest {
    @Test fun abortRunsBeforeCloseWhenTheDeadlineFires() {
        val aborted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        var abortedBeforeClose = false
        val deadline = IoDeadline(0)
        deadline.watch(Closeable {
            abortedBeforeClose = aborted.count == 0L
            closed.countDown()
        })
        deadline.onFire { aborted.countDown() }
        deadline.arm()

        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertTrue(abortedBeforeClose)
    }

    @Test fun aBlockingCloseDoesNotDelayAnotherDeadline() {
        val firstClosing = CountDownLatch(1)
        val releaseFirstClose = CountDownLatch(1)
        val secondAborted = CountDownLatch(1)
        val first = IoDeadline(0)
        first.watch(Closeable {
            firstClosing.countDown()
            releaseFirstClose.await(10, TimeUnit.SECONDS)
        })
        first.arm()
        try {
            assertTrue(firstClosing.await(5, TimeUnit.SECONDS))
            val second = IoDeadline(0)
            second.onFire { secondAborted.countDown() }
            second.arm()
            assertTrue(secondAborted.await(2, TimeUnit.SECONDS))
        } finally {
            releaseFirstClose.countDown()
        }
    }
}
