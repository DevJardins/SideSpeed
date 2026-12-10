package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.remote.RemoteAppRow
import io.github.devjardins.sidespeed.companion.remote.SourceListExportFile
import io.github.devjardins.sidespeed.companion.remote.RemoteApps
import io.github.devjardins.sidespeed.companion.remote.RemoteSource
import io.github.devjardins.sidespeed.companion.remote.SourceInstall
import io.github.devjardins.sidespeed.companion.remote.TvPageState
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.remoteJobKey
import io.github.devjardins.sidespeed.companion.remote.sourceJobKey
import io.github.devjardins.sidespeed.companion.remote.sourcePill
import io.github.devjardins.sidespeed.companion.remote.sourceTitle
import io.github.devjardins.sidespeed.companion.remote.sourceUrlProblemText
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_loading
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_sources_add
import io.github.devjardins.sidespeed.companion.resources.tv_sources_add_new
import io.github.devjardins.sidespeed.companion.resources.tv_sources_auto
import io.github.devjardins.sidespeed.companion.resources.tv_sources_auto_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_sources_address
import io.github.devjardins.sidespeed.companion.resources.tv_sources_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_sources_check_all
import io.github.devjardins.sidespeed.companion.resources.tv_sources_check_now
import io.github.devjardins.sidespeed.companion.resources.tv_sources_choose_app
import io.github.devjardins.sidespeed.companion.resources.tv_sources_empty
import io.github.devjardins.sidespeed.companion.resources.tv_sources_export_list
import io.github.devjardins.sidespeed.companion.resources.tv_sources_filter
import io.github.devjardins.sidespeed.companion.resources.tv_sources_filter_error
import io.github.devjardins.sidespeed.companion.resources.tv_sources_filter_none
import io.github.devjardins.sidespeed.companion.resources.tv_sources_filter_save
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_list
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_list_filters
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_running
import io.github.devjardins.sidespeed.companion.resources.tv_sources_import_summary
import io.github.devjardins.sidespeed.companion.resources.tv_sources_install
import io.github.devjardins.sidespeed.companion.resources.tv_sources_install_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_sources_install_pick_file
import io.github.devjardins.sidespeed.companion.resources.tv_sources_no_own_apps
import io.github.devjardins.sidespeed.companion.resources.tv_sources_prereleases
import io.github.devjardins.sidespeed.companion.resources.tv_sources_prereleases_caveat
import io.github.devjardins.sidespeed.companion.resources.tv_sources_remove
import io.github.devjardins.sidespeed.companion.resources.tv_sources_remove_confirm
import io.github.devjardins.sidespeed.companion.resources.tv_sources_supported_kinds
import io.github.devjardins.sidespeed.companion.resources.tv_sources_title
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.sources.AssetGlob
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.SourceKind
import io.github.devjardins.sidespeed.sources.SourceUrl
import io.github.devjardins.sidespeed.sources.SourceUrlResult
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import org.jetbrains.compose.resources.stringResource

/** Example release address shown inside the empty address field: an address, so left-to-right and untranslated. */
internal const val SOURCES_URL_EXAMPLE = "https://github.com/owner/app"

/**
 * Update sources: the TV's release addresses, an add section with an app picker and an address
 * field, and one card per source with its pre-release switch, file filter, check and remove.
 * Reads through [TvRemoteController.showSources] on the same verified session as the TV page.
 */
@Composable
fun TvSourcesPage(
    tvId: String,
    tvName: String,
    controller: TvRemoteController,
    onBack: () -> Unit,
    onInstallFromSource: (tvId: String, sourceId: String) -> Unit,
    onImportSourceList: (tvId: String) -> Unit,
    onExportSourceList: (tvId: String, file: SourceListExportFile) -> Unit,
) {
    val state by controller.state.collectAsState()
    val s = state
    // Keyed on api too: a resume or restore resets the page state, and sources can only be read
    // once the status read has set api again.
    val api = s?.api
    LaunchedEffect(tvId, api) {
        if (api == null) return@LaunchedEffect
        controller.showSources()
        if (controller.state.value?.apps == null) controller.refreshApps()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(stringResource(Res.string.tv_sources_title), onBack = onBack) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sourcesBusy(s)) SsSpinner()
                SsButton(
                    stringResource(Res.string.tv_sources_check_all),
                    { controller.checkSource(null) },
                    enabled = !sourcesBusy(s),
                )
            }
        }
        if (s == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@Column
        }
        s.error?.let {
            SsText(it.resolve(), Ss.body.copy(color = Ss.dangerText))
        }
        if (!s.loading && (s.api ?: 0) < RemoteWire.API_LEVEL_SOURCES) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@Column
        }
        val sources = s.sources ?: run {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@Column
        }
        s.notices[remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.ACTION_SOURCES_CHECK)]?.let {
            SsText(it.resolve(), Ss.body.copy(color = noticeColor(it)))
        }
        SsText(stringResource(Res.string.tv_sources_caveat), Ss.body)
        SourcesAddCard(s, controller)
        SourceListRow(s, controller, onImportSourceList, onExportSourceList)
        if (sources.isEmpty()) {
            SsCard { SsText(stringResource(Res.string.tv_sources_empty), Ss.body) }
        } else {
            for (source in sources) {
                SourceCard(source, s, controller, onInstallFromSource)
            }
        }
    }
}

