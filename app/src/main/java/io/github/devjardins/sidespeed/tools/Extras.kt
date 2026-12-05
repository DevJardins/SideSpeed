package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.compile.PackageName
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.uiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Google TV stock launchers that block the Home switcher while still enabled. */
val GoogleTvStockLauncherPkgs = setOf(
    "com.google.android.apps.tv.launcherx",
    "com.google.android.tvlauncher",
    "com.google.android.leanbacklauncher",
)

fun homeCouldntChangeMessage(currentHomePkg: String?): UiText = UiText.Res(
    if (currentHomePkg != null && currentHomePkg in GoogleTvStockLauncherPkgs) {
        R.string.tools_home_couldnt_change_google_tv
    } else {
        R.string.tools_home_couldnt_change
    },
)

sealed interface ExtrasMatchResult {
    data object NoList : ExtrasMatchResult
    data object Ambiguous : ExtrasMatchResult
    data class Matched(val folderId: String, val variants: List<ExtrasListMeta>) : ExtrasMatchResult
    data class Suggested(
        val folderId: String,
        val variants: List<ExtrasListMeta>,
        val tvHeader: String,
    ) : ExtrasMatchResult
}

/** Lowercase whole-word tokens: any run of non-letters/digits is a separator. */
internal fun extrasHeaderTokens(text: String): List<String> =
    text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** True when [needle]'s tokens appear consecutively inside [haystack]'s tokens. */
internal fun extrasHeaderContains(haystack: String, needle: String): Boolean {
    val needleTokens = extrasHeaderTokens(needle)
    if (needleTokens.isEmpty()) return false
    val hayTokens = extrasHeaderTokens(haystack)
    if (hayTokens.size < needleTokens.size) return false
    return (0..hayTokens.size - needleTokens.size).any { i ->
        hayTokens.subList(i, i + needleTokens.size) == needleTokens
    }
}

/** True when an extras entry is an accessibility/screen-reader package or carries a re-enable caveat. */
internal fun ExtrasEntry.hasCautionNote(): Boolean {
    val n = note.lowercase()
    val p = pkg.lowercase()
    return "talkback" in p || "accessibility" in p || "screen reader" in n || "re-enable" in n
}

enum class ExtrasRowKind { On, Off, NotInstalled, Protected }

data class ExtrasRow(
    val entry: ExtrasEntry,
    val label: String,
    val kind: ExtrasRowKind,
    val selectable: Boolean,
    val checked: Boolean,
    val caption: UiText?,
    val failedLine: UiText? = null,
)

data class ProtectionFacts(
    val settingsHandlers: Set<String>,
    val tvInputHardware: Set<String>,
    /** The keyboard the TV uses now; turning it off would leave no way to type. */
    val activeKeyboard: String? = null,
    val activeWebView: String? = null,
    /** Currently enabled accessibility services (e.g. screen readers); turning them off disables active assistive tools. */
    val activeAccessibility: Set<String> = emptySet(),
)

sealed interface ExtrasActionResult {
    data object Busy : ExtrasActionResult
    data object InvalidSelection : ExtrasActionResult
    data object ProtectionCheckFailed : ExtrasActionResult
    data class HelperBlocked(val stop: ExtrasRunStop) : ExtrasActionResult
    data class Done(
        val succeeded: Int,
        val failed: Int,
        val failedByPkg: Map<String, UiText>,
        val stop: ExtrasRunStop?,
    ) : ExtrasActionResult
}

data class ExtrasRunOutcome(
    val turnedOff: Int,
    val failed: Int,
    val failedByPkg: Map<String, UiText> = emptyMap(),
)

data class ExtrasRestoreOutcome(
    val restored: Int,
    val failed: Int,
    val failedByPkg: Map<String, UiText> = emptyMap(),
)

data class ExtrasTurnOnOutcome(
    val turnedOn: Int,
    val failed: Int,
    val failedByPkg: Map<String, UiText> = emptyMap(),
)

internal fun formatOutcome(countRes: Int, count: Int, failed: Int): UiText {
    val head = UiText.Plural(countRes, count, listOf(count))
    if (failed <= 0) return head
    return uiText(
        R.string.extras_outcome_with_failed,
        head,
        UiText.Plural(R.plurals.extras_failed_count, failed, listOf(failed)),
    )
}

