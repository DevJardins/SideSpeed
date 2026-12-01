package io.github.devjardins.sidespeed.lab

import java.io.File

/**
 * The pending-restore file: the app's original compile filter, written before the first
 * compile of a run so `bench-lab restore` can recover after a crash or a dropped connection.
 * One tab-separated `nickname pkg filter` line per record in a single `pending.tsv`.
 */
class RestoreStore(private val dir: File) {

    /** Creates the default store under the home directory (`~/.sidespeed-lab/pending`). */
    constructor() : this(File(System.getProperty("user.home"), ".sidespeed-lab/pending"))

    private fun file(): File = File(dir, "pending.tsv")

    @Synchronized
    fun save(nickname: String, pkg: String, filter: String) {
        dir.mkdirs()
        val rows = read().filterNot { it.first == nickname && it.second == pkg } + Triple(nickname, pkg, filter)
        write(rows)
    }

    @Synchronized
    fun pending(): List<Triple<String, String, String>> = read()

    @Synchronized
    fun clear(nickname: String, pkg: String) {
        val rows = read().filterNot { it.first == nickname && it.second == pkg }
        if (rows.isEmpty()) {
            file().delete()
        } else {
            dir.mkdirs()
            write(rows)
        }
    }

    private fun read(): List<Triple<String, String, String>> {
        val f = file()
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 3) Triple(parts[0], parts[1], parts[2]) else null
        }
    }

    private fun write(rows: List<Triple<String, String, String>>) {
        file().writeText(rows.joinToString("") { "${it.first}\t${it.second}\t${it.third}\n" })
    }
}

/**
 * One run per device at a time. Creating a second [DeviceLock] for a held nickname
 * throws `IllegalStateException` naming the lock file, which a killed run leaves behind.
 */
class DeviceLock(dir: File, nickname: String) : AutoCloseable {
    private val lockFile: File

    init {
        dir.mkdirs()
        val safe = nickname.replace(Regex("[^A-Za-z0-9._-]"), "_")
        lockFile = File(dir, "$safe.lock")
        if (!lockFile.createNewFile()) {
            throw IllegalStateException(
                "$nickname is busy with another run (delete ${lockFile.path} if no run is going).",
            )
        }
    }

    override fun close() {
        lockFile.delete()
    }
}
