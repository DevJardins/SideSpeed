package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.tv.isProviderMissing
import io.github.devjardins.sidespeed.remote.RemoteWire

/**
 * Parses `content query` output for a remote topic (checkup, health, jobs) into one
 * column-to-value map per `Row:` line. Returns null when there is no usable row (blank output,
 * "No result found.", a malformed line, or a row whose version is not [RemoteWire.WIRE_VERSION]),
 * so the caller keeps its previous state instead of flashing. A missing provider (an old
 * SideSpeed) is null too, so the page can show its update line instead of an error.
 */
fun parseRemoteRows(output: String): List<Map<String, String>>? {
    if (isProviderMissing(output)) return null
    val rows = mutableListOf<Map<String, String>>()
    for (line in output.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (!trimmed.startsWith("Row:")) return null
        // "Row: 0 v=1, ...": drop the row index, keep the pairs.
        val body = trimmed.substringAfter("Row:", "").trim().substringAfter(" ", "").ifEmpty { return null }
        val values = LinkedHashMap<String, String>()
        for (pair in body.split(", ")) {
            val cut = pair.indexOf('=')
            if (cut < 0) return null
            values[pair.substring(0, cut)] = pair.substring(cut + 1)
        }
        if (values[RemoteWire.COL_V] != RemoteWire.WIRE_VERSION) return null
        rows += values
    }
    return rows.ifEmpty { null }
}
