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
    private val abis = listOf("arm64-v8a")

    private fun best(
        releases: List<ResolvedRelease>,
        includePrereleases: Boolean = false,
        installedName: String? = "1.0",
        installedCode: Long = 10L,
        filter: String? = null,
    ): ResolvedRelease? = pickBestRelease(releases, includePrereleases, installedName, installedCode, filter, abis)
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

    @Test fun bestRelease_prefersHigherCodeOverListOrder() {
        val releases = listOf(
            release("1.0", versionCode = 20L),
            release("2.0", versionCode = 15L),
        )
        assertEquals("1.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_prefersHigherNameWithoutCodes() {
        val releases = listOf(release("1.0"), release("2.0"))
        assertEquals("2.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_picksNewestPrereleaseWithoutCodes() {
        val releases = listOf(release("2.0-rc2"), release("2.0-rc10"), release("2.0-rc1"))
        for (order in listOf(releases, releases.reversed())) {
            assertEquals("2.0-rc10", best(order, includePrereleases = true)?.versionName)
        }
    }

    @Test fun bestRelease_offersNewerPrereleaseOfInstalledVersionWithoutCodes() {
        val releases = listOf(release("2.0-rc1"), release("2.0-rc2"))
        val picked = best(releases, includePrereleases = true, installedName = "2.0-rc1")
        assertEquals("2.0-rc2", picked?.versionName)
    }

    @Test fun bestRelease_skipsIneligible() {
        val releases = listOf(
            release("9.9", prerelease = true),
            release("2.0"),
        )
        assertEquals("2.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_tieKeepsFirstListed() {
        val releases = listOf(
            release("2.0", versionCode = 11L),
            release("3.0", versionCode = 11L),
        )
        assertEquals("2.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_nonNumericNameLosesToNumeric() {
        // "latest" has no numeric runs, so it is never provably newer.
        val releases = listOf(release("latest"), release("3.0"))
        assertEquals("3.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_incompatibleAbiExcluded() {
        val releases = listOf(
            release("4.0", assetNames = listOf("app-x86_64.apk")),
            release("3.0", assetNames = listOf("app.apk")),
        )
        assertEquals("3.0", best(releases)!!.versionName)
    }

    @Test fun bestRelease_skipsMultipleIncompatibleApks() {
        val incompatible = release("4.0", assetNames = listOf("app-x86.apk", "app-x86_64.apk"))
        val universal = release("3.0", assetNames = listOf("app-universal.apk"))
        assertEquals(universal, best(listOf(incompatible, universal)))
        assertNull(best(listOf(incompatible)))
    }

    @Test fun bestRelease_picksNewestEvenWhenItNeedsAFilter() {
        val newer = release("5.0", assetNames = listOf("free-arm64.apk", "paid-arm64.apk"))
        val older = release("3.0", assetNames = listOf("free.apk", "paid.apk"))
        val usable = release("2.0")
        assertEquals(newer, best(listOf(older, newer, usable)))
        assertEquals(older, best(listOf(older, usable)))
    }

    @Test fun bestRelease_stableBeatsPrereleaseWithEqualCodes() {
        val prerelease = release("3.0", prerelease = true, versionCode = 30)
        val stable = release("3.0", versionCode = 30)
        assertEquals(stable, best(listOf(prerelease, stable), includePrereleases = true))
        assertEquals(stable, best(listOf(stable, prerelease), includePrereleases = true))
    }

    @Test fun bestRelease_stableBeatsPrereleaseEitherOrder() {
        val rcFirst = listOf(release("3.0-rc1"), release("3.0"))
        val stableFirst = listOf(release("3.0"), release("3.0-rc1"))
        assertEquals("3.0", best(rcFirst, includePrereleases = true)!!.versionName)
        assertEquals("3.0", best(stableFirst, includePrereleases = true)!!.versionName)
    }

    @Test fun bestRelease_skipsNothingNewer() {
        assertNull(best(listOf(release("0.9"), release("1.0"))))
        assertNull(best(listOf(release("1.0", versionCode = 10L))))
        assertNull(best(listOf(release("2.0", versionCode = 9L))))
    }

    @Test fun bestRelease_skipsUnusableAssets() {
        val releases = listOf(release("2.0", assetNames = listOf("app-x86_64.apk")))
        assertNull(best(releases))
    }
}
