package io.github.devjardins.sidespeed.remote

/**
 * The wire contract between the TV app's status provider and the Companion for remote control
 * (Companion parity). Both sides use these tokens; neither builds them by hand.
 *
 * Reads: `content query --uri content://<authority>/<topic>`. Every row of a topic has the
 * same columns ([checkupColumns], [healthColumns], [jobsColumns]); the first two are
 * [COL_V] (always [WIRE_VERSION]) and [COL_KIND] ([KIND_HEAD] or [KIND_ITEM]). Columns a row
 * kind does not use are empty.
 *
 * Actions: `content call --uri content://<authority>/now --method <m> [--arg <a>]`, answered
 * with the existing Bundle (`ok`, `error`, `queued`, `req_seq`) plus [KEY_JOB] for started jobs.
 *
 * No TV-localized text crosses the wire: findings, outcomes and reasons are tokens. Free text
 * (app labels, device names) goes through [encodeText].
 */
object RemoteWire {
    /** Remote-control level the TV reports in the status row's [COL_API] column; missing reads as 0. */
    const val API_LEVEL = 1
    const val COL_API = "api"

    const val WIRE_VERSION = "1"
    const val COL_V = "v"
    const val COL_KIND = "kind"
    const val KIND_HEAD = "head"
    const val KIND_ITEM = "item"

    // Paths. `now` is the existing status row and call endpoint.
    const val PATH_NOW = "now"
    const val TOPIC_CHECKUP = "checkup"
    const val TOPIC_HEALTH = "health"
    const val TOPIC_JOBS = "jobs"
    val TOPICS: Set<String> = setOf(TOPIC_CHECKUP, TOPIC_HEALTH, TOPIC_JOBS)

    // Methods (phase 1).
    const val METHOD_CHECKUP_REFRESH = "checkup_refresh"
    const val METHOD_CHECKUP_FIX = "checkup_fix"
    const val METHOD_CHECKUP_FIX_ALL = "checkup_fix_all"
    val METHODS: Set<String> = setOf(METHOD_CHECKUP_REFRESH, METHOD_CHECKUP_FIX, METHOD_CHECKUP_FIX_ALL)

    const val KEY_JOB = "job"

    // Call errors.
    const val ERR_UNKNOWN_METHOD = "unknown_method"
    const val ERR_INVALID_ARG = "invalid_arg"
    const val ERR_NOT_READY = "not_ready"
    const val ERR_BUSY = "busy"
    const val ERR_NOT_SHOWING = "not_showing"

