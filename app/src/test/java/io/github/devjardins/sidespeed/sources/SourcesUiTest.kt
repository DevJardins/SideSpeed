package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourcesUiTest {
    private fun app(pkg: String, label: String, sideloaded: Boolean = true): AppEntry =
        AppEntry(
            packageName = pkg,
            label = label,
            installer = if (sideloaded) null else "com.android.vending",
            lastUpdateTime = 0L,
            isSystem = !sideloaded && pkg.startsWith("com.system"),
        )

    @Test fun eligibleKeepsSideloadedWithoutOwnPackage() {
        val apps = listOf(
            app("com.store.app", "Store App", sideloaded = false),
            app("com.example.own", "Own", sideloaded = true),
            app("org.example.widget", "Widget", sideloaded = true),
        )
        assertEquals(
            listOf(app("org.example.widget", "Widget")),
            eligibleApps(apps, "com.example.own"),
        )
    }

    @Test fun eligibleDropsSystemApps() {
        val apps = listOf(app("com.system.tv", "TV", sideloaded = false))
        assertEquals(emptyList<AppEntry>(), eligibleApps(apps, "com.example.own"))
    }

    @Test fun eligibleSortsByLabelCaseInsensitive() {
        val apps = listOf(
            app("org.example.b", "beta"),
            app("org.example.a", "Alpha"),
            app("org.example.c", "CHARLIE"),
        )
        assertEquals(
            listOf("Alpha", "beta", "CHARLIE"),
            eligibleApps(apps, "com.example.own").map { it.label },
        )
    }

    @Test fun pillIsNotCheckedBeforeFirstCheck() {
        assertEquals(UiText.Res(R.string.sources_pill_not_checked), sourceRowPill(null))
        assertEquals(
            UiText.Res(R.string.sources_pill_not_checked),
            sourceRowPill(SourceState(id = "0123456789ab")),
        )
    }

    @Test fun pillShowsFailure() {
        assertEquals(
            UiText.Res(R.string.sources_pill_check_failed),
            sourceRowPill(SourceState(id = "0123456789ab", lastCheckMs = 1L, lastError = ResolveError.NETWORK)),
        )
        assertEquals(
            UiText.Res(R.string.sources_pill_check_failed),
            sourceRowPill(SourceState(id = "0123456789ab", lastCheckMs = 1L, lastError = ResolveError.NOT_FOUND)),
        )
    }

    @Test fun pillNamesRateLimit() {
        assertEquals(
            UiText.Res(R.string.sources_pill_rate_limited),
            sourceRowPill(SourceState(id = "0123456789ab", lastCheckMs = 1L, lastError = ResolveError.RATE_LIMITED)),
        )
    }

    @Test fun pillShowsLatestRelease() {
        val release = ResolvedRelease(
            versionName = "1.2.3",
            assets = emptyList(),
            page = "https://github.com/acme/widget/releases",
        )
        assertEquals(
            uiText(R.string.sources_pill_latest, UiText.Ltr("1.2.3")),
            sourceRowPill(SourceState(id = "0123456789ab", lastCheckMs = 1L, releases = listOf(release))),
        )
    }

    @Test fun pillShowsFileLinkForBlankVersion() {
        val release = ResolvedRelease(
            versionName = "",
            assets = emptyList(),
            page = "https://example.com/app.apk",
        )
        assertEquals(
            UiText.Res(R.string.sources_pill_file_link),
            sourceRowPill(SourceState(id = "0123456789ab", lastCheckMs = 1L, releases = listOf(release))),
        )
    }

    @Test fun addedHasNoMessage() {
        val source = AppSource("0123456789ab", SourceKind.GITHUB, "https://github.com/a/b", "org.example.app", addedAtMs = 0L)
        assertNull(addOutcomeMessage(SourceAddOutcome.Added(source)))
    }

    @Test fun everyProblemMapsToItsLine() {
        val expected = mapOf(
            SourceUrlProblem.EMPTY to R.string.sources_error_empty,
            SourceUrlProblem.TOO_LONG to R.string.sources_error_too_long,
            SourceUrlProblem.NOT_ASCII to R.string.sources_error_not_ascii,
            SourceUrlProblem.NOT_HTTPS to R.string.sources_error_not_https,
            SourceUrlProblem.HAS_CREDENTIALS to R.string.sources_error_credentials,
            SourceUrlProblem.BAD_HOST to R.string.sources_error_unsupported,
            SourceUrlProblem.UNSUPPORTED to R.string.sources_error_unsupported,
            SourceUrlProblem.BAD_FINGERPRINT to R.string.sources_error_bad_fingerprint,
            SourceUrlProblem.BAD_PACKAGE to R.string.sources_error_bad_package,
        )
        expected.forEach { (problem, res) ->
            assertEquals(UiText.Res(res), addOutcomeMessage(SourceAddOutcome.Invalid(problem)))
        }
    }

    @Test fun storeErrorMapsToSaveFailed() {
        assertEquals(
            UiText.Res(R.string.sources_save_failed),
            addOutcomeMessage(SourceAddOutcome.StoreError),
        )
    }

    @Test fun otherOutcomesMap() {
        assertEquals(
            UiText.Res(R.string.sources_error_wrong_package),
            addOutcomeMessage(SourceAddOutcome.WrongPackage),
        )
        assertEquals(
            UiText.Res(R.string.sources_error_not_eligible),
            addOutcomeMessage(SourceAddOutcome.NotEligible),
        )
        assertEquals(
            UiText.Res(R.string.sources_error_duplicate),
            addOutcomeMessage(SourceAddOutcome.Duplicate),
        )
        assertEquals(
            UiText.Plural(R.plurals.sources_error_full, MAX_SOURCES, listOf(UiText.Integer(MAX_SOURCES.toLong()))),
            addOutcomeMessage(SourceAddOutcome.Full),
        )
    }

    @Test fun filterMessageAcceptsEmptyAndValid() {
        assertNull(assetFilterMessage(""))
        assertNull(assetFilterMessage("*arm64*.apk"))
        assertEquals(UiText.Res(R.string.sources_filter_error), assetFilterMessage("[x]"))
    }
}
