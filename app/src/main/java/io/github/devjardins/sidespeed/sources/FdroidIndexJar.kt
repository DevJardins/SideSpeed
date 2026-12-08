package io.github.devjardins.sidespeed.sources

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.jar.JarInputStream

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
                    indexBytes = jar.readBytes()
                    val signers = entry.codeSigners
                    if (signers == null || signers.size != 1) return null
                    val certs = signers[0].signerCertPath.certificates
                    if (certs.isEmpty()) return null
                    if (certSha256(certs[0]) != fingerprint) return null
                } else if (!entry.name.startsWith("META-INF/")) {
                    return null
                } else {
                    jar.readBytes()
                }
            }
        }
        if (indexCount != 1) return null
        return indexBytes
    } catch (_: Exception) {
        return null
    }
}
