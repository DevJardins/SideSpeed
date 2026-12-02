package io.github.devjardins.sidespeed.ui.compile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowResetButtonTest {
    @Test fun idleShowsWhenNotLeftAlone() {
        assertTrue(showResetButton(ResetState.Idle, false))
    }

    @Test fun idleHiddenWhenLeftAlone() {
        assertFalse(showResetButton(ResetState.Idle, true))
    }

    @Test fun doneHidesButton() {
        assertFalse(showResetButton(ResetState.Done, false))
        assertFalse(showResetButton(ResetState.Done, true))
    }

    @Test fun failedAlwaysShows() {
        assertTrue(showResetButton(ResetState.Failed, true))
    }

    @Test fun confirmViewHasNoRowButton() {
        assertFalse(showResetButton(ResetState.Confirming, false))
        assertFalse(showResetButton(ResetState.Running, false))
    }
}
