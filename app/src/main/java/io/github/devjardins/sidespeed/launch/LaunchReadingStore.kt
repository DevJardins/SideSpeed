package io.github.devjardins.sidespeed.launch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Whether the app may read launch times from the system log itself when the helper is down. */
interface LaunchReadingStore {
    /** True after the person stops reading; the poller then stores nothing. */
    val readingOff: Flow<Boolean>
    suspend fun setReadingOff(v: Boolean)

    /**
     * True after the person allowed reading once from the row (stored consent).
     * On API 33+ the app path runs only with this; below 33 the grant alone suffices.
     */
    val logConsent: Flow<Boolean>
    suspend fun setLogConsent(v: Boolean)

    /** True when stopping asked for a revoke while the helper was down; retried when it is up. */
    val pendingLogRevoke: Flow<Boolean>
    suspend fun setPendingLogRevoke(v: Boolean)
}

private val Context.launchReadingDataStore by preferencesDataStore("sidespeed_launch_reading")

/** Dedicated DataStore file for launch-reading state, leaving `Prefs` and its test fakes untouched. */
class DataStoreLaunchReadingStore(private val store: DataStore<Preferences>) : LaunchReadingStore {
    constructor(context: Context) : this(context.applicationContext.launchReadingDataStore)

    private val offKey = booleanPreferencesKey("launch_reading_off")
    private val consentKey = booleanPreferencesKey("launch_log_consent")
    private val pendingRevokeKey = booleanPreferencesKey("launch_pending_log_revoke")

    override val readingOff: Flow<Boolean> = store.data.map { it[offKey] ?: false }
    override suspend fun setReadingOff(v: Boolean) { store.edit { it[offKey] = v } }

    override val logConsent: Flow<Boolean> = store.data.map { it[consentKey] ?: false }
    override suspend fun setLogConsent(v: Boolean) { store.edit { it[consentKey] = v } }

    override val pendingLogRevoke: Flow<Boolean> = store.data.map { it[pendingRevokeKey] ?: false }
    override suspend fun setPendingLogRevoke(v: Boolean) { store.edit { it[pendingRevokeKey] = v } }
}
