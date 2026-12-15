package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_gb
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_mb
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.helper.PackageNames
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.sources.SourceKind

/** Keys an in-flight action or its notice, so actions on different topics never collide. */
fun remoteJobKey(topic: String, action: String): String = "$topic:$action"

/** The job key of one source's quick call ([method] is source_set or source_remove), so cards don't share it. */
fun sourceJobKey(method: String, id: String): String =
    remoteJobKey(RemoteWire.TOPIC_SOURCES, "$method:$id")

/** One Check-up finding from the TV: numbers and app labels for its evidence lines. */
data class RemoteFinding(
    val id: String,
    val severity: String,
    val fix: String,
    val safeForAll: Boolean,
    val freeBytes: Long?,
    val totalBytes: Long?,
    val count: Int?,
    val labels: List<String>,
    val more: Int,
)

/** The TV's Check-up state: still checking, nothing to do, or findings in the TV's order. */
sealed interface RemoteCheckup {
    data object Loading : RemoteCheckup
    data object AllGood : RemoteCheckup
    data class Findings(val items: List<RemoteFinding>, val incomplete: Boolean, val checkedMs: Long) : RemoteCheckup
}

/** One Box health snapshot from the TV, in the same fields its health card shows. */
data class RemoteHealth(
    val freeBytes: Long,
    val totalBytes: Long,
    val availMem: Long,
    val totalMem: Long,
    val name: String,
    val manufacturer: String,
    val model: String,
    val android: String,
    val sdk: Int,
    /** [RemoteWire.HELPER_UP], [RemoteWire.HELPER_DOWN], [RemoteWire.HELPER_UNKNOWN], or a newer token. */
    val helper: String,
    val recoveryOn: Boolean,
    /** The last recovery outcome token, or "" when recovery is off or never ran. Unknown tokens read as failed. */
    val recoveryLast: String,
    val recoveryRefreshFailed: Boolean,
)

/** One remote-visible job slot from the TV: running, or done with a result code. */
data class RemoteJob(
    val topic: String,
    val action: String,
    val running: Boolean,
    val code: String,
    val bytes: Long?,
    val count: Int?,
    /** How many entries a partial run left behind; null on phase 1 rows, which carry no count. */
    val failedCount: Int? = null,
)

/** The per-TV page state: the TV's Check-up and Box health plus in-flight remote work. */
data class TvPageState(
    val tvId: String,
    val tvName: String,
    /** Null until the first status read. */
    val api: Int? = null,
    val checkup: RemoteCheckup? = null,
    val health: RemoteHealth? = null,
    val space: RemoteSpace? = null,
    val animations: RemoteAnimations? = null,
    val home: RemoteHome? = null,
    val extras: RemoteExtras? = null,
    /** The Extras list variant the page asked for; null is the TV's default view. */
    val selectedExtrasVariant: String? = null,
    val extrasLoading: Boolean = false,
    val recovery: RemoteRecovery? = null,
    val apps: RemoteApps? = null,
    /** The TV's Update sources rows; null until the sources page reads them. */
    val sources: List<RemoteSource>? = null,
    /** Counts sources the TV accepted from this page, so the add form clears after each one. */
    val sourcesAdded: Int = 0,
    /** The last source list import's result on this page, or null. */
    val sourcesImport: SourcesImportSummary? = null,
    val history: List<RemoteHistoryItem> = emptyList(),
    /** The open app page's package, or null on the per-TV page. */
    val openApp: String? = null,
    val appDetail: RemoteAppDetail? = null,
    val about: RemoteAbout? = null,
    /** The open app's History, or null until `/ops` has been read. */
    val ops: List<RemoteOp>? = null,
    /** The Storage list, or null until `/storage` has been read. */
    val storage: RemoteStorage? = null,
    /** Actions running, keyed by [remoteJobKey]. */
    val running: Set<String> = emptySet(),
    /** Per action key, shown under its button for 4 s. */
    val notices: Map<String, UiText> = emptyMap(),
    val loading: Boolean = false,
    /** Can't reach / not trusted / needs update. */
    val error: UiText? = null,
)

/** The TV's Free up space state: its Automatic cleanup threshold and last run. */
data class RemoteSpace(
    val threshold: String,
    val lastAtMs: Long?,
    val lastFreedBytes: Long?,
    val lastSkipped: String?,
)

/** The TV's animation scale level and whether its original values are still saved. */
data class RemoteAnimations(
    val level: String,
    val hasOriginals: Boolean,
    val fireOs: Boolean,
)

/** One home screen app the TV offers, with the label decoded for display. */
data class RemoteLauncher(
    val component: String,
    val label: String,
)

/** The TV's Home screen state: its current and first Home plus every launcher. */
data class RemoteHome(
    val state: String,
    val current: String?,
    val original: String?,
    val drifted: Boolean,
    val launchers: List<RemoteLauncher>,
)

/** One Turn off extras row: its package, decoded label, kind and home/optional flags. */
data class RemoteExtrasRow(
    val pkg: String,
    val label: String,
    val kind: String,
    val selectable: Boolean,
    val optional: Boolean,
    val homeFlag: Boolean,
    val homeBlocked: Boolean,
    val failed: String,
)

/** The TV's Turn off extras list: its match state, variant, decoded header and rows. */
data class RemoteExtras(
    val match: String,
    val folder: String,
    val variant: String,
    val variants: List<String>,
    val header: String,
    val commit: String,
    val suggested: String,
    val helperBlock: String,
    val protectionFailed: Boolean,
    val recorded: Int,
    val currentHomeLabel: String,
    val rows: List<RemoteExtrasRow>,
)