fun formatRunOutcome(o: ExtrasRunOutcome): UiText =
    formatOutcome(R.plurals.extras_turned_off, o.turnedOff, o.failed)

fun formatRestoreOutcome(o: ExtrasRestoreOutcome): UiText =
    formatOutcome(R.plurals.extras_turned_back_on, o.restored, o.failed)

fun formatTurnOnOutcome(o: ExtrasTurnOnOutcome): UiText =
    formatOutcome(R.plurals.extras_turned_on, o.turnedOn, o.failed)

internal fun displayLabel(label: String?, pkg: String): String {
    if (label.isNullOrBlank()) return pkg
    val trimmed = label.trim()
    if (!trimmed.contains(' ') && trimmed.contains('.')) return pkg
    return trimmed
}

/** PackageManager facts the extras screen needs; all testable without a device. */
interface ExtrasQueries {
    fun labelOf(pkg: String): String?
    fun isInstalled(pkg: String): Boolean
    /** null when the query failed. */
    fun settingsHandlerPackages(): Set<String>?
    /** null when the query failed. */
    fun tvInputHardwarePackages(): Set<String>?
    /** Package of the current default keyboard, or null when none is set or it can't be read. */
    fun activeKeyboardPackage(): String?
    /** Package the system uses for WebView, if available on this TV. */
    fun activeWebViewPackage(): String?
    /** Packages with an enabled accessibility service on this TV; null when the read failed. */
    fun activeAccessibilityPackages(): Set<String>?
}

interface ExtrasDisableCommands {
    suspend fun disablePackage(pkg: String): ToolResult<Unit>
    suspend fun enablePackage(pkg: String): ToolResult<Unit>
    suspend fun disabledPackages(): ToolResult<Set<String>>
}

data class ExtrasRefreshResult(
    val rows: List<ExtrasRow>,
    val recordedCount: Int,
    val protectionCheckFailed: Boolean,
    val helperMessage: UiText?,
)

