package io.github.devjardins.sidespeed.sources

internal const val MAX_JSON_DEPTH = 64

/** Bounds nesting before the JSON parser sees network data. JSON syntax is checked by the parser. */
internal fun jsonDepthOk(bytes: ByteArray, max: Int = MAX_JSON_DEPTH): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    var afterValue = false
    for (byte in bytes) {
        val char = byte.toInt().toChar()
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
        } else {
            when (char) {
                '"' -> {
                    if (afterValue) return false
                    inString = true
                    afterValue = true
                }
                '[', '{' -> {
                    if (++depth > max) return false
                    afterValue = false
                }
                ']', '}' -> {
                    if (--depth < 0) return false
                    afterValue = true
                }
                ',', ':' -> afterValue = false
                ' ', '\t', '\n', '\r' -> Unit
                // Reject lenient comments and single-quoted strings so both parsers
                // agree on which brackets are inside a string.
                '/', '#', '\'', '\\' -> return false
                else -> afterValue = true
            }
        }
    }
    return depth == 0 && !inString
}
