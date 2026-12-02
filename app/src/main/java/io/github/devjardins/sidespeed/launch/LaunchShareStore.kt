package io.github.devjardins.sidespeed.launch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Daily launch-time sharing state: on by default, noticed once, uploaded at most daily. */
interface LaunchShareStore {
    /** Whether the TV sends launch-time summaries; true until the person turns it off. */
    val shareLaunches: Flow<Boolean>
    suspend fun setShareLaunches(v: Boolean)

    /** True after the one-time notice was shown or dismissed. */
    val launchNoticeShown: Flow<Boolean>
    suspend fun setLaunchNoticeShown(v: Boolean)

    /** Epoch millis of the last stored upload, or 0 when nothing was ever sent. */
    val lastLaunchUploadMs: Flow<Long>
    suspend fun setLastLaunchUploadMs(v: Long)
}

private val Context.launchShareDataStore by preferencesDataStore("sidespeed_launch_share")

/** Dedicated DataStore file for launch sharing, leaving `Prefs` and its test fakes untouched. */
class DataStoreLaunchShareStore(private val store: DataStore<Preferences>) : LaunchShareStore {
    constructor(context: Context) : this(context.applicationContext.launchShareDataStore)

    private val shareKey = booleanPreferencesKey("launch_share_on")
    private val noticeKey = booleanPreferencesKey("launch_share_notice_shown")
    private val lastKey = longPreferencesKey("launch_share_last_upload_ms")

    override val shareLaunches: Flow<Boolean> = store.data.map { it[shareKey] ?: true }
    override suspend fun setShareLaunches(v: Boolean) { store.edit { it[shareKey] = v } }

    override val launchNoticeShown: Flow<Boolean> = store.data.map { it[noticeKey] ?: false }
    override suspend fun setLaunchNoticeShown(v: Boolean) { store.edit { it[noticeKey] = v } }

    override val lastLaunchUploadMs: Flow<Long> = store.data.map { it[lastKey] ?: 0L }
    override suspend fun setLastLaunchUploadMs(v: Long) { store.edit { it[lastKey] = v } }
}
