package io.github.devjardins.sidespeed.sources

object AssetGlob {
    const val MAX_LENGTH = 64

    /** True when [pattern] is 1..64 chars of [A-Za-z0-9._*?-]. */
    fun isValid(pattern: String): Boolean {
        if (pattern.isEmpty() || pattern.length > MAX_LENGTH) return false
        return pattern.all {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' ||
                it == '.' || it == '_' || it == '*' || it == '?' || it == '-'
        }
    }

    /** Case-insensitive match of the whole [name]; `*` = any run (also empty), `?` = one char. Linear time (two-pointer with backtrack to last star, no regex). Invalid pattern → false. */
    fun matches(pattern: String, name: String): Boolean {
        if (!isValid(pattern)) return false
        val p = pattern.lowercase()
        val s = name.lowercase()
        var pi = 0
        var si = 0
        var star = -1
        var match = 0
        while (si < s.length) {
            if (pi < p.length && (p[pi] == '?' || p[pi] == s[si])) {
                pi++
                si++
            } else if (pi < p.length && p[pi] == '*') {
                star = pi
                match = si
                pi++
            } else if (star >= 0) {
                pi = star + 1
                match++
                si = match
            } else {
                return false
            }
        }
        while (pi < p.length && p[pi] == '*') pi++
        return pi == p.length
    }
}
