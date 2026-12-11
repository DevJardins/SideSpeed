package io.github.devjardins.sidespeed.status

/**
 * How much of an app's main code Android has compiled ahead of time, read from Android's own
 * compilation records (`dumpsys package dexopt`), never from a command's exit code.
 *
 * Finer than [StatusBadge], which stays as it is for Auto-optimize and the remote API.
 */
enum class CompileState {
    /** Compiled in full (`speed`, `everything`). */
    FULL,

    /** Compiled from a usage profile (`speed-profile`, `space-profile`, `everything-profile`). */
    PROFILE_GUIDED,

    /** Checked by Android but not compiled ahead of time (`verify`, `quicken`, Android 7 `verify-profile`). */
    VERIFIED_ONLY,

    /** Parts of the app's code at different levels (per ABI, or base and split APKs). */
    MIXED,

    /** Android runs it without compiled code (`run-from-apk`, `run-from-vdex-fallback`, an Android 7 out-of-date file). */
    NOT_COMPILED,

    /** Android 7-era records: interpreted, not compiled (`interpret-only`, `verify-none`, `verify-at-runtime`, `extract`). */
    INTERPRETED,

    /**
     * The records could not be read, or name a filter this list doesn't know.
     * This does not prove the app is unoptimized.
     */
    UNKNOWN,
    ;

    companion object {
        private val FULL_FILTERS = setOf("speed", "everything")
        private val PROFILE_FILTERS = setOf("speed-profile", "space-profile", "everything-profile")
        private val VERIFIED_FILTERS = setOf("verify", "quicken", "verify-profile")
        private val NOT_COMPILED_FILTERS = setOf("run-from-apk", "run-from-apk-fallback", "run-from-vdex-fallback")
        private val INTERPRETED_FILTERS = setOf("interpret-only", "verify-none", "verify-at-runtime", "extract", "assume-verified")

        /** One filter name to its state; an unfamiliar name is [UNKNOWN]. */
        fun of(filter: String): CompileState = when (filter) {
            in FULL_FILTERS -> FULL
            in PROFILE_FILTERS -> PROFILE_GUIDED
            in VERIFIED_FILTERS -> VERIFIED_ONLY
            in NOT_COMPILED_FILTERS -> NOT_COMPILED
            in INTERPRETED_FILTERS -> INTERPRETED
            else -> UNKNOWN
        }

        /**
         * The state for every primary-dex filter of one app (one per ABI). Null or empty is
         * [UNKNOWN]; any unfamiliar filter makes the whole answer [UNKNOWN]; different known
         * states across lines (ABIs or split APKs) are [MIXED].
         */
        fun classify(filters: List<String>?): CompileState {
            if (filters.isNullOrEmpty()) return UNKNOWN
            val states = filters.map(::of).toSet()
            if (UNKNOWN in states) return UNKNOWN
            return states.singleOrNull() ?: MIXED
        }
    }
}
