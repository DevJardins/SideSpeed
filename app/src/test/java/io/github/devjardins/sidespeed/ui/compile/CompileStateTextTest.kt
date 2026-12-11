package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.history.OpKind
import io.github.devjardins.sidespeed.history.OpRecord
import io.github.devjardins.sidespeed.history.OpResult
import io.github.devjardins.sidespeed.status.CompileState
import io.github.devjardins.sidespeed.ui.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompileStateTextTest {
    private fun rec(before: Long?, after: Long?) =
        OpRecord("a.b", 1L, OpKind.COMPILE, "speed", OpResult.OK, 2_000L, null, null, before, after)

    @Test fun unknownAlwaysSaysItIsNotProofOfUnoptimized() {
        assertEquals(R.string.compile_state_unknown_note, stateCaveat(CompileState.UNKNOWN, debuggable = false))
        assertEquals(R.string.compile_state_unknown_note, stateCaveat(CompileState.UNKNOWN, debuggable = true))
    }

    @Test fun debugBuildAtVerifiedOnlyIsExplained() {
        assertEquals(R.string.compile_state_debug_note, stateCaveat(CompileState.VERIFIED_ONLY, debuggable = true))
        assertNull(stateCaveat(CompileState.VERIFIED_ONLY, debuggable = false))
        assertNull(stateCaveat(CompileState.FULL, debuggable = true))
    }

    @Test fun missingMeasurementSaysUnavailableNeverZero() {
        val text = freeDeltaText(null)
        assertEquals(UiText.Res(R.string.history_free_unavailable), text)
    }

    @Test fun deltaDirectionIsInWords() {
        assertEquals(R.string.history_free_less, (freeDeltaText(-38_000_000L) as UiText.Res).id)
        assertEquals(R.string.history_free_more, (freeDeltaText(5_000_000L) as UiText.Res).id)
    }

    @Test fun rowCostOnlyWhenMeasured() {
        assertNull(compileCostText(null))
        assertNull(compileCostText(rec(null, 5L)))
        assertTrue(compileCostText(rec(100_000_000L, 62_000_000L)) is UiText.Res)
    }

    @Test fun everyStateHasALabel() {
        CompileState.entries.forEach { stateLabel(it) }
    }
}
