package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.sources.sourceHostPath
import org.junit.Assert.assertEquals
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
}
