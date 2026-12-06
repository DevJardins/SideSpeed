package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.store.MiniJson
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Inspects a local or streamed APK or split bundle (`.apks`, `.xapk`, `.apkm`, `.zip`) without executing code
 * or writing ZIP entry paths to disk.
 */
object ApkInspector {
    const val MAX_INSTALL_BYTES = 2_147_483_648L
    const val MAX_BUNDLE_ENTRIES = 1_024
    const val MAX_BUNDLE_APKS = 512
    const val MAX_MANIFEST_BYTES = 4_194_304
    private const val MAX_METADATA_BYTES = 1_048_576
    private const val MANIFEST_ENTRY = "AndroidManifest.xml"
    private const val ARSC_ENTRY = "resources.arsc"
    private const val MAX_LABEL_CHARS = 100
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    /**
     * Bytes a bundle inspection may read in all: every inner APK in full (for its digest) plus
     * what scanning their entries decompresses. Shared across the bundle, so many small inner
     * APKs cannot each spend a full budget.
     */
    const val MAX_BUNDLE_SCAN_BYTES = 2 * MAX_INSTALL_BYTES

    /**
     * Entries one APK may contain before its manifest and resource table are both in hand.
     * Real apps stay far below this. A higher count is refused before the next entry is inflated.
     */
    const val MAX_APK_ENTRIES = 100_000

    /** Largest single buffered read (the resource table). Manifests and metadata are smaller. */
    private const val MAX_BUFFERED_READ_BYTES = 16 * 1024 * 1024
    private val VARIANT_SUFFIX_PATTERN = Regex("""_(\d+)$""")

    private class SizeLimitExceededException : IOException()

    private class EntryCountExceededException : IOException()

    /** Decompressed bytes left for one inspection; going past it fails as [InstallError.TooLarge]. */
    private class ScanBudget(private var remaining: Long) {
        fun spend(bytes: Long) {
            remaining -= bytes
            if (remaining < 0L) throw SizeLimitExceededException()
        }
    }

    fun inspect(source: InstallSource): Result<InspectedPackage> = inspect(source, scanBudgetBytes = null)

    /**
     * [scanBudgetBytes] overrides the decompression budget (tests use small ones): for a single
     * APK it caps scanned entry bytes (default [MAX_INSTALL_BYTES]), for a bundle everything
     * read from its inner APKs (default [MAX_BUNDLE_SCAN_BYTES]).
     * [maxZipEntries] and [maxEntryBytes] override the per-archive entry count and the
     * per-entry uncompressed cap (defaults [MAX_APK_ENTRIES] and [MAX_INSTALL_BYTES]).
     */
    internal fun inspect(
        source: InstallSource,
        scanBudgetBytes: Long? = null,
        maxZipEntries: Int = MAX_APK_ENTRIES,
        maxEntryBytes: Long = MAX_INSTALL_BYTES,
    ): Result<InspectedPackage> {
        val reportedSize = source.sizeBytes
        if (reportedSize != null) {
            if (reportedSize < 0L) return InstallError.CorruptArchive.asFailure()
            if (reportedSize > MAX_INSTALL_BYTES) return InstallError.TooLarge.asFailure()
        }

        val hasMagic = try {
            source.openStream().use { hasZipLocalHeaderMagic(it) }
        } catch (e: IOException) {
            return Result.failure(InstallException(InstallError.CorruptArchive, e))
        }
        if (!hasMagic) return InstallError.NotAnApk.asFailure()

        // The source refuses an archive over the entry caps before ZipFile indexes it (ZipLimits).
        val zipFile = try {
            source.asZipFile()
        } catch (e: InstallException) {
            return Result.failure(e)
        }
        return if (zipFile != null) {
            inspectZipFile(source, zipFile, reportedSize, scanBudgetBytes, maxZipEntries, maxEntryBytes)
        } else {
            inspectStreamedApk(source, reportedSize, scanBudgetBytes, maxZipEntries, maxEntryBytes)
        }
    }

