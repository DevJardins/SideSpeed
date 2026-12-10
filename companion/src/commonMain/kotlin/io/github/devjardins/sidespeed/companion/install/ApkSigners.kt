package io.github.devjardins.sidespeed.companion.install

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

private const val ID_V2 = 0x7109871aL
private const val ID_V3 = 0xf05368c0L
private const val EOCD_SIG = 0x06054b50L
private const val EOCD_SIZE = 22
private const val MAX_COMMENT = 0xFFFF
private const val FOOTER_SIZE = 24
private val FOOTER_MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)

/** Largest signing block parsed: F-Droid and store APKs stay far below. */
private const val MAX_BLOCK_BYTES = 16L * 1024 * 1024

/**
 * SHA-256 (lowercase hex) of each signer certificate in the APK Signing Block, or null when
 * the APK has no usable block or it can't be parsed. Reads only; Android verifies the
 * signatures at install. The block read is the one the TV's release checks: Android 8
 * ([tvSdk] 28) and later prefer the v3 block when one exists, while older releases ignore
 * v3 and install under v2 — so below 28 only the v2 signers are read, and without a v2
 * block the result is null even when a v3 block exists. Every length is bounds-checked
 * against the block; any inconsistency reads as null.
 */
fun apkSignerSha256(file: File, tvSdk: Int): Set<String>? {
    return try {
        RandomAccessFile(file, "r").use { parseSigningBlock(it, tvSdk) }
    } catch (_: Exception) {
        null
    }
}

private fun parseSigningBlock(raf: RandomAccessFile, tvSdk: Int): Set<String>? {
    val length = raf.length()
    if (length < EOCD_SIZE + FOOTER_SIZE) return null
    val tailLength = minOf(length, (MAX_COMMENT + EOCD_SIZE).toLong()).toInt()
    val tail = ByteArray(tailLength)
    raf.seek(length - tailLength)
    raf.readFully(tail)
    val eocd = findEocd(tail) ?: return null
    val centralDirOffset = u32(tail, eocd + 16)
    if (centralDirOffset > length) return null
    val footerAt = centralDirOffset - FOOTER_SIZE
    if (footerAt < 0) return null
    raf.seek(footerAt)
    val footer = ByteArray(FOOTER_SIZE)
    raf.readFully(footer)
    val blockSize = u64(footer, 0)
    if (blockSize < FOOTER_SIZE || blockSize > MAX_BLOCK_BYTES) return null
    if (!footer.sliceArray(8 until FOOTER_SIZE).contentEquals(FOOTER_MAGIC)) return null
    val blockAt = centralDirOffset - blockSize - 8
    if (blockAt < 0) return null
    raf.seek(blockAt)
    val repeat = ByteArray(8)
    raf.readFully(repeat)
    if (u64(repeat, 0) != blockSize) return null
    val pairsLength = (blockSize - FOOTER_SIZE).toInt()
    val pairs = ByteArray(pairsLength)
    raf.readFully(pairs)
    return parsePairs(pairs)?.let { signersOf(it, tvSdk) }
}

private fun findEocd(tail: ByteArray): Int? {
    var i = tail.size - EOCD_SIZE
    while (i >= 0) {
        if (u32(tail, i) == EOCD_SIG) {
            val commentLength = u16(tail, i + 20)
            if (i + EOCD_SIZE + commentLength == tail.size) return i
        }
        i--
    }
    return null
}

private fun parsePairs(pairs: ByteArray): Map<Long, ByteArray>? {
    val found = LinkedHashMap<Long, ByteArray>()
    var pos = 0
    while (pos < pairs.size) {
        if (pos + 8 > pairs.size) return null
        val pairLength = u64(pairs, pos)
        if (pairLength < 4 || pos + 8 + pairLength > pairs.size) return null
        val id = u32(pairs, pos + 8)
        found[id] = pairs.sliceArray(pos + 12 until pos + 8 + pairLength.toInt())
        pos += 8 + pairLength.toInt()
    }
    return found
}

/**
 * The signers the TV checks: the v3 block on releases that read it, else the v2 block.
 * Null when the needed block is missing or neither parses.
 */
private fun signersOf(pairs: Map<Long, ByteArray>, tvSdk: Int): Set<String>? {
    val block: ByteArray = if (tvSdk >= 28) {
        pairs[ID_V3] ?: pairs[ID_V2] ?: return null
    } else {
        pairs[ID_V2] ?: return null
    }
    // The scheme block is a length-prefixed sequence of length-prefixed signers.
    if (block.size < 4) return null
    val sequenceLength = u32(block, 0)
    if (sequenceLength < 4 || 4 + sequenceLength > block.size) return null
    val value = block.sliceArray(4 until 4 + sequenceLength.toInt())
    val signers = LinkedHashSet<String>()
    var pos = 0
    while (pos < value.size) {
        if (pos + 4 > value.size) return null
        val signerLength = u32(value, pos).toInt()
        if (signerLength < 4 || pos + 4 + signerLength > value.size) return null
        val signer = value.sliceArray(pos + 4 until pos + 4 + signerLength)
        firstCertificateOf(signer)?.let { signers += it } ?: return null
        pos += 4 + signerLength
    }
    return signers.ifEmpty { null }
}

/**
 * The first certificate of one signer, taken from its signed data (digests, then
 * certificates, both length-prefixed). Null when the signer is malformed or cert-less.
 */
private fun firstCertificateOf(signer: ByteArray): String? {
    if (signer.size < 4) return null
    val signedDataLength = u32(signer, 0).toInt()
    if (signedDataLength < 8 || 4 + signedDataLength > signer.size) return null
    val signedData = signer.sliceArray(4 until 4 + signedDataLength)
    if (signedData.size < 8) return null
    val digestsLength = u32(signedData, 0).toInt()
    if (digestsLength < 0 || 4 + digestsLength + 4 > signedData.size) return null
    val certsAt = 4 + digestsLength
    val certsLength = u32(signedData, certsAt).toInt()
    if (certsLength <= 0 || certsAt + 4 + certsLength > signedData.size) return null
    val certs = signedData.sliceArray(certsAt + 4 until certsAt + 4 + certsLength)
    if (certs.size < 4) return null
    val certLength = u32(certs, 0).toInt()
    if (certLength <= 0 || 4 + certLength > certs.size) return null
    val cert = certs.sliceArray(4 until 4 + certLength)
    return MessageDigest.getInstance("SHA-256").digest(cert).toHexString()
}

private fun u16(bytes: ByteArray, at: Int): Int =
    ByteBuffer.wrap(bytes, at, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF

private fun u32(bytes: ByteArray, at: Int): Long =
    ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

private fun u64(bytes: ByteArray, at: Int): Long =
    ByteBuffer.wrap(bytes, at, 8).order(ByteOrder.LITTLE_ENDIAN).long
