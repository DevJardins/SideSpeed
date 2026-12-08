package io.github.devjardins.sidespeed.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.apps.AppSource as InstalledAppSource
import io.github.devjardins.sidespeed.sources.AppSource
import io.github.devjardins.sidespeed.sources.ResolveError
import io.github.devjardins.sidespeed.sources.SourceActions
import io.github.devjardins.sidespeed.sources.SourceAddOutcome
import io.github.devjardins.sidespeed.sources.SourceState
import io.github.devjardins.sidespeed.sources.SourceStore
import io.github.devjardins.sidespeed.sources.addOutcomeMessage
import io.github.devjardins.sidespeed.sources.assetFilterMessage
import io.github.devjardins.sidespeed.sources.eligibleApps
import io.github.devjardins.sidespeed.sources.sourceHostPath
import io.github.devjardins.sidespeed.sources.sourceRowPill
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.CardShape
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsDimens
import io.github.devjardins.sidespeed.ui.theme.SsRow
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSignalBadge
import io.github.devjardins.sidespeed.ui.theme.SsSwitchRow
import io.github.devjardins.sidespeed.ui.theme.SsType
import io.github.devjardins.sidespeed.ui.theme.bleed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHECK_TIMEOUT_MS = 30_000L

/** Example release address shown inside the empty address field. */
internal const val SOURCES_URL_EXAMPLE = "https://github.com/owner/app"

/** Which step of the Add flow is showing, or null for the source list. */
private sealed interface AddStep {
    data object PickApp : AddStep
    data class EnterUrl(val pkg: String) : AddStep
}

