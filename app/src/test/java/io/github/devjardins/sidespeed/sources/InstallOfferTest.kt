package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun asset(
    name: String,
    size: Long? = null,
    sha256: String? = null,
    signers: Set<String> = emptySet(),
) = ResolvedAsset(name, "https://example.com/$name", size, sha256, signers)

private fun release(
    versionName: String,
    prerelease: Boolean = false,
    assets: List<ResolvedAsset>,
    versionCode: Long? = null,
) = ResolvedRelease(versionName, versionCode, prerelease, assets, "https://example.com/r")

private fun source(
    includePrereleases: Boolean = false,
    assetFilter: String? = null,
    pinnedSigners: Set<String> = emptySet(),
) = AppSource(
    id = "000000000001",
    kind = SourceKind.GITHUB,
    url = "https://github.com/owner/app",
    includePrereleases = includePrereleases,
    assetFilter = assetFilter,
    pinnedSigners = pinnedSigners,
    addedAtMs = 7L,
)

class InstallOfferTest {
    private val abis = listOf("arm64-v8a")

    @Test fun noStateNoOffer() {
        assertNull(installOfferFor(source(), null, abis))
    }

    @Test fun singleApkOffersCandidate() {
        val state = SourceState(
            id = "000000000001",
            releases = listOf(release("1.2.0", assets = listOf(asset("app.apk", size = 10L)))),
        )
        val offer = installOfferFor(source(), state, abis)!!
        assertEquals("https://example.com/app.apk", offer.candidate!!.url)
        assertFalse(offer.candidate.requireChecksum)
        assertFalse(offer.needsFilter)
        assertEquals("1.2.0", offer.versionName)
    }

    @Test fun prereleaseSkippedUnlessOptedIn() {
        val releases = listOf(
            release("2.0.0-beta", prerelease = true, assets = listOf(asset("app.apk"))),
            release("1.0.0", assets = listOf(asset("app.apk"))),
        )
        val state = SourceState(id = "000000000001", releases = releases)
        assertEquals("1.0.0", installOfferFor(source(), state, abis)!!.versionName)
        assertEquals("2.0.0-beta", installOfferFor(source(includePrereleases = true), state, abis)!!.versionName)
    }

    @Test fun twoApksNeedFilter() {
        val state = SourceState(
            id = "000000000001",
            releases = listOf(release("1.0.0", assets = listOf(asset("app-a.apk"), asset("app-b.apk")))),
        )
        val offer = installOfferFor(source(), state, abis)!!
        assertTrue(offer.needsFilter)
        assertNull(offer.candidate)
    }

    @Test fun newestReleaseNeedingFilterIsOfferedWithNeedsFilter() {
        val releases = listOf(
            release("2.0.0", assets = listOf(asset("app-a.apk"), asset("app-b.apk"))),
            release("1.0.0", assets = listOf(asset("app.apk"))),
        )
        val state = SourceState(id = "000000000001", releases = releases)
        val offer = installOfferFor(source(), state, abis)!!
        assertEquals("2.0.0", offer.versionName)
        assertTrue(offer.needsFilter)
        assertNull(offer.candidate)
    }

    @Test fun newestReleaseWithFilterSetOffersItsFile() {
        val releases = listOf(
            release("2.0.0", assets = listOf(asset("app-a.apk"), asset("app-b.apk"))),
            release("1.0.0", assets = listOf(asset("app.apk"))),
        )
        val state = SourceState(id = "000000000001", releases = releases)
        val offer = installOfferFor(source(assetFilter = "app-a*"), state, abis)!!
        assertEquals("2.0.0", offer.versionName)
        assertFalse(offer.needsFilter)
        assertTrue(offer.candidate!!.url.endsWith("app-a.apk"))
    }

    @Test fun fdroidSignersBecomeExpectedSigners() {
        val signers = setOf("a".repeat(64))
        val state = SourceState(
            id = "000000000001",
            releases = listOf(release("1.0.0", assets = listOf(asset("app.apk", signers = signers)))),
        )
        assertEquals(signers, installOfferFor(source(), state, abis)!!.candidate!!.pinnedSigners)
        val pin = setOf("b".repeat(64))
        assertEquals(pin, installOfferFor(source(pinnedSigners = pin), state, abis)!!.candidate!!.pinnedSigners)
    }

    @Test fun noApkNoOffer() {
        val state = SourceState(
            id = "000000000001",
            releases = listOf(release("1.0.0", assets = listOf(asset("notes.txt")))),
        )
        assertNull(installOfferFor(source(), state, abis))
    }
}
