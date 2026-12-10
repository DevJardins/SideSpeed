package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.sources.SourceCheckResult
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.checkResultNotice
import io.github.devjardins.sidespeed.sources.sourceHostPath
import io.github.devjardins.sidespeed.ui.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesScreenTest {
    @Test fun hostPathStripsQuery() {
        assertEquals(
            "repo.example.com/fdroid/repo",
            sourceHostPath("https://repo.example.com/fdroid/repo?fingerprint=abcd&pkg=com.example.app"),
        )
    }

    @Test fun hostPathKeepsReleasePath() {
        assertEquals(
            "github.com/acme/widget",
            sourceHostPath("https://github.com/acme/widget"),
        )
    }

    @Test fun hostPathFallsBackToUrl() {
        assertEquals("not a url", sourceHostPath("not a url"))
    }

    @Test fun backFromDetailReturnsToItsRow() {
        assertEquals(SourcesBack.ToList("abc123abc123"), sourcesBack("abc123abc123", null))
    }

    @Test fun backFromAddressStepReturnsToPicker() {
        assertEquals(SourcesBack.ToPicker, sourcesBack(null, AddStep.EnterUrl("com.example.app")))
    }

    @Test fun backFromNewAppAddressStepReturnsToPicker() {
        assertEquals(SourcesBack.ToPicker, sourcesBack(null, AddStep.EnterUrl(null)))
    }

    @Test fun backFromPickerReturnsToAdd() {
        assertEquals(SourcesBack.ToList(null), sourcesBack(null, AddStep.PickApp))
    }

    @Test fun filterDraftFollowsExternalChangeWhenNotFocused() {
        assertEquals("*.arm64", nextFilterDraft("*.old", "*.arm64", focused = false))
        assertEquals("", nextFilterDraft("*.old", "", focused = false))
        assertEquals("*.same", nextFilterDraft("*.same", "*.same", focused = false))
    }

    @Test fun filterDraftKeptWhileFocused() {
        assertEquals("*.typing", nextFilterDraft("*.typing", "*.arm64", focused = true))
    }

    @Test fun upFromFilterSkipsHiddenAutoSwitch() {
        // The Auto-update switch shows only for an installed app from a
        // versioned source: Up from the filter reaches it only then.
        assertTrue(showAutoUpdateSwitch(installedNow = true, kind = SourceKind.GITHUB))
        assertFalse(showAutoUpdateSwitch(installedNow = true, kind = SourceKind.DIRECT_URL))
        assertFalse(showAutoUpdateSwitch(installedNow = false, kind = SourceKind.GITHUB))
    }

    private fun pickerApps() = listOf(
        AppEntry("com.example.one", "One", installer = null, lastUpdateTime = 1_000L),
        AppEntry("com.example.two", "Two", installer = null, lastUpdateTime = 2_000L),
    )

    @Test fun pickerFocusRowLandsOnFirstRowWithoutPick() {
        assertEquals(0, pickerFocusRow(pickerApps(), null))
    }

    @Test fun pickerFocusRowLandsOnPickedApp() {
        assertEquals(1, pickerFocusRow(pickerApps(), "com.example.one"))
        assertEquals(2, pickerFocusRow(pickerApps(), "com.example.two"))
    }

    @Test fun pickerFocusRowFallsBackToFirstRow() {
        assertEquals(0, pickerFocusRow(pickerApps(), "com.example.unknown"))
        assertEquals(0, pickerFocusRow(null, "com.example.one"))
        assertEquals(0, pickerFocusRow(emptyList(), "com.example.one"))
    }

    @Test fun backFromListLeaves() {
        assertEquals(SourcesBack.Leave, sourcesBack(null, null))
    }

    @Test fun checkedShowsNoNotice() {
        assertNull(checkResultNotice(SourceCheckResult.CHECKED))
    }

    @Test fun freshCheckSaysSo() {
        assertEquals(UiText.Res(R.string.sources_check_fresh), checkResultNotice(SourceCheckResult.FRESH))
    }

    @Test fun skippedCheckSaysSo() {
        assertEquals(UiText.Res(R.string.sources_check_skipped), checkResultNotice(SourceCheckResult.SKIPPED))
    }
}
