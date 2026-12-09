package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.updates.UpdateEntry
import io.github.devjardins.sidespeed.updates.myAppsUpdatesCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun app(
    pkg: String = "com.example.app",
    versionName: String? = "1.0",
    versionCode: Long = 10L,
    installer: String? = null,
    isSystem: Boolean = false,
) = AppEntry(pkg, "Example", installer, 0L, isSystem, versionName, versionCode)

private fun source(
    id: String = "a1b2c3d4e5f6",
    kind: SourceKind = SourceKind.GITHUB,
    url: String = "https://github.com/example/app",
    pkg: String? = "com.example.app",
    includePrereleases: Boolean = false,
    filter: String? = null,
    addedAtMs: Long = 1L,
    pinned: Set<String> = emptySet(),
) = AppSource(
    id = id,
    kind = kind,
    url = url,
    packageName = pkg,
    includePrereleases = includePrereleases,
    assetFilter = filter,
    autoUpdate = false,
    pinnedSigners = pinned,
    addedAtMs = addedAtMs,
)

private fun asset(name: String = "app.apk") =
    ResolvedAsset(name, "https://example.com/$name")

private fun release(
    versionName: String = "1.1",
    versionCode: Long? = null,
    prerelease: Boolean = false,
    assets: List<ResolvedAsset> = listOf(asset()),
) = ResolvedRelease(versionName, versionCode, prerelease, assets, "https://example.com/releases")

private fun state(id: String, vararg releases: ResolvedRelease) =
    SourceState(id, releases = releases.toList())

private val abis = listOf("arm64-v8a")

class SourceUpdatesTest {
    @Test fun newerByName() {
        val u = sourceUpdateFor(
            app(),
            listOf(source()),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
            abis,
        )
        assertNotNull(u)
        assertEquals("1.1", u!!.versionName)
        assertEquals("com.example.app", u.packageName)
        assertEquals("github.com", u.host)
        assertFalse(u.needsFilter)
        assertNotNull(u.candidate)
        assertEquals("https://example.com/app.apk", u.candidate!!.url)
    }