/** The TV's Auto-start helper state: whether it can run and why it last failed. */
data class RemoteRecovery(
    val canEnable: Boolean,
    val enabled: Boolean,
    val pendingRevoke: Boolean,
    val fireOs: Boolean,
    val notice: String,
)

/** One My Apps row from the TV: its keep box, filter flag and status, in the TV's order. */
data class RemoteAppRow(
    val pkg: String,
    val label: String,
    val sideloaded: Boolean,
    val kept: Boolean,
    val phase: String,
    val lastMs: Long?,
    val lastMode: String?,
    /** A [RemoteWire.APP_BADGES] token, or null when the status can't be read. */
    val badge: String?,
)

/** The TV's My Apps list: its Auto-optimize mode plus rows in the TV's order. */
data class RemoteApps(
    val mode: String,
    val rows: List<RemoteAppRow>,
    /** Whether the TV's learned picks are on; null when an older TV sends no learned columns. */
    val learned: Boolean? = null,
    /** Whether any listed app has learned data; null when an older TV sends no learned columns. */
    val learnedAvailable: Boolean? = null,
    /** The TV's free-space floor token; null when an older TV sends no floor column. */
    val floor: String? = null,
)

/** One Auto-optimize history record: its result as a code, newest first. */
data class RemoteHistoryItem(
    val pkg: String,
    val label: String,
    val ms: Long,
    val ok: Boolean,
    /** A [RemoteWire.HISTORY_CODES] token, or [RemoteWire.CODE_OTHER] for anything else. */
    val code: String,
)

/** One app's page state from the TV: its compile badge, launch numbers and share state. */
data class RemoteAppDetail(
    /** A [RemoteWire.APP_BADGES] token, or null when the status can't be read. */
    val badge: String?,
    val kept: Boolean,
    val leftAlone: Boolean,
    val beforeMs: Long?,
    val afterMs: Long?,
    val runs: Int?,
    /** An [RemoteWire.APP_VERDICTS] token, or null when the result predates the engine. */
    val verdict: String?,
    val gainLow: Int?,
    val gainHigh: Int?,
    /** Known ART filter names from the stored result, or null when not recorded. */
    val beforeFilter: String?,
    val afterFilter: String?,
    val stale: Boolean,
    val launchable: Boolean,
    /** Try speed is visible: the package holds Home and the TV is not Fire OS. */
    val homeSection: Boolean,
    /** A [RemoteWire.SHARE_STATES] token. */
    val share: String,
    /** Current per-app override (`auto`, `speed`, `speed_profile`), or null on older TVs. */
    val modeOverride: String? = null,
    /** Current Auto pick (`speed`, `speed_profile`), or null on older TVs. */
    val autoMode: String? = null,
    /** Why Auto picked [autoMode] (`own`, `model`, `global`, `default`, `smart_off`), or null on older TVs. */
    val autoReason: String? = null,
    /** TV count behind `model`/`global` auto picks, or null on older TVs. */
    val autoTvs: Int? = null,
    /**
     * Compile-state token. Null means not read yet. A missing column or an unknown token is
     * [RemoteWire.COMPILE_STATE_UNKNOWN].
     */
    val compileState: String? = RemoteWire.COMPILE_STATE_UNKNOWN,
    /** Epoch millis of [compileState], or null when the TV did not send a time. */
    val stateReadMs: Long? = null,
)

/** The TV's launch reading and sharing switches. */
data class RemoteAbout(
    val readingOff: Boolean,
    val shareLaunches: Boolean,
)

private fun headOf(rows: List<Map<String, String>>): Map<String, String>? =
    rows.firstOrNull { it[RemoteWire.COL_KIND] == RemoteWire.KIND_HEAD }

private fun itemsOf(rows: List<Map<String, String>>): List<Map<String, String>> =
    rows.filter { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM }

/**
 * Parses `checkup` rows. Unknown finding ids, severities and fixes drop that finding (a newer TV);
 * a finding whose numbers do not parse drops too. A bad head (or none) is null.
 */
fun parseCheckup(rows: List<Map<String, String>>): RemoteCheckup? {
    val head = headOf(rows) ?: return null
    return when (head[RemoteWire.COL_STATE]) {
        RemoteWire.STATE_LOADING -> RemoteCheckup.Loading
        RemoteWire.STATE_ALL_GOOD -> RemoteCheckup.AllGood
        RemoteWire.STATE_FINDINGS -> RemoteCheckup.Findings(
            items = itemsOf(rows).mapNotNull(::parseFinding),
            incomplete = head[RemoteWire.COL_INCOMPLETE] == "1",
            checkedMs = head[RemoteWire.COL_CHECKED_MS]?.toLongOrNull() ?: 0L,
        )
        else -> null
    }
}

private fun parseFinding(row: Map<String, String>): RemoteFinding? {
    val id = row[RemoteWire.COL_ID]?.takeIf { it in RemoteWire.FINDING_IDS } ?: return null
    val severity = row[RemoteWire.COL_SEVERITY]?.takeIf { it in RemoteWire.SEVERITIES } ?: return null
    val fix = row[RemoteWire.COL_FIX]?.takeIf { it in RemoteWire.ALL_FIXES } ?: return null
    // Each finding carries only its own numbers; a present-but-bad number drops the finding.
    val freeBytes = row.optLong(RemoteWire.COL_FREE_BYTES) ?: return null
    val totalBytes = row.optLong(RemoteWire.COL_TOTAL_BYTES) ?: return null
    val count = row.optInt(RemoteWire.COL_COUNT) ?: return null
    val more = (row[RemoteWire.COL_MORE] ?: "").ifEmpty { "0" }.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    if (id == "storage_low" && (freeBytes.value == null || totalBytes.value == null)) return null
    if (id in COUNT_FINDINGS && count.value == null) return null
    return RemoteFinding(
        id = id,
        severity = severity,
        fix = fix,
        safeForAll = row[RemoteWire.COL_SAFE_FOR_ALL] == "1",
        freeBytes = freeBytes.value,
        totalBytes = totalBytes.value,
        count = count.value,
        labels = RemoteWire.decodeList(row[RemoteWire.COL_LABELS] ?: ""),
        more = more,
    )
}

