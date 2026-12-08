package io.github.devjardins.sidespeed.sources

import org.json.JSONObject

private const val MAX_INDEX_BYTES = 48L * 1024 * 1024

/**
 * Resolves FDROID_REPO sources: fetches the repo's signed `index-v1.jar`,
 * checks its signature against the fingerprint the person gave, and maps
 * the matching package's entries to releases, newest first.
 */
class FdroidRepoResolver(
    private val http: SourceHttp,
    private val supportedAbis: List<String>,
    private val sdkInt: Int,
) : SourceResolver {
    override val kind = SourceKind.FDROID_REPO

    override suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome {
        val parsed = parseUrl(source.url, source.packageName)
            ?: return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val headers = if (etag != null) mapOf("if-none-match" to etag) else emptyMap()
        val response = http.get("${parsed.repoBase}/index-v1.jar", headers, MAX_INDEX_BYTES)
            ?: return ResolveOutcome.Failed(ResolveError.NETWORK)
        when (response.code) {
            304 -> return ResolveOutcome.NotModified
            404 -> return ResolveOutcome.Failed(ResolveError.NOT_FOUND)
        }
        if (response.code != 200) return ResolveOutcome.Failed(ResolveError.BAD_RESPONSE)
        val index = verifyIndexJar(response.body, parsed.fingerprint)
            ?: return ResolveOutcome.Failed(ResolveError.BAD_SIGNATURE)
        val releases = parseIndex(index, parsed)
        if (releases.isEmpty()) return ResolveOutcome.Failed(ResolveError.NO_RELEASE)
        return ResolveOutcome.Releases(releases, response.headers["etag"])
    }

    private data class Parsed(val repoBase: String, val fingerprint: String, val pkg: String)

    private fun parseUrl(url: String, packageName: String?): Parsed? {
        if (!url.startsWith("https://")) return null
        val queryAt = url.indexOf('?')
        if (queryAt < 0) return null
        val repoBase = url.substring(0, queryAt)
        val host = repoBase.removePrefix("https://").substringBefore('/')
        if (host.isEmpty()) return null
        var fingerprint: String? = null
        var pkg: String? = null
        for (param in url.substring(queryAt + 1).split('&')) {
            val eq = param.indexOf('=')
            if (eq < 0) continue
            when (param.substring(0, eq)) {
                "fingerprint" -> fingerprint = param.substring(eq + 1)
                "pkg" -> pkg = param.substring(eq + 1)
            }
        }
        if (fingerprint == null || !isFingerprint(fingerprint)) return null
        if (pkg.isNullOrEmpty()) return null
        if (packageName != null && pkg != packageName) return null
        return Parsed(repoBase, fingerprint, pkg)
    }

    private fun isFingerprint(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun isHex64(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private fun parseIndex(index: ByteArray, parsed: Parsed): List<ResolvedRelease> {
        val entries = try {
            JSONObject(String(index, Charsets.UTF_8))
                .optJSONObject("packages")
                ?.optJSONArray(parsed.pkg)
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val out = mutableListOf<ResolvedRelease>()
        for (i in 0 until entries.length()) {
            mapEntry(entries.optJSONObject(i), parsed)?.let { out += it }
        }
        return out.sortedByDescending { it.versionCode }.take(10)
    }

    private fun mapEntry(obj: JSONObject?, parsed: Parsed): ResolvedRelease? {
        if (obj == null) return null
        val versionName = obj.opt("versionName") as? String
        if (versionName.isNullOrBlank()) return null
        val versionCode = when (val raw = obj.opt("versionCode")) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull()
            else -> null
        }?.takeIf { it > 0 } ?: return null
        val apkName = obj.opt("apkName") as? String
        if (apkName.isNullOrEmpty() || "/" in apkName || ".." in apkName || !apkName.endsWith(".apk")) {
            return null
        }
        val minSdk = (obj.opt("minSdkVersion") as? Number)?.toInt()
        if (minSdk != null && minSdk > sdkInt) return null
        val nativecode = obj.optJSONArray("nativecode")
        if (nativecode != null && nativecode.length() > 0) {
            val entryAbis = (0 until nativecode.length()).mapNotNull { nativecode.opt(it) as? String }
            if (entryAbis.none { it in supportedAbis }) return null
        }
        val sha256 = if ((obj.opt("hashType") as? String) == "sha256") {
            (obj.opt("hash") as? String)?.takeIf { isHex64(it) }?.lowercase()
        } else {
            null
        }
        val size = (obj.opt("size") as? Number)?.toLong()?.takeIf { it > 0 }
        val signer = (obj.opt("signer") as? String)?.takeIf { isHex64(it) }?.lowercase()
        val asset = ResolvedAsset(
            name = apkName,
            url = "${parsed.repoBase}/$apkName",
            size = size,
            sha256 = sha256,
            signers = if (signer != null) setOf(signer) else emptySet(),
        )
        return ResolvedRelease(
            versionName = versionName,
            versionCode = versionCode,
            prerelease = false,
            assets = listOf(asset),
            page = parsed.repoBase,
            packageName = parsed.pkg,
        )
    }
}
