package io.github.devjardins.sidespeed.companion.install

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * An [InstallSource] backed by a downloaded temp file the caller owns. Single APKs read
 * as streams; archives open through [ZipLimits] so a bundle over the caps is refused before
 * [ZipFile] indexes it. Closing deletes the file.
 */
internal class TempFileInstallSource(
    override val displayName: String,
    val file: File,
) : InstallSource {
    private var zip: ZipFile? = null

    override val sizeBytes: Long? get() = file.length().takeIf { file.exists() }

    override fun openStream(): InputStream = file.inputStream()

    override fun asZipFile(): ZipFile? {
        zip?.let { return it }
        return try {
            ZipLimits.open(file).also { zip = it }
        } catch (e: InstallException) {
            throw e
        } catch (e: IOException) {
            null
        }
    }

    override fun close() {
        runCatching { zip?.close() }
        zip = null
        runCatching { file.delete() }
    }
}