/** Findings that carry [RemoteWire.COL_COUNT]. */
private val COUNT_FINDINGS = setOf("optimize_lost", "optimize_failed", "updates")

/** Absent or empty reads as missing (null value); present-but-bad fails the parse (null result). */
private fun Map<String, String>.optLong(key: String): Opt<Long>? {
    val raw = this[key]
    if (raw.isNullOrEmpty()) return Opt(null)
    return Opt(raw.toLongOrNull()?.takeIf { it >= 0 } ?: return null)
}

private fun Map<String, String>.optInt(key: String): Opt<Int>? {
    val raw = this[key]
    if (raw.isNullOrEmpty()) return Opt(null)
    return Opt(raw.toIntOrNull()?.takeIf { it >= 0 } ?: return null)
}

private data class Opt<T>(val value: T?)

/**
 * Parses `health` rows (head only). Unknown recovery tokens read as failed, so the page says what
 * is true; unknown helper tokens pass through and the page shows them as checking.
 */
fun parseHealth(rows: List<Map<String, String>>): RemoteHealth? {
    val head = headOf(rows) ?: return null
    val recoveryLast = when (val raw = head[RemoteWire.COL_RECOVERY_LAST] ?: "") {
        "",
        RemoteWire.RECOVERY_STARTED_AGAIN,
        RemoteWire.RECOVERY_NEW_NETWORK,
        RemoteWire.RECOVERY_LOCATION_OFF,
        RemoteWire.RECOVERY_PROMPTED,
        RemoteWire.RECOVERY_FAILED,
        -> raw
        else -> RemoteWire.RECOVERY_FAILED
    }
    return RemoteHealth(
        freeBytes = head[RemoteWire.COL_FREE_BYTES]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
        totalBytes = head[RemoteWire.COL_TOTAL_BYTES]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
        availMem = head[RemoteWire.COL_AVAIL_MEM]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
        totalMem = head[RemoteWire.COL_TOTAL_MEM]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
        name = RemoteWire.decodeText(head[RemoteWire.COL_NAME] ?: ""),
        manufacturer = RemoteWire.decodeText(head[RemoteWire.COL_MANUFACTURER] ?: ""),
        model = RemoteWire.decodeText(head[RemoteWire.COL_MODEL] ?: ""),
        android = RemoteWire.decodeText(head[RemoteWire.COL_ANDROID] ?: ""),
        sdk = head[RemoteWire.COL_SDK]?.toIntOrNull()?.takeIf { it > 0 } ?: return null,
        helper = head[RemoteWire.COL_HELPER] ?: RemoteWire.HELPER_UNKNOWN,
        recoveryOn = head[RemoteWire.COL_RECOVERY_ON] == "1",
        recoveryLast = recoveryLast,
        recoveryRefreshFailed = head[RemoteWire.COL_RECOVERY_REFRESH_FAILED] == "1",
    )
}

/**
 * Parses `space` rows (head only). Unknown thresholds fail the parse; an unknown non-empty
 * skip reason reads as failed, so the page never shows a code it cannot explain.
 */
fun parseSpace(rows: List<Map<String, String>>): RemoteSpace? {
    val head = headOf(rows) ?: return null
    val threshold = head[RemoteWire.COL_THRESHOLD]?.takeIf { it in RemoteWire.CLEANUP_THRESHOLDS } ?: return null
    val lastAtMs = head.optLong(RemoteWire.COL_LAST_AT_MS) ?: return null
    val lastFreedBytes = head.optLong(RemoteWire.COL_LAST_FREED) ?: return null
    val skippedRaw = head[RemoteWire.COL_LAST_SKIPPED] ?: ""
    val lastSkipped = when {
        skippedRaw.isEmpty() -> null
        skippedRaw in RemoteWire.CLEANUP_SKIP_CODES -> skippedRaw
        else -> RemoteWire.CODE_FAILED
    }
    return RemoteSpace(
        threshold = threshold,
        lastAtMs = lastAtMs.value,
        lastFreedBytes = lastFreedBytes.value,
        lastSkipped = lastSkipped,
    )
}

/** Parses `animations` rows (head only); an unknown level fails the parse. */
fun parseAnimations(rows: List<Map<String, String>>): RemoteAnimations? {
    val head = headOf(rows) ?: return null
    val level = head[RemoteWire.COL_LEVEL]?.takeIf { it in RemoteWire.ALL_ANIMATION_LEVELS } ?: return null
    return RemoteAnimations(
        level = level,
        hasOriginals = head[RemoteWire.COL_HAS_ORIGINALS] == "1",
        fireOs = head[RemoteWire.COL_FIRE_OS] == "1",
    )
}

/**
 * Parses `home` rows: one head plus one item per launcher. A bad head or an invalid
 * non-empty current/first component fails the parse; a launcher item with an invalid
 * component is dropped, like a bad Check-up finding.
 */
