package io.github.devjardins.sidespeed.status

/** ART compiler filter of a package; [filter] is null when the package or its filter was not found. */
data class CompilerStatus(val filter: String?)

enum class StatusBadge { SPEED_OK, SPEED_PROFILE, NEEDS_RECOMPILE, UNKNOWN }

object DexoptParser {
    // Each token is read whole, so "speed2" is an unfamiliar name rather than "speed".
    private val statusRegex = Regex("""status=([A-Za-z0-9_-]+)""")
    private val filterRegex = Regex("""compilation_filter=([A-Za-z0-9_-]+)""")

    /** Android 7's state for an oat file whose code ART uses. */
    private const val OAT_UP_TO_DATE = "kOatUpToDate"

    /** Android 7's state for an oat file ART will not use: the app runs without its compiled code. */
    private const val OAT_OUT_OF_DATE = "kOatOutOfDate"

    /** What Android 8 and later record for the same case, so both read the same way. */
    private const val STALE_FILTER = "run-from-apk"
    private const val SECONDARY_MARKER = "known secondary dex files"

    fun parse(dump: String, pkg: String): CompilerStatus = parse(dump.lines(), pkg)

    /** Same as [parse], on a dump already split into lines (to parse many packages from one dump). */
    fun parse(lines: List<String>, pkg: String): CompilerStatus {
        val block = firstBlock(lines, pkg) ?: return CompilerStatus(null)
        // A line we cannot read could be the worst ABI, so the honest answer is "unknown".
        val filters = block.filters ?: return CompilerStatus(null)
        // Lowest wins so a half-compiled app never shows "speed"; minBy keeps the first on ties.
        return CompilerStatus(filters.minByOrNull { rank(it) })
    }

    /**
     * Every primary-dex filter Android recorded for [pkg], one per ABI line, in dump order.
     * Null when the package has no block, or when any line in its block cannot be read
     * (an unreadable line could be the worst ABI). Secondary dex files are ignored.
     */
    fun filters(lines: List<String>, pkg: String): List<String>? = firstBlock(lines, pkg)?.filters

    /** True when [lines] hold a dexopt block for [pkg], readable or not. */
    fun hasBlock(lines: List<String>, pkg: String): Boolean = firstBlock(lines, pkg) != null

    /** The detailed [CompileState] of [pkg] in [dump]; [CompileState.UNKNOWN] when it can't be read. */
    fun state(dump: String, pkg: String): CompileState = state(dump.lines(), pkg)

    /** Same as [state], on a dump already split into lines. */
    fun state(lines: List<String>, pkg: String): CompileState = CompileState.classify(filters(lines, pkg))

    /** [filters] is null when a status line in the block could not be read. */
    private class Block(val filters: List<String>?)

    private fun firstBlock(lines: List<String>, pkg: String): Block? {
        val header = "[$pkg]"
        // `dumpsys package <pkg>` repeats "[pkg]" in several sections (key sets, dexopt state, compiler stats);
        // the first block that carries any status/filter text is the dexopt block.
        for (start in lines.indices) {
            if (lines[start].trim() != header) continue
            parseBlock(lines, start)?.let { return it }
        }
        return null
    }

    /** Null when the block at [start] mentions no status at all, so the caller can try the next header. */
    private fun parseBlock(lines: List<String>, start: Int): Block? {
        val indent = indentOf(lines[start])
        val filters = mutableListOf<String>()
        var mentioned = false
        var unresolved = false
        for (i in start + 1 until lines.size) {
            val line = lines[i]
            if (line.trimStart().startsWith("[") && indentOf(line) == indent) break
            if (line.contains(SECONDARY_MARKER)) break
            if (!line.contains("status=") && !line.contains("compilation_filter")) continue
            mentioned = true
            val filter = filterOf(line)
            if (filter == null) unresolved = true else filters += filter
        }
        if (!mentioned) return null
        return Block(if (unresolved) null else filters)
    }

    fun badge(status: CompilerStatus): StatusBadge = when (status.filter) {
        null -> StatusBadge.UNKNOWN
        "speed" -> StatusBadge.SPEED_OK
        "speed-profile" -> StatusBadge.SPEED_PROFILE
        else -> StatusBadge.NEEDS_RECOMPILE
    }

    private fun indentOf(line: String) = line.length - line.trimStart().length

    /**
     * First non-oat-state `status=` token (oat states start with 'k', e.g. kOatUpToDate), else the
     * Android 7 `compilation_filter=`. That filter only counts when its oat file is up to date: an
     * out-of-date file reads as [STALE_FILTER], and any other oat state can't be read (null).
     */
    private fun filterOf(line: String): String? {
        val statuses = statusRegex.findAll(line).map { it.groupValues[1] }.toList()
        statuses.firstOrNull { !it.startsWith("k") }?.let { return it }
        val filter = filterRegex.find(line)?.groupValues?.get(1) ?: return null
        return when (statuses.firstOrNull()) {
            null, OAT_UP_TO_DATE -> filter
            OAT_OUT_OF_DATE -> STALE_FILTER
            else -> null
        }
    }

    internal fun rank(filter: String): Int = when (filter) {
        "speed" -> 2
        "speed-profile" -> 1
        else -> 0
    }
}
