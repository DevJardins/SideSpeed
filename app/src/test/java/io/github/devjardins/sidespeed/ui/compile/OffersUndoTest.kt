package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.tools.LaunchResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OffersUndoTest {
    private fun result(verdict: Verdict?, beforeMs: Long? = 900) = LaunchResult(
        pkg = "com.nuvio.tv",
        versionCode = 7,
        lastUpdateTime = 100,
        beforeMs = beforeMs,
        afterMs = 1100,
        atMs = 1,
        verdict = verdict,
    )

    @Test fun offersOnSlower() {
        assertTrue(offersUndo(result(Verdict.SLOWER, beforeMs = 900), stale = false, leftAlone = false))
    }

    @Test fun offersOnCantTell() {
        assertTrue(offersUndo(result(Verdict.CANT_TELL), stale = false, leftAlone = false))
    }

    @Test fun noOfferWhenFaster() {
        assertFalse(offersUndo(result(Verdict.FASTER), stale = false, leftAlone = false))
    }

    @Test fun noOfferWithoutVerdict() {
        assertFalse(offersUndo(result(null), stale = false, leftAlone = false))
    }

    @Test fun noOfferWithoutBefore() {
        assertFalse(offersUndo(result(Verdict.SLOWER, beforeMs = null), stale = false, leftAlone = false))
    }

    @Test fun noOfferWhenStale() {
        assertFalse(offersUndo(result(Verdict.SLOWER), stale = true, leftAlone = false))
    }

    @Test fun noOfferWhenLeftAlone() {
        assertFalse(offersUndo(result(Verdict.SLOWER), stale = false, leftAlone = true))
    }

    @Test fun noOfferWithoutResult() {
        assertFalse(offersUndo(null, stale = false, leftAlone = false))
    }
}
