package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.sources.SourceCheckResult
import io.github.devjardins.sidespeed.sources.checkResultNotice
import io.github.devjardins.sidespeed.sources.sourceHostPath
import io.github.devjardins.sidespeed.ui.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
