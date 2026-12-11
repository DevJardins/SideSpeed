package io.github.devjardins.sidespeed.sources

import java.io.File
import java.io.InputStream

private const val MAX_INDEX_BYTES = 48L * 1024 * 1024
private const val MAX_RELEASES = 10

/** Rejects legacy cached F-Droid releases whose index checksum was discarded. */
internal fun releasesWithRequiredChecksums(source: AppSource, state: SourceState?): List<ResolvedRelease> {
    val releases = state?.releases.orEmpty()
    return if (source.kind == SourceKind.FDROID_REPO) {
        releases.filter { release -> release.assets.all { it.sha256?.toSha256() != null } }
    } else {
        releases
    }
}

/**
 * Fetches the phase 1 F-Droid index format, `index-v1.jar`. A missing index is
 * reported as NOT_FOUND. The pinned signature is checked before reading the
 * tracked package's entries from the index.
 */
class FdroidRepoResolver(
    private val http: SourceHttp,
    private val supportedAbis: List<String>,
    private val sdkInt: Int,
    private val cacheDir: File,
) : SourceResolver {
    override val kind = SourceKind.FDROID_REPO

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        val pkg = source.packageName ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val parsed = SourceUrl.parse(source.url) as? SourceUrlResult.Ok
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        if (parsed.kind != kind || (parsed.packageName != null && parsed.packageName != pkg)) {
            return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        }
        val repoBase = parsed.url.substringBefore('?')
        val fingerprint = parsed.url.substringAfter("?fingerprint=").substringBefore('&')
        val headers = if (etag != null) mapOf("if-none-match" to etag) else emptyMap()
        // The index streams to a temp file so it never sits in memory twice.
        val tmp = File.createTempFile("index-", ".jar", cacheDir)
        try {
            val response = http.getToFile("$repoBase/index-v1.jar", headers, MAX_INDEX_BYTES, tmp)
                ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
            when (response.code) {
                304 -> return ResolveOutcome.NotModified
                404 -> return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
                200 -> Unit
                else -> return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
            }
            val releases = when (
                val index = readVerifiedIndexFile(tmp, fingerprint) { parseIndex(it, repoBase, pkg) }
            ) {
                IndexJarResult.BadResponse -> return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
                IndexJarResult.BadSignature -> return ResolveOutcome.Failed(ResolveError.BAD_SIGNATURE)
                is IndexJarResult.Verified -> index.index ?: return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
            }
            if (releases.isEmpty()) return ResolveOutcome.Failed(ResolveError.NO_RELEASE)
            return ResolveOutcome.Releases(releases, response.headers["etag"])
        } finally {
            tmp.delete()
        }
    }

    private fun parseIndex(input: InputStream, repoBase: String, pkg: String): List<ResolvedRelease>? {
        val json = IndexJsonReader(input.bufferedReader(Charsets.UTF_8))
        var releases: List<ResolvedRelease>? = null
        json.fields { field ->
            if (field == "packages" && json.atObject()) {
                json.fields { name ->
                    if (name == pkg && json.atArray()) {
                        releases = readReleases(json, repoBase, pkg)
                    } else {
                        json.skipValue()
                    }
                }
            } else {
                json.skipValue()
            }
        }
        json.requireEnd()
        return releases
    }

    private fun readReleases(json: IndexJsonReader, repoBase: String, pkg: String): List<ResolvedRelease> {
        val releases = mutableListOf<ResolvedRelease>()
        json.elements {
            if (json.atObject()) {
                val release = readRelease(json, repoBase, pkg)
                if (release != null) {
                    val position = releases.indexOfFirst { it.versionCode!! < release.versionCode!! }
                    if (position >= 0) releases.add(position, release)
                    else if (releases.size < MAX_RELEASES) releases.add(release)
                    if (releases.size > MAX_RELEASES) releases.removeAt(MAX_RELEASES)
                }
            } else {
                json.skipValue()
            }
        }
        return releases
    }

    private fun readRelease(json: IndexJsonReader, repoBase: String, pkg: String): ResolvedRelease? {
        var versionName: String? = null
        var versionCode: Long? = null
        var apkName: String? = null
        var minSdk: Long? = null
        var abiSupported = true
        var hashType: String? = null
        var hash: String? = null
        var size: Long? = null
        var signer: String? = null
        json.fields { field ->
            when (field) {
                "versionName" -> versionName = json.string()
                "versionCode" -> versionCode = json.long(allowQuoted = true)
                "apkName" -> apkName = json.string()
                "minSdkVersion" -> minSdk = json.long()
                "nativecode" -> abiSupported = readNativeCode(json)
                "hashType" -> hashType = json.string()
                "hash" -> hash = json.string()
                "size" -> size = json.long()
                "signer" -> signer = json.string()
                else -> json.skipValue()
            }
        }
        val name = versionName?.takeIf { it.isNotBlank() } ?: return null
        val code = versionCode?.takeIf { it > 0 } ?: return null
        val apk = apkName?.takeIf { '/' !in it && ".." !in it && it.endsWith(".apk") } ?: return null
        if ((minSdk ?: 0L) > sdkInt || !abiSupported) return null
        if (hashType != "sha256") return null
        val sha256 = hash?.toSha256() ?: return null

        val asset = ResolvedAsset(
            name = apk,
            url = "$repoBase/$apk",
            size = size?.takeIf { it > 0 },
            sha256 = sha256,
            signers = setOfNotNull(signer?.toSha256()),
        )
        return ResolvedRelease(
            versionName = name,
            versionCode = code,
            assets = listOf(asset),
            page = repoBase,
            packageName = pkg,
        )
    }

    private fun readNativeCode(json: IndexJsonReader): Boolean {
        if (!json.atArray()) {
            json.skipValue()
            return true
        }
        var hasEntries = false
        var matches = false
        json.elements {
            hasEntries = true
            if (json.string() in supportedAbis) matches = true
        }
        return !hasEntries || matches
    }
}