class Extras(
    private val index: ExtrasIndex,
    private val loadEntries: (ExtrasListMeta) -> List<ExtrasEntry>,
    private val queries: ExtrasQueries,
    private val commands: ExtrasDisableCommands,
    private val store: ToolsStore,
    private val homeCurrent: suspend () -> HomeComponent?,
    private val ownPackage: String,
    private val forcedFolderId: String? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private suspend fun <T> tryAction(action: suspend () -> T): T? {
        if (!mutex.tryLock()) return null
        _busy.value = true
        try {
            return action()
        } finally {
            _busy.value = false
            mutex.unlock()
        }
    }

    suspend fun tryTurnOff(variantId: String, packages: List<String>, device: DeviceMatch): ExtrasActionResult =
        tryAction { changeSelection(variantId, packages, device, ExtrasRowKind.On) } ?: ExtrasActionResult.Busy

    suspend fun tryTurnOn(variantId: String, packages: List<String>, device: DeviceMatch): ExtrasActionResult =
        tryAction { changeSelection(variantId, packages, device, ExtrasRowKind.Off) } ?: ExtrasActionResult.Busy

    suspend fun tryRestoreEverything(): ExtrasActionResult = tryAction {
        val (outcome, stop) = restoreEverything()
        ExtrasActionResult.Done(outcome.restored, outcome.failed, outcome.failedByPkg, stop)
    } ?: ExtrasActionResult.Busy

    suspend fun tryDecideSuggestion(accept: Boolean, folderId: String, device: DeviceMatch): Boolean? = tryAction {
        val suggested = effectiveMatch(device) as? ExtrasMatchResult.Suggested ?: return@tryAction false
        if (suggested.folderId != folderId) return@tryAction false
        if (accept) acceptSuggestion(folderId) else dismissSuggestion(folderId)
        true
    }

    private suspend fun effectiveMatch(device: DeviceMatch): ExtrasMatchResult =
        when (val match = match(device.manufacturer, device.model, device.device)) {
            is ExtrasMatchResult.Suggested -> when (match.folderId) {
                in dismissedSuggestions() -> ExtrasMatchResult.NoList
                in acceptedSuggestions() -> ExtrasMatchResult.Matched(match.folderId, match.variants)
                else -> match
            }
            else -> match
        }

    private suspend fun changeSelection(
        variantId: String,
        packages: List<String>,
        device: DeviceMatch,
        from: ExtrasRowKind,
    ): ExtrasActionResult {
        val matched = effectiveMatch(device) as? ExtrasMatchResult.Matched
            ?: return ExtrasActionResult.InvalidSelection
        val meta = matched.variants.firstOrNull { it.variant == variantId }
            ?: return ExtrasActionResult.InvalidSelection
        if (packages.isEmpty() || packages.size > 100) return ExtrasActionResult.InvalidSelection
        val selected = packages.toSet()
        if (selected.size != packages.size) return ExtrasActionResult.InvalidSelection

        val entries = loadEntries(meta)
        val homePkg = homeCurrent()?.pkg
        val homeFlag = entries.any { it.pkg == homePkg && it.home }
        val facts = loadProtectionFacts() ?: return ExtrasActionResult.ProtectionCheckFailed
        val disabled = when (val result = readDisabledPackages()) {
            is ToolResult.Ok -> result.value
            ToolResult.HelperOutdated -> return ExtrasActionResult.HelperBlocked(ExtrasRunStop.HelperOutdated)
            else -> return ExtrasActionResult.HelperBlocked(ExtrasRunStop.HelperDown)
        }
        val entriesByPkg = entries.associateBy { it.pkg }
        for (pkg in selected) {
            val entry = entriesByPkg[pkg] ?: return ExtrasActionResult.InvalidSelection
            val row = rowFor(entry, disabled, homePkg, homeFlag, facts, emptyMap(), forceNonSelectable = false)
            if (!row.selectable || row.kind != from || PackageName.parse(pkg)?.value != pkg) {
                return ExtrasActionResult.InvalidSelection
            }
        }
        return if (from == ExtrasRowKind.On) {
            val (outcome, stop) = turnOffSelected(selected, entries, disabled, homeFlag, facts, homePkg)
            ExtrasActionResult.Done(outcome.turnedOff, outcome.failed, outcome.failedByPkg, stop)
        } else {
            val (outcome, stop) = turnOnSelected(selected, entries, disabled, facts, homePkg)
            ExtrasActionResult.Done(outcome.turnedOn, outcome.failed, outcome.failedByPkg, stop)
        }
    }

    fun entriesFor(meta: ExtrasListMeta): List<ExtrasEntry> = loadEntries(meta)

    fun homePkgHomeInList(meta: ExtrasListMeta, homePkg: String?): Boolean =
        homePkg != null && loadEntries(meta).any { it.pkg == homePkg && it.home }

    fun match(manufacturer: String, model: String, device: String): ExtrasMatchResult {
        val forceId = forcedFolderId
        if (forceId != null) {
            val variants = index.lists.filter { it.id == forceId }.sortedBy { it.variant }
            return if (variants.isEmpty()) ExtrasMatchResult.NoList
            else ExtrasMatchResult.Matched(forceId, variants)
        }
        val trim = { s: String -> s.trim() }
        val matchedFolders = index.lists
            .mapNotNull { meta ->
                val m = meta.match ?: return@mapNotNull null
                if (trim(manufacturer) == trim(m.manufacturer) &&
                    trim(model) == trim(m.model) &&
                    trim(device) == trim(m.device)
                ) {
                    meta.id
                } else null
            }
            .distinct()
        if (matchedFolders.isNotEmpty()) {
            return when {
                matchedFolders.size > 1 -> ExtrasMatchResult.Ambiguous
                else -> {
                    val id = matchedFolders.single()
                    ExtrasMatchResult.Matched(id, index.lists.filter { it.id == id }.sortedBy { it.variant })
                }
            }
        }
        // No exact match: suggest the list whose free-text header names both
        // Build.DEVICE and Build.MODEL as whole words, in order.
        if (model.isBlank() || device.isBlank()) return ExtrasMatchResult.NoList
        val suggestedIds = index.lists
            .filter { extrasHeaderContains(it.tv, device) && extrasHeaderContains(it.tv, model) }
            .map { it.id }
            .distinct()
        if (suggestedIds.size != 1) return ExtrasMatchResult.NoList
        val id = suggestedIds.single()
        val variants = index.lists.filter { it.id == id }.sortedBy { it.variant }
        return ExtrasMatchResult.Suggested(id, variants, variants.first().tv)
    }

    /** Folder ids the user rejected from the suggestion prompt. */
    suspend fun dismissedSuggestions(): Set<String> = store.extrasDismissedSuggestions.first()

    suspend fun dismissSuggestion(folderId: String) = store.addExtrasDismissedSuggestion(folderId)

    /** Folder ids the user accepted from the suggestion prompt. */
    suspend fun acceptedSuggestions(): Set<String> = store.extrasAcceptedSuggestions.first()

    suspend fun acceptSuggestion(folderId: String) = store.addExtrasAcceptedSuggestion(folderId)

    suspend fun readDisabledPackages(): ToolResult<Set<String>> =
        withContext(ioDispatcher) { commands.disabledPackages() }

    suspend fun loadProtectionFacts(): ProtectionFacts? = withContext(ioDispatcher) {
        val settings = queries.settingsHandlerPackages() ?: return@withContext null
        val tvInput = queries.tvInputHardwarePackages() ?: return@withContext null
        val webView = try {
            queries.activeWebViewPackage()
        } catch (_: RuntimeException) {
            return@withContext null
        }
        val accessibility = queries.activeAccessibilityPackages() ?: return@withContext null
        ProtectionFacts(
            settings,
            tvInput,
            queries.activeKeyboardPackage(),
            webView,
            accessibility,
        )
    }

    suspend fun refresh(
        meta: ExtrasListMeta,
        failedByPkg: Map<String, UiText> = emptyMap(),
    ): ExtrasRefreshResult {
        val disabledResult = withContext(ioDispatcher) { commands.disabledPackages() }
        when (disabledResult) {
            is ToolResult.HelperDown ->
                return ExtrasRefreshResult(emptyList(), 0, protectionCheckFailed = false, helperMessage = HELPER_DOWN_MSG)
            is ToolResult.HelperOutdated ->
                return ExtrasRefreshResult(emptyList(), 0, protectionCheckFailed = false, helperMessage = HELPER_OUTDATED_MSG)
            is ToolResult.Refused, is ToolResult.Failed ->
                return ExtrasRefreshResult(emptyList(), 0, protectionCheckFailed = false, helperMessage = HELPER_DOWN_MSG)
            is ToolResult.Ok -> { /* continue */ }
        }
        val disabled = disabledResult.value
        val facts = loadProtectionFacts()
        val protectionFailed = facts == null
        val rows = rows(meta, disabled, facts, failedByPkg, forceNonSelectable = protectionFailed)
        val recorded = store.extrasDisabled.first().size
        return ExtrasRefreshResult(rows, recorded, protectionFailed, helperMessage = null)
    }

    suspend fun rows(
        meta: ExtrasListMeta,
        disabled: Set<String>,
        facts: ProtectionFacts?,
        failedByPkg: Map<String, UiText> = emptyMap(),
        forceNonSelectable: Boolean = false,
    ): List<ExtrasRow> {
        val home = homeCurrent()
        val homePkg = home?.pkg
        val homePkgHomeInList = meta.let { loadEntries(it).any { e -> e.pkg == homePkg && e.home } }
        val entries = loadEntries(meta)
        return entries.map { entry ->
            rowFor(entry, disabled, homePkg, homePkgHomeInList, facts, failedByPkg, forceNonSelectable)
        }
    }

    private fun rowFor(
        entry: ExtrasEntry,
        disabled: Set<String>,
        homePkg: String?,
        homePkgHomeInList: Boolean,
        facts: ProtectionFacts?,
        failedByPkg: Map<String, UiText>,
        forceNonSelectable: Boolean,
    ): ExtrasRow {
        val label = displayLabel(queries.labelOf(entry.pkg), entry.pkg)
        val failedLine = failedByPkg[entry.pkg]
        if (isProtected(entry.pkg, entry.setup, homePkg, facts)) {
            return ExtrasRow(entry, label, ExtrasRowKind.Protected, selectable = false, checked = false, caption = null, failedLine)
        }
        if (!queries.isInstalled(entry.pkg)) {
            return ExtrasRow(entry, label, ExtrasRowKind.NotInstalled, selectable = false, checked = false, caption = null, failedLine)
        }
        if (entry.pkg in disabled) {
            val caption = if (entry.home) UiText.Res(R.string.extras_row_home_caption) else listCaption(entry)
            return ExtrasRow(
                entry,
                label,
                ExtrasRowKind.Off,
                selectable = !forceNonSelectable,
                checked = false,
                caption = caption,
                failedLine,
            )
        }
        val (selectable, homeCaption) = homeRowSelectable(entry, homePkg, homePkgHomeInList)
        val effectiveSelectable = selectable && !forceNonSelectable
        val caption = if (entry.home) homeCaption else listCaption(entry)
        return ExtrasRow(
            entry,
            label,
            ExtrasRowKind.On,
            selectable = effectiveSelectable,
            checked = false,
            caption = caption,
            failedLine = failedLine,
        )
    }

    private fun listCaption(entry: ExtrasEntry): UiText =
        if (entry.optional || entry.hasCautionNote()) UiText.Res(R.string.extras_row_optional_caption)
        else UiText.Res(R.string.extras_row_safe_caption)

    private fun homeRowSelectable(
        entry: ExtrasEntry,
        homePkg: String?,
        homePkgHomeInList: Boolean,
    ): Pair<Boolean, UiText?> {
        if (!entry.home) return true to null
        val captionHome = UiText.Res(R.string.extras_row_home_caption)
        val captionBlocked = UiText.Res(R.string.extras_row_home_blocked)
        if (homePkg == null) return false to captionBlocked
        if (entry.pkg == homePkg) return false to captionBlocked
        if (homePkgHomeInList) return false to captionBlocked
        return true to captionHome
    }

    fun isProtected(
        pkg: String,
        setupFlag: Boolean,
        homePkg: String? = null,
        facts: ProtectionFacts? = null,
    ): Boolean {
        if (ExtrasSafety.isCore(pkg)) return true
        if (setupFlag) return true
        if (pkg == ownPackage) return true
        if (homePkg != null && pkg == homePkg) return true
        if (facts != null) {
            if (pkg in facts.settingsHandlers) return true
            if (pkg in facts.tvInputHardware) return true
            if (pkg == facts.activeKeyboard) return true
            if (pkg == facts.activeWebView) return true
            if (pkg in facts.activeAccessibility) return true
        }
        return false
    }

    suspend fun turnOffSelected(
        selectedPkgs: Set<String>,
        entries: List<ExtrasEntry>,
        disabledBefore: Set<String>,
        homePkgHomeInList: Boolean,
        facts: ProtectionFacts,
    ): Pair<ExtrasRunOutcome, ExtrasRunStop?> =
        turnOffSelected(selectedPkgs, entries, disabledBefore, homePkgHomeInList, facts, homeCurrent()?.pkg)

    private suspend fun turnOffSelected(
        selectedPkgs: Set<String>,
        entries: List<ExtrasEntry>,
        disabledBefore: Set<String>,
        homePkgHomeInList: Boolean,
        facts: ProtectionFacts,
        homePkg: String?,
    ): Pair<ExtrasRunOutcome, ExtrasRunStop?> {
        var turnedOff = 0
        var failed = 0
        val entryByPkg = entries.associateBy { it.pkg }
        val failedByPkg = mutableMapOf<String, UiText>()
        for (pkg in selectedPkgs) {
            val entry = entryByPkg[pkg] ?: continue
            if (pkg in disabledBefore) continue
            if (!rowFor(entry, disabledBefore, homePkg, homePkgHomeInList, facts, failedByPkg, forceNonSelectable = false).selectable) {
                continue
            }
            if (isProtected(pkg, entry.setup, homePkg, facts)) continue
            if (PackageName.parse(pkg) == null) continue
            when (val result = commands.disablePackage(pkg)) {
                is ToolResult.Ok -> {
                    store.addExtrasDisabled(DisabledRecord(pkg, nowMs()))
                    turnedOff++
                }
                is ToolResult.HelperDown -> return ExtrasRunOutcome(turnedOff, failed, failedByPkg) to ExtrasRunStop.HelperDown
                is ToolResult.HelperOutdated -> return ExtrasRunOutcome(turnedOff, failed, failedByPkg) to ExtrasRunStop.HelperOutdated
                is ToolResult.Refused -> {
                    failedByPkg[pkg] = UiText.Res(R.string.extras_row_refused)
                    failed++
                }
                is ToolResult.Failed -> {
                    failedByPkg[pkg] = UiText.Raw(result.message.lineSequence().firstOrNull().orEmpty())
                    failed++
                }
            }
        }
        return ExtrasRunOutcome(turnedOff, failed, failedByPkg.toMap()) to null
    }

    suspend fun turnOnSelected(
        selectedPkgs: Set<String>,
        entries: List<ExtrasEntry>,
        disabledBefore: Set<String>,
        facts: ProtectionFacts,
    ): Pair<ExtrasTurnOnOutcome, ExtrasRunStop?> =
        turnOnSelected(selectedPkgs, entries, disabledBefore, facts, homeCurrent()?.pkg)

    private suspend fun turnOnSelected(
        selectedPkgs: Set<String>,
        entries: List<ExtrasEntry>,
        disabledBefore: Set<String>,
        facts: ProtectionFacts,
        homePkg: String?,
    ): Pair<ExtrasTurnOnOutcome, ExtrasRunStop?> {
        var turnedOn = 0
        var failed = 0
        val entryByPkg = entries.associateBy { it.pkg }
        val recorded = store.extrasDisabled.first().map { it.pkg }.toSet()
        val failedByPkg = mutableMapOf<String, UiText>()
        for (pkg in selectedPkgs) {
            val entry = entryByPkg[pkg] ?: continue
            if (pkg !in disabledBefore) continue
            if (isProtected(pkg, entry.setup, homePkg, facts)) continue
            if (PackageName.parse(pkg) == null) continue
            when (val result = commands.enablePackage(pkg)) {
                is ToolResult.Ok -> {
                    if (pkg in recorded) store.removeExtrasDisabled(pkg)
                    turnedOn++
                }
                is ToolResult.HelperDown -> return ExtrasTurnOnOutcome(turnedOn, failed, failedByPkg) to ExtrasRunStop.HelperDown
                is ToolResult.HelperOutdated -> return ExtrasTurnOnOutcome(turnedOn, failed, failedByPkg) to ExtrasRunStop.HelperOutdated
                is ToolResult.Refused -> {
                    failedByPkg[pkg] = UiText.Res(R.string.extras_row_refused)
                    failed++
                }
                is ToolResult.Failed -> {
                    failedByPkg[pkg] = UiText.Raw(result.message.lineSequence().firstOrNull().orEmpty())
                    failed++
                }
            }
        }
        return ExtrasTurnOnOutcome(turnedOn, failed, failedByPkg.toMap()) to null
    }

    suspend fun restoreEverything(): Pair<ExtrasRestoreOutcome, ExtrasRunStop?> {
        val recorded = store.extrasDisabled.first().sortedByDescending { it.atMs }
        var restored = 0
        var failed = 0
        val failedByPkg = mutableMapOf<String, UiText>()
        for (rec in recorded) {
            if (PackageName.parse(rec.pkg) == null) continue
            when (val result = commands.enablePackage(rec.pkg)) {
                is ToolResult.Ok -> {
                    store.removeExtrasDisabled(rec.pkg)
                    restored++
                }
                is ToolResult.HelperDown -> return ExtrasRestoreOutcome(restored, failed, failedByPkg) to ExtrasRunStop.HelperDown
                is ToolResult.HelperOutdated -> return ExtrasRestoreOutcome(restored, failed, failedByPkg) to ExtrasRunStop.HelperOutdated
                is ToolResult.Refused -> {
                    failedByPkg[rec.pkg] = UiText.Res(R.string.extras_row_refused)
                    failed++
                }
                is ToolResult.Failed -> {
                    failedByPkg[rec.pkg] = UiText.Raw(result.message.lineSequence().firstOrNull().orEmpty())
                    failed++
                }
            }
        }
        return ExtrasRestoreOutcome(restored, failed, failedByPkg.toMap()) to null
    }

    suspend fun recordedCount(): Int = store.extrasDisabled.first().size

    companion object {
        val HELPER_DOWN_MSG: UiText = UiText.Res(R.string.tools_helper_down)
        val HELPER_OUTDATED_MSG: UiText = UiText.Res(R.string.tools_helper_outdated)
        val PROTECTION_CHECK_FAILED_MSG: UiText = UiText.Res(R.string.extras_protection_check_failed)
    }
}

enum class ExtrasRunStop { HelperDown, HelperOutdated }
