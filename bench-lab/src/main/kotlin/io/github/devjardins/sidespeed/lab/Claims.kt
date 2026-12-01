package io.github.devjardins.sidespeed.lab

import java.io.File
import java.security.MessageDigest

/** Pre-written claims the lab can link a run to. Runs without one are reported as exploratory. */
object Claims {

    /** Reads `<claimsDir>/<id>.md`; throws if it is missing, so a claim can never be invented after the run. */
    fun load(claimsDir: File, id: String): String {
        val file = File(claimsDir, "$id.md")
        if (!file.isFile) throw IllegalArgumentException("No claim $id; write it before the run")
        return file.readText()
    }

    /** Lowercase hex SHA-256 of [text]. */
    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
