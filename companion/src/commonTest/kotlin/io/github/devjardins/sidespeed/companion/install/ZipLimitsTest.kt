package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.buildZipBytes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The end-record check that runs before [ZipFile] indexes a picked archive. */
class ZipLimitsTest {
    private fun tempFile(bytes: ByteArray): File =
        File.createTempFile("sidespeed-ziplimits-test-", ".zip").apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    private fun entries(count: Int): List<Pair<String, ByteArray>> = (0 until count).map { "e$it.bin" to ByteArray(0) }

    /** Offset of the last end of central directory record in [zip]. */
    private fun endPos(zip: ByteArray): Int {
        for (i in zip.size - 22 downTo 0) {
            if (zip[i] == 0x50.toByte() && zip[i + 1] == 0x4b.toByte() && zip[i + 2] == 5.toByte() && zip[i + 3] == 6.toByte()) {
                return i
            }
        }
        error("no end record")
    }

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun opens_an_archive_within_the_caps() {
        val file = tempFile(buildZipBytes(entries(3)))
        assertNull(ZipLimits.check(file))
        ZipLimits.open(file).use { assertEquals(3, it.size()) }
    }

    @Test
    fun refuses_more_entries_than_the_cap() {
        val file = tempFile(buildZipBytes(entries(5)))
        assertEquals(InstallError.TooManyEntries, ZipLimits.check(file, maxEntries = 4))
        val e = assertFailsWith<InstallException> { ZipLimits.open(file, maxEntries = 4) }
        assertEquals(InstallError.TooManyEntries, e.error)
    }

    @Test
    fun refuses_a_central_directory_over_the_cap_even_when_the_count_is_small() {
        // ZipFile reads the whole central directory and finds every entry in it whatever the end
        // record's count says, so the size is capped too.
        val zip = buildZipBytes(entries(50))
        val end = endPos(zip)
        zip[end + 8] = 1
        zip[end + 9] = 0
        zip[end + 10] = 1
        zip[end + 11] = 0
        val file = tempFile(zip)
        assertEquals(InstallError.TooManyEntries, ZipLimits.check(file, maxCentralDirectoryBytes = 1_024))
    }

    @Test
    fun refuses_a_zip64_record_with_too_many_entries() {
        val zip = buildZipBytes(entries(2))
        val end = endPos(zip)
        val endBuf = ByteBuffer.wrap(zip, end, 22).order(ByteOrder.LITTLE_ENDIAN)
        val cenSize = endBuf.getInt(end + 12).toLong()
        val cenOffset = endBuf.getInt(end + 16).toLong()
        val zip64End = le(56).apply {
            putInt(0x06064b50)
            putLong(44) // size of the rest of this record
            putShort(45)
            putShort(45)
            putInt(0)
            putInt(0)
            putLong(10_000_000) // entries on this disk
            putLong(10_000_000) // entries in all
            putLong(cenSize)
            putLong(cenOffset)
        }.array()
        val locator = le(20).apply {
            putInt(0x07064b50)
            putInt(0)
            putLong(end.toLong()) // the ZIP64 record starts where the old end record was
            putInt(1)
        }.array()
        val newEnd = le(22).apply {
            putInt(0x06054b50)
            putShort(0)
            putShort(0)
            putShort(0xFFFF.toShort())
            putShort(0xFFFF.toShort())
            putInt(cenSize.toInt())
            putInt(cenOffset.toInt())
            putShort(0)
        }.array()
        val out = ByteArrayOutputStream()
        out.write(zip, 0, end)
        out.write(zip64End)
        out.write(locator)
        out.write(newEnd)
        val file = tempFile(out.toByteArray())
        assertEquals(InstallError.TooManyEntries, ZipLimits.check(file))
    }

    @Test
    fun refuses_a_file_with_no_end_record() {
        val file = tempFile(ByteArray(4_096) { 0x41 })
        assertEquals(InstallError.CorruptArchive, ZipLimits.check(file))
    }

    @Test
    fun inspection_reports_a_refused_archive_as_too_many_entries() {
        val bytes = buildZipBytes(entries(5))
        val file = tempFile(bytes)
        val source = object : InstallSource {
            override val displayName = "many.apks"
            override val sizeBytes: Long = bytes.size.toLong()
            override fun openStream(): InputStream = file.inputStream()
            override fun asZipFile(): ZipFile = ZipLimits.open(file, maxEntries = 4)
            override fun close() = Unit
        }
        assertEquals(InstallError.TooManyEntries, ApkInspector.inspect(source).installErrorOrNull())
    }
}
