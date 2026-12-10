package io.github.devjardins.sidespeed.sources

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.jar.JarFile
import java.util.jar.JarInputStream
import java.util.zip.ZipInputStream

// f-droid.org's own index-v1.json was 79 MB on 2026-12-08; the parse streams it,
// so this bounds work, not memory.
internal const val MAX_INDEX_JSON_BYTES = 128L * 1024 * 1024
internal const val MAX_META_ENTRY_BYTES = 1L * 1024 * 1024

private const val MAX_ENTRIES = 64
private const val MAX_EXPANDED_BYTES = MAX_INDEX_JSON_BYTES + 8 * 1024 * 1024
private const val INDEX_NAME = "index-v1.json"
private const val META_PREFIX = "META-INF/"

/** SHA-256 of a certificate's DER encoding, lowercase hex. */
fun certSha256(cert: Certificate): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
    return buildString(digest.size * 2) {
        for (b in digest) {
            val v = b.toInt() and 0xFF
            append("0123456789abcdef"[v ushr 4])
            append("0123456789abcdef"[v and 0x0F])
        }
    }
}

/** Returns the verified index bytes, or null if the archive or its signature is refused. */
fun verifyIndexJar(bytes: ByteArray, fingerprint: String): ByteArray? =
    (readVerifiedIndex(bytes, fingerprint) { it.readBytes() } as? IndexJarResult.Verified)?.index

internal sealed interface IndexJarResult<out T> {
    data object BadResponse : IndexJarResult<Nothing>
    data object BadSignature : IndexJarResult<Nothing>
    data class Verified<T>(val index: T) : IndexJarResult<T>
}

/** Checks one pinned signer before passing the index stream to [read]. */
internal fun <T> readVerifiedIndex(
    bytes: ByteArray,
    fingerprint: String,
    read: (InputStream) -> T,
): IndexJarResult<T> {
    if (!indexJarWithinLimits(bytes)) return IndexJarResult.BadResponse
    if (!indexSignatureMatches(bytes, fingerprint)) return IndexJarResult.BadSignature

    // Replay the verified entry from the same archive without retaining its expanded bytes.
    return try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == INDEX_NAME) return IndexJarResult.Verified(read(zip))
            }
        }
        IndexJarResult.BadResponse
    } catch (_: Exception) {
        IndexJarResult.BadResponse
    }
}

private fun indexJarWithinLimits(bytes: ByteArray): Boolean {
    val buffer = ByteArray(8192)
    var total = 0L
    var entries = 0
    return try {
        // JarInputStream may read the manifest in its constructor, before exposing any entries.
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > MAX_ENTRIES) return false
                val limit = if (entry.name.startsWith(META_PREFIX, ignoreCase = true)) {
                    MAX_META_ENTRY_BYTES
                } else {
                    MAX_INDEX_JSON_BYTES
                }
                var expanded = 0L
                while (true) {
                    val count = zip.read(buffer)
                    if (count == -1) break
                    expanded += count
                    total += count
                    if (expanded > limit || total > MAX_EXPANDED_BYTES) return false
                }
            }
        }
        true
    } catch (_: Exception) {
        false
    }
}

/**
 * Checks one pinned signer before passing the index stream from [file] to
 * [read]. Same rules as the bytes form: at most 64 archive entries, 1 MiB
 * expanded per metadata entry, 128 MiB for the index itself, 136 MiB expanded
 * in total, and exactly one pinned signer on `index-v1.json`. Entries stream
 * from the file, so the index never sits in memory twice.
 */
internal fun <T> readVerifiedIndexFile(
    file: File,
    fingerprint: String,
    read: (InputStream) -> T,
): IndexJarResult<T> {
    // Limits walk the raw zip without verifying, so a tampered archive still
    // reaches the signature check below and reads as BAD_SIGNATURE, as before.
    try {
        java.util.zip.ZipFile(file).use { zip ->
            if (!indexZipWithinLimits(zip)) return IndexJarResult.BadResponse
        }
    } catch (_: Exception) {
        return IndexJarResult.BadResponse
    }
    val jar = try {
        JarFile(file, true)
    } catch (_: Exception) {
        return IndexJarResult.BadResponse
    }
    return try {
        jar.use {
            val indexEntry = indexFileSigner(it, fingerprint)
                ?: return IndexJarResult.BadSignature
            try {
                it.getInputStream(indexEntry).use { stream -> IndexJarResult.Verified(read(stream)) }
            } catch (_: Exception) {
                IndexJarResult.BadResponse
            }
        }
    } catch (_: Exception) {
        IndexJarResult.BadResponse
    }
}

private fun indexZipWithinLimits(zip: java.util.zip.ZipFile): Boolean {
    val buffer = ByteArray(8192)
    var total = 0L
    var entries = 0
    return try {
        val names = zip.entries()
        while (names.hasMoreElements()) {
            val entry = names.nextElement()
            if (++entries > MAX_ENTRIES) return false
            val limit = if (entry.name.startsWith(META_PREFIX, ignoreCase = true)) {
                MAX_META_ENTRY_BYTES
            } else {
                MAX_INDEX_JSON_BYTES
            }
            var expanded = 0L
            zip.getInputStream(entry).use { stream ->
                while (true) {
                    val count = stream.read(buffer)
                    if (count == -1) break
                    expanded += count
                    total += count
                    if (expanded > limit || total > MAX_EXPANDED_BYTES) return false
                }
            }
        }
        true
    } catch (_: Exception) {
        false
    }
}

private fun indexFileSigner(jar: JarFile, fingerprint: String): java.util.jar.JarEntry? {
    val buffer = ByteArray(8192)
    var verified = false
    var indexEntry: java.util.jar.JarEntry? = null
    return try {
        val names = jar.entries()
        while (names.hasMoreElements()) {
            val entry = names.nextElement()
            if (entry.name != INDEX_NAME && !entry.name.startsWith(META_PREFIX)) return null
            // Reading to the end triggers verification before codeSigners can be inspected.
            jar.getInputStream(entry).use { stream ->
                while (stream.read(buffer) != -1) {
                    // Drain the entry without retaining it.
                }
            }
            if (entry.name == INDEX_NAME) {
                if (verified) return null
                val signer = entry.codeSigners?.singleOrNull() ?: return null
                val cert = signer.signerCertPath.certificates.firstOrNull() ?: return null
                if (certSha256(cert) != fingerprint) return null
                verified = true
                indexEntry = entry
            }
        }
        if (verified) indexEntry else null
    } catch (_: Exception) {
        null
    }
}

private fun indexSignatureMatches(bytes: ByteArray, fingerprint: String): Boolean {
    val buffer = ByteArray(8192)
    var verified = false
    return try {
        JarInputStream(ByteArrayInputStream(bytes), true).use { jar ->
            while (true) {
                val entry = jar.nextJarEntry ?: break
                if (entry.name != INDEX_NAME && !entry.name.startsWith(META_PREFIX)) return false
                // Reading to the end triggers verification before codeSigners can be inspected.
                while (jar.read(buffer) != -1) {
                    // Drain the entry without retaining it.
                }
                if (entry.name == INDEX_NAME) {
                    if (verified) return false
                    val signer = entry.codeSigners?.singleOrNull() ?: return false
                    val cert = signer.signerCertPath.certificates.firstOrNull() ?: return false
                    if (certSha256(cert) != fingerprint) return false
                    verified = true
                }
            }
        }
        verified
    } catch (_: Exception) {
        false
    }
}
