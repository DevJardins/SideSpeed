package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.tools.LaunchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoGainNoteTest {
    private fun result(verdict: Verdict?, beforeMs: Long? = 900) = LaunchResult(
        pkg = "com.nuvio.tv",
        versionCode = 7,
        lastUpdateTime = 100,
        beforeMs = beforeMs,
        afterMs = 1100,
        atMs = 1,
        verdict = verdict,
    )

    @Test fun resetAppShowsResetLine() {
        assertEquals(
            R.string.compile_launch_no_gain_left_alone,
            noGainNote(result(Verdict.SLOWER), stale = false, leftAlone = true, badge = null),
        )
    }

    @Test fun unclearNotResetShowsPlainLine() {
        assertEquals(
            R.string.compile_launch_no_gain,
            noGainNote(result(Verdict.CANT_TELL), stale = false, leftAlone = false, badge = StatusBadge.SPEED_OK),
        )
    }

    @Test fun reopenedScreenShowsPlainLine() {
        assertEquals(
            R.string.compile_launch_no_gain,
            noGainNote(result(Verdict.SLOWER), stale = false, leftAlone = false, badge = null),
        )
    }

    @Test fun notAppliedShowsNothing() {
        assertNull(noGainNote(result(Verdict.SLOWER), stale = false, leftAlone = false, badge = StatusBadge.NEEDS_RECOMPILE))
    }

    @Test fun fasterShowsNothing() {
        assertNull(noGainNote(result(Verdict.FASTER), stale = false, leftAlone = false, badge = null))
    }

    @Test fun noVerdictShowsNothing() {
        assertNull(noGainNote(result(null), stale = false, leftAlone = false, badge = null))
    }

    @Test fun noBeforeShowsNothing() {
        assertNull(noGainNote(result(Verdict.SLOWER, beforeMs = null), stale = false, leftAlone = false, badge = null))
    }

    @Test fun staleShowsNothing() {
        assertNull(noGainNote(result(Verdict.SLOWER), stale = true, leftAlone = false, badge = null))
    }

    @Test fun noResultShowsNothing() {
        assertNull(noGainNote(null, stale = false, leftAlone = false, badge = null))
    }
}