    private fun inspectZipFile(
        source: InstallSource,
        zipFile: ZipFile,
        reportedSize: Long?,
        scanBudgetBytes: Long?,
        maxZipEntries: Int,
        maxEntryBytes: Long,
    ): Result<InspectedPackage> {
        val rootManifest = zipFile.getEntry(MANIFEST_ENTRY)
        if (rootManifest != null && !rootManifest.isDirectory) {
            return inspectStreamedApk(source, reportedSize, scanBudgetBytes, maxZipEntries, maxEntryBytes)
        }

        val rawApks = ArrayList<Pair<ZipEntry, String>>()
        var entryCount = 0
        var totalApkCount = 0
        var apkmInfoEntry: ZipEntry? = null
        var xapkManifestEntry: ZipEntry? = null

        try {
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                if (entryCount > MAX_BUNDLE_ENTRIES) return InstallError.TooManyEntries.asFailure()

                val normalized = normalizeZipPath(entry.name)
                if (!entry.isDirectory && isObbPath(normalized)) {
                    return InstallError.ObbNotSupported.asFailure()
                }
                if (!entry.isDirectory) {
                    when {
                        normalized.equals("info.json", ignoreCase = true) -> apkmInfoEntry = entry
                        normalized.equals("manifest.json", ignoreCase = true) -> xapkManifestEntry = entry
                        normalized.endsWith(".apk", ignoreCase = true) -> {
                            totalApkCount++
                            if (totalApkCount > MAX_BUNDLE_APKS) return InstallError.TooManyEntries.asFailure()
                            rawApks += entry to normalized
                        }
                    }
                }
            }
        } catch (e: IOException) {
            return Result.failure(InstallException(InstallError.CorruptArchive, e))
        }

        val hasSplitsDir = rawApks.any { it.second.startsWith("splits/", ignoreCase = true) }
        val apkEntries = if (hasSplitsDir) {
            rawApks.filterNot { it.second.startsWith("standalones/", ignoreCase = true) }
        } else {
            rawApks
        }
        if (apkEntries.isEmpty()) return InstallError.NotAnApk.asFailure()

        val budget = ScanBudget(scanBudgetBytes ?: MAX_BUNDLE_SCAN_BYTES)
        val inspectedEntries = ArrayList<ApkEntryMeta>(apkEntries.size)
        for ((entry, _) in apkEntries) {
            if (entry.size > MAX_INSTALL_BYTES) return InstallError.TooLarge.asFailure()
            val entryResult = inspectInnerApkEntry(zipFile, entry, budget, maxZipEntries, maxEntryBytes)
            val meta = entryResult.getOrElse { return Result.failure(it) }
            inspectedEntries += meta
        }

        val bases = inspectedEntries.filter { it.manifest.splitName == null }
        if (bases.isEmpty()) return InstallError.MissingBaseApk.asFailure()
        if (bases.size > 1) return inspectMultiVariant(zipFile, inspectedEntries, source.displayName)
        val base = bases.single()
        val splits = inspectedEntries.filter { it !== base }

        for (split in splits) {
            if (split.manifest.packageName != base.manifest.packageName ||
                split.manifest.versionCode != base.manifest.versionCode
            ) {
                return InstallError.MixedBundle.asFailure()
            }
        }

        val jsonHint = readJsonLabelHint(zipFile, apkmInfoEntry, "app_name")
            ?: readJsonLabelHint(zipFile, xapkManifestEntry, "name")
        val label = pickDisplayLabel(base.manifest, base.resourceLabel, jsonHint, source.displayName)

