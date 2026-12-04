package io.github.devjardins.sidespeed.helper

/**
 * Shared Android activity class name validation (Java binary name), e.g. `com.foo.Main` or
 * `com.foo.Main$Launcher` for a nested launcher activity.
 *
 * Grammar: dot-separated segments of `[A-Za-z_][A-Za-z0-9_]*`, where each segment may hold
 * `$`-separated parts (`Outer$Inner`), at least one dot, no leading/trailing `.` or `$`, no
 * `..`, no `$$`, max 255 chars. Matching is exact (no trimming): surrounding whitespace is
 * rejected.
 *
 * Digits-only `$` parts (`Outer$1`, anonymous classes) are rejected: they are never launchable
 * activities. `$` is safe here because the helper passes the class token as a fixed argv element
 * (never a shell), and this is the only token in any helper command that may contain it.
 */
object ActivityClassNames {
    const val MAX_LENGTH = 255
    private const val IDENT = "[A-Za-z_][A-Za-z0-9_]*"
    private val PATTERN = Regex("^" + IDENT + "([$]" + IDENT + ")*(\\." + IDENT + "([$]" + IDENT + ")*)+$")

    fun isValid(raw: String): Boolean = raw.length in 1..MAX_LENGTH && PATTERN.matches(raw)
}
