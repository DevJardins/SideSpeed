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

/** Daily launch-time sharing state: off until the person answers the first-open question, uploaded at most daily. */
interface LaunchShareStore {
    /** Whether the TV sends launch-time summaries; false until the person says Share. */
    val shareLaunches: Flow<Boolean>
    suspend fun setShareLaunches(v: Boolean)

    /** True once the person answered the sharing question that names the results site. */
    val launchNoticeShown: Flow<Boolean>
    suspend fun setLaunchNoticeShown(v: Boolean)

    /** Epoch millis of the last stored upload, or 0 when nothing was ever sent. */
    val lastLaunchUploadMs: Flow<Long>
    suspend fun setLastLaunchUploadMs(v: Long)
}

/** Records the answer to the first-open sharing question. */
suspend fun LaunchShareStore.answerShareQuestion(share: Boolean) {
    setShareLaunches(share)
    setLaunchNoticeShown(true)
}

private val Context.launchShareDataStore by preferencesDataStore("sidespeed_launch_share")

/** Dedicated DataStore file for launch sharing, leaving `Prefs` and its test fakes untouched. */
class DataStoreLaunchShareStore(private val store: DataStore<Preferences>) : LaunchShareStore {
    constructor(context: Context) : this(context.applicationContext.launchShareDataStore)

    private val shareKey = booleanPreferencesKey("launch_share_on")
    private val noticeKey = booleanPreferencesKey("launch_share_notice_shown")
    private val siteNoticeKey = booleanPreferencesKey("launch_share_site_notice_shown")
    private val lastKey = longPreferencesKey("launch_share_last_upload_ms")

    override val shareLaunches: Flow<Boolean> = store.data.map { it[shareKey] ?: false }
    override suspend fun setShareLaunches(v: Boolean) { store.edit { it[shareKey] = v } }

    override val launchNoticeShown: Flow<Boolean> = store.data.map {
        it[siteNoticeKey] == true || (it[noticeKey] == true && it[shareKey] != true)
    }
    override suspend fun setLaunchNoticeShown(v: Boolean) {
        store.edit {
            it[noticeKey] = v
            it[siteNoticeKey] = v
        }
    }

    override val lastLaunchUploadMs: Flow<Long> = store.data.map { it[lastKey] ?: 0L }
    override suspend fun setLastLaunchUploadMs(v: Long) { store.edit { it[lastKey] = v } }
}
