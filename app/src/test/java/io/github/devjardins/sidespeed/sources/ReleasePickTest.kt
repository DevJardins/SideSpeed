package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun release(
    versionName: String,
    prerelease: Boolean = false,
    assetNames: List<String> = listOf("app.apk"),
    versionCode: Long? = null,
) = ResolvedRelease(
    versionName = versionName,
    versionCode = versionCode,
    prerelease = prerelease,
    assets = assetNames.map { ResolvedAsset(it, "https://example.com/$it") },
    page = "https://example.com/r",
)

class ReleasePickTest {
    @Test fun skipsPrereleaseByDefault() {
        val releases = listOf(
            release("v2.0.0-beta1", prerelease = true),
            release("v1.9.0"),
        )
        assertEquals("v1.9.0", pickRelease(releases, includePrereleases = false)!!.versionName)
    }

    @Test fun includesPrereleaseWhenOptedIn() {
        val releases = listOf(
            release("v2.0.0-beta1", prerelease = true),
            release("v1.9.0"),
        )
        assertEquals("v2.0.0-beta1", pickRelease(releases, includePrereleases = true)!!.versionName)
    }

    @Test fun skipsReleaseWithoutApk() {
        val releases = listOf(
            release("v2.0.0", assetNames = listOf("checksums.txt")),
            release("v1.9.0"),
        )
        assertEquals("v1.9.0", pickRelease(releases, includePrereleases = false)!!.versionName)
    }

    @Test fun nameMarkerCountsAsPrerelease() {
        val releases = listOf(release("1.0-rc1"))
        assertNull(pickRelease(releases, includePrereleases = false))
        assertEquals("1.0-rc1", pickRelease(releases, includePrereleases = true)!!.versionName)
    }

    @Test fun highestRelease_prefersHigherCodeOverListOrder() {
        val releases = listOf(
            release("1.0", versionCode = 20L),
            release("2.0", versionCode = 15L),
        )
        assertEquals("1.0", pickHighestRelease(releases, includePrereleases = false)!!.versionName)
    }

    @Test fun highestRelease_prefersHigherNameWithoutCodes() {
        val releases = listOf(release("1.0"), release("2.0"))
        assertEquals("2.0", pickHighestRelease(releases, includePrereleases = false)!!.versionName)
    }

    @Test fun highestRelease_skipsIneligible() {
        val releases = listOf(
            release("9.9", prerelease = true),
            release("2.0"),
        )
        assertEquals("2.0", pickHighestRelease(releases, includePrereleases = false)!!.versionName)
    }

    @Test fun highestRelease_tieKeepsFirstListed() {
        val releases = listOf(
            release("2.0", versionCode = 11L),
            release("3.0", versionCode = 11L),
        )
        assertEquals("2.0", pickHighestRelease(releases, includePrereleases = false)!!.versionName)
    }
}
