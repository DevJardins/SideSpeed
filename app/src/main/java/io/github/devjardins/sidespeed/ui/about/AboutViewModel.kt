package io.github.devjardins.sidespeed.ui.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.tools.ManualCheckResult
import io.github.devjardins.sidespeed.tools.ShareOutcome
import io.github.devjardins.sidespeed.tools.ToolsStore
import io.github.devjardins.sidespeed.tools.UpdateCheck
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** About screen state: the manual check outcome and the update prompt's tag, when shown. */
data class AboutUiState(
    val checking: Boolean = false,
    val result: ManualCheckResult? = null,
    val promptTag: String? = null,
    /** The sharing ID, when this TV has shared results; the removal row shows only then. */
    val removalId: String? = null,
    /** The removal confirm step is showing. */
    val confirmingRemoval: Boolean = false,
    /** The last removal finished. */
    val removalDone: Boolean = false,
    /** The last removal failed; the ID is kept. */
    val removalFailed: Boolean = false,
)

/**
 * Drives About's "Check for updates": a newer release opens the update prompt right away
 * ([AboutUiState.promptTag]); "Later" only hides it and never stores a dismissal, so the
 * Apps banner still governs that version. [startUpdate] is the shared [io.github.devjardins.sidespeed.update.SelfUpdater]
 * entry point, so the prompt and the banner run the exact same download/verify/install flow.
 * [debugNewerTag] mirrors the banner's debug hook: debuggable builds report that tag as
 * newer without a network fetch, so the prompt can be exercised on an emulator.
 */
class AboutViewModel(
    private val check: UpdateCheck,
    private val startUpdate: (String) -> Unit,
    private val debugNewerTag: String? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tools: ToolsStore? = null,
    private val removeClient: BenchmarkClient? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(AboutUiState())
    val state: StateFlow<AboutUiState> = _state.asStateFlow()

    init {
        tools?.let { t ->
            viewModelScope.launch(ioDispatcher) {
                t.benchmarkRemovalId.collect { id ->
                    _state.update { it.copy(removalId = id) }
                }
            }
        }
    }

    fun checkNow() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true) }
        viewModelScope.launch(ioDispatcher) {
            val result = if (debugNewerTag != null) {
                ManualCheckResult.Newer(debugNewerTag)
            } else {
                check.checkNow()
            }
            _state.update {
                it.copy(
                    checking = false,
                    result = result,
                    promptTag = (result as? ManualCheckResult.Newer)?.tag,
                )
            }
        }
    }

    /** "Later" / Back: hide the prompt. Deliberately stores no dismissal. */
    fun dismissPrompt() {
        _state.update { it.copy(promptTag = null) }
    }

    /** "Update now" / Retry: start the shared update flow for the prompted tag. */
    fun onUpdateNow() {
        val tag = _state.value.promptTag ?: return
        startUpdate(tag)
    }

    /** Opens the removal confirm step. */
    fun onRemoveShared() {
        if (_state.value.removalId == null) return
        _state.update { it.copy(confirmingRemoval = true, removalDone = false, removalFailed = false) }
    }

    /** Backs out of the removal confirm step; nothing is sent. */
    fun onCancelRemove() {
        _state.update { it.copy(confirmingRemoval = false) }
    }

    /**
     * Deletes every result filed under this TV's sharing ID. On success the ID
     * is forgotten, so the row hides; on failure the ID is kept and Remove stays available.
     */
    fun onConfirmRemove() {
        val id = _state.value.removalId ?: return
        val client = removeClient ?: return
        val t = tools ?: return
        _state.update { it.copy(confirmingRemoval = false) }
        viewModelScope.launch(ioDispatcher) {
            when (client.removeAll(id)) {
                ShareOutcome.Sent -> {
                    t.clearBenchmarkRemovalId()
                    _state.update { it.copy(removalDone = true, removalFailed = false) }
                }
                ShareOutcome.Failed -> _state.update { it.copy(removalFailed = true, removalDone = false) }
            }
        }
    }
}