fun parseHome(rows: List<Map<String, String>>): RemoteHome? {
    val head = headOf(rows) ?: return null
    val state = head[RemoteWire.COL_STATE]?.takeIf { it in RemoteWire.HOME_STATES } ?: return null
    val current = head.validHomeComponent(RemoteWire.COL_CURRENT) ?: return null
    val original = head.validHomeComponent(RemoteWire.COL_ORIGINAL) ?: return null
    return RemoteHome(
        state = state,
        current = current.value,
        original = original.value,
        drifted = head[RemoteWire.COL_DRIFTED] == "1",
        launchers = itemsOf(rows).mapNotNull(::parseLauncher),
    )
}

private fun parseLauncher(row: Map<String, String>): RemoteLauncher? {
    val component = row[RemoteWire.COL_COMPONENT]
        ?.takeIf { it.isNotEmpty() && RemoteWire.isValidHomeComponent(it) } ?: return null
    return RemoteLauncher(
        component = component,
        label = RemoteWire.decodeText(row[RemoteWire.COL_LABEL] ?: ""),
    )
}

/** Empty reads as missing (null value); present-but-invalid fails the parse (null result). */
private fun Map<String, String>.validHomeComponent(key: String): Opt<String>? {
    val raw = this[key]
    if (raw.isNullOrEmpty()) return Opt(null)
    if (!RemoteWire.isValidHomeComponent(raw)) return null
    return Opt(raw)
}

/**
 * Parses `extras` rows: one head plus one item per app. A bad head (unknown match, invalid
 * variant list, bad recorded count) fails the parse; an app row with an invalid package or
 * kind is dropped, like a bad Check-up finding.
 */
fun parseExtras(rows: List<Map<String, String>>): RemoteExtras? {
    val head = headOf(rows) ?: return null
    val match = head[RemoteWire.COL_MATCH]?.takeIf { it in RemoteWire.EXTRAS_MATCHES } ?: return null
    val variant = head[RemoteWire.COL_VARIANT] ?: ""
    if (variant.isNotEmpty() && !RemoteWire.isValidExtrasVariant(variant)) return null
    val variants = RemoteWire.decodeList(head[RemoteWire.COL_VARIANTS] ?: "")
    if (variants.any { !RemoteWire.isValidExtrasVariant(it) }) return null
    val recordedRaw = head[RemoteWire.COL_RECORDED]
    val recorded = when {
        recordedRaw.isNullOrEmpty() -> 0
        else -> recordedRaw.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    }
    return RemoteExtras(
        match = match,
        folder = head[RemoteWire.COL_FOLDER] ?: "",
        variant = variant,
        variants = variants,
        header = RemoteWire.decodeText(head[RemoteWire.COL_HEADER] ?: ""),
        commit = head[RemoteWire.COL_COMMIT] ?: "",
        suggested = RemoteWire.decodeText(head[RemoteWire.COL_SUGGESTED] ?: ""),
        helperBlock = head[RemoteWire.COL_HELPER_BLOCK] ?: "",
        protectionFailed = head[RemoteWire.COL_PROTECTION_FAILED] == "1",
        recorded = recorded,
        currentHomeLabel = RemoteWire.decodeText(head[RemoteWire.COL_CURRENT_HOME_LABEL] ?: ""),
        rows = itemsOf(rows).mapNotNull(::parseExtrasRow),
    )
}

private fun parseExtrasRow(row: Map<String, String>): RemoteExtrasRow? {
    val pkg = row[RemoteWire.COL_PKG]?.takeIf { PackageNames.isValid(it) } ?: return null
    val kind = row[RemoteWire.COL_ROW_KIND]?.takeIf { it in RemoteWire.EXTRAS_ROW_KINDS } ?: return null
    return RemoteExtrasRow(
        pkg = pkg,
        label = RemoteWire.decodeText(row[RemoteWire.COL_LABEL] ?: ""),
        kind = kind,
        selectable = row[RemoteWire.COL_SELECTABLE] == "1",
        optional = row[RemoteWire.COL_OPTIONAL] == "1",
        homeFlag = row[RemoteWire.COL_HOME_FLAG] == "1",
        homeBlocked = row[RemoteWire.COL_HOME_BLOCKED] == "1",
        failed = row[RemoteWire.COL_FAILED] ?: "",
    )
}

/**
 * Parses `recovery` rows (head only). An unknown non-empty notice degrades to empty, so the
 * page shows nothing rather than a code it cannot explain.
 */
fun parseRecovery(rows: List<Map<String, String>>): RemoteRecovery? {
    val head = headOf(rows) ?: return null
    val noticeRaw = head[RemoteWire.COL_NOTICE] ?: ""
    return RemoteRecovery(
        canEnable = head[RemoteWire.COL_CAN_ENABLE] == "1",
        enabled = head[RemoteWire.COL_ENABLED] == "1",
        pendingRevoke = head[RemoteWire.COL_PENDING_REVOKE] == "1",
        fireOs = head[RemoteWire.COL_FIRE_OS] == "1",
        notice = noticeRaw.takeIf { it in RemoteWire.RECOVERY_NOTICES } ?: "",
    )
}

/**
 * Parses `apps` rows: one head with the Auto-optimize mode plus one item per app. Null when
 * the head is missing or its mode is unknown (a cold TV reads as loading and is read again);
 * an app row with an invalid package is dropped, like a bad Check-up finding. The head's
 * learned columns and floor are null when an older TV does not send them; the page then hides the row.
 */
