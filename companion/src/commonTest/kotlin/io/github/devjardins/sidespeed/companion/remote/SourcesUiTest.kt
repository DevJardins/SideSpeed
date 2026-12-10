package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_fingerprint
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_host
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_bad_package
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_credentials
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_empty
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_not_ascii
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_not_https
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_too_long
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_unsupported
import io.github.devjardins.sidespeed.companion.resources.tv_sources_error_wrong_package
import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.sources.SourceUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcesUiTest {
    private val fingerprint = "ab12".repeat(16)

    private fun source(
        state: String = "ok",
        sourceKind: String = "github",
        latest: String? = null,
        error: String? = null,
    ) = RemoteSource(
        id = "abcdef012345",
        sourceKind = sourceKind,
        url = "https://github.com/owner/repo",
        pkg = "com.example.app",
        state = state,
        latest = latest,
        prerelease = false,
        filter = null,
        lastCheckMs = null,
        error = error,
    )

    @Test fun problemTextCoversEveryProblem() {
        assertEquals(
            Res.string.tv_sources_error_empty,
            sourceUrlProblemText(SourceUrl.parse(""), null),
        )
        assertEquals(
            Res.string.tv_sources_error_too_long,
            sourceUrlProblemText(SourceUrl.parse("https://" + "a".repeat(2048)), null),
        )
        assertEquals(
            Res.string.tv_sources_error_not_ascii,
            sourceUrlProblemText(SourceUrl.parse("https://ex ample.com/x"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_not_https,
            sourceUrlProblemText(SourceUrl.parse("http://github.com/owner/repo"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_credentials,
            sourceUrlProblemText(SourceUrl.parse("https://user@example.com/x"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_bad_host,
            sourceUrlProblemText(SourceUrl.parse("https://192.168.0.1/x"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_unsupported,
            sourceUrlProblemText(SourceUrl.parse("https://example.com/owner/repo"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_bad_fingerprint,
            sourceUrlProblemText(SourceUrl.parse("https://f-droid.org/repo?fingerprint=xyz"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_bad_package,
            sourceUrlProblemText(
                SourceUrl.parse("https://f-droid.org/repo?fingerprint=$fingerprint&pkg=1bad"),
                null,
            ),
        )
    }

    @Test fun problemTextFlagsWrongPackageAndQuote() {
        assertEquals(
            Res.string.tv_sources_error_wrong_package,
            sourceUrlProblemText(
                SourceUrl.parse("https://f-droid.org/repo?fingerprint=$fingerprint&pkg=com.example.other"),
                "com.example.app",
            ),
        )
        assertNull(
            sourceUrlProblemText(
                SourceUrl.parse("https://f-droid.org/repo?fingerprint=$fingerprint&pkg=com.example.app"),
                "com.example.app",
            ),
        )
        assertNull(
            sourceUrlProblemText(SourceUrl.parse("https://github.com/owner/repo"), null),
        )
        assertEquals(
            Res.string.tv_sources_error_unsupported,
            sourceUrlProblemText(SourceUrl.parse("https://example.com/my'app.apk"), null),
        )
    }

    @Test fun titleStripsSchemeQueryFragmentAndSlash() {
        assertEquals(
            "example.com/app.apk",
            sourceTitle("https://example.com/app.apk?x=1#frag"),
        )
        assertEquals(
            "github.com/owner/repo",
            sourceTitle("https://github.com/owner/repo/"),
        )
        assertEquals("example.com", sourceTitle("https://example.com"))
    }

    @Test fun titleTruncatesLongAddresses() {
        val long = "example.com/" + "a".repeat(100)
        val titled = sourceTitle("https://$long")
        assertEquals(48, titled.length)
        assertTrue(titled.endsWith("…"))
    }

    @Test fun pillCoversStates() {
        assertEquals("Not checked yet", sourcePill(source(state = "unchecked")).english())
        assertEquals(
            "Checked too often. Trying later.",
            sourcePill(source(state = "error", error = "rate_limited")).english(),
        )
        assertEquals(
            "Couldn't check",
            sourcePill(source(state = "error", error = "network")).english(),
        )
        assertEquals(
            "Latest: v2.0",
            sourcePill(source(latest = "v2.0")).english(),
        )
        assertEquals(
            "File link",
            sourcePill(source(sourceKind = "direct_url")).english(),
        )
        assertEquals("Not checked yet", sourcePill(source()).english())
    }
}
