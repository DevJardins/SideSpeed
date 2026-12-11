package io.github.devjardins.sidespeed.maintenance

import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceCheckJobTest {
    @Test fun stoppedRunCannotFinishOrLoseTheReplacement() {
        val runs = SourceCheckRuns()
        val stopped = Job()
        val replacement = Job()

        runs.start(stopped)
        runs.stop()
        runs.start(replacement)

        assertFalse(runs.finish(stopped))
        runs.stop()
        assertTrue(stopped.isCancelled)
        assertTrue(replacement.isCancelled)
        assertFalse(runs.finish(replacement))
    }

    @Test fun activeRunCanReportCompletionOnlyOnce() {
        val runs = SourceCheckRuns()
        val job = Job()
        runs.start(job)

        assertTrue(runs.finish(job))
        assertFalse(runs.finish(job))
    }
}