fun parseApps(rows: List<Map<String, String>>): RemoteApps? {
    val head = headOf(rows) ?: return null
    val mode = head[RemoteWire.COL_MODE]?.takeIf { it in RemoteWire.APPS_MODES } ?: return null
    return RemoteApps(
        mode = mode,
        rows = itemsOf(rows).mapNotNull(::parseAppRow),
        learned = when (head[RemoteWire.COL_LEARNED]) {
            RemoteWire.AUTO_LEARNED_ON -> true
            RemoteWire.AUTO_LEARNED_OFF -> false
            else -> null
        },
        learnedAvailable = when (head[RemoteWire.COL_LEARNED_AVAILABLE]) {
            "yes" -> true
            "no" -> false
            else -> null
        },
        floor = head[RemoteWire.COL_COMPILE_FLOOR]?.takeIf { it in RemoteWire.FLOOR_TOKENS },
    )
}

private fun parseAppRow(row: Map<String, String>): RemoteAppRow? {
    val pkg = row[RemoteWire.COL_PKG]?.takeIf { PackageNames.isValid(it) } ?: return null
    val phase = row[RemoteWire.COL_PHASE]?.takeIf { it in RemoteWire.APPS_PHASES } ?: return null
    val lastMs = row.optLong(RemoteWire.COL_LAST_MS) ?: return null
    val lastModeRaw = row[RemoteWire.COL_LAST_MODE] ?: ""
    val lastMode = when {
        lastModeRaw.isEmpty() -> null
        lastModeRaw == "speed" || lastModeRaw == "speed-profile" -> lastModeRaw
        else -> return null
    }
    val badgeRaw = row[RemoteWire.COL_BADGE] ?: ""
    val badge = when {
        badgeRaw.isEmpty() -> null
        badgeRaw in RemoteWire.APP_BADGES -> badgeRaw
        else -> return null
    }
    return RemoteAppRow(
        pkg = pkg,
        label = RemoteWire.decodeText(row[RemoteWire.COL_LABEL] ?: ""),
        sideloaded = row[RemoteWire.COL_SIDELOADED] == "1",
        kept = row[RemoteWire.COL_BOX] == "1",
        phase = phase,
        lastMs = lastMs.value,
        lastMode = lastMode,
        badge = badge,
    )
}

/**
 * Parses `history` rows (items only): one entry per Auto-optimize record, newest first.
 * Unknown codes stay raw and read as the generic line; free text never crosses.
 */
fun parseHistory(rows: List<Map<String, String>>): List<RemoteHistoryItem>? =
    rows.filter { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM }.map { row ->
        val ms = row[RemoteWire.COL_MS]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        RemoteHistoryItem(
            pkg = row[RemoteWire.COL_PKG]?.takeIf { PackageNames.isValid(it) } ?: return null,
            label = RemoteWire.decodeText(row[RemoteWire.COL_LABEL] ?: ""),
            ms = ms,
            ok = row[RemoteWire.COL_OK] == "1",
            code = row[RemoteWire.COL_CODE] ?: "",
        )
    }

/**
 * Parses one `app` head row. Null when the row is missing or malformed; unknown numbers
 * and share states fail the parse so the page never shows a code it cannot explain.
 */
fun parseAppDetail(rows: List<Map<String, String>>): RemoteAppDetail? {
    val head = headOf(rows) ?: return null
    val badgeRaw = head[RemoteWire.COL_BADGE] ?: ""
    val badge = when {
        badgeRaw.isEmpty() -> null
        badgeRaw in RemoteWire.APP_BADGES -> badgeRaw
        else -> return null
    }
    val beforeMs = head.optLong(RemoteWire.COL_BEFORE_MS) ?: return null
    val afterMs = head.optLong(RemoteWire.COL_AFTER_MS) ?: return null
    val runs = head.optInt(RemoteWire.COL_RUNS) ?: return null
    val verdictRaw = head[RemoteWire.COL_VERDICT] ?: ""
    val verdict = when {
        verdictRaw.isEmpty() -> null
        verdictRaw in RemoteWire.APP_VERDICTS -> verdictRaw
        else -> return null
    }
    val gainLow = head.optInt(RemoteWire.COL_GAIN_LOW) ?: return null
    val gainHigh = head.optInt(RemoteWire.COL_GAIN_HIGH) ?: return null
    val beforeFilterRaw = head[RemoteWire.COL_BEFORE_FILTER] ?: ""
    val beforeFilter = when {
        beforeFilterRaw.isEmpty() -> null
        beforeFilterRaw in RemoteWire.KNOWN_COMPILER_FILTERS -> beforeFilterRaw
        else -> return null
    }
    val afterFilterRaw = head[RemoteWire.COL_AFTER_FILTER] ?: ""
    val afterFilter = when {
        afterFilterRaw.isEmpty() -> null
        afterFilterRaw in RemoteWire.KNOWN_COMPILER_FILTERS -> afterFilterRaw
        else -> return null
    }
    val share = head[RemoteWire.COL_SHARE]?.takeIf { it in RemoteWire.SHARE_STATES } ?: return null
    val modeOverrideRaw = head[RemoteWire.COL_MODE_OVERRIDE] ?: ""
    val modeOverride = when {
        modeOverrideRaw.isEmpty() -> null
        modeOverrideRaw in RemoteWire.APP_MODE_CHOICES -> modeOverrideRaw
        else -> return null
    }
    val autoModeRaw = head[RemoteWire.COL_AUTO_MODE] ?: ""
    val autoMode = when {
        autoModeRaw.isEmpty() -> null
        autoModeRaw == RemoteWire.APP_MODE_SPEED || autoModeRaw == RemoteWire.APP_MODE_SPEED_PROFILE -> autoModeRaw
        else -> return null
    }
    val autoReasonRaw = head[RemoteWire.COL_AUTO_REASON] ?: ""
    val autoReason = when {
        autoReasonRaw.isEmpty() -> null
        autoReasonRaw in RemoteWire.AUTO_REASONS -> autoReasonRaw
        else -> return null
    }
    val autoTvs = head.optInt(RemoteWire.COL_AUTO_TVS) ?: return null
    val compileRaw = head[RemoteWire.COL_COMPILE_STATE]
    val compileState = when {
        compileRaw == null -> RemoteWire.COMPILE_STATE_UNKNOWN
        compileRaw.isEmpty() -> null
        compileRaw in RemoteWire.COMPILE_STATE_TOKENS -> compileRaw
        else -> RemoteWire.COMPILE_STATE_UNKNOWN
    }
    val readRaw = head[RemoteWire.COL_STATE_READ_MS]
    val stateReadMs = if (readRaw.isNullOrEmpty()) null else readRaw.toLongOrNull()?.takeIf { it >= 0 }
    return RemoteAppDetail(
        badge = badge,
        kept = head[RemoteWire.COL_KEPT] == "1",
        leftAlone = head[RemoteWire.COL_LEFT_ALONE] == "1",
        beforeMs = beforeMs.value,
        afterMs = afterMs.value,
        runs = runs.value,
        verdict = verdict,
        gainLow = gainLow.value,
        gainHigh = gainHigh.value,
        beforeFilter = beforeFilter,
        afterFilter = afterFilter,
        stale = head[RemoteWire.COL_STALE] == "1",
        launchable = head[RemoteWire.COL_LAUNCHABLE] == "1",
        homeSection = head[RemoteWire.COL_HOME_SECTION] == "1",
        share = share,
        modeOverride = modeOverride,
        autoMode = autoMode,
        autoReason = autoReason,
        autoTvs = autoTvs.value,
        compileState = compileState,
        stateReadMs = stateReadMs,
    )
}

