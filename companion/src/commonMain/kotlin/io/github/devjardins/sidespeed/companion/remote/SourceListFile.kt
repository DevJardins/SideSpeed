package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.store.MiniJson
import io.github.devjardins.sidespeed.sources.MAX_SOURCES
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceUrl
import io.github.devjardins.sidespeed.sources.SourceUrlResult
import java.io.InputStream

/** One usable entry from a source list export. [url] is SourceUrl's normal form. */
data class SourceListEntry(val pkg: String?, val url: String, val kind: SourceKind, val prerelease: Boolean)

/**
 * Identity of one importable entry or followed source: F-Droid repos share one
 * URL across apps, so the package joins the key there; every other kind is the URL alone.
 */
internal fun importIdentityKey(kind: SourceKind?, url: String, pkg: String?): String =
    if (kind == SourceKind.FDROID_REPO) url + "\n" + pkg.orEmpty() else url

/** What a source list file holds that SideSpeed can use, and how many entries it can't. */
data class SourceListImportFile(
    val entries: List<SourceListEntry>,
    /** Entries that weren't objects, had no usable `url`, a kind SideSpeed doesn't follow, repeats or past the limit. */
    val skipped: Int,
    /** Entries whose `apkFilterRegEx` was not empty; SideSpeed filters are simple patterns, so it is dropped. */
    val filtersDropped: Int,
)

data class SourceListExportFile(val text: String, val saved: Int, val skipped: Int)

object SourceListFile {
    const val MAX_FILE_BYTES = 256 * 1024

    /** Reads at most one extra byte so the caller can detect an oversized file. */
    fun read(input: InputStream): ByteArray {
        val bytes = ByteArray(MAX_FILE_BYTES + 1)
        var total = 0
        while (total < bytes.size) {
            val count = input.read(bytes, total, bytes.size - total)
            if (count < 0) return bytes.copyOf(total)
            total += count
        }
        return bytes
    }

    /** Null when [bytes] is over MAX_FILE_BYTES, not UTF-8 JSON, or not one of the three shapes above. */
    fun parse(bytes: ByteArray): SourceListImportFile? {
        if (bytes.size > MAX_FILE_BYTES) return null
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: Exception) {
            return null
        }
        val root = try {
            MiniJson.parse(text)
        } catch (_: MiniJson.Malformed) {
            return null
        }
        val apps: List<*> = when (root) {
            is List<*> -> root
            is Map<*, *> -> root["apps"] as? List<*> ?: return null
            else -> return null
        }
        val entries = ArrayList<SourceListEntry>()
        val seenKeys = HashSet<String>()
        var skipped = 0
        var filtersDropped = 0
        for ((index, item) in apps.withIndex()) {
            if (index >= MAX_SOURCES) {
                skipped++
                continue
            }
            if (item !is Map<*, *>) {
                skipped++
                continue
            }
            val rawUrl = item["url"] as? String ?: run {
                skipped++
                return@run null
            } ?: continue
            val parsed = SourceUrl.parse(rawUrl)
            if (parsed !is SourceUrlResult.Ok) {
                skipped++
                continue
            }
            var pkg = item["id"] as? String
            if (parsed.kind == SourceKind.FDROID_REPO && parsed.packageName != null &&
                pkg != null && pkg != parsed.packageName
            ) {
                skipped++
                continue
            }
            if (parsed.packageName != null) pkg = parsed.packageName
            val settings = settingsOf(item["additionalSettings"])
            val prerelease = settings["includePrereleases"] == true
            if ((settings["apkFilterRegEx"] as? String)?.isNotEmpty() == true) filtersDropped++
            if (!seenKeys.add(importIdentityKey(parsed.kind, parsed.url, pkg))) {
                skipped++
                continue
            }
            entries += SourceListEntry(pkg = pkg, url = parsed.url, kind = parsed.kind, prerelease = prerelease)
        }
        return SourceListImportFile(entries = entries, skipped = skipped, filtersDropped = filtersDropped)
    }

    private fun settingsOf(raw: Any?): Map<*, *> {
        if (raw is Map<*, *>) return raw
        if (raw is String) {
            return try {
                MiniJson.parse(raw) as? Map<*, *> ?: emptyMap<Any?, Any?>()
            } catch (_: MiniJson.Malformed) {
                emptyMap<Any?, Any?>()
            }
        }
        return emptyMap<Any?, Any?>()
    }

    /** Writes [sources] (the TV's `/sources` rows) as `{"apps":[...]}`; [labels] maps package to app label. */
    fun export(sources: List<RemoteSource>, labels: Map<String, String>): SourceListExportFile {
        val apps = ArrayList<Map<String, Any?>>()
        var skipped = 0
        for (source in sources) {
            val pkg = source.pkg
            // An F-Droid address carries its fingerprint and package, so it round-trips as is.
            if (pkg == null) {
                skipped++
                continue
            }
            apps += mapOf(
                "id" to pkg,
                "url" to source.url,
                "author" to authorOf(source.url),
                "name" to (labels[pkg] ?: pkg),
                "additionalSettings" to MiniJson.write(mapOf("includePrereleases" to source.prerelease)),
            )
        }
        return SourceListExportFile(text = MiniJson.write(mapOf("apps" to apps)), saved = apps.size, skipped = skipped)
    }

    private fun authorOf(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        val host = afterScheme.substringBefore('/').substringBefore('?').lowercase()
        if (host == "github.com" || host == "gitlab.com" || host == "codeberg.org") {
            val first = afterScheme.substringAfter('/', "").substringBefore('/').trim()
            if (first.isNotEmpty()) return first
        }
        return host.ifEmpty { url }
    }
}
