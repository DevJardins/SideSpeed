package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.compile.CompileEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRunResultTest {
    private val ok = CompileEvent.Finished(success = true, usedFallback = false)

    @Test fun successFromTheRunIsCleared() {
        // The Home card holds the verdict; the speed compile's card would say speed after a revert.
        assertTrue(clearsResultAfterHomeRun(before = null, after = ok))
    }

    @Test fun successFromTheRunIsClearedEvenWhenAnEqualOneWasShownBefore() {
        assertTrue(clearsResultAfterHomeRun(before = ok, after = ok.copy()))
    }

    @Test fun failedCompileStaysSoItsLogShows() {
        assertFalse(clearsResultAfterHomeRun(before = null, after = CompileEvent.Finished(success = false, usedFallback = false)))
    }

    @Test fun earlierResultIsLeftAloneWhenTheRunCompiledNothing() {
        assertFalse(clearsResultAfterHomeRun(before = ok, after = ok))
        assertFalse(clearsResultAfterHomeRun(before = null, after = null))
    }
}