/** One History row for the open app. Unknown tokens are null. */
data class RemoteOp(
    val atMs: Long,
    val op: String?,
    val mode: String?,
    val result: String?,
    val elapsedMs: Long?,
    val before: String?,
    val after: String?,
    val freeBefore: Long?,
    val freeAfter: Long?,
) {
    /** Free-space change, or null when either reading is missing. */
    val freeDelta: Long? get() = if (freeBefore != null && freeAfter != null) freeAfter - freeBefore else null
}

/**
 * Parses `/ops` rows. A row without a usable time is dropped. Missing columns and unknown
 * tokens become null, which the page shows as unknown.
 */
fun parseOps(rows: List<Map<String, String>>): List<RemoteOp> =
    rows.filter { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM }.mapNotNull(::parseOp)

private fun parseOp(row: Map<String, String>): RemoteOp? {
    val atMs = row[RemoteWire.COL_AT_MS]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    fun token(raw: String?, allowed: Set<String>): String? = when {
        raw.isNullOrEmpty() -> null
        raw in allowed -> raw
        else -> null
    }
    fun bytes(key: String): Long? {
        val raw = row[key]
        if (raw.isNullOrEmpty()) return null
        return raw.toLongOrNull()?.takeIf { it >= 0 }
    }
    return RemoteOp(
        atMs = atMs,
        op = token(row[RemoteWire.COL_OP], RemoteWire.OP_TOKENS),
        mode = row[RemoteWire.COL_MODE]?.takeIf { it == "speed" || it == "speed-profile" },
        result = token(row[RemoteWire.COL_RESULT], RemoteWire.OP_RESULT_TOKENS),
        elapsedMs = row[RemoteWire.COL_ELAPSED_MS]?.toLongOrNull()?.takeIf { it >= 0 },
        before = token(row[RemoteWire.COL_BEFORE], RemoteWire.COMPILE_STATE_TOKENS),
        after = token(row[RemoteWire.COL_AFTER], RemoteWire.COMPILE_STATE_TOKENS),
        freeBefore = bytes(RemoteWire.COL_FREE_BEFORE),
        freeAfter = bytes(RemoteWire.COL_FREE_AFTER),
    )
}

/** One Storage list row. Null byte counts are unknown, never zero. */
data class RemoteStorageRow(
    val pkg: String,
    val name: String,
    val sideloaded: Boolean,
    val kept: Boolean,
    val appBytes: Long?,
    val dataBytes: Long?,
    val cacheBytes: Long?,
)

/**
 * The Storage list. [state] is a [RemoteWire.STORAGE_STATES] token, or `unknown` when the
 * head's state is missing or not one of those. [tier] is null when missing or unknown.
 */
data class RemoteStorage(
    val state: String,
    val freeBytes: Long?,
    val totalBytes: Long?,
    val tier: String?,
    val usagePage: Boolean,
    val rows: List<RemoteStorageRow>,
)

/**
 * Parses `/storage`. A missing head is null. A missing or unknown state token reads as `unknown`.
 * Item rows with a bad package are dropped. Unknown size tokens (non-numbers) are null.
 */