        return Result.success(
            InspectedPackage(
                packageName = base.manifest.packageName,
                displayLabel = label,
                versionCode = base.manifest.versionCode,
                versionName = base.manifest.versionName,
                isBundle = true,
                base = base,
                splits = splits,
            ),
        )
    }

    /**
     * Resolves a default-mode bundletool `.apks`, which holds one base plus splits per SDK
     * variant (`splits/base-master.apk`, `splits/base-master_2.apk`, ... plus `toc.pb`).
     * Returns one [InspectedPackage] carrying every variant; callers must pick exactly one with
     * [selectVariant] before selecting splits or installing. Refuses when no safe choice exists.
     */
    private fun inspectMultiVariant(
        zipFile: ZipFile,
        inspectedEntries: List<ApkEntryMeta>,
        displayName: String,
    ): Result<InspectedPackage> {
        val first = inspectedEntries.first()
        for (entry in inspectedEntries) {
            if (entry.manifest.packageName != first.manifest.packageName ||
                entry.manifest.versionCode != first.manifest.versionCode
            ) {
                return InstallError.MixedBundle.asFailure()
            }
        }
        val variants = groupByToc(zipFile, inspectedEntries)
            ?: groupByVariantSuffix(inspectedEntries)
            ?: return InstallError.MixedBundle.asFailure()
        val ordered = variants.sortedBy { it.minSdk }
        val representative = ordered.first()
        val label = pickDisplayLabel(
            representative.base.manifest,
            representative.base.resourceLabel,
            null,
            displayName,
        )
        return Result.success(
            InspectedPackage(
                packageName = first.manifest.packageName,
                displayLabel = label,
                versionCode = first.manifest.versionCode,
                // Split manifests carry no versionName; the base does.
                versionName = representative.base.manifest.versionName,
                isBundle = true,
                base = representative.base,
                splits = representative.splits,
                variants = ordered,
            ),
        )
    }

    /**
     * Picks the variant a TV can install: the highest SDK floor at or below [tvSdk].
     * Fails closed: a TV older than every floor reports [InstallError.OlderSdk], and a floor
     * shared by two variants reports [InstallError.MixedBundle] instead of guessing.
     */
    fun selectVariant(pkg: InspectedPackage, tvSdk: Int): Result<InspectedPackage> {
        val variants = pkg.variants ?: return Result.success(pkg)
        val eligible = variants.filter { it.minSdk <= tvSdk }
        if (eligible.isEmpty()) return InstallError.OlderSdk.asFailure()
        val bestFloor = eligible.maxOf { it.minSdk }
        val best = eligible.filter { it.minSdk == bestFloor }
        if (best.size != 1) return InstallError.MixedBundle.asFailure()
        val chosen = best.single()
        return Result.success(
            pkg.copy(base = chosen.base, splits = chosen.splits, variants = null),
        )
    }

    /** Groups archive entries by the variant path sets in `toc.pb`; null when it cannot. */
    private fun groupByToc(
        zipFile: ZipFile,
        inspectedEntries: List<ApkEntryMeta>,
    ): List<InspectedVariant>? {
        val tocEntry = zipFile.getEntry("toc.pb") ?: return null
        if (tocEntry.isDirectory || tocEntry.size < 0 || tocEntry.size > MAX_METADATA_BYTES) return null
        val tocBytes = try {
            zipFile.getInputStream(tocEntry).use { readBoundedBytes(it, MAX_METADATA_BYTES) }
        } catch (_: IOException) {
            null
        } ?: return null
        val toc = BundletoolToc.parse(tocBytes) ?: return null
        if (toc.isEmpty() || toc.none { it.minSdk != null }) return null
        val normalized = toc.map { variant ->
            variant.copy(paths = variant.paths.mapTo(LinkedHashSet()) { normalizeZipPath(it) })
        }
        val byVariant = LinkedHashMap<BundletoolToc.TocVariant, MutableList<ApkEntryMeta>>()
        for (entry in inspectedEntries) {
            val name = normalizeZipPath(entry.zipEntryName ?: return null)
            val match = normalized.filter { name in it.paths }
            if (match.size != 1) return null
            byVariant.getOrPut(match.single()) { ArrayList() } += entry
        }
        return byVariant.map { (variant, group) ->
            toVariant(variant.minSdk ?: 1, group) ?: return null
        }
    }

    /**
     * Fallback when `toc.pb` is missing or unreadable: groups entries by bundletool's `_N`
     * file suffix, taking each variant base manifest's `minSdkVersion` as the floor.
     * Null when a group has no single base, a floor is missing, or two floors collide.
     */
    private fun groupByVariantSuffix(inspectedEntries: List<ApkEntryMeta>): List<InspectedVariant>? {
        fun suffixOf(entry: ApkEntryMeta): String? {
            val name = normalizeZipPath(entry.zipEntryName ?: return null)
            val stem = name.substringBeforeLast('.', name)
            return VARIANT_SUFFIX_PATTERN.find(stem)?.groupValues?.get(1) ?: ""
        }
        // Only suffixes carried by a base count as variants, so "base-x86_64.apk" is not variant "64".
        val variantSuffixes = HashSet<String>()
        for (entry in inspectedEntries) {
            if (entry.manifest.splitName == null) variantSuffixes += suffixOf(entry) ?: return null
        }
        val groups = LinkedHashMap<String, MutableList<ApkEntryMeta>>()
        for (entry in inspectedEntries) {
            val raw = suffixOf(entry) ?: return null
            val suffix = if (raw in variantSuffixes) raw else ""
            groups.getOrPut(suffix) { ArrayList() } += entry
        }
        val seenFloors = HashSet<Int>()
        return groups.values.map { group ->
            val bases = group.filter { it.manifest.splitName == null }
            if (bases.size != 1) return null
            val floor = bases.single().manifest.minSdkVersion ?: return null
            if (!seenFloors.add(floor)) return null
            toVariant(floor, group) ?: return null
        }
    }

    private fun toVariant(minSdk: Int, group: List<ApkEntryMeta>): InspectedVariant? {
        val bases = group.filter { it.manifest.splitName == null }
        if (bases.size != 1) return null
        val base = bases.single()
        return InspectedVariant(minSdk = minSdk, base = base, splits = group.filter { it !== base })
    }

    /**
     * Reads one inner APK in full: its manifest and arsc for review, and its SHA-256 so the
     * transfer can prove it sends the same bytes. Everything read, and everything its entries
     * decompress to, is charged to the bundle's shared [budget].
     */
    private fun inspectInnerApkEntry(
        zipFile: ZipFile,
        entry: ZipEntry,
        budget: ScanBudget,
        maxZipEntries: Int,
        maxEntryBytes: Long,
    ): Result<ApkEntryMeta> {
        if (entry.size > MAX_INSTALL_BYTES) return InstallError.TooLarge.asFailure()
        return try {
            zipFile.getInputStream(entry).use { rawStream ->
                val digest = MessageDigest.getInstance("SHA-256")
                val bounded = CountingBoundedInputStream(DigestInputStream(rawStream, digest), MAX_INSTALL_BYTES, budget)
                val pushback = PushbackInputStream(bounded, 4)
                val magic = ByteArray(4)
                val magicRead = readFullyUpTo(pushback, magic, 4)
                if (magicRead < 4 || !isZipMagic(magic)) {
                    return InstallError.CorruptArchive.asFailure()
                }
                pushback.unread(magic, 0, magicRead)

                val blobs = readManifestAndArscFromZipStream(pushback, budget, maxZipEntries, maxEntryBytes)
                val manifestBytes = blobs.manifest
                    ?: return InstallError.CorruptArchive.asFailure()
                val manifest = AxmlManifestParser.parse(manifestBytes)
                    ?: return InstallError.CorruptArchive.asFailure()
                val resourceLabel = resolveResourceLabel(manifest.labelResId, blobs.arsc)
                // The inner ZIP reader stops early; read the rest so the digest covers every byte.
                drainBounded(bounded)
                val entrySize = bounded.bytesRead
                if (entry.size >= 0L && entrySize != entry.size) return InstallError.CorruptArchive.asFailure()
                Result.success(
                    ApkEntryMeta(
                        zipEntryName = entry.name,
                        sizeBytes = entrySize,
                        manifest = manifest,
                        resourceLabel = resourceLabel,
                        sha256 = digest.digest().toHexString(),
                    ),
                )
            }
        } catch (_: EntryCountExceededException) {
            InstallError.TooManyEntries.asFailure()
        } catch (_: SizeLimitExceededException) {
            InstallError.TooLarge.asFailure()
        } catch (e: ZipException) {
            Result.failure(InstallException(InstallError.CorruptArchive, e))
        } catch (e: IOException) {
            Result.failure(InstallException(InstallError.CorruptArchive, e))
        }
    }

    private fun inspectStreamedApk(
        source: InstallSource,
        reportedSize: Long?,
        scanBudgetBytes: Long?,
        maxZipEntries: Int,
        maxEntryBytes: Long,
    ): Result<InspectedPackage> {
        return try {
            source.openStream().use { rawStream ->
                val digest = MessageDigest.getInstance("SHA-256")
                val bounded = CountingBoundedInputStream(DigestInputStream(rawStream, digest), MAX_INSTALL_BYTES)
                val input = PushbackInputStream(bounded, 4)
                val magic = ByteArray(4)
                if (readFullyUpTo(input, magic, magic.size) != magic.size || !isZipMagic(magic)) {
                    return InstallError.NotAnApk.asFailure()
                }
                input.unread(magic)
                ZipInputStream(input).use { zis ->
                    var manifestBytes: ByteArray? = null
                    var arscBytes: ByteArray? = null
                    var arscDone = false
                    var sawObb = false
                    var sawApkEntry = false
                    val budget = ScanBudget(scanBudgetBytes ?: MAX_INSTALL_BYTES)
                    var entryCount = 0

                    // Entries arrive in order and resources.arsc may sit on either side of the
                    // manifest, so keep scanning until both are found. Only the manifest and the
                    // bounded arsc table are retained; everything else is drained and forgotten.
                    // Every entry is counted, and every inflated byte is capped per entry and in total.
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        entryCount++
                        if (entryCount > maxZipEntries) throw EntryCountExceededException()
                        if (entry.size > maxEntryBytes) throw SizeLimitExceededException()
                        val normalized = normalizeZipPath(entry.name)
                        if (!entry.isDirectory && isObbPath(normalized)) {
                            sawObb = true
                        }
                        if (!entry.isDirectory && normalized.endsWith(".apk", ignoreCase = true)) {
                            sawApkEntry = true
                        }
                        if (!entry.isDirectory && entry.name == MANIFEST_ENTRY && manifestBytes == null) {
                            if (entry.size > MAX_MANIFEST_BYTES) throw SizeLimitExceededException()
                            manifestBytes = readBoundedBytes(zis, MAX_MANIFEST_BYTES)
                                ?: throw SizeLimitExceededException()
                            budget.spend(manifestBytes.size.toLong())
                        } else if (!entry.isDirectory && entry.name == ARSC_ENTRY && !arscDone) {
                            arscDone = true
                            arscBytes = readArscOrSkip(zis, entry.size, budget, maxEntryBytes)
                        } else {
                            // Directory entries are drained too: ZipInputStream would otherwise
                            // inflate any data they carry, unbudgeted, on the next nextEntry.
                            drainEntryWithinBudget(zis, budget, maxEntryBytes)
                        }
                        if (manifestBytes != null && arscDone) break
                    }

                    if (manifestBytes == null) {
                        return when {
                            sawObb -> InstallError.ObbNotSupported.asFailure()
                            sawApkEntry -> InstallError.CorruptArchive.asFailure()
                            else -> InstallError.NotAnApk.asFailure()
                        }
                    }

                    val manifest = AxmlManifestParser.parse(manifestBytes)
                        ?: return InstallError.CorruptArchive.asFailure()
                    // The ZIP parser does not consume the whole file (e.g. signing block and directory).
                    // Bytes already buffered by it have been hashed. Read the rest from the raw stream.
                    drainBounded(bounded)
                    val apkSize = bounded.bytesRead
                    if (reportedSize != null && apkSize != reportedSize) return InstallError.CorruptArchive.asFailure()
                    val resourceLabel = resolveResourceLabel(manifest.labelResId, arscBytes)
                    val base = ApkEntryMeta(
                        zipEntryName = null,
                        sizeBytes = apkSize,
                        manifest = manifest,
                        resourceLabel = resourceLabel,
                    )
                    Result.success(
                        InspectedPackage(
                            packageName = manifest.packageName,
                            displayLabel = pickDisplayLabel(manifest, resourceLabel, null, source.displayName),
                            versionCode = manifest.versionCode,
                            versionName = manifest.versionName,
                            isBundle = false,
                            base = base,
                            splits = emptyList(),
                            singleApkSha256 = digest.digest().toHexString(),
                        ),
                    )
                }
            }
        } catch (_: EntryCountExceededException) {
            InstallError.TooManyEntries.asFailure()
        } catch (_: SizeLimitExceededException) {
            InstallError.TooLarge.asFailure()
        } catch (e: ZipException) {
            Result.failure(InstallException(InstallError.CorruptArchive, e))
        } catch (e: IOException) {
            Result.failure(InstallException(InstallError.CorruptArchive, e))
        }
    }

    private data class InnerApkBlobs(val manifest: ByteArray?, val arsc: ByteArray?)

    /**
     * Scans one inner APK for its manifest and `resources.arsc` in a single pass; either entry
     * may come first, so both are collected without retaining anything else. The manifest is
     * null when missing (the caller reports [InstallError.CorruptArchive]); a missing or
     * oversized arsc table is null and only loses the resource-label lookup. Throws
     * [SizeLimitExceededException] if over cap.
     */
    private fun readManifestAndArscFromZipStream(
        stream: InputStream,
        budget: ScanBudget,
        maxZipEntries: Int,
        maxEntryBytes: Long,
    ): InnerApkBlobs {
        val zis = ZipInputStream(stream)
        var manifest: ByteArray? = null
        var arsc: ByteArray? = null
        var arscDone = false
        var entryCount = 0
        while (true) {
            val entry = zis.nextEntry ?: break
            entryCount++
            if (entryCount > maxZipEntries) throw EntryCountExceededException()
            if (entry.size > maxEntryBytes) throw SizeLimitExceededException()
            if (!entry.isDirectory && entry.name == MANIFEST_ENTRY && manifest == null) {
                if (entry.size > MAX_MANIFEST_BYTES) throw SizeLimitExceededException()
                manifest = readBoundedBytes(zis, MAX_MANIFEST_BYTES) ?: throw SizeLimitExceededException()
                budget.spend(manifest.size.toLong())
            } else if (!entry.isDirectory && entry.name == ARSC_ENTRY && !arscDone) {
                arscDone = true
                arsc = readArscOrSkip(zis, entry.size, budget, maxEntryBytes)
            } else {
                // Directory entries included: their data would otherwise be inflated unbudgeted.
                drainEntryWithinBudget(zis, budget, maxEntryBytes)
            }
            if (manifest != null && arscDone) break
        }
        return InnerApkBlobs(manifest, arsc)
    }

    /**
     * Reads the current [ZipInputStream] entry as an arsc table when it fits the cap; a larger
     * table is drained and skipped (the label falls back) without failing the inspection.
     * The uncompressed bytes consumed are charged to [budget] like any other entry.
     */
    private fun readArscOrSkip(
        stream: InputStream,
        entrySize: Long,
        budget: ScanBudget,
        maxEntryBytes: Long,
    ): ByteArray? {
        if (entrySize > maxEntryBytes) throw SizeLimitExceededException()
        if (entrySize > ArscLabelResolver.MAX_ARSC_BYTES) {
            budget.spend(entrySize)
            drainEntryWithinBudget(stream, budget, maxEntryBytes, alreadySpent = entrySize)
            return null
        }
        val bytes = readBoundedBytes(stream, ArscLabelResolver.MAX_ARSC_BYTES)
        if (bytes != null) {
            budget.spend(bytes.size.toLong())
            return bytes
        }
        budget.spend(ArscLabelResolver.MAX_ARSC_BYTES.toLong())
        drainEntryWithinBudget(stream, budget, maxEntryBytes)
        return null
    }

    private fun resolveResourceLabel(labelResId: Int?, arscBytes: ByteArray?): String? {
        if (labelResId == null || arscBytes == null) return null
        return ArscLabelResolver.resolve(arscBytes, labelResId)
    }

    /**
     * Reads the current entry to its end, charging [budget] for each byte. [alreadySpent] bytes
     * were charged up front (from the declared size) and are not charged twice.
     */
    private fun drainEntryWithinBudget(
        stream: InputStream,
        budget: ScanBudget,
        maxEntryBytes: Long,
        alreadySpent: Long = 0L,
    ) {
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        var entryRead = 0L
        var prepaid = alreadySpent
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) return
            entryRead += n.toLong()
            if (entryRead > maxEntryBytes) throw SizeLimitExceededException()
            val fromPrepaid = minOf(prepaid, n.toLong())
            prepaid -= fromPrepaid
            budget.spend(n.toLong() - fromPrepaid)
        }
    }

    private fun readJsonLabelHint(zipFile: ZipFile, entry: ZipEntry?, key: String): String? {
        if (entry == null || entry.size > MAX_METADATA_BYTES) return null
        val bytes = try {
            zipFile.getInputStream(entry).use { readBoundedBytes(it, MAX_METADATA_BYTES) }
        } catch (_: IOException) {
            null
        } ?: return null
        val parsed = try {
            MiniJson.parse(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
        val raw = (parsed as? Map<*, *>)?.get(key) as? String ?: return null
        return sanitizeLabel(raw)
    }

    private fun pickDisplayLabel(
        manifest: ApkManifestInfo,
        resourceLabel: String?,
        jsonHint: String?,
        displayName: String,
    ): String {
        manifest.literalLabel?.let(::sanitizeLabel)?.let { return it.take(MAX_LABEL_CHARS) }
        resourceLabel?.let(::sanitizeLabel)?.let { return it.take(MAX_LABEL_CHARS) }
        jsonHint?.let(::sanitizeLabel)?.let { return it.take(MAX_LABEL_CHARS) }
        val fileName = displayName.substringAfterLast('/').substringAfterLast('\\').trim()
        val stem = if ('.' in fileName) fileName.substringBeforeLast('.').trim() else fileName
        return sanitizeLabel(stem)?.take(MAX_LABEL_CHARS) ?: manifest.packageName
    }

    private fun sanitizeLabel(raw: String): String? =
        raw.replace(Regex("[\\u0000-\\u001F\\u007F]+"), " ").trim().takeIf { it.isNotEmpty() }

    private fun drainBounded(stream: InputStream) {
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        while (stream.read(buf) != -1) {
            // Bounded stream enforces MAX_INSTALL_BYTES.
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        if (maxBytes < 0 || maxBytes > MAX_BUFFERED_READ_BYTES) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(minOf(STREAM_BUFFER_BYTES, maxBytes + 1))
        var total = 0
        while (true) {
            val toRead = minOf(buf.size, maxBytes - total + 1)
            val n = stream.read(buf, 0, toRead)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun hasZipLocalHeaderMagic(stream: InputStream): Boolean {
        val magic = ByteArray(4)
        return readFullyUpTo(stream, magic, 4) == 4 && isZipMagic(magic)
    }

    private fun readFullyUpTo(stream: InputStream, dst: ByteArray, count: Int): Int {
        var read = 0
        while (read < count) {
            val n = stream.read(dst, read, count - read)
            if (n <= 0) break
            read += n
        }
        return read
    }

    private fun isZipMagic(magic: ByteArray): Boolean =
        magic[0] == 0x50.toByte() &&
            magic[1] == 0x4B.toByte() &&
            magic[2] == 0x03.toByte() &&
            magic[3] == 0x04.toByte()

    private fun normalizeZipPath(raw: String): String =
        raw.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
            .joinToString("/")

    private fun isObbPath(normalized: String): Boolean =
        normalized.startsWith("android/obb/", ignoreCase = true) ||
            normalized.contains("/android/obb/", ignoreCase = true)

    private class CountingBoundedInputStream(
        input: InputStream,
        private val maxBytes: Long,
        private val budget: ScanBudget? = null,
    ) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b != -1) advance(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) advance(n.toLong())
            return n
        }

        private fun advance(delta: Long) {
            bytesRead += delta
            if (bytesRead > maxBytes) throw SizeLimitExceededException()
            budget?.spend(delta)
        }
    }
}