/**
 * The Update sources sub-screen: the person's source list, a two-step Add flow
 * (pick an app, then type its release address), and one detail view per source
 * for pre-releases, the file filter, checking, and removing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcesScreen(
    store: SourceStore,
    actions: SourceActions,
    installedApps: InstalledAppSource,
    ownPackage: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sources by store.sources.collectAsState(initial = emptyList())
    val states by store.states.collectAsState(initial = emptyMap())
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { installedApps.list() }
    }
    val labels = remember(apps) { apps.associate { it.packageName to it.label } }

    var addStep by remember { mutableStateOf<AddStep?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var urlText by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<UiText?>(null) }
    var checkingId by remember { mutableStateOf<String?>(null) }
    var checkBaseline by remember { mutableStateOf<SourceState?>(null) }
    // The row to land on when the detail view or the Add flow closes.
    var pendingFocusId by remember { mutableStateOf<String?>(null) }
    val addFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val urlFieldFocus = remember { FocusRequester() }
    var urlFieldFocused by remember { mutableStateOf(false) }
    val detailPreFocus = remember { FocusRequester() }
    val filterFieldFocus = remember { FocusRequester() }
    var filterFieldFocused by remember { mutableStateOf(false) }
    val checkNowFocus = remember { FocusRequester() }
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    fun rowFocuser(id: String): FocusRequester = rowFocus.getOrPut(id) { FocusRequester() }
    val imeVisible = WindowInsets.isImeVisible

    // The Add button takes focus on the list and on the address step (the text
    // field never takes first focus); the app picker focuses its first row.
    LaunchedEffect(addStep, detailId) {
        if (detailId == null && addStep !is AddStep.PickApp) runCatching { addFocus.requestFocus() }
    }
    // The check runs off in the store: Checking ends when this source's state
    // changes, or after a timeout when the state never moves.
    LaunchedEffect(checkingId, states) {
        val id = checkingId
        if (id != null && states[id] != checkBaseline) checkingId = null
    }
    LaunchedEffect(checkingId) {
        val id = checkingId ?: return@LaunchedEffect
        delay(CHECK_TIMEOUT_MS)
        if (checkingId == id) checkingId = null
    }
    // Back from a detail view or the Add flow lands on the row it came from.
    LaunchedEffect(detailId, addStep, pendingFocusId) {
        val id = pendingFocusId
        if (detailId == null && addStep == null && id != null) {
            pendingFocusId = null
            if (!runCatching { rowFocuser(id).requestFocus() }.getOrDefault(false)) {
                runCatching { addFocus.requestFocus() }
            }
        }
    }

    fun closeToList(focusId: String?) {
        detailId = null
        addStep = null
        urlText = ""
        addError = null
        pendingFocusId = focusId
    }

    BackHandler {
        when {
            detailId != null -> closeToList(detailId)
            addStep != null -> closeToList(null)
            else -> onBack()
        }
    }

    SsScreen {
        val scrollInset = 8.dp
        Column(
            Modifier
                .fillMaxSize()
                .bleed(horizontal = scrollInset, vertical = scrollInset)
                .verticalScroll(rememberScrollState())
                .padding(scrollInset)
                // The text field keeps D-pad up/down for itself, so this parent
                // step moves focus out of it explicitly and consumes the press:
                // handling key-up instead would move twice (default navigation
                // already moved on key-down). The arrows stay with the keyboard
                // while it is open.
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (imeVisible) return@onPreviewKeyEvent false
                    when {
                        addStep is AddStep.EnterUrl && urlFieldFocused -> when (it.key) {
                            Key.DirectionUp -> runCatching { backFocus.requestFocus() }.getOrDefault(false)
                            Key.DirectionDown -> runCatching { addFocus.requestFocus() }.getOrDefault(false)
                            else -> false
                        }
                        detailId != null && filterFieldFocused -> when (it.key) {
                            Key.DirectionUp -> runCatching { detailPreFocus.requestFocus() }.getOrDefault(false)
                            Key.DirectionDown -> runCatching { checkNowFocus.requestFocus() }.getOrDefault(false)
                            else -> false
                        }
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SsButton(
                    stringResource(R.string.common_back),
                    onClick = {
                        when {
                            detailId != null -> closeToList(detailId)
                            addStep != null -> closeToList(null)
                            else -> onBack()
                        }
                    },
                    // Default search skips the text field, so Back names its way
                    // down explicitly while the address step is showing.
                    modifier = Modifier.focusRequester(backFocus).focusProperties {
                        down = if (addStep is AddStep.EnterUrl) urlFieldFocus else FocusRequester.Default
                    },
                )
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.sources_title), style = SsType.Headline, color = SsColors.TextPrimary)
            }
            val detail = detailId?.let { id -> sources.find { it.id == id } }
            when {
                detail != null -> SourceDetail(
                    source = detail,
                    label = labels[detail.packageName] ?: detail.packageName.orEmpty(),
                    state = states[detail.id],
                    checking = checkingId == detail.id,
                    prereleasesFocus = detailPreFocus,
                    filterFieldFocus = filterFieldFocus,
                    onFilterFocused = { filterFieldFocused = it },
                    checkNowFocus = checkNowFocus,
                    onCheck = {
                        checkBaseline = states[detail.id]
                        checkingId = detail.id
                        scope.launch { actions.checkNow(detail.id) }
                    },
                    onPrereleases = { on -> scope.launch { actions.setIncludePrereleases(detail.id, on) } },
                    onFilter = { filter -> scope.launch { actions.setAssetFilter(detail.id, filter) } },
                    onRemove = {
                        scope.launch {
                            actions.remove(detail.id)
                            closeToList(null)
                        }
                    },
                )
                addStep != null -> AddFlow(
                    step = addStep!!,
                    apps = eligibleApps(apps, ownPackage),
                    urlText = urlText,
                    onUrlText = { urlText = it },
                    urlFieldFocus = urlFieldFocus,
                    onUrlFieldFocused = { urlFieldFocused = it },
                    error = addError,
                    onPick = { pkg ->
                        addStep = AddStep.EnterUrl(pkg)
                        urlText = ""
                        addError = null
                    },
                    onAdd = { pkg ->
                        scope.launch {
                            when (val outcome = actions.add(urlText, pkg)) {
                                is SourceAddOutcome.Added -> closeToList(outcome.source.id)
                                else -> {
                                    addError = addOutcomeMessage(outcome)
                                    runCatching { addFocus.requestFocus() }
                                }
                            }
                        }
                    },
                    onCancel = { closeToList(null) },
                    addFocus = addFocus,
                )
                else -> SourceList(
                    sources = sources,
                    labels = labels,
                    states = states,
                    checkingId = checkingId,
                    addFocus = addFocus,
                    rowFocuser = ::rowFocuser,
                    onOpen = { detailId = it },
                    onAdd = {
                        addStep = AddStep.PickApp
                        urlText = ""
                        addError = null
                    },
                )
            }
        }
    }
}

@Composable
private fun SourceList(
    sources: List<AppSource>,
    labels: Map<String, String>,
    states: Map<String, SourceState>,
    checkingId: String?,
    addFocus: FocusRequester,
    rowFocuser: (String) -> FocusRequester,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
) {
    SsButton(
        stringResource(R.string.sources_add),
        style = SsButtonStyle.PRIMARY,
        onClick = onAdd,
        modifier = Modifier.focusRequester(addFocus),
    )
    Text(
        stringResource(R.string.sources_caveat),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    if (sources.isEmpty()) {
        Text(stringResource(R.string.sources_empty), style = SsType.Body, color = SsColors.TextSecondary)
    } else {
        sources.forEach { source ->
            val state = states[source.id]
            val pill = if (checkingId == source.id) {
                UiText.Res(R.string.sources_checking)
            } else {
                sourceRowPill(state)
            }
            SsRow(onClick = { onOpen(source.id) }, modifier = Modifier.fillMaxWidth().focusRequester(rowFocuser(source.id))) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            labels[source.packageName] ?: source.packageName.orEmpty(),
                            style = SsType.Body,
                            color = SsColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            UiText.Ltr(sourceHostPath(source.url)).resolve(),
                            style = SsType.Caption,
                            color = SsColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    SsSignalBadge(pill.resolve(), tone = pillTone(state, checkingId == source.id))
                }
            }
        }
    }
}

private fun pillTone(state: SourceState?, checking: Boolean): SsSignalTone {
    if (checking) return SsSignalTone.NEUTRAL
    if (state == null || (state.lastCheckMs == 0L && state.lastError == null && state.releases.isEmpty())) {
        return SsSignalTone.NEUTRAL
    }
    if (state.lastError != null) {
        return if (state.lastError == ResolveError.RATE_LIMITED) SsSignalTone.AMBER else SsSignalTone.RED
    }
    return SsSignalTone.GREEN
}

@Composable
private fun AddFlow(
    step: AddStep,
    apps: List<AppEntry>,
    urlText: String,
    onUrlText: (String) -> Unit,
    urlFieldFocus: FocusRequester,
    onUrlFieldFocused: (Boolean) -> Unit,
    error: UiText?,
    onPick: (String) -> Unit,
    onAdd: (String) -> Unit,
    onCancel: () -> Unit,
    addFocus: FocusRequester,
) {
    when (step) {
        is AddStep.PickApp -> {
            val firstRowFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { firstRowFocus.requestFocus() } }
            Text(stringResource(R.string.sources_choose_app), style = SsType.Title, color = SsColors.TextPrimary)
            if (apps.isEmpty()) {
                Text(stringResource(R.string.sources_no_apps), style = SsType.Body, color = SsColors.TextSecondary)
            } else {
                apps.forEachIndexed { index, app ->
                    val rowModifier = if (index == 0) {
                        Modifier.fillMaxWidth().focusRequester(firstRowFocus)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                    SsRow(onClick = { onPick(app.packageName) }, modifier = rowModifier) {
                        Text(
                            app.label,
                            style = SsType.Body,
                            color = SsColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        )
                    }
                }
            }
            SsButton(stringResource(R.string.tools_cancel), onClick = onCancel)
        }
        is AddStep.EnterUrl -> {
            Text(stringResource(R.string.sources_type_address), style = SsType.Title, color = SsColors.TextPrimary)
            SsTextField(
                value = urlText,
                onValueChange = onUrlText,
                hint = SOURCES_URL_EXAMPLE,
                focus = urlFieldFocus,
                onFocusedChange = onUrlFieldFocused,
                onDone = { onAdd(step.pkg) },
            )
            Text(
                stringResource(R.string.sources_supported_kinds),
                style = SsType.Caption,
                color = SsColors.TextSecondary,
            )
            error?.let {
                Text(it.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(
                    stringResource(R.string.sources_add),
                    style = SsButtonStyle.PRIMARY,
                    onClick = { onAdd(step.pkg) },
                    modifier = Modifier.focusRequester(addFocus).focusProperties { up = urlFieldFocus },
                )
                SsButton(
                    stringResource(R.string.tools_cancel),
                    onClick = onCancel,
                    modifier = Modifier.focusProperties { up = urlFieldFocus },
                )
            }
        }
    }
}

@Composable
private fun SourceDetail(
    source: AppSource,
    label: String,
    state: SourceState?,
    checking: Boolean,
    prereleasesFocus: FocusRequester,
    filterFieldFocus: FocusRequester,
    onFilterFocused: (Boolean) -> Unit,
    checkNowFocus: FocusRequester,
    onCheck: () -> Unit,
    onPrereleases: (Boolean) -> Unit,
    onFilter: (String?) -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by remember(source.id) { mutableStateOf(false) }
    var filterDraft by remember(source.id) { mutableStateOf(source.assetFilter.orEmpty()) }
    val confirmFocus = remember(source.id) { FocusRequester() }
    LaunchedEffect(confirmRemove) {
        if (confirmRemove) runCatching { confirmFocus.requestFocus() }
    }
    Text(label, style = SsType.Title, color = SsColors.TextPrimary)
    Text(
        UiText.Ltr(source.url).resolve(),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    SsSwitchRow(
        label = stringResource(R.string.sources_detail_prereleases),
        checked = source.includePrereleases,
        onChange = onPrereleases,
        onLabel = stringResource(R.string.tools_reboot_state_on),
        offLabel = stringResource(R.string.tools_reboot_state_off),
        modifier = Modifier.fillMaxWidth().focusRequester(prereleasesFocus),
    )
    Text(
        stringResource(R.string.sources_prereleases_caveat),
        style = SsType.Caption,
        color = SsColors.TextSecondary,
    )
    Text(stringResource(R.string.sources_filter_label), style = SsType.Body, color = SsColors.TextBody)
    val filterError = assetFilterMessage(filterDraft)
    SsTextField(
        value = filterDraft,
        onValueChange = { next ->
            filterDraft = next
            if (next.isEmpty()) onFilter(null) else if (assetFilterMessage(next) == null) onFilter(next)
        },
        hint = stringResource(R.string.sources_filter_none),
        focus = filterFieldFocus,
        onFocusedChange = onFilterFocused,
    )
    filterError?.let {
        Text(it.resolve(), style = SsType.Body, color = SsColors.DangerCardText)
    }
    SsButton(
        if (checking) stringResource(R.string.sources_checking) else stringResource(R.string.sources_check_now),
        enabled = !checking,
        onClick = onCheck,
        modifier = Modifier.focusRequester(checkNowFocus),
    )
    state?.let { SsSignalBadge(sourceRowPill(it).resolve(), tone = pillTone(it, checking)) }
    if (confirmRemove) {
        Text(stringResource(R.string.sources_remove_confirm), style = SsType.Title, color = SsColors.TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(
                stringResource(R.string.sources_remove),
                style = SsButtonStyle.DANGER,
                onClick = onRemove,
                modifier = Modifier.focusRequester(confirmFocus),
            )
            SsButton(stringResource(R.string.tools_cancel), onClick = { confirmRemove = false })
        }
    } else {
        SsButton(
            stringResource(R.string.sources_remove),
            style = SsButtonStyle.DANGER,
            onClick = { confirmRemove = true },
        )
    }
}

/**
 * A TV text field: a focusable bordered box that opens the system IME on OK.
 * Like the setup port field, it never takes first focus: callers focus their
 * primary button instead. The field keeps D-pad up/down for itself and stays
 * out of focus search, so the hosting screen moves focus out of it from a
 * parent key step (watching [onFocusedChange]) and never puts key steps on
 * the field itself, which would hide it from search.
 */
@Composable
private fun SsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    focus: FocusRequester = remember { FocusRequester() },
    onFocusedChange: (Boolean) -> Unit = {},
    onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    focused = it.isFocused
                    onFocusedChange(it.isFocused)
                }
                .border(
                    width = if (focused) SsDimens.FocusRing else 1.dp,
                    color = if (focused) SsColors.Accent else SsColors.Border,
                    shape = CardShape,
                )
                .background(SsColors.Surface, CardShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            textStyle = SsType.Body.copy(color = SsColors.TextPrimary, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(SsColors.Accent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(hint, style = SsType.Body, color = SsColors.TextSecondary, maxLines = 1)
                }
                inner()
            },
        )
    }
}
