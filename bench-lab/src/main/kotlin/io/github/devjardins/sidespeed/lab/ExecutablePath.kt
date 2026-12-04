package io.github.devjardins.sidespeed.lab

import java.io.File

/**
 * Resolves a command to an absolute executable before [ProcessBuilder] runs it.
 * A relative command is looked up on PATH by the operating system, so a changed PATH
 * could run a different file. Relative PATH entries are skipped. [configured], when
 * set, must already be absolute.
 */
fun resolveExecutable(
    name: String,
    configured: String? = null,
    pathEnv: String? = System.getenv("PATH"),
    pathExtEnv: String? = System.getenv("PATHEXT"),
): File {
    val requested = configured?.takeIf { it.isNotBlank() } ?: name
    if (requested.isBlank()) throw IllegalStateException("No executable name was given.")
    val direct = File(requested)
    if (direct.isAbsolute) {
        if (direct.isFile && direct.canExecute()) return direct.absoluteFile
        throw IllegalStateException(
            "Executable not found at ${direct.path}. Install it, or pass an absolute path that exists.",
        )
    }
    if (configured != null) {
        throw IllegalStateException(
            "Executable path '$requested' is not absolute. Pass an absolute path, or a name to look up on PATH.",
        )
    }
    val dirs = pathEnv.orEmpty().split(File.pathSeparator).filter { it.isNotEmpty() }
    for (dir in dirs) {
        val directory = File(dir)
        if (!directory.isAbsolute) continue
        for (ext in pathExtensions(pathExtEnv)) {
            val file = File(directory, requested + ext)
            if (file.isFile && file.canExecute()) return file.absoluteFile
        }
    }
    throw IllegalStateException("'$requested' was not found on PATH. Install it, or pass an absolute path.")
}

private fun pathExtensions(pathExtEnv: String?): List<String> {
    if (File.separatorChar != '\\') return listOf("")
    val fromEnv = pathExtEnv?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    val extras = if (fromEnv.isEmpty()) listOf(".exe", ".cmd", ".bat", ".com") else fromEnv
    return listOf("") + extras
}
