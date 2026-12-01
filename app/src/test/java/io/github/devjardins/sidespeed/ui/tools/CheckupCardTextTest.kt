package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.tools.FixAction
import io.github.devjardins.sidespeed.tools.FixOutcome
import io.github.devjardins.sidespeed.ui.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Test

class CheckupCardTextTest {
    @Test fun freedShowsFreedBytes() {
        assertEquals("Freed 412 MB", outcomeText(FixOutcome.Freed(412_000_000L)).english())
    }

    @Test fun queuedSingular() {
        assertEquals("Queued 1 app", outcomeText(FixOutcome.Queued(1)).english())
    }

    @Test fun queuedPlural() {
        assertEquals("Queued 2 apps", outcomeText(FixOutcome.Queued(2)).english())
    }

    @Test fun helperDownShowsSkipLine() {
        assertEquals("Helper not running", outcomeText(FixOutcome.HelperDown).english())
    }

    @Test fun restoredShowsRestored() {
        assertEquals("Restored", outcomeText(FixOutcome.Restored).english())
    }

    @Test fun failedShowsReason() {
        assertEquals("Try later", outcomeText(FixOutcome.Failed(UiText.Raw("Try later"))).english())
    }

    @Test fun cleanButtonLabel() {
        assertEquals("Clean up now", buttonLabel(FixAction.CLEAN_UP).english())
    }

    @Test fun optimizeButtonLabel() {
        assertEquals("Optimize now", buttonLabel(FixAction.OPTIMIZE_NOW).english())
    }

    @Test fun retryButtonLabel() {
        assertEquals("Try again", buttonLabel(FixAction.RETRY_FAILED).english())
    }

    @Test fun restoreButtonLabel() {
        assertEquals("Restore", buttonLabel(FixAction.RESTORE_APP).english())
    }

    @Test fun openRecoveryButtonLabel() {
        assertEquals("Open", buttonLabel(FixAction.OPEN_REBOOT_RECOVERY).english())
    }

    @Test fun openMyAppsButtonLabel() {
        assertEquals("Open My Apps", buttonLabel(FixAction.OPEN_MY_APPS).english())
    }

    @Test fun hiddenButtonsFollowCleaningAndQueue() {
        assertEquals(true, fixHidden(FixAction.CLEAN_UP, cleaning = true, queueLength = 0))
        assertEquals(false, fixHidden(FixAction.CLEAN_UP, cleaning = false, queueLength = 3))
        assertEquals(true, fixHidden(FixAction.OPTIMIZE_NOW, cleaning = false, queueLength = 1))
        assertEquals(true, fixHidden(FixAction.RETRY_FAILED, cleaning = false, queueLength = 1))
        assertEquals(false, fixHidden(FixAction.RETRY_FAILED, cleaning = true, queueLength = 0))
        assertEquals(false, fixHidden(FixAction.OPEN_MY_APPS, cleaning = true, queueLength = 5))
    }
}
