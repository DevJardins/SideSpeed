package io.github.devjardins.sidespeed.companion.install

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ApkSignersTest {
    private fun u32(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun u64(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    private fun framed(payload: ByteArray): ByteArray = u32(payload.size) + payload

    private fun shaOf(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    /**
     * One length-prefixed signer as the v2/v3 formats lay it out: framed signed data (an empty
     * digest sequence and [certs]), then framed signatures and a framed public key.
     */
    private fun signer(vararg certs: ByteArray): ByteArray {
        val digestsField = framed(ByteArray(0))
        val certsField = framed(certs.fold(ByteArray(0)) { acc, cert -> acc + framed(cert) })
        val signedData = digestsField + certsField
        return framed(framed(signedData) + framed(ByteArray(0)) + framed(byteArrayOf(1, 2, 3)))
    }

    /**
     * One length-prefixed v3/v3.1 signer: framed signed data, then the min/max SDK range as two
     * uint32, then framed signatures and a framed public key.
     */
    private fun rangedSigner(cert: ByteArray, minSdk: Int, maxSdk: Int): ByteArray {
        val digestsField = framed(ByteArray(0))
        val signedData = framed(digestsField + framed(framed(cert)))
        return framed(signedData + u32(minSdk) + u32(maxSdk) + framed(ByteArray(0)) + framed(byteArrayOf(1, 2, 3)))
    }

    /** A scheme block value: a length-prefixed sequence of signers. */
    private fun signers(vararg each: ByteArray): ByteArray = framed(each.fold(ByteArray(0)) { acc, s -> acc + s })

    private fun block(vararg pairs: Pair<Long, ByteArray>): ByteArray {
        val body = pairs.fold(ByteArray(0)) { acc, (id, value) ->
            val idBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(id.toInt()).array()
            acc + u64((idBytes.size + value.size).toLong()) + idBytes + value
        }
        val size = u64((body.size + 24).toLong())
        return size + body + size + "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
    }

    private fun fakeApk(signingBlock: ByteArray): File {
        val centralDir = ByteArray(16)
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x06054b50)
            .putShort(0)
            .putShort(0)
            .putShort(0)
            .putShort(0)
            .putInt(centralDir.size)
            .putInt(signingBlock.size)
            .putShort(0)
            .array()
        val file = Files.createTempFile("sidespeed-signers-test-", ".apk").toFile()
        file.writeBytes(signingBlock + centralDir + eocd)
        return file
    }

    @Test fun v2SingleSignerReadsFirstCert() {
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val file = fakeApk(block(0x7109871aL to signers(signer(cert))))
        try {
            assertEquals(setOf(shaOf(cert)), apkSignerSha256(file, 27))
        } finally {
            file.delete()
        }
    }

    @Test fun duplicateV2PairsAreRefused() {
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val v2 = 0x7109871aL to signers(signer(cert))
        val file = fakeApk(block(v2, v2))
        try {
            assertNull(apkSignerSha256(file, 27))
        } finally {
            file.delete()
        }
    }

    @Test fun v3PreferredOnSdk28() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val file = fakeApk(block(0x7109871aL to signers(signer(v2cert)), 0xf05368c0L to signers(rangedSigner(v3cert, 21, 10_000))))
        try {
            assertEquals(setOf(shaOf(v3cert)), apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun v31UsedOnSdk33WhenInRange() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val v31cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x04)
        val file = fakeApk(
            block(
                0x7109871aL to signers(signer(v2cert)),
                0xf05368c0L to signers(rangedSigner(v3cert, 28, 32)),
                0x1b93ad61L to signers(rangedSigner(v31cert, 33, 10_000)),
            ),
        )
        try {
            assertEquals(setOf(shaOf(v31cert)), apkSignerSha256(file, 33))
        } finally {
            file.delete()
        }
    }

    @Test fun v3UsedOnSdk32EvenWhenV31Exists() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val v31cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x04)
        val file = fakeApk(
            block(
                0x7109871aL to signers(signer(v2cert)),
                0xf05368c0L to signers(rangedSigner(v3cert, 28, 32)),
                0x1b93ad61L to signers(rangedSigner(v31cert, 33, 10_000)),
            ),
        )
        try {
            assertEquals(setOf(shaOf(v3cert)), apkSignerSha256(file, 32))
        } finally {
            file.delete()
        }
    }

    @Test fun v3SignerOutOfRangeFallsBackToV2() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val file = fakeApk(
            block(
                0x7109871aL to signers(signer(v2cert)),
                0xf05368c0L to signers(rangedSigner(v3cert, 28, 30)),
            ),
        )
        try {
            assertEquals(setOf(shaOf(v2cert)), apkSignerSha256(file, 34))
        } finally {
            file.delete()
        }
    }

    @Test fun v3PicksTheSignerWhoseRangeCoversTheSdk() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val oldCert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val rotatedCert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x04)
        val v3 = signers(rangedSigner(oldCert, 28, 30), rangedSigner(rotatedCert, 31, 10_000))
        val file = fakeApk(block(0x7109871aL to signers(signer(v2cert)), 0xf05368c0L to v3))
        try {
            assertEquals(setOf(shaOf(rotatedCert)), apkSignerSha256(file, 33))
        } finally {
            file.delete()
        }
    }

    @Test fun malformedRangeIsNull() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        // Signed data followed by only the range minimum: the maximum is missing.
        val bad = framed(framed(framed(ByteArray(0)) + framed(framed(cert))) + u32(28))
        val file = fakeApk(
            block(
                0x7109871aL to signers(signer(v2cert)),
                0xf05368c0L to signers(bad),
            ),
        )
        try {
            assertNull(apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun v2UsedBelowSdk28EvenWhenV3Differs() {
        val v2cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val file = fakeApk(block(0x7109871aL to signers(signer(v2cert)), 0xf05368c0L to signers(signer(v3cert))))
        try {
            assertEquals(setOf(shaOf(v2cert)), apkSignerSha256(file, 27))
        } finally {
            file.delete()
        }
    }

    @Test fun noV2BelowSdk28IsNull() {
        val v3cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x03)
        val file = fakeApk(block(0xf05368c0L to signers(signer(v3cert))))
        try {
            assertNull(apkSignerSha256(file, 27))
        } finally {
            file.delete()
        }
    }

    @Test fun multipleSignersCollectFirstCertEach() {
        val first = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x0A)
        val second = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x0B)
        val extra = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x0C)
        val two = signers(signer(first, extra), signer(second))
        val file = fakeApk(block(0x7109871aL to two))
        try {
            assertEquals(setOf(shaOf(first), shaOf(second)), apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun truncatedLengthsReadAsNull() {
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val good = signer(cert)
        // Corrupt the signer length so it runs past the sequence.
        val bad = framed(u32(10_000_000) + good.drop(4))
        val file = fakeApk(block(0x7109871aL to bad))
        try {
            assertNull(apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun missingSequenceLengthReadsAsNull() {
        // A signer laid out without the outer sequence length is not a valid block.
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val file = fakeApk(block(0x7109871aL to framed(u32(10_000_000))))
        try {
            assertNull(apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun noBlockReadsAsNull() {
        val zip = InstallTestFixtures.buildZipBytes(
            listOf("AndroidManifest.xml" to byteArrayOf(1, 2, 3, 4)),
        )
        val file = Files.createTempFile("sidespeed-signers-test-", ".apk").toFile()
        try {
            file.writeBytes(zip)
            assertNull(apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }

    @Test fun badMagicReadsAsNull() {
        val cert = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val good = fakeApk(block(0x7109871aL to signers(signer(cert))))
        try {
            val bytes = good.readBytes()
            // Flip a byte in the footer's magic (16 bytes before the central directory).
            bytes[bytes.size - 54 + 3] = 'X'.code.toByte()
            good.writeBytes(bytes)
            assertNull(apkSignerSha256(good, 28))
        } finally {
            good.delete()
        }
    }

    @Test fun oversizedBlockReadsAsNull() {
        val file = Files.createTempFile("sidespeed-signers-test-", ".apk").toFile()
        try {
            val size = u64(17L * 1024 * 1024)
            val centralDir = ByteArray(16)
            val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x06054b50)
                .putShort(0).putShort(0).putShort(0).putShort(0)
                .putInt(centralDir.size)
                .putInt(124)
                .putShort(0)
                .array()
            file.writeBytes(ByteArray(100) + size + "APK Sig Block 42".toByteArray(Charsets.US_ASCII) + centralDir + eocd)
            assertNull(apkSignerSha256(file, 28))
        } finally {
            file.delete()
        }
    }
}
