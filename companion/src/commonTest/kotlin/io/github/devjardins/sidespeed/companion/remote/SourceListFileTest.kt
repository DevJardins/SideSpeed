package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.store.MiniJson
import io.github.devjardins.sidespeed.sources.SourceKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceListFileTest {
    @Test fun readsOnlyOneByteBeyondTheLimit() {
        val limit = SourceListFile.MAX_FILE_BYTES
        val input = ByteArray(limit + 10) { 42 }.inputStream()

        val bytes = SourceListFile.read(input)

        assertEquals(limit + 1, bytes.size)
        assertEquals(9, input.available())
    }

    @Test fun preservesFilesExactlyAtTheLimit() {
        val bytes = ByteArray(SourceListFile.MAX_FILE_BYTES) { (it % 127).toByte() }
        assertContentEquals(bytes, SourceListFile.read(bytes.inputStream()))
    }

    private val fingerprint = "ab12".repeat(16)

    private fun appJson(
        id: String = "com.example.app",
        url: String = "https://github.com/owner/repo",
        extra: String = "\"additionalSettings\":\"{\\\"includePrereleases\\\":false}\"",
    ): String = "{\"id\":\"$id\",\"url\":\"$url\",\"author\":\"owner\",\"name\":\"App\",$extra}"

    @Test fun readsPlainListObjectAndSchemaShapesGiveSameEntry() {
        val app = appJson()
        val list = "[$app]".encodeToByteArray()
        val obj = "{\"apps\":[$app]}".encodeToByteArray()
        val schema = "{\"schemaVersion\":1,\"apps\":[$app]}".encodeToByteArray()
        for (bytes in listOf(list, obj, schema)) {
            val file = SourceListFile.parse(bytes)!!
            assertEquals(1, file.entries.size)
            assertEquals("https://github.com/owner/repo", file.entries[0].url)
            assertEquals("com.example.app", file.entries[0].pkg)
            assertEquals(0, file.skipped)
            assertEquals(0, file.filtersDropped)
        }
    }

    @Test fun refusesOtherShapesBadJsonAndTooBig() {
        assertNull(SourceListFile.parse("{\"x\":1}".encodeToByteArray()))
        assertNull(SourceListFile.parse("\"str\"".encodeToByteArray()))
        assertNull(SourceListFile.parse("{".encodeToByteArray()))
        assertNull(SourceListFile.parse(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        assertNull(SourceListFile.parse(ByteArray(SourceListFile.MAX_FILE_BYTES + 1)))
    }

    @Test fun readsIncludePrereleasesFromStringOrObjectSettings() {
        val fromString = SourceListFile.parse(
            "[${appJson(extra = "\"additionalSettings\":\"{\\\"includePrereleases\\\":true}\"")}]".encodeToByteArray(),
        )!!
        assertTrue(fromString.entries.single().prerelease)
        val fromObject = SourceListFile.parse(
            "[${appJson(extra = "\"additionalSettings\":{\"includePrereleases\":true}")}]".encodeToByteArray(),
        )!!
        assertTrue(fromObject.entries.single().prerelease)
        val absent = SourceListFile.parse("[${appJson()}]".encodeToByteArray())!!
        assertEquals(false, absent.entries.single().prerelease)
    }

    @Test fun countsRegexFiltersAsDropped() {
        val withRegex = SourceListFile.parse(
            "[${appJson(extra = "\"additionalSettings\":\"{\\\"apkFilterRegEx\\\":\\\".*arm64.*\\\"}\"")}]".encodeToByteArray(),
        )!!
        assertEquals(1, withRegex.entries.size)
        assertEquals(1, withRegex.filtersDropped)
        val emptyRegex = SourceListFile.parse(
            "[${appJson(extra = "\"additionalSettings\":\"{\\\"apkFilterRegEx\\\":\\\"\\\"}\"")}]".encodeToByteArray(),
        )!!
        assertEquals(1, emptyRegex.entries.size)
        assertEquals(0, emptyRegex.filtersDropped)
    }

    @Test fun skipsUnsupportedAndBrokenEntries() {
        val bytes = ("[" + appJson(url = "https://f-droid.org/packages/org.x") + "," +
            appJson(url = "http://github.com/a/b") + "," +
            "42," +
            "{\"id\":\"com.example.app\"}" +
            "]").encodeToByteArray()
        val file = SourceListFile.parse(bytes)!!
        assertEquals(0, file.entries.size)
        assertEquals(4, file.skipped)
    }

    @Test fun skipsRepeatsAndEntriesPastTheLimit() {
        val apps = (0 until 201).joinToString(",") { i -> appJson(url = "https://github.com/owner/repo$i") }
        val file = SourceListFile.parse("[$apps]".encodeToByteArray())!!
        assertEquals(200, file.entries.size)
        assertEquals(1, file.skipped)
        val repeat = SourceListFile.parse(
            "[${appJson()},${appJson()}]".encodeToByteArray(),
        )!!
        assertEquals(1, repeat.entries.size)
        assertEquals(1, repeat.skipped)
    }

    @Test fun fdroidPackageMismatchIsSkipped() {
        val url = "https://f-droid.org/repo?fingerprint=$fingerprint&pkg=a.b"
        val mismatch = SourceListFile.parse("[${appJson(id = "c.d", url = url)}]".encodeToByteArray())!!
        assertEquals(0, mismatch.entries.size)
        assertEquals(1, mismatch.skipped)
        val match = SourceListFile.parse("[${appJson(id = "a.b", url = url)}]".encodeToByteArray())!!
        assertEquals(1, match.entries.size)
        assertEquals("a.b", match.entries.single().pkg)
    }

    @Test fun ignoresSettingsBlock() {
        val app = appJson()
        val withSettings = SourceListFile.parse(
            "{\"settings\":{},\"apps\":[$app]}".encodeToByteArray(),
        )!!
        val without = SourceListFile.parse("{\"apps\":[$app]}".encodeToByteArray())!!
        assertEquals(without.entries, withSettings.entries)
        assertEquals(without.skipped, withSettings.skipped)
    }

    @Test fun exportWritesSourceListFieldsAndNoSettings() {
        val sources = listOf(
            RemoteSource(
                id = "abcdef012345", sourceKind = "github", url = "https://github.com/owner/repo",
                pkg = "com.example.app", state = "ok", latest = "v2", prerelease = true,
                filter = null, lastCheckMs = null, error = null,
            ),
        )
        val out = SourceListFile.export(sources, mapOf("com.example.app" to "Example"))
        assertEquals(1, out.saved)
        assertEquals(0, out.skipped)
        val root = MiniJson.parse(out.text) as Map<*, *>
        assertEquals(setOf("apps"), root.keys)
        val app = (root["apps"] as List<*>).single() as Map<*, *>
        assertEquals(setOf("id", "url", "author", "name", "additionalSettings"), app.keys)
        assertEquals("com.example.app", app["id"])
        assertEquals("https://github.com/owner/repo", app["url"])
        assertEquals("owner", app["author"])
        assertEquals("Example", app["name"])
        val settings = MiniJson.parse(app["additionalSettings"] as String) as Map<*, *>
        assertEquals(mapOf("includePrereleases" to true), settings)
        assertTrue("\"settings\"" !in out.text)
    }

    @Test fun exportSkipsUnlinkedSources() {
        val sources = listOf(
            RemoteSource(
                id = "000000000001", sourceKind = "github", url = "https://github.com/owner/repo",
                pkg = null, state = "ok", latest = null, prerelease = false,
                filter = null, lastCheckMs = null, error = null,
            ),
        )
        val out = SourceListFile.export(sources, emptyMap())
        assertEquals(0, out.saved)
        assertEquals(1, out.skipped)
    }

    @Test fun exportKeepsFdroidSourcesAndRoundTrips() {
        val repo = "https://f-droid.org/repo?fingerprint=$fingerprint"
        val sources = listOf(
            RemoteSource(
                id = "000000000002", sourceKind = "fdroid_repo", url = "$repo&pkg=a.one",
                pkg = "a.one", state = "ok", latest = null, prerelease = false,
                filter = null, lastCheckMs = null, error = null,
            ),
            RemoteSource(
                id = "000000000003", sourceKind = "fdroid_repo", url = "$repo&pkg=b.two",
                pkg = "b.two", state = "ok", latest = null, prerelease = true,
                filter = null, lastCheckMs = null, error = null,
            ),
        )
        val out = SourceListFile.export(sources, mapOf("a.one" to "One"))
        assertEquals(2, out.saved)
        assertEquals(0, out.skipped)
        val back = SourceListFile.parse(out.text.encodeToByteArray())!!
        // One repo serves both apps; each keeps its own package, fingerprint and pre-release choice.
        assertEquals(listOf("a.one", "b.two"), back.entries.map { it.pkg })
        assertEquals(listOf(SourceKind.FDROID_REPO, SourceKind.FDROID_REPO), back.entries.map { it.kind })
        assertTrue(back.entries.all { "fingerprint=$fingerprint" in it.url })
        assertEquals(listOf(false, true), back.entries.map { it.prerelease })
        assertEquals(0, back.skipped)
    }

    @Test fun fdroidEntriesSameRepoDifferentPackagesAreKept() {
        val repo = "https://f-droid.org/repo?fingerprint=$fingerprint"
        val bytes = "[${appJson(id = "a.one", url = repo)},${appJson(id = "b.two", url = repo)}]".encodeToByteArray()
        val file = SourceListFile.parse(bytes)!!
        // One F-Droid repo serves many apps: the package is part of the identity.
        assertEquals(2, file.entries.size)
        assertEquals(listOf("a.one", "b.two"), file.entries.map { it.pkg })
        assertEquals(0, file.skipped)
    }

    @Test fun githubDuplicateUrlStillDeduped() {
        val bytes = "[${appJson()},${appJson()}]".encodeToByteArray()
        val file = SourceListFile.parse(bytes)!!
        assertEquals(1, file.entries.size)
        assertEquals(1, file.skipped)
    }

    @Test fun exportThenImportRoundTrips() {
        val sources = listOf(
            RemoteSource(
                id = "abcdef012345", sourceKind = "github", url = "https://github.com/owner/repo",
                pkg = "com.example.app", state = "ok", latest = "v2", prerelease = true,
                filter = null, lastCheckMs = null, error = null,
            ),
            RemoteSource(
                id = "0123456789ab", sourceKind = "gitlab", url = "https://gitlab.com/owner/app",
                pkg = "com.example.two", state = "ok", latest = null, prerelease = false,
                filter = null, lastCheckMs = null, error = null,
            ),
        )
        val out = SourceListFile.export(sources, mapOf("com.example.app" to "One"))
        val back = SourceListFile.parse(out.text.encodeToByteArray())!!
        assertEquals(2, back.entries.size)
        assertEquals(
            listOf("https://github.com/owner/repo", "https://gitlab.com/owner/app"),
            back.entries.map { it.url },
        )
        assertEquals(listOf("com.example.app", "com.example.two"), back.entries.map { it.pkg })
        assertEquals(listOf(true, false), back.entries.map { it.prerelease })
    }
}
