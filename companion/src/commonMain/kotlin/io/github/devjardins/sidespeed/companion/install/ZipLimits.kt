package io.github.devjardins.sidespeed.companion.install

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * Opens a picked file as a [ZipFile] only after its end records show a central directory within
 * the caps. [ZipFile] reads and indexes the whole central directory when it is built, before any
 * of [ApkInspector]'s entry counts run, so an archive with millions of tiny entries must be
 * refused here first.
 *
 * Only the end records are read: the end of central directory record (every candidate a ZIP
 * reader could take as it) and, when one is present, the ZIP64 record it points to.
 */
object ZipLimits {
    /** The most entries any archive may list. A single APK may list this many ([ApkInspector.MAX_APK_ENTRIES]). */
    const val MAX_ENTRIES: Long = ApkInspector.MAX_APK_ENTRIES.toLong()

    /** The largest central directory any archive may have. Real APKs with the most entries stay well below. */
    const val MAX_CENTRAL_DIRECTORY_BYTES: Long = 32L * 1024 * 1024

    private const val END_HEADER = 22
    private const val END_MAX_COMMENT = 0xFFFF
    private const val END_SIG = 0x06054b50L
    private const val CEN_SIG = 0x02014b50L
    private const val LOC_SIG = 0x04034b50L
    private const val ZIP64_LOCATOR_SIG = 0x07064b50L
    private const val ZIP64_LOCATOR_SIZE = 20
    private const val ZIP64_END_SIG = 0x06064b50L
    private const val ZIP64_END_SIZE = 56

    /**
     * Opens [file] as a [ZipFile] after [check] passes.
     *
     * @throws InstallException with [InstallError.TooManyEntries] when the archive is over a cap,
     *   or [InstallError.CorruptArchive] when it has no end record.
     * @throws IOException when the file cannot be read.
     */
    fun open(
        file: File,
        maxEntries: Long = MAX_ENTRIES,
        maxCentralDirectoryBytes: Long = MAX_CENTRAL_DIRECTORY_BYTES,
    ): ZipFile {
        check(file, maxEntries, maxCentralDirectoryBytes)?.let { throw InstallException(it) }
        return ZipFile(file)
    }

    /** Null when [file]'s central directory is within the caps; otherwise why it is refused. */
    fun check(
        file: File,
        maxEntries: Long = MAX_ENTRIES,
        maxCentralDirectoryBytes: Long = MAX_CENTRAL_DIRECTORY_BYTES,
    ): InstallError? = RandomAccessFile(file, "r").use { check(it, maxEntries, maxCentralDirectoryBytes) }

    private fun check(raf: RandomAccessFile, maxEntries: Long, maxBytes: Long): InstallError? {
        val length = raf.length()
        if (length < END_HEADER) return InstallError.CorruptArchive
        val tailLength = minOf(length, (END_HEADER + END_MAX_COMMENT).toLong()).toInt()
        val tailStart = length - tailLength
        val tail = ByteArray(tailLength)
        raf.seek(tailStart)
        raf.readFully(tail)

        var found = false
        // Every record a reader could accept as the end is checked, not only the one nearest the
        // end, so a reader that picks another one still sees the same caps.
        for (i in tailLength - END_HEADER downTo 0) {
            if (u32(tail, i) != END_SIG) continue
            val endPos = tailStart + i
            val total = u16(tail, i + 10).toLong()
            val size = u32(tail, i + 12)
            val offset = u32(tail, i + 16)
            val commentLength = u16(tail, i + 20)
            if (endPos + END_HEADER + commentLength != length) {
                // A reader takes a record whose comment does not reach the end of the file only when
                // the central directory and the first local header sit where it says.
                val cenPos = endPos - size
                val locPos = cenPos - offset
                if (cenPos < 0 || locPos < 0 || sigAt(raf, cenPos) != CEN_SIG || sigAt(raf, locPos) != LOC_SIG) continue
            }
            found = true
            if (total > maxEntries || size > maxBytes) return InstallError.TooManyEntries
            val zip64 = readZip64(raf, endPos)
            if (zip64 != null) {
                val (total64, size64) = zip64
                if (total64 !in 0..maxEntries || size64 !in 0..maxBytes) return InstallError.TooManyEntries
            }
        }
        return if (found) null else InstallError.CorruptArchive
    }

    /** The ZIP64 entry count and central directory size, when a ZIP64 record sits before [endPos]. */
    private fun readZip64(raf: RandomAccessFile, endPos: Long): Pair<Long, Long>? {
        if (endPos < ZIP64_LOCATOR_SIZE) return null
        val locator = readAt(raf, endPos - ZIP64_LOCATOR_SIZE, ZIP64_LOCATOR_SIZE) ?: return null
        if (u32(locator, 0) != ZIP64_LOCATOR_SIG) return null
        val end64Pos = u64(locator, 8)
        if (end64Pos < 0 || end64Pos > endPos - ZIP64_LOCATOR_SIZE) return null
        val end64 = readAt(raf, end64Pos, ZIP64_END_SIZE) ?: return null
        if (u32(end64, 0) != ZIP64_END_SIG) return null
        return u64(end64, 32) to u64(end64, 40)
    }

    private fun sigAt(raf: RandomAccessFile, pos: Long): Long? = readAt(raf, pos, 4)?.let { u32(it, 0) }

    private fun readAt(raf: RandomAccessFile, pos: Long, size: Int): ByteArray? {
        if (pos < 0 || pos + size > raf.length()) return null
        val buf = ByteArray(size)
        raf.seek(pos)
        raf.readFully(buf)
        return buf
    }

    private fun u16(b: ByteArray, off: Int): Int = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Long =
        (u16(b, off).toLong() or (u16(b, off + 2).toLong() shl 16)) and 0xFFFF_FFFFL

    /** A little-endian u64; a value past [Long.MAX_VALUE] reads as negative, which every caller refuses. */
    private fun u64(b: ByteArray, off: Int): Long = u32(b, off) or (u32(b, off + 4) shl 32)
}
