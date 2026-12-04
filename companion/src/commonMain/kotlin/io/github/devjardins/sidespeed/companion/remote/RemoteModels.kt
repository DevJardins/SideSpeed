package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_gb
import io.github.devjardins.sidespeed.companion.resources.tv_bytes_mb
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.remote.RemoteWire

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
    /** Actions running: "refresh", "fix_all", fix tokens. */
    val running: Set<String> = emptySet(),
    /** Per action, shown under its button for 4 s. */
    val notices: Map<String, UiText> = emptyMap(),
    val loading: Boolean = false,
    /** Can't reach / not trusted / needs update. */
    val error: UiText? = null,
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

/** The clock time the Check-up card stamps its result with ("14:05"), like the TV's card. */
expect fun formatClockTime(epochMs: Long): String
