package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.companion.remote.RemoteStorageRow
import io.github.devjardins.sidespeed.companion.remote.TvRemoteController
import io.github.devjardins.sidespeed.companion.remote.remoteBytes
import io.github.devjardins.sidespeed.companion.remote.remoteJobKey
import io.github.devjardins.sidespeed.companion.resources.Res
import io.github.devjardins.sidespeed.companion.resources.common_cancel
import io.github.devjardins.sidespeed.companion.resources.tv_apps_sideloaded
import io.github.devjardins.sidespeed.companion.resources.tv_checkup_loading
import io.github.devjardins.sidespeed.companion.resources.tv_extras_filter_all
import io.github.devjardins.sidespeed.companion.resources.tv_page_needs_update
import io.github.devjardins.sidespeed.companion.resources.tv_space_cleaning
import io.github.devjardins.sidespeed.companion.resources.tv_space_free_of
import io.github.devjardins.sidespeed.companion.resources.tv_storage_clean_confirm_body
import io.github.devjardins.sidespeed.companion.resources.tv_storage_clean_confirm_title
import io.github.devjardins.sidespeed.companion.resources.tv_storage_clean_confirm_yes
import io.github.devjardins.sidespeed.companion.resources.tv_storage_col_app
import io.github.devjardins.sidespeed.companion.resources.tv_storage_col_cache
import io.github.devjardins.sidespeed.companion.resources.tv_storage_col_data
import io.github.devjardins.sidespeed.companion.resources.tv_storage_empty
import io.github.devjardins.sidespeed.companion.resources.tv_storage_filter_kept
import io.github.devjardins.sidespeed.companion.resources.tv_storage_load_failed
import io.github.devjardins.sidespeed.companion.resources.tv_storage_loading
import io.github.devjardins.sidespeed.companion.resources.tv_storage_source_apk
import io.github.devjardins.sidespeed.companion.resources.tv_storage_source_full
import io.github.devjardins.sidespeed.companion.resources.tv_storage_source_old
import io.github.devjardins.sidespeed.companion.resources.tv_storage_title
import io.github.devjardins.sidespeed.companion.resources.tv_storage_unknown
import io.github.devjardins.sidespeed.companion.ui.text.UiText
import io.github.devjardins.sidespeed.companion.ui.text.resolve
import io.github.devjardins.sidespeed.remote.RemoteWire
import org.jetbrains.compose.resources.stringResource

/**
 * What uses space on the TV: the Storage list, with Clean up now.
 * Hidden from TVs below API 7; this page says the TV needs an update.
 */
@Composable
fun TvStoragePage(
    tvId: String,
    tvName: String,
    controller: TvRemoteController,
    onBack: () -> Unit,
) {
    LaunchedEffect(tvId) { controller.loadStorage() }
    val state by controller.state.collectAsState()
    val s = state
    var filter by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val cleanupKey = remoteJobKey(RemoteWire.TOPIC_SPACE, RemoteWire.ACTION_CLEANUP_NOW)
    CenteredWideColumn {
        Header(stringResource(Res.string.tv_storage_title), onBack = onBack)
        if (s == null) {
            SsCard { SsText(stringResource(Res.string.tv_checkup_loading), Ss.body) }
            return@CenteredWideColumn
        }
        if ((s.api ?: 0) < RemoteWire.API_LEVEL_STORAGE) {
            SsCard { SsText(stringResource(Res.string.tv_page_needs_update), Ss.body) }
            return@CenteredWideColumn
        }
        val storage = s.storage
        if (storage == null || storage.state == RemoteWire.STATE_LOADING) {
            SsCard { SsText(stringResource(Res.string.tv_storage_loading), Ss.body) }
            return@CenteredWideColumn
        }
        if (storage.state != RemoteWire.STORAGE_STATE_OK) {
            SsCard { SsText(stringResource(Res.string.tv_storage_load_failed), Ss.body) }
            return@CenteredWideColumn
        }
        val free = storage.freeBytes
        val total = storage.totalBytes
        if (free != null && total != null) {
            SsText(
                UiText.Res(Res.string.tv_space_free_of, listOf(remoteBytes(free), remoteBytes(total))).resolve(),
                Ss.body.tabular(),
            )
        }
        SsText(
            stringResource(
                when {
                    storage.tier == RemoteWire.TIER_FULL -> Res.string.tv_storage_source_full
                    storage.tier == RemoteWire.TIER_APK_ONLY && storage.usagePage -> Res.string.tv_storage_source_apk
                    else -> Res.string.tv_storage_source_old
                },
            ),
            Ss.caption,
        )
        SsSegmented(
            options = listOf(
                stringResource(Res.string.tv_extras_filter_all),
                stringResource(Res.string.tv_apps_sideloaded),
                stringResource(Res.string.tv_storage_filter_kept),
            ),
            selectedIndex = filter,
            onSelect = { filter = it },
        )
        val shown = when (filter) {
            1 -> storage.rows.filter { it.sideloaded }
            2 -> storage.rows.filter { it.kept }
            else -> storage.rows
        }
        if (shown.isEmpty()) {
            SsText(stringResource(Res.string.tv_storage_empty), Ss.body)
        } else {
            shown.forEach { row -> StorageAppRow(row) }
        }
        SsButton(
            label = if (cleanupKey in s.running) {
                stringResource(Res.string.tv_space_cleaning)
            } else {
                stringResource(Res.string.tv_storage_clean_confirm_yes)
            },
            onClick = { confirm = true },
            enabled = cleanupKey !in s.running,
            primary = true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        s.notices[cleanupKey]?.let { SsText(it.resolve(), Ss.body) }
    }
    SsModalSheet(
        visible = confirm,
        onDismiss = { confirm = false },
        title = stringResource(Res.string.tv_storage_clean_confirm_title),
        closeLabel = stringResource(Res.string.common_cancel),
    ) {
        SsText(stringResource(Res.string.tv_storage_clean_confirm_body), Ss.caption)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SsButton(stringResource(Res.string.common_cancel), { confirm = false })
            SsButton(
                stringResource(Res.string.tv_storage_clean_confirm_yes),
                {
                    confirm = false
                    controller.cleanupNow()
                },
                primary = true,
            )
        }
    }
}

@Composable
private fun StorageAppRow(row: RemoteStorageRow) {
    SsCard {
        SsText(row.name.ifEmpty { row.pkg }, Ss.heading)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SsText(sizeLine(Res.string.tv_storage_col_app, row.appBytes), Ss.body.tabular())
            SsText(sizeLine(Res.string.tv_storage_col_data, row.dataBytes), Ss.body.tabular())
            SsText(sizeLine(Res.string.tv_storage_col_cache, row.cacheBytes), Ss.body.tabular())
        }
    }
}

@Composable
private fun sizeLine(template: org.jetbrains.compose.resources.StringResource, bytes: Long?): String {
    val size = if (bytes == null) UiText.Res(Res.string.tv_storage_unknown) else remoteBytes(bytes)
    return UiText.Res(template, listOf(size)).resolve()
}