fun parseStorage(rows: List<Map<String, String>>): RemoteStorage? {
    val head = headOf(rows) ?: return null
    val stateRaw = head[RemoteWire.COL_STATE]
    val state = when {
        stateRaw != null && stateRaw in RemoteWire.STORAGE_STATES -> stateRaw
        else -> RemoteWire.COMPILE_STATE_UNKNOWN
    }
    val tierRaw = head[RemoteWire.COL_TIER]
    val tier = tierRaw?.takeIf { it in RemoteWire.TIER_TOKENS }
    fun bytes(row: Map<String, String>, key: String): Long? {
        val raw = row[key]
        if (raw.isNullOrEmpty()) return null
        return raw.toLongOrNull()?.takeIf { it >= 0 }
    }
    val items = itemsOf(rows).mapNotNull { row ->
        val pkg = row[RemoteWire.COL_PKG]?.takeIf { PackageNames.isValid(it) } ?: return@mapNotNull null
        RemoteStorageRow(
            pkg = pkg,
            name = RemoteWire.decodeText(row[RemoteWire.COL_NAME] ?: ""),
            sideloaded = row[RemoteWire.COL_SIDELOADED] == "1",
            kept = row[RemoteWire.COL_KEPT] == "1",
            appBytes = bytes(row, RemoteWire.COL_APP_BYTES),
            dataBytes = bytes(row, RemoteWire.COL_DATA_BYTES),
            cacheBytes = bytes(row, RemoteWire.COL_CACHE_BYTES),
        )
    }
    return RemoteStorage(
        state = state,
        freeBytes = bytes(head, RemoteWire.COL_FREE_BYTES),
        totalBytes = bytes(head, RemoteWire.COL_TOTAL_BYTES),
        tier = tier,
        usagePage = head[RemoteWire.COL_USAGE_PAGE] == "1",
        rows = items,
    )
}

/** Whether a not-installed source offers an install: none, one file, or needs a file filter first. */
enum class SourceInstall { NONE, READY, PICK_FILE }

/** One source list import's result: added, already followed, and everything skipped or refused. */
data class SourcesImportSummary(
    val added: Int,
    val alreadyFollowed: Int,
    /** File skips plus TV refusals plus entries that didn't fit or failed. */
    val skipped: Int,
    val filtersDropped: Int,
)

/** One Update sources row from the TV: which release address it checks for one app. */
data class RemoteSource(
    val id: String,
    /** Lowercase `SourceKind` name (`github`, `gitlab`, `forgejo`, `fdroid_repo`, `direct_url`). */
    val sourceKind: String,
    val url: String,
    val pkg: String?,
    /** A `RemoteWire.SOURCE_*` state (`unchecked`, `ok`, `error`). */
    val state: String,
    val latest: String?,
    val prerelease: Boolean,
    val filter: String?,
    val lastCheckMs: Long?,
    /** A `ResolveError` code, or null when the last check did not fail. */
    val error: String?,
    /** What `/sources` says about installing this source's app; `NONE` on older TVs. */
    val install: SourceInstall = SourceInstall.NONE,
    /** Whether this source installs verified updates without asking; false on TVs below api 6. */
    val auto: Boolean = false,
)

/**
 * One not-installed source's install offer from `/source_offer`: the file the companion
 * downloads, checks and installs, then asks the TV to link. Null fields are empty columns;
 * [versionName] is null when the source names no version, as direct links do.
 */
data class SourceOffer(
    val id: String,
    val versionName: String?,
    val versionCode: Long?,
    val downloadUrl: String,
    val sha256: String?,
    val size: Long?,
    val signers: Set<String>,
    val pkg: String?,
)

/** Lowercase `SourceKind` names, the only values a `source_kind` column carries. */
private val SOURCE_KINDS: Set<String> = SourceKind.entries.map { it.name.lowercase() }.toSet()

/**
 * Parses `sources` rows (items only): one entry per source in store order. Null for a blank
 * answer is handled by the caller (blank is an empty list: there is no head row); a row with
 * a bad id, state, pre-release flag, check time or kind is dropped, like a bad Check-up finding.
 */
fun parseSources(rows: List<Map<String, String>>): List<RemoteSource> =
    rows.filter { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM }.mapNotNull(::parseSource)

private fun parseSource(row: Map<String, String>): RemoteSource? {
    val id = row[RemoteWire.COL_ID]?.takeIf { RemoteWire.isValidSourceId(it) } ?: return null
    val sourceKind = row[RemoteWire.COL_SOURCE_KIND]?.takeIf { it in SOURCE_KINDS } ?: return null
    val state = row[RemoteWire.COL_STATE]
        ?.takeIf {
            it == RemoteWire.SOURCE_UNCHECKED || it == RemoteWire.SOURCE_OK || it == RemoteWire.SOURCE_ERROR
        } ?: return null
    val prerelease = when (row[RemoteWire.COL_PRERELEASE]) {
        "1" -> true
        "0" -> false
        else -> return null
    }
    // TVs below api 6 send no `auto` column: that reads as off, never as a bad row.
    val auto = when (row[RemoteWire.COL_AUTO]) {
        "1" -> true
        "0", null, "" -> false
        else -> return null
    }
    val lastCheckRaw = row[RemoteWire.COL_LAST_CHECK] ?: ""
    val lastCheckMs = when {
        lastCheckRaw.isEmpty() -> null
        else -> lastCheckRaw.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    }
    return RemoteSource(
        id = id,
        sourceKind = sourceKind,
        url = RemoteWire.decodeText(row[RemoteWire.COL_URL] ?: ""),
        pkg = row[RemoteWire.COL_PKG]?.ifEmpty { null },
        state = state,
        latest = row[RemoteWire.COL_LATEST]?.ifEmpty { null }?.let(RemoteWire::decodeText),
        prerelease = prerelease,
        filter = row[RemoteWire.COL_FILTER]?.ifEmpty { null },
        lastCheckMs = lastCheckMs,
        error = row[RemoteWire.COL_ERROR]?.ifEmpty { null },
        install = when (row[RemoteWire.COL_INSTALL]) {
            RemoteWire.INSTALL_READY -> SourceInstall.READY
            RemoteWire.INSTALL_PICK_FILE -> SourceInstall.PICK_FILE
            else -> SourceInstall.NONE
        },
        auto = auto,
    )
}

