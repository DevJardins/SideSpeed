package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.InstallOffer
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.updates.AppUpdateProgress
import io.github.devjardins.sidespeed.updates.AppUpdateRequest
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import io.github.devjardins.sidespeed.updates.InstallFacts
import io.github.devjardins.sidespeed.updates.UpdateCandidate
import io.github.devjardins.sidespeed.ui.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesInstallTest {
    private val source = AppSource(
        id = "abc123def456",
        kind = SourceKind.GITHUB,
        url = "https://github.com/owner/repo",
        addedAtMs = 0L,
    )

    private fun candidate() = UpdateCandidate(
        url = "https://github.com/owner/repo/releases/download/v1.2.3/app.apk",
        sha256 = null,
        size = 1000L,
        versionCode = 42L,
        requireChecksum = false,
    )

    private fun offer(needsFilter: Boolean = false) = InstallOffer(
        sourceId = source.id,
        versionName = "1.2.3",
        versionCode = 42L,
        page = null,
        candidate = if (needsFilter) null else candidate(),
        needsFilter = needsFilter,
    )

    private fun facts() = InstallFacts(
        packageName = "com.example.app",
        versionName = "1.2.3",
        versionCode = 42L,
        signerSha256 = setOf("a".repeat(64)),
    )

    private fun progress(
        state: AppUpdateUiState,
        install: Boolean = true,
        sourceId: String? = source.id,
    ) = AppUpdateProgress(
        AppUpdateRequest("com.example.app", candidate(), "1.2.3", install = install, sourceId = sourceId),
        state,
    )

    @Test fun noProgressAndNoOfferIsNoOffer() {
        assertEquals(InstallSection.NoOffer, installSection(source.id, null, null))
    }

    @Test fun needsFilterOfferIsPickFile() {
        assertEquals(InstallSection.PickFile, installSection(source.id, offer(needsFilter = true), null))
    }

    @Test fun readyOfferIsReadyWithVersion() {
        assertEquals(InstallSection.Ready("1.2.3"), installSection(source.id, offer(), null))
    }

    @Test fun thisSourceDownloadingShowsPercent() {
        val section = installSection(source.id, offer(), progress(AppUpdateUiState.Downloading(42)))
        assertEquals(InstallSection.Downloading(42), section)
    }

    @Test fun thisSourceCheckingIsChecking() {
        assertEquals(InstallSection.Checking, installSection(source.id, offer(), progress(AppUpdateUiState.Checking)))
    }

    @Test fun thisSourceReadyToConfirmIsConfirmWithFacts() {
        val facts = facts()
        val section = installSection(source.id, offer(), progress(AppUpdateUiState.ReadyToConfirm(facts)))
        assertEquals(InstallSection.Confirm(facts), section)
    }

    @Test fun thisSourceInstallingIsInstalling() {
        assertEquals(InstallSection.Installing, installSection(source.id, offer(), progress(AppUpdateUiState.Installing)))
    }

    @Test fun thisSourceAwaitingConfirmationIsAwaiting() {
        val section = installSection(source.id, offer(), progress(AppUpdateUiState.AwaitingConfirmation))
        assertEquals(InstallSection.AwaitingConfirmation, section)
    }

    @Test fun thisSourceDoneShowsVersion() {
        val section = installSection(source.id, offer(), progress(AppUpdateUiState.Done("1.2.3")))
        assertEquals(InstallSection.Done("1.2.3"), section)
    }

    @Test fun installedAppKeepsOnlyTheInstalledLine() {
        val done = progress(AppUpdateUiState.Done("1.2.3"))
        assertEquals(InstallSection.Done("1.2.3"), detailInstallSection(source.id, true, offer(), done))
        assertEquals(null, detailInstallSection(source.id, true, offer(), null))
        assertEquals(null, detailInstallSection(source.id, true, offer(), progress(AppUpdateUiState.Installing)))
    }

    @Test fun appNotInstalledShowsTheFullSection() {
        assertEquals(InstallSection.Ready("1.2.3"), detailInstallSection(source.id, false, offer(), null))
    }

    @Test fun thisSourceFailedKeepsReason() {
        val reason = UiText.Raw("boom")
        val section = installSection(source.id, offer(), progress(AppUpdateUiState.Failed(reason)))
        assertEquals(InstallSection.Failed(reason), section)
    }

    @Test fun idleProgressForThisSourceFallsThroughToOfferRules() {
        assertEquals(
            InstallSection.Ready("1.2.3"),
            installSection(source.id, offer(), progress(AppUpdateUiState.Idle)),
        )
        assertEquals(
            InstallSection.NoOffer,
            installSection(source.id, null, progress(AppUpdateUiState.Idle)),
        )
    }

    @Test fun runningProgressForAnotherSourceIsBusy() {
        val other = "def456abc123"
        for (state in listOf(
            AppUpdateUiState.Downloading(1),
            AppUpdateUiState.Checking,
            AppUpdateUiState.ReadyToConfirm(facts()),
            AppUpdateUiState.Installing,
            AppUpdateUiState.AwaitingConfirmation,
        )) {
            assertEquals(InstallSection.Busy, installSection(source.id, offer(), progress(state, sourceId = other)))
        }
    }

    @Test fun runningPlainUpdateIsBusy() {
        val section = installSection(
            source.id,
            offer(),
            progress(AppUpdateUiState.Downloading(3), install = false, sourceId = null),
        )
        assertEquals(InstallSection.Busy, section)
    }

    @Test fun settledProgressForAnotherSourceFallsThroughToOfferRules() {
        val other = "def456abc123"
        assertEquals(
            InstallSection.Ready("1.2.3"),
            installSection(source.id, offer(), progress(AppUpdateUiState.Done("9.9.9"), sourceId = other)),
        )
        assertEquals(
            InstallSection.NoOffer,
            installSection(source.id, null, progress(AppUpdateUiState.Failed(UiText.Raw("x")), sourceId = other)),
        )
    }

    @Test fun shortSignerGroupsFirstSixteenHexChars() {
        assertEquals("abcd ef01 2345 6789", shortSigner("ABCDEF0123456789" + "f".repeat(48)))
    }

    @Test fun sourceTitleIsHostAndPath() {
        assertEquals("github.com/owner/repo", sourceTitle(source))
    }

    @Test fun sourceTitleDropsQueryAndFragment() {
        val withQuery = source.copy(url = "https://repo.example.com/fdroid/repo?fingerprint=abcd&pkg=com.example.app")
        assertEquals("repo.example.com/fdroid/repo", sourceTitle(withQuery))
        val withFragment = source.copy(url = "https://github.com/owner/repo#readme")
        assertEquals("github.com/owner/repo", sourceTitle(withFragment))
    }

    @Test fun sourceTitleDropsTrailingSlash() {
        assertEquals("github.com/owner/repo", sourceTitle(source.copy(url = "https://github.com/owner/repo/")))
    }

    @Test fun sourceTitleTruncatesLongPathsToFortyEightChars() {
        val title = sourceTitle(source.copy(url = "https://example.com/" + "a".repeat(60)))
        assertEquals(48, title.length)
        assertTrue(title.endsWith("…"))
    }
}
