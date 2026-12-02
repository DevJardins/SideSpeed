package io.github.devjardins.sidespeed.launch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.devjardins.sidespeed.helper.PackageNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** One cold launch tagged with the app's compile filter and version at poll time. */
data class LaunchSample(
    val pkg: String,
    val versionCode: Long,
    val filter: String,
    val epochMs: Long,
    val ms: Int,
)

interface LaunchStore {
    val samples: Flow<List<LaunchSample>>
    val lastReadMs: Flow<Long>
    suspend fun add(new: List<LaunchSample>, readUpToMs: Long)
}

/** Newest samples per (package, versionCode, filter) group. */
private const val MAX_PER_GROUP = 30

private val FILTER = Regex("^[a-z-]+$")

/** A JSON list of `{"pkg","versionCode","filter","epochMs","ms"}` objects. */
internal fun encodeSamples(samples: List<LaunchSample>): String =
    samples.joinToString(",", "[", "]") { s ->
        "{\"pkg\":\"${s.pkg}\",\"versionCode\":${s.versionCode}," +
            "\"filter\":\"${s.filter}\",\"epochMs\":${s.epochMs},\"ms\":${s.ms}}"
    }

private val SAMPLE = Regex(
    "\\{\"pkg\":\"([^\"]*)\",\"versionCode\":(-?\\d+)," +
        "\"filter\":\"([^\"]*)\",\"epochMs\":(-?\\d+),\"ms\":(-?\\d+)\\}",
)

/** Decodes [encodeSamples]; malformed entries are dropped, malformed input is empty. */
internal fun parseSamples(raw: String?): List<LaunchSample> {
    if (raw.isNullOrBlank()) return emptyList()
    return SAMPLE.findAll(raw).mapNotNull { m ->
        val pkg = m.groupValues[1].takeIf(PackageNames::isValid) ?: return@mapNotNull null
        val filter = m.groupValues[3].takeIf { FILTER.matches(it) } ?: return@mapNotNull null
        val version = m.groupValues[2].toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val epoch = m.groupValues[4].toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val ms = m.groupValues[5].toLongOrNull()?.takeIf { it in 1..60_000 }?.toInt()
            ?: return@mapNotNull null
        LaunchSample(pkg, version, filter, epoch, ms)
    }.toList()
}

/** Real launch times, keyed by package, version and compile filter. Own DataStore file. */
class DataStoreLaunchStore(private val store: DataStore<Preferences>) : LaunchStore {
    constructor(context: Context) : this(context.applicationContext.launchDataStore)

    private val samplesKey = stringPreferencesKey("launch_samples")
    private val lastReadKey = longPreferencesKey("launch_last_read_ms")

    override val samples: Flow<List<LaunchSample>> = store.data.map { prefs ->
        parseSamples(prefs[samplesKey])
    }

    override val lastReadMs: Flow<Long> = store.data.map { prefs ->
        prefs[lastReadKey] ?: 0L
    }

    override suspend fun add(new: List<LaunchSample>, readUpToMs: Long) {
        store.edit { prefs ->
            val merged = (parseSamples(prefs[samplesKey]) + new)
                .groupBy { Triple(it.pkg, it.versionCode, it.filter) }
                .flatMap { (_, group) -> group.sortedBy { it.epochMs }.takeLast(MAX_PER_GROUP) }
            prefs[samplesKey] = encodeSamples(merged)
            val last = prefs[lastReadKey] ?: 0L
            if (readUpToMs > last) prefs[lastReadKey] = readUpToMs
        }
    }
}

private val Context.launchDataStore by preferencesDataStore("sidespeed_launches")
