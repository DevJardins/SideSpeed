package io.github.devjardins.sidespeed.sources

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.jar.JarInputStream

/** Most uncompressed bytes read from `index-v1.json`: a hostile repo can't zip-bomb the TV. */
internal const val MAX_INDEX_JSON_BYTES = 64L * 1024 * 1024

/** Most uncompressed bytes read from any one `META-INF/` entry. */
internal const val MAX_META_ENTRY_BYTES = 1L * 1024 * 1024

/** Reads [input] to its end, or returns null once it passes [maxBytes]. */
private fun readCapped(input: InputStream, maxBytes: Long): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) return out.toByteArray()
        total += n
        if (total > maxBytes) return null
        out.write(buf, 0, n)
    }
}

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

/**
 * Returns the `index-v1.json` bytes from a signed F-Droid `index-v1.jar`
 * when exactly one signer vouches for them and that signer's certificate
 * SHA-256 matches [fingerprint] (64 lowercase hex). Null otherwise:
 * unsigned, tampered, wrong signer, extra entries, or unreadable bytes.
 */
fun verifyIndexJar(bytes: ByteArray, fingerprint: String): ByteArray? {
    try {
        var indexBytes: ByteArray? = null
        var indexCount = 0
        JarInputStream(ByteArrayInputStream(bytes), true).use { jar ->
            while (true) {
                val entry = jar.nextJarEntry ?: break
                if (entry.name == "index-v1.json") {
                    indexCount++
                    if (indexCount > 1) return null
                    // Reading the entry fully is what triggers signature verification.
                    indexBytes = readCapped(jar, MAX_INDEX_JSON_BYTES) ?: return null
                    val signers = entry.codeSigners
                    if (signers == null || signers.size != 1) return null
                    val certs = signers[0].signerCertPath.certificates
                    if (certs.isEmpty()) return null
                    if (certSha256(certs[0]) != fingerprint) return null
                } else if (!entry.name.startsWith("META-INF/")) {
                    return null
                } else {
                    readCapped(jar, MAX_META_ENTRY_BYTES) ?: return null
                }
            }
        }
        if (indexCount != 1) return null
        return indexBytes
    } catch (_: Exception) {
        return null
    }
}
