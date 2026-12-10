package io.github.devjardins.sidespeed.companion.android

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.devjardins.sidespeed.companion.remote.SourceListFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import io.github.devjardins.sidespeed.companion.android.update.AndroidUpdateAction
import io.github.devjardins.sidespeed.companion.android.l10n.AndroidLanguage
import io.github.devjardins.sidespeed.companion.android.l10n.AndroidLanguageController
import io.github.devjardins.sidespeed.companion.l10n.effectiveLanguageTag
import io.github.devjardins.sidespeed.companion.ui.CompanionApp
import io.github.devjardins.sidespeed.companion.ui.CompanionViewModel
import io.github.devjardins.sidespeed.companion.ui.text.layoutDirectionForTag

class MainActivity : ComponentActivity() {
    private lateinit var vm: CompanionViewModel

    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(AndroidLanguage.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        vm = (application as CompanionApplication).graph.viewModel
        // A recreated Activity (rotation) isn't "opening the app": don't check every TV again.
        skipNextOpen = savedInstanceState != null
        val language = AndroidLanguageController(this)
        setContent {
            val state by vm.state.collectAsState()
            val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            // The notification permission is asked only when the user turns notifications on (Android 13+).
            val previous = remember { arrayOf<Boolean?>(null) }
            LaunchedEffect(state.settings.notifications, state.loaded) {
                if (!state.loaded) return@LaunchedEffect
                val was = previous[0]
                previous[0] = state.settings.notifications
                if (shouldAskForNotifications(was, state.settings.notifications) && Build.VERSION.SDK_INT >= 33) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            // Which TV the picker was opened for; kept across a recreated Activity while the picker is up.
            var pickingForTvId by rememberSaveable { mutableStateOf<String?>(null) }
            val pickInstall = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                val tvId = pickingForTvId
                pickingForTvId = null
                if (uri != null && tvId != null) {
                    vm.beginInstall(tvId, AndroidInstallSource.fromUri(contentResolver, uri, cacheDir))
                }
            }
            val uiScope = rememberCoroutineScope()
            // Which TV a source list file is imported for, and the pending export's content.
            var pickingSourceListForTvId by rememberSaveable { mutableStateOf<String?>(null) }
            var pendingSourceListTvId by rememberSaveable { mutableStateOf<String?>(null) }
            var pendingSourceListText by rememberSaveable { mutableStateOf<String?>(null) }
            var pendingSourceListSaved by rememberSaveable { mutableStateOf(0) }
            var pendingSourceListSkipped by rememberSaveable { mutableStateOf(0) }
            val pickSourceList = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                val tvId = pickingSourceListForTvId
                pickingSourceListForTvId = null
                if (uri != null && tvId != null && vm.tvRemote.state.value?.tvId == tvId) {
                    uiScope.launch {
                        val bytes = withContext(Dispatchers.IO) {
                            runCatching {
                                contentResolver.openInputStream(uri)?.use {
                                    readUpToBytes(it, SourceListFile.MAX_FILE_BYTES + 1)
                                }
                            }.getOrNull() ?: ByteArray(0)
                        }
                        if (bytes.size > SourceListFile.MAX_FILE_BYTES) {
                            vm.tvRemote.sourceListFileTooBig()
                        } else {
                            vm.tvRemote.importSourceList(bytes)
                        }
                    }
                }
            }
            val saveSourceList = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json"),
            ) { uri ->
                val tvId = pendingSourceListTvId
                val text = pendingSourceListText
                val saved = pendingSourceListSaved
                val skipped = pendingSourceListSkipped
                pendingSourceListTvId = null
                pendingSourceListText = null
                if (uri != null && tvId != null && text != null && vm.tvRemote.state.value?.tvId == tvId) {
                    uiScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                val stream = contentResolver.openOutputStream(uri) ?: error("No save stream")
                                stream.use { it.write(text.toByteArray()) }
                            }.isSuccess
                        }
                        if (vm.tvRemote.state.value?.tvId != tvId) return@launch
                        if (ok) vm.tvRemote.sourceListSaved(saved, skipped) else vm.tvRemote.sourceListSaveFailed()
                    }
                }
            }
            val interval = state.settings.intervalMinutes
            val first = remember { booleanArrayOf(true) }
            LaunchedEffect(interval, state.loaded) {
                if (!state.loaded) return@LaunchedEffect
                // The first value is what the app already scheduled; only later changes replace the schedule.
                if (first[0]) first[0] = false else UpkeepWorker.schedule(applicationContext, interval, replace = true)
            }
            val updater = (application as CompanionApplication).graph.updater
            val updateState by updater.state.collectAsState()
            // Layout follows the language actually shown, so English text stays
            // left to right when the requested language never shipped.
            val requested = remember { resources.configuration.locales[0].toLanguageTag() }
            val direction = remember(requested) { layoutDirectionForTag(effectiveLanguageTag(requested)) }
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CompanionApp(
                    vm,
                    desktop = false,
                    aboutVersion = updater.installedVersion,
                    updateState = updateState,
                    onCheckUpdates = updater::checkNow,
                    updateAction = { AndroidUpdateAction(updateState, updater) },
                    // Back goes up one page; on Home it isn't handled, so it leaves the app.
                    systemBack = { enabled, onBack -> BackHandler(enabled, onBack) },
                    language = language,
                    onPickInstallFile = { tvId ->
                        pickingForTvId = tvId
                        pickInstall.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*"))
                    },
                    onPickSourceListFile = { tvId ->
                        pickingSourceListForTvId = tvId
                        pickSourceList.launch(
                            arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"),
                        )
                    },
                    onSaveSourceListFile = { tvId, file ->
                        pendingSourceListTvId = tvId
                        pendingSourceListText = file.text
                        pendingSourceListSaved = file.saved
                        pendingSourceListSkipped = file.skipped
                        saveSourceList.launch(SOURCE_LIST_FILE_NAME)
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
        if (skipNextOpen) skipNextOpen = false else vm.onOpen()
    }

    override fun onStop() {
        vm.setForeground(false)
        super.onStop()
    }

    private var skipNextOpen = false

    companion object {
        /** Ask only when the user turns notifications on (off to on), never because they are already on. */
        fun shouldAskForNotifications(was: Boolean?, now: Boolean): Boolean = was == false && now

        /** The file name offered when the TV's sources are exported as a source list file. */
        const val SOURCE_LIST_FILE_NAME = "sidespeed-sources.json"
    }
}

/** Reads [input] up to [cap] bytes, stopping there so an oversized file is detected by its length. */
private fun readUpToBytes(input: InputStream, cap: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (total < cap) {
        val n = input.read(buf, 0, minOf(buf.size, cap - total))
        if (n < 0) break
        out.write(buf, 0, n)
        total += n
    }
    // One more byte tells an exactly-capped file apart from a longer one.
    if (total == cap && input.read() >= 0) out.write(0)
    return out.toByteArray()
}
