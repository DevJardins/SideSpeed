package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.helper.ActivityClassNames
import io.github.devjardins.sidespeed.helper.PackageNames

/**
 * The wire contract between the TV app's status provider and the Companion for remote control
 * (Companion parity). Both sides use these tokens; neither builds them by hand.
 *
 * Reads: `content query --uri content://<authority>/<topic>`. Every row of a topic has the
 * same columns ([checkupColumns], [healthColumns], [jobsColumns], [spaceColumns],
 * [animationsColumns], [homeColumns], [extrasColumns], [recoveryColumns]); the first two are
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
    const val API_LEVEL_CHECKUP = 1
    const val API_LEVEL_TOOLS = 2
    const val API_LEVEL = API_LEVEL_TOOLS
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
    // Phase 2 (Tools) topics.
    const val TOPIC_SPACE = "space"
    const val TOPIC_ANIMATIONS = "animations"
    const val TOPIC_HOME = "home"
    const val TOPIC_EXTRAS = "extras"
    const val TOPIC_RECOVERY = "recovery"
    val TOPICS: Set<String> = setOf(
        TOPIC_CHECKUP, TOPIC_HEALTH, TOPIC_JOBS,
        TOPIC_SPACE, TOPIC_ANIMATIONS, TOPIC_HOME, TOPIC_EXTRAS, TOPIC_RECOVERY,
    )

    /** Query parameter selecting the Extras list variant (`/extras?variant=<id>`). */
    const val QUERY_PARAM_VARIANT = "variant"

    // Methods (phase 1).
    const val METHOD_CHECKUP_REFRESH = "checkup_refresh"
    const val METHOD_CHECKUP_FIX = "checkup_fix"
    const val METHOD_CHECKUP_FIX_ALL = "checkup_fix_all"
    // Methods (phase 2, Tools).
    const val METHOD_CLEANUP_NOW = "cleanup_now"
    const val METHOD_CLEANUP_THRESHOLD = "cleanup_threshold"
    const val METHOD_ANIMATIONS_SET = "animations_set"
    const val METHOD_ANIMATIONS_RESTORE = "animations_restore"
    const val METHOD_HOME_MAKE = "home_make"
    const val METHOD_HOME_BACK = "home_back"
    const val METHOD_EXTRAS_OFF = "extras_off"
    const val METHOD_EXTRAS_ON = "extras_on"
    const val METHOD_EXTRAS_RESTORE_ALL = "extras_restore_all"
    const val METHOD_EXTRAS_SUGGESTION = "extras_suggestion"
    const val METHOD_RECOVERY_ON = "recovery_on"
    const val METHOD_RECOVERY_OFF = "recovery_off"
    val METHODS: Set<String> = setOf(
        METHOD_CHECKUP_REFRESH, METHOD_CHECKUP_FIX, METHOD_CHECKUP_FIX_ALL,
        METHOD_CLEANUP_NOW, METHOD_CLEANUP_THRESHOLD,
        METHOD_ANIMATIONS_SET, METHOD_ANIMATIONS_RESTORE,
        METHOD_HOME_MAKE, METHOD_HOME_BACK,
        METHOD_EXTRAS_OFF, METHOD_EXTRAS_ON, METHOD_EXTRAS_RESTORE_ALL, METHOD_EXTRAS_SUGGESTION,
        METHOD_RECOVERY_ON, METHOD_RECOVERY_OFF,
    )

    /** Typed `--extra` key carrying the Extras list variant on `extras_off`/`extras_on`. */
    const val EXTRA_VARIANT = "variant"

    /** The whole shell command the companion sends must fit in this many bytes. */
    const val MAX_COMMAND_BYTES = 4_096

    /** At most this many packages one `extras_off`/`extras_on` call carries. */
    const val MAX_EXTRAS_PACKAGES = 100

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
    const val COL_FAILED_COUNT = "failed_count"
    val jobsColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_TOPIC, COL_ACTION, COL_STATE, COL_CODE, COL_BYTES, COL_COUNT,
        COL_STARTED_MS, COL_FINISHED_MS, COL_FAILED_COUNT,
    )
    const val JOB_RUNNING = "running"
    const val JOB_DONE = "done"
    /** [COL_ACTION] for the refresh and fix-all jobs; single fixes use their fix token. */
    const val ACTION_REFRESH = "refresh"
    const val ACTION_FIX_ALL = "fix_all"
    // Phase 2 (Tools) job actions.
    const val ACTION_CLEANUP_NOW = "cleanup_now"
    const val ACTION_ANIMATIONS_SET = "set"
    const val ACTION_ANIMATIONS_RESTORE = "restore"
    const val ACTION_HOME_MAKE = "make"
    const val ACTION_HOME_BACK = "back"
    const val ACTION_EXTRAS_OFF = "off"
    const val ACTION_EXTRAS_ON = "on"
    const val ACTION_EXTRAS_RESTORE_ALL = "restore_all"
    const val ACTION_RECOVERY_ON = "on"
    const val ACTION_RECOVERY_OFF = "off"

    // Outcome codes ([COL_CODE] of a done job).
    const val CODE_OK = "ok"
    const val CODE_FREED = "freed"
    const val CODE_QUEUED = "queued"
    const val CODE_RESTORED = "restored"
    const val CODE_HELPER_DOWN = "helper_down"
    const val CODE_HELPER_OUTDATED = "helper_outdated"
    const val CODE_REFUSED = "refused"
    const val CODE_FAILED = "failed"

    // space columns (head only; storage bytes stay on `health`).
    const val COL_THRESHOLD = "threshold"
    const val COL_LAST_AT_MS = "last_at_ms"
    const val COL_LAST_FREED = "last_freed"
    const val COL_LAST_SKIPPED = "last_skipped"
    val spaceColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_THRESHOLD, COL_LAST_AT_MS, COL_LAST_FREED, COL_LAST_SKIPPED,
    )
    const val THRESHOLD_OFF = "off"
    const val THRESHOLD_MB_500 = "mb_500"
    const val THRESHOLD_GB_1 = "gb_1"
    const val THRESHOLD_GB_2 = "gb_2"
    val CLEANUP_THRESHOLDS: Set<String> = setOf(THRESHOLD_OFF, THRESHOLD_MB_500, THRESHOLD_GB_1, THRESHOLD_GB_2)
    val CLEANUP_SKIP_CODES: Set<String> = setOf(CODE_HELPER_DOWN, CODE_HELPER_OUTDATED, CODE_REFUSED, CODE_FAILED)

    // animations columns (head only).
    const val COL_LEVEL = "level"
    const val COL_HAS_ORIGINALS = "has_originals"
    const val COL_FIRE_OS = "fire_os"
    val animationsColumns: List<String> = listOf(COL_V, COL_KIND, COL_LEVEL, COL_HAS_ORIGINALS, COL_FIRE_OS)
    const val ANIM_LOADING = STATE_LOADING
    const val ANIM_NORMAL = "normal"
    const val ANIM_FASTER = "faster"
    const val ANIM_OFF = "off"
    const val ANIM_CUSTOM = "custom"
    const val ANIM_UNREADABLE = "unreadable"
    val SET_ANIMATION_LEVELS: Set<String> = setOf(ANIM_NORMAL, ANIM_FASTER, ANIM_OFF)
    val ALL_ANIMATION_LEVELS: Set<String> = setOf(
        ANIM_LOADING, ANIM_NORMAL, ANIM_FASTER, ANIM_OFF, ANIM_CUSTOM, ANIM_UNREADABLE,
    )

    // home columns (head + launcher items, including the current launcher when `no_other`).
    const val COL_CURRENT = "current"
    const val COL_ORIGINAL = "original"
    const val COL_DRIFTED = "drifted"
    const val COL_COMPONENT = "component"
    const val COL_LABEL = "label"
    val homeColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_STATE, COL_CURRENT, COL_ORIGINAL, COL_DRIFTED, COL_COMPONENT, COL_LABEL,
    )
    const val HOME_STATE_FIRE_OS = "fire_os"
    const val HOME_STATE_NO_OTHER = "no_other"
    const val HOME_STATE_READY = "ready"
    val HOME_STATES: Set<String> = setOf(STATE_LOADING, HOME_STATE_FIRE_OS, HOME_STATE_NO_OTHER, HOME_STATE_READY)
    const val CODE_COULDNT_CHANGE = "couldnt_change"
    const val CODE_COULDNT_CHANGE_GOOGLE_TV = "couldnt_change_google_tv"
    const val CODE_NO_ORIGINAL = "no_original"
    const val CODE_STOCK_DISABLED_ELSEWHERE = "stock_disabled_elsewhere"
    const val CODE_FIRE_OS = "fire_os"

    // extras columns (head + items; source-provided `note` stays out of the contract).
    const val COL_MATCH = "match"
    const val COL_FOLDER = "folder"
    const val COL_VARIANT = "variant"
    const val COL_VARIANTS = "variants"
    const val COL_HEADER = "header"
    const val COL_COMMIT = "commit"
    const val COL_SUGGESTED = "suggested"
    const val COL_HELPER_BLOCK = "helper_block"
    const val COL_PROTECTION_FAILED = "protection_failed"
    const val COL_RECORDED = "recorded"
    const val COL_CURRENT_HOME_LABEL = "current_home_label"
    const val COL_PKG = "pkg"
    const val COL_ROW_KIND = "row_kind"
    const val COL_SELECTABLE = "selectable"
    const val COL_OPTIONAL = "optional"
    const val COL_HOME_FLAG = "home_flag"
    const val COL_HOME_BLOCKED = "home_blocked"
    const val COL_FAILED = "failed"
    val extrasColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_MATCH, COL_FOLDER, COL_VARIANT, COL_VARIANTS, COL_HEADER, COL_COMMIT,
        COL_SUGGESTED, COL_HELPER_BLOCK, COL_PROTECTION_FAILED, COL_RECORDED, COL_CURRENT_HOME_LABEL,
        COL_PKG, COL_LABEL, COL_ROW_KIND, COL_SELECTABLE, COL_OPTIONAL, COL_HOME_FLAG, COL_HOME_BLOCKED,
        COL_FAILED,
    )
    const val EXTRAS_MATCH_NO_LIST = "no_list"
    const val EXTRAS_MATCH_AMBIGUOUS = "ambiguous"
    const val EXTRAS_MATCH_SUGGESTED = "suggested"
    const val EXTRAS_MATCH_MATCHED = "matched"
    val EXTRAS_MATCHES: Set<String> = setOf(
        STATE_LOADING, EXTRAS_MATCH_NO_LIST, EXTRAS_MATCH_AMBIGUOUS, EXTRAS_MATCH_SUGGESTED, EXTRAS_MATCH_MATCHED,
    )
    const val EXTRAS_ROW_ON = "on"
    const val EXTRAS_ROW_OFF = "off"
    const val EXTRAS_ROW_NOT_INSTALLED = "not_installed"
    const val EXTRAS_ROW_PROTECTED = "protected"
    val EXTRAS_ROW_KINDS: Set<String> = setOf(
        EXTRAS_ROW_ON, EXTRAS_ROW_OFF, EXTRAS_ROW_NOT_INSTALLED, EXTRAS_ROW_PROTECTED,
    )
    val EXTRAS_HELPER_BLOCKS: Set<String> = setOf(CODE_HELPER_DOWN, CODE_HELPER_OUTDATED)
    const val SUGGESTION_ACCEPT_PREFIX = "accept:"
    const val SUGGESTION_DISMISS_PREFIX = "dismiss:"
    const val CODE_PROTECTION_FAILED = "protection_failed"

    // recovery columns (head only).
    const val COL_CAN_ENABLE = "can_enable"
    const val COL_ENABLED = "enabled"
    const val COL_PENDING_REVOKE = "pending_revoke"
    const val COL_NOTICE = "notice"
    val recoveryColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_CAN_ENABLE, COL_ENABLED, COL_PENDING_REVOKE, COL_FIRE_OS, COL_NOTICE,
    )
    const val CODE_NEEDS_PAIRING = "needs_pairing"
    const val CODE_NEEDS_LOCATION_SETTING = "needs_location_setting"
    const val CODE_NEEDS_ALWAYS_ALLOW_PROMPT = "needs_always_allow_prompt"
    const val CODE_NEEDS_ALWAYS_ALLOW_TOGGLE = "needs_always_allow_toggle"
    const val CODE_NO_WIFI_OR_OLD_ANDROID = "no_wifi_or_old_android"
    const val CODE_GRANT_FAILED = "grant_failed"
    const val CODE_DEFERRED = "deferred"
    val RECOVERY_NOTICES: Set<String> = setOf(CODE_NEEDS_LOCATION_SETTING, CODE_NEEDS_ALWAYS_ALLOW_TOGGLE)

    private val EXTRAS_ID_PATTERN = Regex("^[a-z0-9-]{1,64}$")

    /** True when [raw] is an exact Extras list variant id (an asset file name, no path). */
    fun isValidExtrasVariant(raw: String): Boolean = EXTRAS_ID_PATTERN.matches(raw)

    /** True when [raw] is an exact Extras suggestion folder id. */
    fun isValidExtrasFolder(raw: String): Boolean = EXTRAS_ID_PATTERN.matches(raw)

    /** True when [raw] is `<package>/<activity>` with both sides valid (the class may nest with `$`). */
    fun isValidHomeComponent(raw: String): Boolean {
        val parts = raw.split("/")
        return parts.size == 2 &&
            PackageNames.isValid(parts[0]) &&
            ActivityClassNames.isValid(parts[1])
    }

    /**
     * Parses an `extras_suggestion` argument: `true` + folder for `accept:<folder>`,
     * `false` + folder for `dismiss:<folder>`, null for anything else.
     */
    fun parseExtrasSuggestion(raw: String): Pair<Boolean, String>? {
        val folder = when {
            raw.startsWith(SUGGESTION_ACCEPT_PREFIX) -> true to raw.removePrefix(SUGGESTION_ACCEPT_PREFIX)
            raw.startsWith(SUGGESTION_DISMISS_PREFIX) -> false to raw.removePrefix(SUGGESTION_DISMISS_PREFIX)
            else -> return null
        }
        return folder.takeIf { isValidExtrasFolder(it.second) }
    }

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