    // checkup columns.
    const val COL_STATE = "state"
    const val COL_CHECKED_MS = "checked_ms"
    const val COL_INCOMPLETE = "incomplete"
    const val COL_ID = "id"
    const val COL_SEVERITY = "severity"
    const val COL_FIX = "fix"
    const val COL_SAFE_FOR_ALL = "safe_for_all"
    const val COL_FREE_BYTES = "free_bytes"
    const val COL_TOTAL_BYTES = "total_bytes"
    const val COL_COUNT = "count"
    const val COL_LABELS = "labels"
    const val COL_MORE = "more"
    val checkupColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_STATE, COL_CHECKED_MS, COL_INCOMPLETE,
        COL_ID, COL_SEVERITY, COL_FIX, COL_SAFE_FOR_ALL,
        COL_FREE_BYTES, COL_TOTAL_BYTES, COL_COUNT, COL_LABELS, COL_MORE,
    )

    /** Head [COL_STATE] values for `checkup`. `loading` = no check-up yet; read again shortly. */
    const val STATE_LOADING = "loading"
    const val STATE_ALL_GOOD = "all_good"
    const val STATE_FINDINGS = "findings"

    /** Finding ids, severities and fixes: the TV enum names, lowercased. */
    val FINDING_IDS: Set<String> =
        setOf("storage_low", "optimize_lost", "optimize_failed", "restore_pending", "restart_recovery", "updates")
    val SEVERITIES: Set<String> = setOf("needs_action", "recommended", "info")
    const val FIX_CLEAN_UP = "clean_up"
    const val FIX_OPTIMIZE_NOW = "optimize_now"
    const val FIX_RETRY_FAILED = "retry_failed"
    const val FIX_RESTORE_APP = "restore_app"
    const val FIX_OPEN_REBOOT_RECOVERY = "open_reboot_recovery"
    const val FIX_OPEN_MY_APPS = "open_my_apps"
    /** Fixes `checkup_fix` accepts; the two `open_*` fixes only navigate on the TV and are refused. */
    val RUNNABLE_FIXES: Set<String> = setOf(FIX_CLEAN_UP, FIX_OPTIMIZE_NOW, FIX_RETRY_FAILED, FIX_RESTORE_APP)
    val ALL_FIXES: Set<String> = RUNNABLE_FIXES + setOf(FIX_OPEN_REBOOT_RECOVERY, FIX_OPEN_MY_APPS)

    /** At most this many labels travel per finding; the rest are counted in [COL_MORE]. */
    const val MAX_LABELS = 3

    // health columns (head only).
    const val COL_AVAIL_MEM = "avail_mem"
    const val COL_TOTAL_MEM = "total_mem"
    const val COL_NAME = "name"
    const val COL_MANUFACTURER = "manufacturer"
    const val COL_MODEL = "model"
    const val COL_ANDROID = "android"
    const val COL_SDK = "sdk"
    const val COL_HELPER = "helper"
    const val COL_RECOVERY_ON = "recovery_on"
    const val COL_RECOVERY_LAST = "recovery_last"
    const val COL_RECOVERY_REFRESH_FAILED = "recovery_refresh_failed"
    val healthColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_FREE_BYTES, COL_TOTAL_BYTES, COL_AVAIL_MEM, COL_TOTAL_MEM,
        COL_NAME, COL_MANUFACTURER, COL_MODEL, COL_ANDROID, COL_SDK, COL_HELPER,
        COL_RECOVERY_ON, COL_RECOVERY_LAST, COL_RECOVERY_REFRESH_FAILED,
    )
    const val HELPER_UP = "up"
    const val HELPER_DOWN = "down"
    const val HELPER_UNKNOWN = "unknown"
    /** [COL_RECOVERY_LAST] values: empty when off or never ran. */
    const val RECOVERY_STARTED_AGAIN = "started_again"
    const val RECOVERY_NEW_NETWORK = "new_network"
    const val RECOVERY_LOCATION_OFF = "location_off"
    const val RECOVERY_PROMPTED = "prompted"
    const val RECOVERY_FAILED = "failed"

    // jobs columns (items only; no head).
    const val COL_TOPIC = "topic"
    const val COL_ACTION = "action"
    const val COL_CODE = "code"
    const val COL_BYTES = "bytes"
    const val COL_STARTED_MS = "started_ms"
    const val COL_FINISHED_MS = "finished_ms"
    val jobsColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_TOPIC, COL_ACTION, COL_STATE, COL_CODE, COL_BYTES, COL_COUNT,
        COL_STARTED_MS, COL_FINISHED_MS,
    )
    const val JOB_RUNNING = "running"
    const val JOB_DONE = "done"
    /** [COL_ACTION] for the refresh and fix-all jobs; single fixes use their fix token. */
    const val ACTION_REFRESH = "refresh"
    const val ACTION_FIX_ALL = "fix_all"

    // Outcome codes ([COL_CODE] of a done job).
    const val CODE_OK = "ok"
    const val CODE_FREED = "freed"
    const val CODE_QUEUED = "queued"
    const val CODE_RESTORED = "restored"
    const val CODE_HELPER_DOWN = "helper_down"
    const val CODE_HELPER_OUTDATED = "helper_outdated"
    const val CODE_REFUSED = "refused"
    const val CODE_FAILED = "failed"

    /**
     * Escapes free text for a `content query` row, where `, ` and `=` separate pairs and `;`
     * separates list items: `%` first, then `,` `=` `;` and control characters, as `%XX`.
     * The Companion's existing status-label decoder reads it unchanged.
     */
    fun encodeText(raw: String): String = buildString(raw.length) {
        for (c in raw) {
            when {
                c == '%' -> append("%25")
                c == ',' -> append("%2C")
                c == '=' -> append("%3D")
                c == ';' -> append("%3B")
                c < ' ' || c == '\u007F' -> {
                    append('%')
                    append(c.code.toString(16).uppercase().padStart(2, '0'))
                }
                else -> append(c)
            }
        }
    }

    /** Inverse of [encodeText]: one left-to-right pass; a `%` not followed by two hex digits stays. */
    fun decodeText(raw: String): String {
        if (!raw.contains('%')) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%' && i + 2 < raw.length) {
                val code = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 3
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** Joins encoded labels with `;`. Empty list is the empty string. */
    fun encodeList(items: List<String>): String = items.joinToString(";") { encodeText(it) }

    /** Splits a [encodeList] value; the empty string is the empty list. */
    fun decodeList(raw: String): List<String> =
        if (raw.isEmpty()) emptyList() else raw.split(';').map { decodeText(it) }

    /** Builds one row in [columns] order from [values]; missing columns are empty, unknown keys are an error. */
    fun row(columns: List<String>, values: Map<String, String>): List<String> {
        require(columns.containsAll(values.keys)) { "unknown columns: ${values.keys - columns.toSet()}" }
        return columns.map { values[it] ?: "" }
    }
}
