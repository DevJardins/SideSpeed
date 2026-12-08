package io.github.devjardins.sidespeed.ui.compile

import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.launch.Pick
import io.github.devjardins.sidespeed.launch.PickReason
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceUpdate
import io.github.devjardins.sidespeed.testing.EnglishStrings
import io.github.devjardins.sidespeed.testing.english
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.updates.UpdateCandidate
import org.junit.Assert.assertEquals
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
        val file = SourceUpdate(
            packageName = "com.example.app",
            sourceId = "a1b2c3d4e5f6",
            kind = SourceKind.DIRECT_URL,
            host = "example.com",
            versionName = "",
            page = null,
            candidate = UpdateCandidate(
                url = "https://example.com/app.apk",
                sha256 = null,
                size = null,
                versionCode = null,
                requireChecksum = false,
            ),
            needsFilter = false,
        )
        assertEquals("File link", updateCardHeading(file).english())
        assertEquals("Update available", updateCardHeading(null).english())
        assertEquals("Update available", updateCardHeading(file.copy(kind = SourceKind.GITHUB, versionName = "2.0")).english())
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
}
