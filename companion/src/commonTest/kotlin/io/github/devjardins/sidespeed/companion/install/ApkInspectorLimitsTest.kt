package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.AxmlSpec
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.ByteArrayInstallSource
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.TempZipInstallSource
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.buildAxml
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.buildZipBytes
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Decompression budgets and per-entry digests that bound what a crafted file can make inspection do. */
class ApkInspectorLimitsTest {
    private val oneMiB = 1 shl 20

    /** An APK whose first entry is named like a directory but carries [padBytes] of compressed data. */
    private fun apkWithDataInDirectoryEntry(padBytes: Int, spec: AxmlSpec = AxmlSpec()): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("pad/"))
            zos.write(ByteArray(padBytes))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(buildAxml(spec))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun paddedApk(padBytes: Int, spec: AxmlSpec): ByteArray = buildZipBytes(
        listOf(
            "res/raw/pad.bin" to ByteArray(padBytes),
            "AndroidManifest.xml" to buildAxml(spec),
        ),
    )

    @Test
    fun directory_entry_data_counts_against_the_single_apk_scan_budget() {
        val apk = apkWithDataInDirectoryEntry(padBytes = 2 * oneMiB)
        ByteArrayInstallSource("dir-bomb.apk", apk).use { source ->
            val result = ApkInspector.inspect(source, scanBudgetBytes = oneMiB.toLong())
            assertEquals(InstallError.TooLarge, result.installErrorOrNull())
        }
    }

    @Test
    fun directory_entry_data_counts_against_the_inner_apk_scan_budget() {
        val inner = apkWithDataInDirectoryEntry(padBytes = 2 * oneMiB)
        val bundle = buildZipBytes(listOf("base.apk" to inner))
        TempZipInstallSource.fromBytes("dir-bomb.apks", bundle).use { source ->
            val result = ApkInspector.inspect(source, scanBudgetBytes = oneMiB.toLong())
            assertEquals(InstallError.TooLarge, result.installErrorOrNull())
        }
    }

    @Test
    fun bundle_scan_budget_is_shared_across_inner_apks() {
        val spec = AxmlSpec(packageName = "com.example.many")
        val bundle = buildZipBytes(
            listOf(
                "base.apk" to paddedApk(oneMiB, spec),
                "split_a.apk" to paddedApk(oneMiB, spec.copy(splitName = "config.a")),
                "split_b.apk" to paddedApk(oneMiB, spec.copy(splitName = "config.b")),
            ),
        )
        TempZipInstallSource.fromBytes("many.apks", bundle).use { source ->
            // Each inner APK fits 2 MiB on its own; together they do not.
            val refused = ApkInspector.inspect(source, scanBudgetBytes = 2L * oneMiB)
            assertEquals(InstallError.TooLarge, refused.installErrorOrNull())

            val accepted = ApkInspector.inspect(source, scanBudgetBytes = 16L * oneMiB).getOrThrow()
            assertEquals("com.example.many", accepted.packageName)
            assertEquals(2, accepted.splits.size)
        }
    }

    @Test
    fun bundle_inspection_records_the_sha256_of_every_inner_apk() {
        val spec = AxmlSpec(packageName = "com.example.hashed")
        val base = paddedApk(4_096, spec)
        val split = paddedApk(8_192, spec.copy(splitName = "config.fr"))
        val bundle = buildZipBytes(listOf("base.apk" to base, "split_fr.apk" to split))
        TempZipInstallSource.fromBytes("hashed.apks", bundle).use { source ->
            val pkg = ApkInspector.inspect(source).getOrThrow()
            fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            assertEquals(sha(base), pkg.base.sha256)
            assertEquals(base.size.toLong(), pkg.base.sizeBytes)
            assertEquals(sha(split), pkg.splits.single().sha256)
            assertTrue(pkg.splits.single().sizeBytes == split.size.toLong())
        }
    }
}
