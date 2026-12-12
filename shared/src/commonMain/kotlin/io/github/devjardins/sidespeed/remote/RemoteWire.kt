package io.github.devjardins.sidespeed.remote

import io.github.devjardins.sidespeed.helper.ActivityClassNames
import io.github.devjardins.sidespeed.helper.PackageNames

/**
 * The wire contract between the TV app's status provider and the Companion for remote control
 * (Companion parity). Both sides use these tokens; neither builds them by hand.
 *
 * Reads: `content query --uri content://<authority>/<topic>`. Every row of a topic has the
 * same columns ([checkupColumns], [healthColumns], [jobsColumns], [spaceColumns],
 * [animationsColumns], [homeColumns], [extrasColumns], [recoveryColumns], [appsColumns],
 * [historyColumns], [appColumns], [aboutColumns], [sourcesColumns], [opsColumns],
 * [storageColumns]); the first two are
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
    const val API_LEVEL_APPS = 3
    const val API_LEVEL_SOURCES = 4
    const val API_LEVEL_INSTALLS = 5
    const val API_LEVEL_AUTO = 6
    const val API_LEVEL_STORAGE = 7
    const val API_LEVEL = API_LEVEL_STORAGE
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
    // Phase 3 (Apps) topics. `app` takes one `?pkg=<pkg>` parameter, like `/extras?variant=`.
    const val TOPIC_APPS = "apps"
    const val TOPIC_HISTORY = "history"
    const val TOPIC_APP = "app"
    const val TOPIC_ABOUT = "about"
    // Update sources topic: one row per source, no parameters.
    const val TOPIC_SOURCES = "sources"
    // Install-offer topic: one row for `?id=<id>`, only when the source's app is not installed.
    const val TOPIC_SOURCE_OFFER = "source_offer"
    // Compile state, History and Storage (API 7). `ops` takes one `?pkg=<pkg>`, like `app`.
    const val TOPIC_OPS = "ops"
    const val TOPIC_STORAGE = "storage"
    val TOPICS: Set<String> = setOf(
        TOPIC_CHECKUP, TOPIC_HEALTH, TOPIC_JOBS,
        TOPIC_SPACE, TOPIC_ANIMATIONS, TOPIC_HOME, TOPIC_EXTRAS, TOPIC_RECOVERY,
        TOPIC_APPS, TOPIC_HISTORY, TOPIC_APP, TOPIC_ABOUT, TOPIC_SOURCES,
        TOPIC_SOURCE_OFFER, TOPIC_OPS, TOPIC_STORAGE,
    )

    /** Query parameter selecting the Extras list variant (`/extras?variant=<id>`). */
    const val QUERY_PARAM_VARIANT = "variant"

    /** Query parameter selecting one app's row (`/app?pkg=<pkg>`). */
    const val QUERY_PARAM_PKG = "pkg"

    /** Query parameter selecting one source's install offer (`/source_offer?id=<id>`). */
    const val QUERY_PARAM_ID = "id"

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
    // Methods (phase 3, Apps).
    const val METHOD_KEEP_SET = "keep_set"
    const val METHOD_AUTO_MODE = "auto_mode"
    const val METHOD_AUTO_LEARNED = "auto_learned"
    const val METHOD_APP_MODE = "app_mode"
    const val METHOD_COMPILE_FLOOR = "compile_floor"
    const val METHOD_LAUNCH_MEASURE = "launch_measure"
    const val METHOD_LAUNCH_COMPILE_TIMED = "launch_compile_timed"
    const val METHOD_TRY_SPEED = "try_speed"
    const val METHOD_SHARE_LAUNCH = "share_launch"
    const val METHOD_LAUNCH_READING = "launch_reading"
    const val METHOD_SHARE_LAUNCHES = "share_launches"
    const val METHOD_REMOVE_SHARED = "remove_shared"
    // Update source methods, mirroring the TV's Sources tool.
    const val METHOD_SOURCE_ADD = "source_add"
    const val METHOD_SOURCE_REMOVE = "source_remove"
    const val METHOD_SOURCE_SET = "source_set"
    const val METHOD_SOURCE_CHECK = "source_check"
    // Install methods: a source for an app the TV doesn't have yet.
    const val METHOD_SOURCE_ADD_NEW = "source_add_new"
    const val METHOD_SOURCE_LINK = "source_link"
    // Compile state and History (API 7). Both take the package as `--arg` and no extras.
    const val METHOD_STATE_REFRESH = "state_refresh"
    const val METHOD_OPS_CLEAR = "ops_clear"
    val METHODS: Set<String> = setOf(
        METHOD_CHECKUP_REFRESH, METHOD_CHECKUP_FIX, METHOD_CHECKUP_FIX_ALL,
        METHOD_CLEANUP_NOW, METHOD_CLEANUP_THRESHOLD,
        METHOD_ANIMATIONS_SET, METHOD_ANIMATIONS_RESTORE,
        METHOD_HOME_MAKE, METHOD_HOME_BACK,
        METHOD_EXTRAS_OFF, METHOD_EXTRAS_ON, METHOD_EXTRAS_RESTORE_ALL, METHOD_EXTRAS_SUGGESTION,
        METHOD_RECOVERY_ON, METHOD_RECOVERY_OFF,
        METHOD_KEEP_SET, METHOD_AUTO_MODE, METHOD_AUTO_LEARNED, METHOD_APP_MODE,
        METHOD_COMPILE_FLOOR,
        METHOD_LAUNCH_MEASURE, METHOD_LAUNCH_COMPILE_TIMED, METHOD_TRY_SPEED,
        METHOD_SHARE_LAUNCH, METHOD_LAUNCH_READING, METHOD_SHARE_LAUNCHES, METHOD_REMOVE_SHARED,
        METHOD_SOURCE_ADD, METHOD_SOURCE_REMOVE, METHOD_SOURCE_SET, METHOD_SOURCE_CHECK,
        METHOD_SOURCE_ADD_NEW, METHOD_SOURCE_LINK,
        METHOD_STATE_REFRESH, METHOD_OPS_CLEAR,
    )

    /** Typed `--extra` key carrying the Extras list variant on `extras_off`/`extras_on`. */
    const val EXTRA_VARIANT = "variant"

    /** Typed `--extra` keys on phase 3 calls: a boolean on `keep_set`, a string on `launch_compile_timed`. */
    const val EXTRA_KEEP = "keep"
    const val EXTRA_MODE = "mode"

    /** Typed `--extra` keys on source calls: the URL string on `source_add`, the filter string on `source_set`. */
    const val EXTRA_URL = "url"
    const val EXTRA_FILTER = "filter"

    /** Typed `--extra` key on `source_set`: whether pre-releases are included. */
    const val EXTRA_PRERELEASE = "prerelease"

    /** Typed `--extra` key on `source_set`: whether new releases install without asking. */
    const val EXTRA_AUTO = "auto"

    /** Typed `--extra` key on `source_link`: the installed package to link. */
    const val EXTRA_PKG = "pkg"

    /** Typed `--extra` key on `source_link`: the installed version code to link. */
    const val EXTRA_VERSION_CODE = "version_code"

    /** On/off argument for `auto_learned`. */
    const val AUTO_LEARNED_ON = "on"
    const val AUTO_LEARNED_OFF = "off"
    val AUTO_LEARNED_ARGS: Set<String> = setOf(AUTO_LEARNED_ON, AUTO_LEARNED_OFF)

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
    // Phase 3 (Apps) job actions, under the `launch` and `share` job topics below.
    const val ACTION_LAUNCH_MEASURE = "measure"
    const val ACTION_LAUNCH_TIMED = "timed"
    const val ACTION_TRY_SPEED = "try_speed"
    const val ACTION_SHARE_SEND = "send"
    const val ACTION_SHARE_REMOVE = "remove"

    /** Job topics for the launch-timing and share sequences (effects, not queryable read topics). */
    const val JOB_TOPIC_LAUNCH = "launch"
    const val JOB_TOPIC_SHARE = "share"

    /** Job action for the source-check sequence under the `sources` topic. */
    const val ACTION_SOURCES_CHECK = "check"

    /**
     * Job topic prefix for `state_refresh`. The full topic is [stateRefreshTopic], one per package,
     * so a read of one app does not block a read of another. It is not a query topic.
     */
    const val JOB_TOPIC_STATE = "state"
    const val ACTION_STATE_REFRESH = "state_refresh"

    /** The `/jobs` topic for a `state_refresh` of [pkg]. One pending job per package. */
    fun stateRefreshTopic(pkg: String): String = "$JOB_TOPIC_STATE:$pkg"

    /** True when [topic] is a [stateRefreshTopic] slot. */
    fun isStateRefreshTopic(topic: String): Boolean = topic.startsWith("$JOB_TOPIC_STATE:")

    // Outcome codes ([COL_CODE] of a done job).
    const val CODE_OK = "ok"
    const val CODE_FREED = "freed"
    const val CODE_QUEUED = "queued"
    const val CODE_RESTORED = "restored"
    const val CODE_HELPER_DOWN = "helper_down"
    const val CODE_HELPER_OUTDATED = "helper_outdated"
    const val CODE_REFUSED = "refused"
    const val CODE_FAILED = "failed"
    const val CODE_NO_LEARNED = "no_learned"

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

    // apps columns (head + one item per app the TV's My Apps lists, in the TV's order).
    // `last_mode` is the `CompileMode.arg` (`speed`/`speed-profile`), like the status row's mode.
    const val COL_MODE = "mode"
    const val COL_SIDELOADED = "sideloaded"
    const val COL_BOX = "box"
    const val COL_PHASE = "phase"
    const val COL_LAST_MS = "last_ms"
    const val COL_LAST_MODE = "last_mode"
    const val COL_BADGE = "badge"
    const val COL_LEARNED = "learned"
    const val COL_LEARNED_AVAILABLE = "learned_available"
    const val COL_COMPILE_FLOOR = "compile_floor"
    val appsColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_MODE, COL_PKG, COL_LABEL, COL_SIDELOADED, COL_BOX,
        COL_PHASE, COL_LAST_MS, COL_LAST_MODE, COL_BADGE,
        COL_LEARNED, COL_LEARNED_AVAILABLE, COL_COMPILE_FLOOR,
    )

    /** Auto-optimize modes: the lowercase `AutoOptimizeMode` names. */
    const val APPS_MODE_SELECTED = "selected"
    const val APPS_MODE_SIDELOADED = "sideloaded"
    const val APPS_MODE_ALL = "all"
    val APPS_MODES: Set<String> = setOf(APPS_MODE_SELECTED, APPS_MODE_SIDELOADED, APPS_MODE_ALL)

    /** Free-space floor choices: the lowercase `CompileFloor` names. */
    const val FLOOR_MB_500 = "mb_500"
    const val FLOOR_GB_1 = "gb_1"
    const val FLOOR_GB_2 = "gb_2"
    val FLOOR_TOKENS: Set<String> = setOf(FLOOR_MB_500, FLOOR_GB_1, FLOOR_GB_2)

    /**
     * Per-app maintenance phase: `waiting`/`running`/`retry` while Auto-optimize owns the app,
     * `gave_up` after it stopped retrying, `low_storage` while space blocks it, else `idle`.
     */
    const val APPS_PHASE_IDLE = "idle"
    const val APPS_PHASE_WAITING = "waiting"
    const val APPS_PHASE_RUNNING = "running"
    const val APPS_PHASE_RETRY = "retry"
    const val APPS_PHASE_GAVE_UP = "gave_up"
    const val APPS_PHASE_LOW_STORAGE = "low_storage"
    val APPS_PHASES: Set<String> = setOf(
        APPS_PHASE_IDLE, APPS_PHASE_WAITING, APPS_PHASE_RUNNING,
        APPS_PHASE_RETRY, APPS_PHASE_GAVE_UP, APPS_PHASE_LOW_STORAGE,
    )

    /** Compile badge: the lowercase `StatusBadge` names; empty when the status can't be read. */
    const val BADGE_SPEED_OK = "speed_ok"
    const val BADGE_SPEED_PROFILE = "speed_profile"
    const val BADGE_NEEDS_RECOMPILE = "needs_recompile"
    const val BADGE_UNKNOWN = "unknown"
    val APP_BADGES: Set<String> = setOf(
        BADGE_SPEED_OK, BADGE_SPEED_PROFILE, BADGE_NEEDS_RECOMPILE, BADGE_UNKNOWN,
    )

    /** Compile mode for the `launch_compile_timed` typed extra (`mode:s:<token>`). */
    const val TIMED_MODE_SPEED = "speed"
    const val TIMED_MODE_SPEED_PROFILE = "speed_profile"
    val TIMED_MODES: Set<String> = setOf(TIMED_MODE_SPEED, TIMED_MODE_SPEED_PROFILE)

    /** Per-app mode override choices (`app_mode` `--extra mode:s:<token>` and `/app` `mode_override`). */
    const val APP_MODE_AUTO = "auto"
    const val APP_MODE_SPEED = "speed"
    const val APP_MODE_SPEED_PROFILE = "speed_profile"
    val APP_MODE_CHOICES: Set<String> = setOf(APP_MODE_AUTO, APP_MODE_SPEED, APP_MODE_SPEED_PROFILE)

    /** Why Auto picked `auto_mode` for `/app` (`auto_reason` column). */
    const val AUTO_REASON_OWN = "own"
    const val AUTO_REASON_MODEL = "model"
    const val AUTO_REASON_GLOBAL = "global"
    const val AUTO_REASON_DEFAULT = "default"
    const val AUTO_REASON_SMART_OFF = "smart_off"
    val AUTO_REASONS: Set<String> = setOf(
        AUTO_REASON_OWN, AUTO_REASON_MODEL, AUTO_REASON_GLOBAL, AUTO_REASON_DEFAULT, AUTO_REASON_SMART_OFF,
    )

    /** Display label for an app compile mode token (`speed` or `speed-profile`). */
    fun appModeDisplayName(token: String): String =
        if (token == APP_MODE_SPEED_PROFILE) "speed-profile" else APP_MODE_SPEED

    // history columns (items only: one row per JobRecord, newest first, at most HISTORY_LIMIT).
    const val COL_MS = "ms"
    const val COL_OK = "ok"
    val historyColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_PKG, COL_LABEL, COL_MS, COL_OK, COL_CODE,
    )

    /**
     * History result codes: the lowercase `JobMessage` names, or `other` when the record's key
     * names none (including free-text messages, which never cross). See [historyCode].
     */
    const val CODE_OTHER = "other"
    val HISTORY_CODES: Set<String> = setOf(
        "success", "failure", "connection_lost", "error", "success_unchecked", "not_applied", "low_storage",
    )

    /** Maps a `JobRecord.messageKey` to its wire code; anything else reads as [CODE_OTHER]. */
    fun historyCode(messageKey: String?): String =
        messageKey?.lowercase()?.takeIf { it in HISTORY_CODES } ?: CODE_OTHER

    // app columns (head only: one row for `?pkg=`).
    const val COL_KEPT = "kept"
    const val COL_LEFT_ALONE = "left_alone"
    const val COL_BEFORE_MS = "before_ms"
    const val COL_AFTER_MS = "after_ms"
    const val COL_RUNS = "runs"
    const val COL_VERDICT = "verdict"
    const val COL_GAIN_LOW = "gain_low"
    const val COL_GAIN_HIGH = "gain_high"
    const val COL_BEFORE_FILTER = "before_filter"
    const val COL_AFTER_FILTER = "after_filter"
    const val COL_STALE = "stale"
    const val COL_LAUNCHABLE = "launchable"
    const val COL_HOME_SECTION = "home_section"
    const val COL_SHARE = "share"
    const val COL_MODE_OVERRIDE = "mode_override"
    const val COL_AUTO_MODE = "auto_mode"
    const val COL_AUTO_REASON = "auto_reason"
    const val COL_AUTO_TVS = "auto_tvs"
    /** Compile-state token on `/app`; empty until a read. Unknown tokens read as [COMPILE_STATE_UNKNOWN]. */
    const val COL_COMPILE_STATE = "compile_state"
    /** Epoch millis of the compile-state read; empty until a read. */
    const val COL_STATE_READ_MS = "state_read_ms"
    val appColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_BADGE, COL_KEPT, COL_LEFT_ALONE,
        COL_BEFORE_MS, COL_AFTER_MS, COL_RUNS, COL_VERDICT, COL_GAIN_LOW, COL_GAIN_HIGH,
        COL_BEFORE_FILTER, COL_AFTER_FILTER,
        COL_STALE, COL_LAUNCHABLE, COL_HOME_SECTION, COL_SHARE,
        COL_MODE_OVERRIDE, COL_AUTO_MODE, COL_AUTO_REASON, COL_AUTO_TVS,
        COL_COMPILE_STATE, COL_STATE_READ_MS,
    )

    /**
     * Compile-state tokens. Empty means not read yet. An unknown token reads as [COMPILE_STATE_UNKNOWN]
     * on the Companion. Never a number, and never `0`.
     */
    const val COMPILE_STATE_FULL = "full"
    const val COMPILE_STATE_PROFILE = "profile_guided"
    const val COMPILE_STATE_VERIFIED = "verified_only"
    const val COMPILE_STATE_MIXED = "mixed"
    const val COMPILE_STATE_NOT_COMPILED = "not_compiled"
    const val COMPILE_STATE_INTERPRETED = "interpreted"
    const val COMPILE_STATE_UNKNOWN = "unknown"
    val COMPILE_STATE_TOKENS: Set<String> = setOf(
        COMPILE_STATE_FULL, COMPILE_STATE_PROFILE, COMPILE_STATE_VERIFIED, COMPILE_STATE_MIXED,
        COMPILE_STATE_NOT_COMPILED, COMPILE_STATE_INTERPRETED, COMPILE_STATE_UNKNOWN,
    )

    /** Engine verdicts: the lowercase `Verdict` names; empty when an older result has none. */
    const val VERDICT_FASTER = "faster"
    const val VERDICT_SLOWER = "slower"
    const val VERDICT_UNCLEAR = "unclear"
    val APP_VERDICTS: Set<String> = setOf(VERDICT_FASTER, VERDICT_SLOWER, VERDICT_UNCLEAR)

    /**
     * ART compiler filters accepted by the benchmarks API (excludes `unknown` and `error`).
     * Single source for the TV's sender and the Companion's app rows; mirrors the API contract.
     */
    val KNOWN_COMPILER_FILTERS: Set<String> = setOf(
        "speed",
        "speed-profile",
        "verify",
        "quicken",
        "run-from-apk",
        "run-from-apk-fallback",
        "run-from-vdex-fallback",
        "extract",
        "assume-verified",
        "everything",
        "everything-profile",
        "space-profile",
        "space",
    )

    /**
     * Per-result share state: `none` (nothing shareable), `ready` (a current result not yet
     * shared), `sent` (that result already shared), `off` (a current unshared result while the
     * Share launches setting is off). The manual send works in every state but `none`,
     * same as the TV's Share button.
     */
    const val SHARE_NONE = "none"
    const val SHARE_READY = "ready"
    const val SHARE_SENT = "sent"
    const val SHARE_OFF = "off"
    val SHARE_STATES: Set<String> = setOf(SHARE_NONE, SHARE_READY, SHARE_SENT, SHARE_OFF)

    // about columns (head only).
    const val COL_READING_OFF = "reading_off"
    const val COL_SHARE_LAUNCHES = "share_launches"
    val aboutColumns: List<String> = listOf(COL_V, COL_KIND, COL_READING_OFF, COL_SHARE_LAUNCHES)

    // ops columns (items only: one app's History, newest first, at most 10).
    // Empty means unknown or not read. Free-space columns are never `0` for an unknown reading.
    const val COL_AT_MS = "at_ms"
    const val COL_OP = "op"
    const val COL_RESULT = "result"
    const val COL_ELAPSED_MS = "elapsed_ms"
    const val COL_BEFORE = "before"
    const val COL_AFTER = "after"
    const val COL_FREE_BEFORE = "free_before"
    const val COL_FREE_AFTER = "free_after"
    val opsColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_AT_MS, COL_OP, COL_MODE, COL_RESULT, COL_ELAPSED_MS,
        COL_BEFORE, COL_AFTER, COL_FREE_BEFORE, COL_FREE_AFTER,
    )

    /** History operation tokens. Empty means unknown. */
    const val OP_COMPILE = "compile"
    const val OP_RESET = "reset"
    val OP_TOKENS: Set<String> = setOf(OP_COMPILE, OP_RESET)

    /** History result tokens. Empty means unknown. */
    const val OP_RESULT_OK = "ok"
    const val OP_RESULT_FAILED = "failed"
    const val OP_RESULT_UNCERTAIN = "uncertain"
    const val OP_RESULT_NOT_APPLIED = "not_applied"
    val OP_RESULT_TOKENS: Set<String> = setOf(
        OP_RESULT_OK, OP_RESULT_FAILED, OP_RESULT_UNCERTAIN, OP_RESULT_NOT_APPLIED,
    )

    // storage columns (head, then one item per installed app).
    const val COL_TIER = "tier"
    const val COL_USAGE_PAGE = "usage_page"
    const val COL_APP_BYTES = "app_bytes"
    const val COL_DATA_BYTES = "data_bytes"
    const val COL_CACHE_BYTES = "cache_bytes"
    val storageColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_FREE_BYTES, COL_TOTAL_BYTES, COL_STATE, COL_TIER, COL_USAGE_PAGE,
        COL_PKG, COL_NAME, COL_SIDELOADED, COL_KEPT, COL_APP_BYTES, COL_DATA_BYTES, COL_CACHE_BYTES,
    )

    /** Size-source tier tokens. Empty means unknown. */
    const val TIER_FULL = "full"
    const val TIER_APK_ONLY = "apk_only"
    val TIER_TOKENS: Set<String> = setOf(TIER_FULL, TIER_APK_ONLY)

    /** Storage head [COL_STATE] values. [STATE_LOADING] is the cold read. */
    const val STORAGE_STATE_OK = "ok"
    const val STORAGE_STATE_FAILED = "failed"
    val STORAGE_STATES: Set<String> = setOf(STATE_LOADING, STORAGE_STATE_OK, STORAGE_STATE_FAILED)

    // sources columns (items only: one row per source in store order; no head).
    // `source_kind` carries the lowercase `SourceKind` name; `kind` stays the row marker.
    const val COL_SOURCE_KIND = "source_kind"
    const val COL_URL = "url"
    const val COL_LATEST = "latest"
    const val COL_PRERELEASE = "prerelease"
    const val COL_FILTER = "filter"
    const val COL_LAST_CHECK = "last_check"
    const val COL_ERROR = "error"
    /** Whether this source installs verified updates without asking (`1`/`0`). */
    const val COL_AUTO = "auto"
    // `install` marks sources whose app is not installed yet: `ready`, `pick_file`, or empty.
    const val COL_INSTALL = "install"
    const val INSTALL_READY = "ready"
    const val INSTALL_PICK_FILE = "pick_file"
    val sourcesColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_ID, COL_SOURCE_KIND, COL_URL, COL_PKG, COL_STATE,
        COL_LATEST, COL_PRERELEASE, COL_FILTER, COL_LAST_CHECK, COL_ERROR,
        COL_INSTALL, COL_AUTO,
    )

    // source_offer columns (items only: one row when the source offers an install, else none).
    // `download_url` is the full asset URL: the Companion downloads it. `signers` joins the
    // candidate's pinned signer set with `;` (empty when none); `pkg` is the source's F-Droid
    // package or empty; `version_code` is empty when unknown.
    const val COL_VERSION_NAME = "version_name"
    const val COL_VERSION_CODE = "version_code"
    const val COL_DOWNLOAD_URL = "download_url"
    const val COL_SHA256 = "sha256"
    const val COL_SIZE = "size"
    const val COL_SIGNERS = "signers"
    val offerColumns: List<String> = listOf(
        COL_V, COL_KIND, COL_ID, COL_VERSION_NAME, COL_VERSION_CODE, COL_DOWNLOAD_URL,
        COL_SHA256, COL_SIZE, COL_SIGNERS, COL_PKG, COL_STATE,
    )

    /** Per-source read state: never checked, last check good, or last check failed. */
    const val SOURCE_UNCHECKED = "unchecked"
    const val SOURCE_OK = "ok"
    const val SOURCE_ERROR = "error"

    private val SOURCE_ID_PATTERN = Regex("^[0-9a-f]{12}$")

    /** True when [raw] is a source id: exactly 12 lowercase hex chars, made on the TV. */
    fun isValidSourceId(raw: String): Boolean = SOURCE_ID_PATTERN.matches(raw)

    /** On/off argument for `launch_reading` and `share_launches`. */
    const val ARG_ON = "on"
    const val ARG_OFF = "off"
    val ON_OFF_ARGS: Set<String> = setOf(ARG_ON, ARG_OFF)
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