/**
 * Parses one `/source_offer` row (items only): the file a not-installed source offers, or null
 * when there is none. Every column is checked strictly: a bad id, download address,
 * checksum, size, signer or package fails the whole offer, so the companion never installs
 * what the TV did not describe exactly. A blank version name reads as null, for direct
 * links, which name no version until the file is downloaded.
 */
fun parseSourceOffer(rows: List<Map<String, String>>): SourceOffer? {
    val row = rows.firstOrNull { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM } ?: return null
    val id = row[RemoteWire.COL_ID]?.takeIf { RemoteWire.isValidSourceId(it) } ?: return null
    val versionName = row[RemoteWire.COL_VERSION_NAME]?.let(RemoteWire::decodeText)?.ifEmpty { null }
    val versionCode = when (val raw = row[RemoteWire.COL_VERSION_CODE] ?: "") {
        "" -> null
        else -> raw.toLongOrNull()?.takeIf { it > 0 } ?: return null
    }
    val downloadUrl = row[RemoteWire.COL_DOWNLOAD_URL]?.let(RemoteWire::decodeText)?.takeIf(::isOfferUrl)
        ?: return null
    val sha256 = when (val raw = row[RemoteWire.COL_SHA256] ?: "") {
        "" -> null
        else -> raw.takeIf { SHA256_HEX.matches(it) } ?: return null
    }
    val size = when (val raw = row[RemoteWire.COL_SIZE] ?: "") {
        "" -> null
        else -> raw.toLongOrNull()?.takeIf { it > 0 } ?: return null
    }
    val signers = when (val raw = row[RemoteWire.COL_SIGNERS] ?: "") {
        "" -> emptySet()
        else -> raw.split(";").map { it.takeIf { SHA256_HEX.matches(it) } ?: return null }.toSet()
    }
    val pkg = when (val raw = row[RemoteWire.COL_PKG] ?: "") {
        "" -> null
        else -> raw.takeIf { PackageNames.isValid(it) } ?: return null
    }
    return SourceOffer(
        id = id,
        versionName = versionName,
        versionCode = versionCode,
        downloadUrl = downloadUrl,
        sha256 = sha256,
        size = size,
        signers = signers,
        pkg = pkg,
    )
}

private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

/** True when [url] is a plain printable ASCII `https` address without user info. */
private fun isOfferUrl(url: String): Boolean {
    if (url.length > 2048 || url.any { it !in ' '..'~' }) return false
    return try {
        val parsed = java.net.URI(url)
        parsed.scheme == "https" && parsed.userInfo == null && parsed.host != null
    } catch (_: Exception) {
        false
    }
}

/** Parses `about` rows (head only): the launch reading and sharing switches. */
fun parseAbout(rows: List<Map<String, String>>): RemoteAbout? {
    val head = headOf(rows) ?: return null
    return RemoteAbout(
        readingOff = head[RemoteWire.COL_READING_OFF] == "1",
        shareLaunches = head[RemoteWire.COL_SHARE_LAUNCHES] == "1",
    )
}

/**
 * Parses `jobs` rows (items only): one entry per remote-visible job slot. Null when a row is
 * malformed; an empty list means idle (no row without a prior running means idle).
 * `failed_count` is a phase 2 column: missing or empty reads as null, non-numeric fails the row.
 */
fun parseJobs(rows: List<Map<String, String>>): List<RemoteJob>? =
    rows.filter { it[RemoteWire.COL_KIND] == RemoteWire.KIND_ITEM }.map { row ->
        val failedRaw = row[RemoteWire.COL_FAILED_COUNT]
        val failedCount = when {
            failedRaw.isNullOrEmpty() -> null
            else -> failedRaw.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        }
        RemoteJob(
            topic = row[RemoteWire.COL_TOPIC]?.takeIf { it.isNotEmpty() } ?: return null,
            action = row[RemoteWire.COL_ACTION]?.takeIf { it.isNotEmpty() } ?: return null,
            running = when (row[RemoteWire.COL_STATE]) {
                RemoteWire.JOB_RUNNING -> true
                RemoteWire.JOB_DONE -> false
                else -> return null
            },
            code = row[RemoteWire.COL_CODE] ?: "",
            bytes = row[RemoteWire.COL_BYTES]?.ifEmpty { null }?.toLongOrNull(),
            count = row[RemoteWire.COL_COUNT]?.ifEmpty { null }?.toIntOrNull(),
            failedCount = failedCount,
        )
    }

/**
 * A byte count in the TV's 1000-based rule ([tools/DeviceInfo.formatBytes]): whole megabytes
 * below 1 GB, gigabytes at one decimal from 1 GB, in the current locale's digits.
 */
fun remoteBytes(bytes: Long): UiText {
    val b = bytes.coerceAtLeast(0L)
    if (b < 1_000_000_000L) return UiText.Res(Res.string.tv_bytes_mb, listOf((b / 1_000_000L).toInt()))
    return UiText.Res(Res.string.tv_bytes_gb, listOf(UiText.Decimal(b / 1_000_000_000.0, 1)))
}

/** The compiled date an app row stamps its last compile with ("12 May 2026"), like the TV's card. */
expect fun formatMediumDate(epochMs: Long): String

/** The clock time the Check-up card stamps its result with ("14:05"), like the TV's card. */
expect fun formatClockTime(epochMs: Long): String

/** The weekday and clock time the Free up space card stamps its last run with. */
expect fun formatWeekdayClockTime(epochMs: Long): String