/** True while a sources action or check is running. */
private fun sourcesBusy(s: TvPageState?): Boolean {
    if (s == null) return false
    val prefix = remoteJobKey(RemoteWire.TOPIC_SOURCES, "")
    return s.running.any { it.startsWith(prefix) }
}

/** The sideloaded apps the add section offers, without SideSpeed's own packages. */
internal fun sourcePickerApps(rows: List<RemoteAppRow>): List<RemoteAppRow> =
    rows.filter { it.sideloaded && it.pkg !in SideSpeedPackages.ALL }

/** The add section: which installed app an address belongs to, the address, and the Add button. */
@Composable
private fun ColumnScope.SourcesAddCard(s: TvPageState, controller: TvRemoteController) {
    val ownApps = s.apps?.let { sourcePickerApps(it.rows) } ?: emptyList()
    var pickedPkg by remember(s.sourcesAdded) { mutableStateOf<String?>(null) }
    var forNewApp by remember(s.sourcesAdded) { mutableStateOf(false) }
    var address by remember(s.sourcesAdded) { mutableStateOf("") }
    val canAddNew = (s.api ?: 0) >= RemoteWire.API_LEVEL_INSTALLS
    val picked = ownApps.firstOrNull { it.pkg == pickedPkg }
    val problem = if (address.isEmpty()) {
        null
    } else {
        sourceUrlProblemText(SourceUrl.parse(address), if (forNewApp) null else picked?.pkg)
            ?.let { stringResource(it) }
    }
    val addKey = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.METHOD_SOURCE_ADD)
    val addNewKey = sourceJobKey(RemoteWire.METHOD_SOURCE_ADD_NEW, "new")
    val busy = addKey in s.running || addNewKey in s.running
    val canAdd = address.isNotEmpty() && problem == null && (forNewApp || picked != null)
    SsCard {
        SsText(stringResource(Res.string.tv_sources_choose_app), Ss.heading)
        if (ownApps.isEmpty() && !canAddNew) {
            SsText(stringResource(Res.string.tv_sources_no_own_apps), Ss.body)
        } else {
            SsEqualTiles(
                tiles = ownApps.map { app ->
                    SsEqualTile(
                        label = app.label.ifEmpty { app.pkg },
                        onClick = {
                            pickedPkg = app.pkg
                            forNewApp = false
                        },
                        enabled = !busy,
                        selected = !forNewApp && app.pkg == picked?.pkg,
                    )
                } + if (canAddNew) {
                    listOf(
                        SsEqualTile(
                            label = stringResource(Res.string.tv_sources_add_new),
                            onClick = {
                                forNewApp = true
                                pickedPkg = null
                            },
                            enabled = !busy,
                            selected = forNewApp,
                        ),
                    )
                } else {
                    emptyList()
                },
            )
        }
        SsText(stringResource(Res.string.tv_sources_address), Ss.caption)
        SsTextField(address, { address = it }, SOURCES_URL_EXAMPLE, ltr = true)
        SsText(stringResource(Res.string.tv_sources_supported_kinds), Ss.caption)
        problem?.let { SsText(it, Ss.body.copy(color = Ss.dangerText)) }
        SsButton(
            stringResource(Res.string.tv_sources_add),
            onClick = {
                val ok = SourceUrl.parse(address) as? SourceUrlResult.Ok ?: return@SsButton
                if (forNewApp) {
                    controller.addSourceNew(ok.url)
                } else {
                    picked?.let { controller.addSource(it.pkg, ok.url) }
                }
            },
            primary = true,
            enabled = canAdd && !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        s.notices[addKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        s.notices[addNewKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}

/** Import a source list file and export the TV's sources as one, below the add card. */
@Composable
private fun ColumnScope.SourceListRow(
    s: TvPageState,
    controller: TvRemoteController,
    onImportSourceList: (tvId: String) -> Unit,
    onExportSourceList: (tvId: String, file: SourceListExportFile) -> Unit,
) {
    val importKey = remoteJobKey(RemoteWire.TOPIC_SOURCES, TvRemoteController.ACTION_SOURCE_LIST_IMPORT)
    val exportKey = remoteJobKey(RemoteWire.TOPIC_SOURCES, TvRemoteController.ACTION_SOURCE_LIST_EXPORT)
    val exportSkippedKey =
        remoteJobKey(RemoteWire.TOPIC_SOURCES, TvRemoteController.ACTION_SOURCE_LIST_EXPORT_SKIPPED)
    val importing = importKey in s.running
    val file = controller.sourceListExport()
    SsCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(Res.string.tv_sources_import_list),
                onClick = { onImportSourceList(s.tvId) },
                enabled = !importing,
                modifier = Modifier.weight(1f),
            )
            SsButton(
                stringResource(Res.string.tv_sources_export_list),
                onClick = { file?.let { onExportSourceList(s.tvId, it) } },
                enabled = file != null && file.saved > 0,
                modifier = Modifier.weight(1f),
            )
        }
        if (importing) {
            SsText(stringResource(Res.string.tv_sources_import_running), Ss.body)
        }
        s.sourcesImport?.let { summary ->
            SsText(
                stringResource(
                    Res.string.tv_sources_import_summary,
                    summary.added,
                    summary.alreadyFollowed,
                    summary.skipped,
                ),
                Ss.body,
            )
            if (summary.filtersDropped > 0) {
                SsText(
                    stringResource(Res.string.tv_sources_import_list_filters, summary.filtersDropped),
                    Ss.body,
                )
            }
        }
        s.notices[importKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        s.notices[exportKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        s.notices[exportSkippedKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
}

/** One followed source: its app, address, state pill, pre-releases, filter, check and remove. */
@Composable
private fun ColumnScope.SourceCard(
    source: RemoteSource,
    s: TvPageState,
    controller: TvRemoteController,
    onInstallFromSource: (tvId: String, sourceId: String) -> Unit,
) {
    val currentFilter = source.filter ?: ""
    var filterDraft by remember(source.id, currentFilter) { mutableStateOf(currentFilter) }
    var confirmRemove by remember(source.id) { mutableStateOf(false) }
    val filterValid = filterDraft.isEmpty() || AssetGlob.isValid(filterDraft)
    val setKey = sourceJobKey(RemoteWire.METHOD_SOURCE_SET, source.id)
    val removeKey = sourceJobKey(RemoteWire.METHOD_SOURCE_REMOVE, source.id)
    val linkKey = sourceJobKey(RemoteWire.METHOD_SOURCE_LINK, source.id)
    val checkKey = remoteJobKey(RemoteWire.TOPIC_SOURCES, RemoteWire.ACTION_SOURCES_CHECK)
    val setting = setKey in s.running
    val removing = removeKey in s.running
    val checking = checkKey in s.running
    SsCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SsText(
                sourceAppLabel(source, s.apps).resolve(), Ss.heading, Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            SsSignalBadge(sourcePill(source).resolve(), tone = sourcePillTone(source))
        }
        SsText(UiText.Ltr(sourceHostPath(source.url)).resolve(), Ss.caption)
        when (source.install) {
            SourceInstall.READY -> {
                SsButton(
                    stringResource(Res.string.tv_sources_install),
                    onClick = { onInstallFromSource(s.tvId, source.id) },
                    enabled = !setting && !removing,
                )
                SsText(stringResource(Res.string.tv_sources_install_caveat), Ss.caption)
            }
            SourceInstall.PICK_FILE -> {
                SsText(stringResource(Res.string.tv_sources_install_pick_file), Ss.caption)
            }
            SourceInstall.NONE -> {}
        }
        s.notices[linkKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        SsSwitchRow(
            stringResource(Res.string.tv_sources_prereleases),
            checked = source.prerelease,
            enabled = !setting && !removing,
            onChange = { controller.setSourcePrerelease(source.id, it) },
        )
        SsText(stringResource(Res.string.tv_sources_prereleases_caveat), Ss.caption)
        // Auto-update only applies to an installed app, never to a direct file
        // link; either one without has nothing to update.
        if (showAutoUpdateSwitch(source, s.api ?: 0, installedLabel(source, s))) {
            SsSwitchRow(
                stringResource(Res.string.tv_sources_auto),
                checked = source.auto,
                enabled = !setting && !removing,
                onChange = { controller.setSourceAuto(source.id, it) },
            )
            SsText(stringResource(Res.string.tv_sources_auto_caveat), Ss.caption)
        }
        SsText(stringResource(Res.string.tv_sources_filter), Ss.caption)
        SsTextField(filterDraft, { filterDraft = it }, stringResource(Res.string.tv_sources_filter_none), ltr = true)
        if (!filterValid) {
            SsText(
                stringResource(Res.string.tv_sources_filter_error),
                Ss.body.copy(color = Ss.dangerText),
            )
        }
        SsEqualTiles(
            tiles = listOf(
                SsEqualTile(
                    label = stringResource(Res.string.tv_sources_filter_save),
                    onClick = { controller.setSourceFilter(source.id, filterDraft) },
                    enabled = filterDraft != currentFilter && filterValid && !setting && !removing,
                ),
                SsEqualTile(
                    label = stringResource(Res.string.tv_sources_check_now),
                    onClick = { controller.checkSource(source.id) },
                    enabled = !checking && !removing,
                ),
                SsEqualTile(
                    label = stringResource(Res.string.tv_sources_remove),
                    onClick = { confirmRemove = true },
                    style = SsButtonStyle.DANGER,
                    enabled = !removing,
                ),
            ),
            columns = 3,
        )
        s.notices[setKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
        s.notices[removeKey]?.let { SsText(it.resolve(), Ss.body.copy(color = noticeColor(it))) }
    }
    SsModalSheet(
        visible = confirmRemove,
        onDismiss = { confirmRemove = false },
        title = stringResource(Res.string.tv_sources_remove_confirm),
        closeLabel = stringResource(Res.string.common_cancel),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(Res.string.tv_sources_remove),
                {
                    confirmRemove = false
                    controller.removeSource(source.id)
                },
                style = SsButtonStyle.DANGER,
            )
            SsButton(stringResource(Res.string.common_cancel), { confirmRemove = false })
        }
    }
}

/**
 * True when the source's card shows the Auto-update switch: the TV reports
 * remote-control level 6, the source is not a direct file link (the runner
 * never auto-updates those), and its app is installed and sideloaded.
 */
internal fun showAutoUpdateSwitch(source: RemoteSource, api: Int, installedLabel: String?): Boolean =
    api >= RemoteWire.API_LEVEL_AUTO && installedLabel != null &&
        !source.sourceKind.equals(SourceKind.DIRECT_URL.name, ignoreCase = true)

/** The pill tone of one source row: green for a found release, red for a failed check. */
private fun sourcePillTone(source: RemoteSource): SsSignalTone = when {
    source.state == RemoteWire.SOURCE_ERROR && source.error == ResolveError.RATE_LIMITED.code ->
        SsSignalTone.AMBER
    source.state == RemoteWire.SOURCE_ERROR -> SsSignalTone.RED
    source.latest != null -> SsSignalTone.GREEN
    else -> SsSignalTone.NEUTRAL
}

/** One source's app label: its TV label, else its package, else its address host and path. */
/**
 * The installed sideloaded app's label for this source, or null when the app isn't installed or
 * came from a store: the TV refuses auto-update for those, so the switch never shows.
 */
private fun installedLabel(source: RemoteSource, s: TvPageState): String? =
    source.pkg?.let { pkg -> s.apps?.rows?.firstOrNull { it.pkg == pkg && it.sideloaded }?.label }
        ?.takeIf { it.isNotEmpty() }

private fun sourceAppLabel(source: RemoteSource, apps: RemoteApps?): UiText {
    val label = source.pkg?.let { pkg -> apps?.rows?.firstOrNull { it.pkg == pkg }?.label }
        ?.takeIf { it.isNotEmpty() }
    return when {
        label != null -> UiText.Fsi(label)
        source.pkg != null -> UiText.Ltr(source.pkg)
        else -> UiText.Ltr(sourceTitle(source.url))
    }
}

/** The host and path of [url] without its query, or [url] when it has no host. */
private fun sourceHostPath(url: String): String {
    val afterScheme = url.substringAfter("://", "")
    if (afterScheme.isEmpty()) return url
    val host = afterScheme.substringBefore('/').substringBefore('?')
    if (host.isEmpty() || '.' !in host) return url
    val path = afterScheme.substringAfter('/', "").substringBefore('?').trimEnd('/')
    return if (path.isEmpty()) host else "$host/$path"
}
