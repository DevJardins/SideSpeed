package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.launch.Pick
import io.github.devjardins.sidespeed.launch.PickReason
import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompileScreenTest {
    @Test fun formatUpdateSize_whole_and_fractional() {
        assertEquals("12 MB", formatUpdateSize(12 * 1_048_576L).english())
        assertEquals("200 MB", formatUpdateSize(200 * 1_048_576L).english())
        assertEquals("12.5 MB", formatUpdateSize((12.5 * 1_048_576).toLong()).english())
        assertEquals("1 MB", formatUpdateSize(1_048_576L).english())
    }

    @Test fun updateHost_reads_host() {
        assertEquals(
            "f-droid.org",
            updateHost("https://f-droid.org/repo/com.example_3.apk"),
        )
        assertEquals(
            "example.com",
            updateHost("https://example.com:8443/a.apk"),
        )
    }

    @Test fun updateDoneText_english_and_rtl() {
        assertEquals(
            "Updated to 1.2.0-beta.2.",
            updateDoneText("1.2.0-beta.2").english(),
        )
        assertEquals(
            "Updated to \u20661.2.0-beta.2\u2069.",
            updateDoneText("1.2.0-beta.2").resolve(EnglishStrings, rtl = true),
        )
    }

    @Test fun updateDoneText_blankIsVersionFree() {
        assertEquals("Update installed.", updateDoneText("").english())
    }

    @Test fun updateCardHeading_fileLinkVsAvailable() {
        assertEquals("File link", updateCardHeading(fileLink = true).english())
        assertEquals("Update available", updateCardHeading(fileLink = false).english())
    }

    @Test fun updateSummaryText_english_and_rtl() {
        val url = "https://f-droid.org/repo/com.example_3.apk"
        assertEquals(
            "Downloads 12 MB from f-droid.org. SideSpeed checks it is a real update of the app you have, then installs it. Your data in the app stays.",
            updateSummaryText(12 * 1_048_576L, url).english(),
        )
        assertEquals(
            "Downloads 12 MB from \u2066f-droid.org\u2069. SideSpeed checks it is a real update of the app you have, then installs it. Your data in the app stays.",
            updateSummaryText(12 * 1_048_576L, url).resolve(EnglishStrings, rtl = true),
        )
    }

    @Test fun modeReasonLine_coversOverrideSmartOffAndAutoReasons() {
        assertEquals(
            "Always uses speed. Smart Mode won't change it.",
            modeReasonLine(
                CompileMode.SPEED,
                Pick(CompileMode.SPEED_PROFILE, PickReason.OWN),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Always uses speed-profile. Smart Mode won't change it.",
            modeReasonLine(
                CompileMode.SPEED_PROFILE,
                Pick(CompileMode.SPEED, PickReason.DEFAULT),
                smartModeOn = false,
            )!!.english(),
        )
        assertEquals(
            "Smart Mode is off. Using speed.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 3),
                smartModeOn = false,
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on this TV.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.OWN),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 1 TV like this one.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 1),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 3 TVs like this one.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 3),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 1 TV.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.GLOBAL, tvs = 1),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 4 TVs.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED_PROFILE, PickReason.GLOBAL, tvs = 4),
                smartModeOn = true,
            )!!.english(),
        )
        assertEquals(
            "Picked speed. There's not enough launch data for this app yet.",
            modeReasonLine(
                manualOverride = null,
                autoPick = Pick(CompileMode.SPEED, PickReason.DEFAULT),
                smartModeOn = true,
            )!!.english(),
        )
    }

    @Test fun updateFocus_idle_after_running_focuses_button() {
        assertEquals(UpdateFocus.BUTTON, updateFocusTarget(true, AppUpdateUiState.Idle))
    }

    @Test fun updateFocus_idle_on_open_takes_no_focus() {
        assertEquals(null, updateFocusTarget(false, AppUpdateUiState.Idle))
    }

    @Test fun updateFocus_running_states_focus_progress() {
        val running = listOf(
            AppUpdateUiState.Downloading(5),
            AppUpdateUiState.Checking,
            AppUpdateUiState.Installing,
            AppUpdateUiState.AwaitingConfirmation,
        )
        for (state in running) {
            assertEquals(UpdateFocus.PROGRESS, updateFocusTarget(true, state))
            assertEquals(UpdateFocus.PROGRESS, updateFocusTarget(false, state))
        }
    }

    @Test fun updateFocus_failed_and_done() {
        assertEquals(UpdateFocus.RETRY, updateFocusTarget(true, AppUpdateUiState.Failed(UiText.Raw("x"))))
        assertEquals(UpdateFocus.DONE, updateFocusTarget(true, AppUpdateUiState.Done("1.0")))
    }

    @Test fun updateCancellable_only_download_and_prompt() {
        assertTrue(updateCancellable(AppUpdateUiState.Downloading(5)))
        assertTrue(updateCancellable(AppUpdateUiState.AwaitingConfirmation))
        assertFalse(updateCancellable(AppUpdateUiState.Idle))
        assertFalse(updateCancellable(AppUpdateUiState.Checking))
        assertFalse(updateCancellable(AppUpdateUiState.Installing))
        assertFalse(updateCancellable(AppUpdateUiState.Done("1.0")))
        assertFalse(updateCancellable(AppUpdateUiState.Failed(UiText.Raw("x"))))
    }

    @Test fun updateRunning_states() {
        assertTrue(updateRunning(AppUpdateUiState.Downloading(5)))
        assertTrue(updateRunning(AppUpdateUiState.Checking))
        assertTrue(updateRunning(AppUpdateUiState.Installing))
        assertTrue(updateRunning(AppUpdateUiState.AwaitingConfirmation))
        assertFalse(updateRunning(AppUpdateUiState.Idle))
        assertFalse(updateRunning(AppUpdateUiState.Done("1.0")))
        assertFalse(updateRunning(AppUpdateUiState.Failed(UiText.Raw("x"))))
    }

    // The app header has nothing to focus: focus entering the top group scrolls back to it,
    // but only when the whole group still fits, so the focused control never leaves the screen.
    @Test fun revealsHeader_only_when_the_group_fits() {
        assertTrue(revealsHeader(groupBottomPx = 700, viewportPx = 1000))
        assertTrue(revealsHeader(groupBottomPx = 1000, viewportPx = 1000))
        assertFalse(revealsHeader(groupBottomPx = 1001, viewportPx = 1000))
        assertFalse(revealsHeader(groupBottomPx = 700, viewportPx = 0))
    }
}