    @Test fun sameNameIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(versionName = "1.1"),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                abis,
            ),
        )
    }

    @Test fun olderNameIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(versionName = "1.2"),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                abis,
            ),
        )
    }

    @Test fun versionCodeBeatsName() {
        // Newer name but older code: the code wins, so no update.
        assertNull(
            sourceUpdateFor(
                app(versionName = "1.0", versionCode = 10L),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0", versionCode = 9L))),
                abis,
            ),
        )
        // Older name but newer code: the code wins, so there is an update.
        val u = sourceUpdateFor(
            app(versionName = "2.0", versionCode = 10L),
            listOf(source()),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("0.9", versionCode = 11L))),
            abis,
        )
        assertEquals("0.9", u!!.versionName)
    }

    @Test fun prereleaseSkippedWithoutOptIn() {
        assertNull(
            sourceUpdateFor(
                app(),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0-beta", prerelease = true))),
                abis,
            ),
        )
        assertNull(
            sourceUpdateFor(
                app(),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0-rc1"))),
                abis,
            ),
        )
    }

    @Test fun prereleaseOfferedWithOptIn() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(includePrereleases = true)),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0-beta", prerelease = true))),
            abis,
        )
        assertEquals("2.0-beta", u!!.versionName)
        assertNotNull(u.candidate)
    }

    @Test fun optedInBetaAgainstSameStableIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(versionName = "1.3.0"),
                listOf(source(includePrereleases = true)),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.3.0-beta", prerelease = true))),
                abis,
            ),
        )
    }

    @Test fun needsFilterHasNullCandidate() {
        val u = sourceUpdateFor(
            app(),
            listOf(source()),
            mapOf(
                "a1b2c3d4e5f6" to state(
                    "a1b2c3d4e5f6",
                    release("1.1", assets = listOf(asset("app-foo.apk"), asset("app-bar.apk"))),
                ),
            ),
            abis,
        )
        assertNotNull(u)
        assertNull(u!!.candidate)
        assertTrue(u.needsFilter)
    }

    @Test fun noApkIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(),
                listOf(source()),
                mapOf(
                    "a1b2c3d4e5f6" to state(
                        "a1b2c3d4e5f6",
                        release("1.1", assets = listOf(ResolvedAsset("checksums.txt", "https://example.com/c"))),
                    ),
                ),
                abis,
            ),
        )
    }

    @Test fun fdroidIndexSignersBecomePinnedWhenSourceHasNone() {
        val indexSigners = setOf("a".repeat(64))
        val fdroid = release(
            "1.1",
            assets = listOf(ResolvedAsset("app.apk", "https://f-droid.org/repo/app.apk", signers = indexSigners)),
        )
        val u = sourceUpdateFor(
            app(),
            listOf(
                source(
                    kind = SourceKind.FDROID_REPO,
                    url = "https://f-droid.org/repo?fingerprint=" + "b".repeat(64),
                ),
            ),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", fdroid)),
            abis,
        )
        assertEquals(indexSigners, u!!.candidate!!.pinnedSigners)
    }

    @Test fun sourcePinnedSignersWinOverIndexSigners() {
        val pinned = setOf("b".repeat(64))
        val fdroid = release(
            "1.1",
            assets = listOf(
                ResolvedAsset("app.apk", "https://f-droid.org/repo/app.apk", signers = setOf("a".repeat(64))),
            ),
        )
        val u = sourceUpdateFor(
            app(),
            listOf(
                source(
                    kind = SourceKind.FDROID_REPO,
                    url = "https://f-droid.org/repo?fingerprint=" + "b".repeat(64),
                    pinned = pinned,
                ),
            ),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", fdroid)),
            abis,
        )
        assertEquals(pinned, u!!.candidate!!.pinnedSigners)
    }

    @Test fun forgeAssetWithoutSignersKeepsNoPin() {
        val u = sourceUpdateFor(
            app(),
            listOf(source()),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
            abis,
        )
        assertTrue(u!!.candidate!!.pinnedSigners.isEmpty())
    }

    @Test fun directUrlAlwaysHasCandidate() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(kind = SourceKind.DIRECT_URL, url = "https://example.com/app.apk")),
            emptyMap(),
            abis,
        )
        assertNotNull(u)
        assertEquals("", u!!.versionName)
        assertFalse(u.needsFilter)
        assertEquals("https://example.com/app.apk", u.candidate!!.url)
        assertNull(u.candidate!!.size)
        assertNull(u.candidate!!.sha256)
    }

    @Test fun directUrlIsNotBadgeWorthy() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(kind = SourceKind.DIRECT_URL, url = "https://example.com/app.apk")),
            emptyMap(),
            abis,
        )!!
        assertFalse(u.badgeWorthy)
        assertEquals(0, myAppsUpdatesCount(listOf(app()), emptyMap(), mapOf(app().packageName to u)))
    }

    @Test fun versionedSourceIsBadgeWorthy() {
        val u = sourceUpdateFor(
            app(),
            listOf(source()),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
            abis,
        )!!
        assertTrue(u.badgeWorthy)
    }

    @Test fun systemAppIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(isSystem = true),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                abis,
            ),
        )
    }

    @Test fun storeAppIsNoUpdate() {
        assertNull(
            sourceUpdateFor(
                app(installer = "com.android.vending"),
                listOf(source()),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                abis,
            ),
        )
    }

    @Test fun ownPackageIsNoUpdate() {
        for (pkg in SideSpeedPackages.ALL) {
            assertNull(
                sourceUpdateFor(
                    app(pkg = pkg),
                    listOf(source(pkg = pkg)),
                    mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                    abis,
                ),
            )
        }
    }

    @Test fun otherPackageSourceIsIgnored() {
        assertNull(
            sourceUpdateFor(
                app(),
                listOf(source(pkg = "com.other.app")),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1"))),
                abis,
            ),
        )
    }

    @Test fun higherVersionWinsAcrossSources() {
        val first = source(id = "a1b2c3d4e5f6", addedAtMs = 1L)
        val second = source(id = "b1b2c3d4e5f6", addedAtMs = 2L)
        val u = sourceUpdateFor(
            app(),
            listOf(first, second),
            mapOf(
                "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0")),
                "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("3.0")),
            ),
            abis,
        )
        assertEquals("3.0", u!!.versionName)
        assertEquals("b1b2c3d4e5f6", u.sourceId)
    }

    @Test fun versionCodeWinsAcrossSources() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(id = "a1b2c3d4e5f6", addedAtMs = 2L), source(id = "b1b2c3d4e5f6", addedAtMs = 1L)),
            mapOf(
                "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.5", versionCode = 20L)),
                "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("9.9", versionCode = 15L)),
            ),
            abis,
        )
        assertEquals("1.5", u!!.versionName)
    }

    @Test fun tieKeepsEarliestAdded() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(id = "a1b2c3d4e5f6", addedAtMs = 1L), source(id = "b1b2c3d4e5f6", addedAtMs = 2L)),
            mapOf(
                "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0")),
                "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("2.0")),
            ),
            abis,
        )
        assertEquals("a1b2c3d4e5f6", u!!.sourceId)
    }

    @Test fun knownCodeDoesNotBeatHigherNameOnly() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(id = "a1b2c3d4e5f6", addedAtMs = 1L), source(id = "b1b2c3d4e5f6", addedAtMs = 2L)),
            mapOf(
                "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("3.0")),
                "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("2.0", versionCode = 20L)),
            ),
            abis,
        )
        assertEquals("3.0", u!!.versionName)
    }

    @Test fun threeSources_winnerIgnoresListingOrder() {
        // Mixed codes: not every offer knows one, so the names decide and
        // 2.0 wins in all 6 listing orders.
        val a = source(id = "a1b2c3d4e5f6", addedAtMs = 1L)
        val b = source(id = "b1b2c3d4e5f6", addedAtMs = 2L)
        val c = source(id = "c1b2c3d4e5f6", addedAtMs = 3L)
        val states = mapOf(
            "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0", versionCode = 200L)),
            "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("1.95")),
            "c1b2c3d4e5f6" to state("c1b2c3d4e5f6", release("1.9", versionCode = 210L)),
        )
        val orders = listOf(
            listOf(a, b, c),
            listOf(a, c, b),
            listOf(b, a, c),
            listOf(b, c, a),
            listOf(c, a, b),
            listOf(c, b, a),
        )
        for (order in orders) {
            val u = sourceUpdateFor(app(), order, states, abis)
            assertEquals(order.toString(), "2.0", u!!.versionName)
            assertEquals(order.toString(), "a1b2c3d4e5f6", u.sourceId)
        }
    }

    @Test fun directUrlDoesNotChangeCodeRanking() {
        val highCode = source(id = "higher-code", addedAtMs = 3)
        val highName = source(id = "higher-name", addedAtMs = 2)
        val direct = source(id = "direct", kind = SourceKind.DIRECT_URL, addedAtMs = 1)
        val states = mapOf(
            highCode.id to state(highCode.id, release("2.0", versionCode = 30)),
            highName.id to state(highName.id, release("3.0", versionCode = 20)),
        )
        assertEquals(highCode.id, sourceUpdateFor(app(), listOf(direct, highName, highCode), states, abis)?.sourceId)
    }

    @Test fun mixedVersionNamesRankAcrossAllPermutations() {
        val unknown = source(id = "unknown", addedAtMs = 1, includePrereleases = true)
        val higherCode = source(id = "higher-code", addedAtMs = 2)
        val tiedLater = source(id = "tied-later", addedAtMs = 4)
        val winner = source(id = "winner", addedAtMs = 3)
        val states = mapOf(
            unknown.id to state(unknown.id, release("nightly", versionCode = 99)),
            higherCode.id to state(higherCode.id, release("2.0", versionCode = 30)),
            tiedLater.id to state(tiedLater.id, release("3.0.0", versionCode = 20)),
            winner.id to state(winner.id, release("3.0")),
        )
        val offers = listOf(unknown, higherCode, tiedLater, winner)
        assertEquals(winner.id, sourceUpdateFor(app(), listOf(unknown, winner), states, abis)?.sourceId)
        for (order in permutations(offers)) {
            assertEquals(order.map { it.id }.toString(), winner.id, sourceUpdateFor(app(), order, states, abis)?.sourceId)
        }
    }

    private fun <T> permutations(items: List<T>): List<List<T>> =
        if (items.isEmpty()) listOf(emptyList())
        else items.flatMap { first -> permutations(items - first).map { listOf(first) + it } }

    @Test fun directUrlLosesToVersionedEitherOrder() {
        val versioned = source(id = "a1b2c3d4e5f6", addedAtMs = 2L)
        val direct = source(
            id = "b1b2c3d4e5f6",
            kind = SourceKind.DIRECT_URL,
            url = "https://example.com/app.apk",
            addedAtMs = 1L,
        )
        val states = mapOf(
            "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.1")),
        )
        for (order in listOf(listOf(versioned, direct), listOf(direct, versioned))) {
            val u = sourceUpdateFor(app(), order, states, abis)
            assertEquals(order.toString(), "1.1", u!!.versionName)
            assertEquals(order.toString(), "a1b2c3d4e5f6", u.sourceId)
        }
    }

    @Test fun directUrlTieKeepsEarliestAdded() {
        val first = source(
            id = "a1b2c3d4e5f6",
            kind = SourceKind.DIRECT_URL,
            url = "https://example.com/a.apk",
            addedAtMs = 1L,
        )
        val second = source(
            id = "b1b2c3d4e5f6",
            kind = SourceKind.DIRECT_URL,
            url = "https://example.com/b.apk",
            addedAtMs = 2L,
        )
        for (order in listOf(listOf(first, second), listOf(second, first))) {
            val u = sourceUpdateFor(app(), order, emptyMap(), abis)
            assertEquals(order.toString(), "a1b2c3d4e5f6", u!!.sourceId)
        }
    }

    @Test fun equalVersionCodeKeepsEarliestAdded() {
        val u = sourceUpdateFor(
            app(),
            listOf(source(id = "a1b2c3d4e5f6", addedAtMs = 1L), source(id = "b1b2c3d4e5f6", addedAtMs = 2L)),
            mapOf(
                "a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0", versionCode = 11L)),
                "b1b2c3d4e5f6" to state("b1b2c3d4e5f6", release("3.0", versionCode = 11L)),
            ),
            abis,
        )
        assertEquals("a1b2c3d4e5f6", u!!.sourceId)
        assertEquals("2.0", u.versionName)
    }

    @Test fun backportDoesNotHideNewerRelease() {
        val u = sourceUpdateFor(
            app(versionName = "1.0", versionCode = 10L),
            listOf(source()),
            mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.0"), release("2.0"))),
            abis,
        )
        assertEquals("2.0", u!!.versionName)
    }

    @Test fun buildSourceUpdates_recomputesWithNewAppList() {
        val sources = listOf(source())
        val states = mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("2.0")))
        val before = buildSourceUpdates(listOf(app(versionName = "1.0")), sources, states, abis)
        assertEquals("2.0", before.getValue("com.example.app").versionName)
        val after = buildSourceUpdates(listOf(app(versionName = "2.0")), sources, states, abis)
        assertTrue(after.isEmpty())
    }

    @Test fun sourcedPackagesDropCuratedEntries() {
        val catalog = mapOf("com.example.app" to UpdateEntry("Example", "1.1"))
        val kept = catalog - sourcedPackages(listOf(source()))
        assertFalse(kept.containsKey("com.example.app"))
        val untouched = catalog - sourcedPackages(listOf(source(pkg = "com.other.app")))
        assertTrue(untouched.containsKey("com.example.app"))
    }

    @Test fun countsBothKinds() {
        val apps = listOf(app(pkg = "a.a", versionName = "1.0"), app(pkg = "b.b", versionName = "1.0"))
        val catalog = mapOf("a.a" to UpdateEntry("A", "1.1"))
        val sourced = mapOf(
            "b.b" to sourceUpdateFor(
                app(pkg = "b.b"),
                listOf(source(pkg = "b.b")),
                mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", release("1.2"))),
                abis,
            )!!,
        )
        assertEquals(2, myAppsUpdatesCount(apps, catalog, sourced))
        assertEquals(1, myAppsUpdatesCount(apps, emptyMap(), sourced))
        assertEquals(1, myAppsUpdatesCount(apps, catalog, emptyMap()))
    }

    @Test fun compareDelegatesWithoutOptIn() {
        assertTrue(compareSourceVersions("1.2.10", "1.2.9", includePrereleases = false)!! > 0)
        assertNull(compareSourceVersions("2.0-beta", "1.0", includePrereleases = false))
        assertNull(compareSourceVersions("2.0", "1.0-beta", includePrereleases = false))
    }

    @Test fun compareAllowsPrereleaseWithOptIn() {
        assertTrue(compareSourceVersions("2.0-beta", "1.0", includePrereleases = true)!! > 0)
        assertEquals(-1, compareSourceVersions("1.3.0-beta", "1.3.0", includePrereleases = true))
        assertTrue(compareSourceVersions("1.3.0", "1.3.0-beta", includePrereleases = true)!! > 0)
        assertNull(compareSourceVersions("beta", "1.0", includePrereleases = true))
    }
}
