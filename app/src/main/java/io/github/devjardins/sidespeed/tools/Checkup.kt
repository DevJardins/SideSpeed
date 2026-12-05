package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.maintenance.isStale
import io.github.devjardins.sidespeed.status.StatusBadge
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText

enum class Severity { NEEDS_ACTION, RECOMMENDED, INFO }
enum class FindingId { STORAGE_LOW, OPTIMIZE_LOST, OPTIMIZE_FAILED, RESTORE_PENDING, RESTART_RECOVERY, UPDATES }
enum class FixAction { CLEAN_UP, OPTIMIZE_NOW, RETRY_FAILED, RESTORE_APP, OPEN_REBOOT_RECOVERY, OPEN_MY_APPS }

data class Finding(
    val id: FindingId, val severity: Severity,
    val title: UiText, val evidence: UiText, val effect: UiText, val caveat: UiText?,
    val fix: FixAction, val safeForFixAll: Boolean,
)

data class Snapshot(
    val freeBytes: Long?, val totalBytes: Long?,
    val optimizationLost: List<String>,   // app labels
    val badgesReadable: Boolean,
    val gaveUpApps: List<String>,         // app labels
    val restorePendingLabel: String?,
    val updateCount: Int,
    val recoveryFailed: Boolean,
)

sealed interface CheckupResult {
    data object AllGood : CheckupResult
    data class Findings(val items: List<Finding>, val incomplete: Boolean) : CheckupResult
}

const val STORAGE_NEEDS_ACTION_BYTES = 500_000_000L
const val STORAGE_RECOMMENDED_BYTES = 1_000_000_000L

fun assess(s: Snapshot): CheckupResult {
    val items = mutableListOf<Finding>()
    val free = s.freeBytes
    if (free != null && free < STORAGE_RECOMMENDED_BYTES) {
        val severity =
            if (free < STORAGE_NEEDS_ACTION_BYTES) Severity.NEEDS_ACTION else Severity.RECOMMENDED
        val evidence = if (s.totalBytes != null) {
            uiText(R.string.checkup_storage_evidence, formatBytes(free), formatBytes(s.totalBytes))
        } else {
            uiText(R.string.checkup_storage_evidence_free, formatBytes(free))
        }
        items += Finding(
            id = FindingId.STORAGE_LOW, severity = severity,
            title = uiText(R.string.checkup_storage_title),
            evidence = evidence,
            effect = uiText(R.string.checkup_storage_effect),
            caveat = uiText(R.string.checkup_storage_caveat),
            fix = FixAction.CLEAN_UP, safeForFixAll = true,
        )
    }
    if (s.optimizationLost.isNotEmpty()) {
        items += Finding(
            id = FindingId.OPTIMIZE_LOST, severity = Severity.RECOMMENDED,
            title = UiText.Plural(
                R.plurals.checkup_lost_title,
                s.optimizationLost.size,
                listOf(s.optimizationLost.size),
            ),
            evidence = appList(s.optimizationLost),
            effect = uiText(R.string.checkup_lost_effect),
            caveat = null,
            fix = FixAction.OPTIMIZE_NOW, safeForFixAll = true,
        )
    }
    if (s.gaveUpApps.isNotEmpty()) {
        items += Finding(
            id = FindingId.OPTIMIZE_FAILED, severity = Severity.RECOMMENDED,
            title = UiText.Plural(
                R.plurals.checkup_failed_title,
                s.gaveUpApps.size,
                listOf(s.gaveUpApps.size),
            ),
            evidence = appList(s.gaveUpApps),
            effect = uiText(R.string.checkup_failed_effect),
            caveat = uiText(R.string.checkup_failed_caveat),
            fix = FixAction.RETRY_FAILED, safeForFixAll = true,
        )
    }
    if (s.restorePendingLabel != null) {
        items += Finding(
            id = FindingId.RESTORE_PENDING, severity = Severity.RECOMMENDED,
            title = uiText(R.string.checkup_restore_title),
            evidence = uiText(
                R.string.checkup_restore_evidence,
                UiText.Raw(s.restorePendingLabel),
            ),
            effect = uiText(R.string.checkup_restore_effect),
            caveat = null,
            fix = FixAction.RESTORE_APP, safeForFixAll = true,
        )
    }
    if (s.recoveryFailed) {
        items += Finding(
            id = FindingId.RESTART_RECOVERY, severity = Severity.RECOMMENDED,
            title = uiText(R.string.checkup_autostart_helper_title),
            evidence = uiText(R.string.checkup_recovery_evidence),
            effect = uiText(R.string.checkup_recovery_effect),
            caveat = null,
            fix = FixAction.OPEN_REBOOT_RECOVERY, safeForFixAll = false,
        )
    }
    if (s.updateCount > 0) {
        items += Finding(
            id = FindingId.UPDATES, severity = Severity.INFO,
            title = UiText.Plural(
                R.plurals.checkup_updates_title,
                s.updateCount,
                listOf(s.updateCount),
            ),
            evidence = uiText(R.string.checkup_updates_evidence),
            effect = uiText(R.string.checkup_updates_effect),
            caveat = null,
            fix = FixAction.OPEN_MY_APPS, safeForFixAll = false,
        )
    }
    items.sortWith(compareBy({ it.severity.ordinal }, { it.id.ordinal }))
    if (items.isEmpty() && s.badgesReadable) return CheckupResult.AllGood
    return CheckupResult.Findings(items, incomplete = !s.badgesReadable)
}

private val fixAllActions =
    listOf(FixAction.CLEAN_UP, FixAction.RESTORE_APP, FixAction.RETRY_FAILED, FixAction.OPTIMIZE_NOW)

fun fixAllOrder(items: List<Finding>): List<Finding> =
    items.filter { it.safeForFixAll }.sortedBy { fixAllActions.indexOf(it.fix) }

fun reviewCount(result: CheckupResult): Int = when (result) {
    CheckupResult.AllGood -> 0
    is CheckupResult.Findings -> result.items.count { it.severity != Severity.INFO }
}

fun toolsTileStatus(result: CheckupResult?): UiText = when {
    result == null -> uiText(R.string.home_status_tools)
    result is CheckupResult.AllGood -> uiText(R.string.home_status_tools_ok)
    result is CheckupResult.Findings && result.items.any { it.severity == Severity.NEEDS_ACTION } ->
        uiText(R.string.home_status_tools_needs_action)
    result is CheckupResult.Findings && reviewCount(result) > 0 ->
        UiText.Plural(
            R.plurals.home_status_tools_review,
            reviewCount(result),
            listOf(reviewCount(result)),
        )
    result is CheckupResult.Findings && result.incomplete ->
        uiText(R.string.home_status_tools_incomplete)
    else -> uiText(R.string.home_status_tools_ok)
}

fun appList(labels: List<String>): UiText {
    if (labels.size <= 3) return UiText.Raw(labels.joinToString(", "))
    val rest = labels.size - 3
    return uiText(
        R.string.checkup_apps_more,
        UiText.Raw(labels.take(3).joinToString(", ")),
        UiText.Integer(rest.toLong()),
    )
}

fun lostOptimization(app: AppEntry, last: LastCompile?, badge: StatusBadge?): Boolean {
    if (last == null || isStale(app, last)) return false
    return badge == StatusBadge.NEEDS_RECOMPILE ||
        (badge == StatusBadge.SPEED_PROFILE && last.mode == CompileMode.SPEED)
}
