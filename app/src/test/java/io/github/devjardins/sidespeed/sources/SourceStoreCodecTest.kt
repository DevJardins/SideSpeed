package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.ResolvedAsset
import io.github.devjardins.sidespeed.sources.ResolvedRelease
import io.github.devjardins.sidespeed.sources.SourceKind
import org.junit.Assert.assertEquals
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
}
