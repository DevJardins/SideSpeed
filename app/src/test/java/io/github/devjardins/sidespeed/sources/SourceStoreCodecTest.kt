package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.SourceKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceStoreCodecTest {
    private val signerA = "a".repeat(64)
    private val signerB = "b".repeat(64)

    private fun fullSource(id: String) = AppSource(
        id = id,
        kind = SourceKind.GITHUB,
        url = "https://github.com/example/app",
        packageName = "com.example.app",
        includePrereleases = true,
        assetFilter = "*-arm64.apk",
        autoUpdate = true,
        pinnedSigners = setOf(signerA, signerB),
        addedAtMs = 1_764_000_000_000L,
    )

    private fun fullRelease() = ResolvedRelease(
        versionName = "2.1",
        versionCode = 42L,
        prerelease = false,
        assets = listOf(
            ResolvedAsset(
                name = "app-arm64.apk",
                url = "https://github.com/example/app/releases/download/v2.1/app-arm64.apk",
                size = 12_000_000L,
                sha256 = "c".repeat(64),
                signers = setOf(signerA),
            ),
            ResolvedAsset(
                name = "app.apk",
                url = "https://github.com/example/app/releases/download/v2.1/app.apk",
                size = null,
                sha256 = null,
            ),
        ),
        page = "https://github.com/example/app/releases/tag/v2.1",
        packageName = "com.example.app",
    )

    @Test fun sourcesRoundTrip() {
        val sources = listOf(
            fullSource("abcdef012345"),
            AppSource(
                id = "0123456789ab",
                kind = SourceKind.FDROID_REPO,
                url = "https://f-droid.org/repo?fingerprint=" + "d".repeat(64),
                packageName = null,
                includePrereleases = false,
                assetFilter = null,
                autoUpdate = false,
                pinnedSigners = emptySet(),
                addedAtMs = 0L,
            ),
        )
        assertEquals(sources, decodeSources(encodeSources(sources)))
    }

    @Test fun statesRoundTrip() {
        val states = mapOf(
            "abcdef012345" to SourceState(
                id = "abcdef012345",
                etag = "\"v2.1\"",
                lastCheckMs = 1_764_000_000_000L,
                lastError = null,
                releases = listOf(fullRelease()),
            ),
            "0123456789ab" to SourceState(
                id = "0123456789ab",
                etag = null,
                lastCheckMs = 0L,
                lastError = ResolveError.RATE_LIMITED,
                releases = emptyList(),
            ),
        )
        assertEquals(states, decodeStates(encodeStates(states)))
    }

    @Test fun malformedItemsSkipped() {
        val good = encodeSources(listOf(fullSource("abcdef012345")))
        val mixed = good.dropLast(1) + "," + """
            {"id":"xyz","kind":"GITHUB","url":"https://github.com/example/app","addedAtMs":1},
            {"id":"abcdef012346","kind":"BOGUS","url":"https://github.com/example/app","addedAtMs":1},
            {"id":"abcdef012347","kind":"GITHUB","url":"http://github.com/example/app","addedAtMs":1},
            {"id":"abcdef012348","kind":"GITHUB","url":"https://github.com/example/app","addedAtMs":1,"pinnedSigners":["zzz"]},
            {"id":"abcdef012349","kind":"GITHUB","addedAtMs":1}
        """.trimIndent() + "]"
        val decoded = decodeSources(mixed)
        assertEquals(listOf(fullSource("abcdef012345")), decoded)
    }

    @Test fun unknownFieldsIgnored() {
        val json = """[{"id":"abcdef012345","kind":"GITHUB","url":"https://github.com/example/app","addedAtMs":7,"futureField":123,"nested":{"a":[1,2]}}]"""
        val decoded = decodeSources(json)
        assertEquals(1, decoded.size)
        assertEquals("abcdef012345", decoded[0].id)
        assertEquals(7L, decoded[0].addedAtMs)
    }

    @Test fun garbageDecodesEmpty() {
        assertEquals(emptyList<AppSource>(), decodeSources(""))
        assertEquals(emptyList<AppSource>(), decodeSources("garbage"))
        assertEquals(emptyList<AppSource>(), decodeSources("[1,2"))
        assertEquals(emptyList<AppSource>(), decodeSources("{\"a\":}"))
        assertEquals(emptyMap<String, SourceState>(), decodeStates(""))
        assertEquals(emptyMap<String, SourceState>(), decodeStates("garbage"))
        assertEquals(emptyMap<String, SourceState>(), decodeStates("[1,2]"))
    }

    @Test fun malformedStateReleasesSkipped() {
        val states = mapOf("abcdef012345" to SourceState("abcdef012345", releases = listOf(fullRelease())))
        val json = encodeStates(states)
        // Corrupt the release links of the stored release to non-https urls.
        val corrupted = json.replace("https://github.com/example/app/releases", "http://x.example/f")
        val decoded = decodeStates(corrupted)
        // The release is dropped but the state itself survives.
        assertEquals(listOf("abcdef012345"), decoded.keys.toList())
        assertTrue(decoded.getValue("abcdef012345").releases.isEmpty())
    }

    @org.junit.Test
    fun blankVersionNameSurvives() {
        val release = ResolvedRelease(
            versionName = "",
            assets = listOf(ResolvedAsset("app.apk", "https://example.com/app.apk")),
            page = "https://example.com/app.apk",
        )
        val state = SourceState(id = "0123456789ab", etag = "e:x", lastCheckMs = 5L, releases = listOf(release))
        org.junit.Assert.assertEquals(listOf(release), decodeStates(encodeStates(mapOf(state.id to state)))[state.id]?.releases)
    }

    @Test fun nonApkAssetsDoNotCrowdOutTheInstallableApk() {
        val source = fullSource("abcdef012345")
        val apk = fullRelease().assets.first()
        val metadata = List(20) { ResolvedAsset("notes-$it.txt", "https://example.com/notes-$it.txt") }
        val release = fullRelease().copy(assets = metadata + apk)
        val stored = SourceState(source.id, releases = listOf(release))
        val restored = decodeStates(encodeStates(mapOf(source.id to stored))).getValue(source.id)

        assertEquals(apk.url, installOfferFor(source, restored, listOf("arm64-v8a"))?.candidate?.url)
    }

    @Test fun overLimitApkListCannotHideAnotherCompatibleFile() {
        val source = fullSource("abcdef012345").copy(assetFilter = null)
        val apk = fullRelease().assets.first()
        val incompatible = List(19) { apk.copy(name = "build-$it-x86.apk") }
        val release = fullRelease().copy(assets = listOf(apk) + incompatible + apk.copy(name = "other-arm64.apk"))
        val stored = SourceState(source.id, releases = listOf(release))
        val restored = decodeStates(encodeStates(mapOf(source.id to stored))).getValue(source.id)

        assertNull(installOfferFor(source, restored, listOf("arm64-v8a"))?.candidate)
    }

    @Test fun overLimitApkListKeepsDeviceCompatibleFiles() {
        val source = fullSource("abcdef012345").copy(assetFilter = null)
        val apk = fullRelease().assets.first()
        val incompatible = List(19) { apk.copy(name = "build-$it-x86.apk") }
        val release = fullRelease().copy(assets = listOf(apk) + incompatible + apk.copy(name = "other-arm64.apk"))
        val stored = SourceState(source.id, releases = listOf(release))
        val encoded = encodeStates(mapOf(source.id to stored), supportedAbis = listOf("arm64-v8a"))
        val restored = decodeStates(encoded).getValue(source.id)

        assertEquals(1, restored.releases.size)
        assertEquals(
            listOf("app-arm64.apk", "other-arm64.apk"),
            restored.releases.single().assets.map { it.name },
        )
    }

    @Test fun overLimitApkListWithTwoMatchesAsksForFilter() {
        val source = fullSource("abcdef012345").copy(assetFilter = null)
        val apk = fullRelease().assets.first()
        val incompatible = List(19) { apk.copy(name = "build-$it-x86.apk") }
        val release = fullRelease().copy(assets = listOf(apk) + incompatible + apk.copy(name = "other-arm64.apk"))
        val stored = SourceState(source.id, releases = listOf(release))
        val encoded = encodeStates(mapOf(source.id to stored), supportedAbis = listOf("arm64-v8a"))
        val restored = decodeStates(encoded).getValue(source.id)

        val offer = installOfferFor(source, restored, listOf("arm64-v8a"))
        assertTrue(offer != null && offer.needsFilter && offer.candidate == null)
    }

    @Test fun singleCompatibleFileAmongManyIsOffered() {
        val source = fullSource("abcdef012345").copy(assetFilter = null)
        val apk = fullRelease().assets.first()
        val incompatible = List(20) { apk.copy(name = "build-$it-x86.apk") }
        val release = fullRelease().copy(assets = listOf(apk) + incompatible)
        val stored = SourceState(source.id, releases = listOf(release))
        val encoded = encodeStates(mapOf(source.id to stored), supportedAbis = listOf("arm64-v8a"))
        val restored = decodeStates(encoded).getValue(source.id)

        assertEquals(
            apk.url,
            installOfferFor(source, restored, listOf("arm64-v8a"))?.candidate?.url,
        )
    }

    @Test fun overLimitApkListWithoutAbisStillDropped() {
        val source = fullSource("abcdef012345").copy(assetFilter = null)
        val apk = fullRelease().assets.first()
        val incompatible = List(19) { apk.copy(name = "build-$it-x86.apk") }
        val release = fullRelease().copy(assets = listOf(apk) + incompatible + apk.copy(name = "other-arm64.apk"))
        val stored = SourceState(source.id, releases = listOf(release))
        val restored = decodeStates(encodeStates(mapOf(source.id to stored))).getValue(source.id)

        assertTrue(restored.releases.isEmpty())
    }

    @Test fun previouslyCappedAssetListIsDiscardedAndCheckedAgain() {
        val id = "abcdef012345"
        val apk = fullRelease().assets.first()
        val release = fullRelease().copy(assets = List(20) { apk.copy(name = "app-$it.apk") })
        val stored = SourceState(id, etag = "old", lastCheckMs = 10L, releases = listOf(release))
        val encoded = JSONObject(encodeStates(mapOf(id to stored)))
        assertEquals(stored, decodeStates(encoded.toString()).getValue(id))
        encoded.getJSONObject(id).getJSONArray("releases").getJSONObject(0).remove("completeApkList")

        val restored = decodeStates(encoded.toString()).getValue(id)
        assertTrue(restored.releases.isEmpty())
        assertNull(restored.etag)
        assertEquals(0L, restored.lastCheckMs)
    }

    @Test fun encodedStateBoundsReleasesAssetsAndStringFields() {
        val id = "abcdef012345"
        val oversized = "x".repeat(2049)
        val valid = fullRelease()
        val asset = valid.assets.first()
        val invalidAssets = listOf(
            asset.copy(name = oversized),
            asset.copy(url = "https://example.com/$oversized"),
            asset.copy(sha256 = oversized),
            asset.copy(signers = setOf(oversized)),
        )
        val emptySignerAsset = asset.copy(signers = emptySet())
        val validAssets = List(25) { emptySignerAsset.copy(name = "app-$it.apk") }
        val releases =
            listOf(valid.copy(versionName = oversized), valid.copy(page = "https://example.com/$oversized"),
                valid.copy(packageName = oversized), valid.copy(assets = invalidAssets + validAssets)) +
                List(11) { valid.copy(versionName = "v$it") }
        val encoded = encodeStates(mapOf(id to SourceState(id, etag = oversized, releases = releases)))
        val entry = org.json.JSONObject(encoded).getJSONObject(id)
        assertEquals(10, entry.getJSONArray("releases").length())
        assertEquals(valid.assets.size, entry.getJSONArray("releases").getJSONObject(0).getJSONArray("assets").length())
        val state = decodeStates(encoded).getValue(id)
        assertEquals(null, state.etag)
        assertEquals("v0", state.releases.first().versionName)
        assertEquals(valid.assets, state.releases.first().assets)
    }

    @Test fun stateLimitUsesEncodedUtf8Bytes() {
        val id = "abcdef012345"
        val release = largeRelease()
        val encoded = encodeStates(mapOf(id to SourceState(id, releases = List(10) { release })))
        assertTrue(org.json.JSONObject(encoded).getJSONObject(id).toString().toByteArray().size <= 64 * 1024)
        assertTrue(decodeStates(encoded).getValue(id).releases.isNotEmpty())
    }

    @Test fun totalLimitEvictsOldestReleasesAndKeepsCheckMetadata() {
        val release = largeRelease()
        val states = (1L..100L).associate { checked ->
            val id = checked.toString(16).padStart(12, '0')
            id to SourceState(id, etag = "etag", lastCheckMs = checked, releases = listOf(release))
        }
        val encoded = encodeStates(states)
        assertTrue(encoded.toByteArray().size <= 4 * 1024 * 1024)
        val ordered = decodeStates(encoded).values.sortedBy { it.lastCheckMs }
        assertEquals((1L..100L).toList(), ordered.map { it.lastCheckMs })
        assertTrue(ordered.first().releases.isEmpty())
        assertEquals(null, ordered.first().etag)
        assertEquals(listOf(release), ordered.last().releases)
        val withoutReleases = ordered.indexOfFirst { it.releases.isNotEmpty() }
        assertTrue(ordered.drop(withoutReleases).all { it.releases.isNotEmpty() })
    }

    private fun largeRelease(): ResolvedRelease {
        val release = fullRelease()
        val asset = release.assets.first()
        return release.copy(assets = List(8) { asset.copy(name = "é".repeat(1800) + "$it.apk",
            url = "https://example.com/" + "f".repeat(1800)) })
    }
}
