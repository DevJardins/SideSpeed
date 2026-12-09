package io.github.devjardins.sidespeed.sources

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DataStoreSourceStoreTest {
    private fun testStore(dir: File, ids: Iterator<String>? = null): DataStoreSourceStore {
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { File(dir, "sources.preferences_pb") },
        )
        return if (ids == null) DataStoreSourceStore(dataStore) else DataStoreSourceStore(dataStore, newId = { ids.next() })
    }

    private fun withDir(block: suspend (File) -> Unit) = runTest {
        val dir = java.nio.file.Files.createTempDirectory("source-store-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun add(store: SourceStore, kind: SourceKind, url: String, pkg: String? = null): AddResult =
        store.add(kind, url, pkg, 1_000L)

    @Test fun addAssignsIdAndKeepsOrder() = withDir { dir ->
        val store = testStore(dir)
        val first = add(store, SourceKind.GITHUB, "https://github.com/example/one") as AddResult.Added
        val second = add(store, SourceKind.GITLAB, "https://gitlab.com/example/two") as AddResult.Added
        assertTrue(Regex("[0-9a-f]{12}").matches(first.source.id))
        assertEquals(listOf(first.source, second.source), store.sources.first())
        assertEquals(listOf(first.source.id, second.source.id), store.sources.first().map { it.id })
    }

    @Test fun duplicateRefused() = withDir { dir ->
        val store = testStore(dir)
        assertTrue(add(store, SourceKind.GITHUB, "https://github.com/example/app") is AddResult.Added)
        assertEquals(AddResult.Duplicate, add(store, SourceKind.GITHUB, "https://github.com/example/app"))
        // Another kind with the same url is not a duplicate.
        assertTrue(add(store, SourceKind.DIRECT_URL, "https://github.com/example/app") is AddResult.Added)
        assertEquals(2, store.sources.first().size)
    }

    @Test fun fdroidSameUrlDifferentPackageAllowed() = withDir { dir ->
        val store = testStore(dir)
        val url = "https://f-droid.org/repo?fingerprint=" + "a".repeat(64)
        assertTrue(add(store, SourceKind.FDROID_REPO, url, "com.example.one") is AddResult.Added)
        assertTrue(add(store, SourceKind.FDROID_REPO, url, "com.example.two") is AddResult.Added)
        assertEquals(AddResult.Duplicate, add(store, SourceKind.FDROID_REPO, url, "com.example.two"))
        assertEquals(2, store.sources.first().size)
    }

    @Test fun fullAt200() = withDir { dir ->
        val store = testStore(dir)
        repeat(200) { i ->
            val result = add(store, SourceKind.GITHUB, "https://github.com/example/app-$i")
            assertTrue(result is AddResult.Added)
        }
        assertEquals(AddResult.Full, add(store, SourceKind.GITHUB, "https://github.com/example/other"))
        assertEquals(200, store.sources.first().size)
    }

    @Test fun removeDropsState() = withDir { dir ->
        val store = testStore(dir)
        val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
        store.putState(SourceState(added.source.id, lastCheckMs = 5_000L))
        assertTrue(store.states.first().containsKey(added.source.id))
        assertTrue(store.remove(added.source.id))
        assertFalse(store.remove(added.source.id))
        assertTrue(store.sources.first().isEmpty())
        assertTrue(store.states.first().isEmpty())
    }

    @Test fun updateCannotChangeIdKindOrUrl() = withDir { dir ->
        val store = testStore(dir)
        val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
        val updated = store.update(added.source.id) {
            it.copy(
                id = "ffffffffff01",
                kind = SourceKind.GITLAB,
                url = "https://gitlab.com/example/other",
                packageName = "com.example.app",
                autoUpdate = true,
            )
        }
        assertEquals(added.source.id, updated?.id)
        assertEquals(SourceKind.GITHUB, updated?.kind)
        assertEquals("https://github.com/example/app", updated?.url)
        assertEquals("com.example.app", updated?.packageName)
        assertTrue(updated?.autoUpdate == true)
        assertNull(store.update("ffffffffff02") { it })
    }

    @Test fun putStateForUnknownIdIgnored() = withDir { dir ->
        val store = testStore(dir)
        store.putState(SourceState("abcdef012345", lastCheckMs = 9_000L))
        assertTrue(store.states.first().isEmpty())
        val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
        store.putState(SourceState(added.source.id, lastCheckMs = 9_000L))
        assertEquals(9_000L, store.states.first().getValue(added.source.id).lastCheckMs)
    }

    @Test fun idCollisionRetries() = withDir { dir ->
        val store = testStore(dir, ids = listOf("abcdef012345", "abcdef012345", "abcdef012346").iterator())
        val first = add(store, SourceKind.GITHUB, "https://github.com/example/one") as AddResult.Added
        assertEquals("abcdef012345", first.source.id)
        val second = add(store, SourceKind.GITHUB, "https://github.com/example/two") as AddResult.Added
        assertEquals("abcdef012346", second.source.id)
    }

    @Test fun corruptSourcesBlockWritesButReadEmpty() = withDir { dir ->
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { File(dir, "sources.preferences_pb") },
        )
        dataStore.edit { it[stringPreferencesKey("sources_json")] = "garbage{{{ " }
        val store = DataStoreSourceStore(dataStore)
        assertTrue(store.sources.first().isEmpty())
        assertEquals(
            AddResult.StoreError,
            store.add(SourceKind.GITHUB, "https://github.com/example/app", null, 1_000L),
        )
        assertFalse(store.remove("abcdef012345"))
        assertNull(store.update("abcdef012345") { it })
        assertFalse(store.putState(SourceState("abcdef012345", lastCheckMs = 5_000L)))
        assertEquals("garbage{{{ ", dataStore.data.first()[stringPreferencesKey("sources_json")])
        assertTrue(store.sources.first().isEmpty())
    }

    @Test fun corruptStatesBlockStateWrites() = withDir { dir ->
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { File(dir, "sources.preferences_pb") },
        )
        val store = DataStoreSourceStore(dataStore)
        val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
        dataStore.edit { it[stringPreferencesKey("states_json")] = "garbage{{{ " }
        assertTrue(store.states.first().isEmpty())
        assertFalse(store.putState(SourceState(added.source.id, lastCheckMs = 5_000L)))
        assertFalse(store.remove(added.source.id))
        assertEquals("garbage{{{ ", dataStore.data.first()[stringPreferencesKey("states_json")])
        assertEquals(listOf(added.source), store.sources.first())
    }

    @Test fun emptiedListStillAcceptsWrites() = withDir { dir ->
        val store = testStore(dir)
        val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
        assertTrue(store.remove(added.source.id))
        val again = add(store, SourceKind.GITHUB, "https://github.com/example/app")
        assertTrue(again is AddResult.Added)
        assertEquals(1, store.sources.first().size)
    }

    @Test fun githubBudgetSurvivesReopeningTheDataStore() = withDir { dir ->
        val now = SOURCE_CHECK_INTERVAL_MS
        val resolver = FakeResolver(SourceKind.GITHUB) { _, _ ->
            ResolveOutcome.Failed(ResolveError.RATE_LIMITED)
        }
        suspend fun <T> withStore(block: suspend (DataStoreSourceStore) -> T): T {
            val parent = SupervisorJob()
            val data = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + parent),
                produceFile = { File(dir, "sources.preferences_pb") },
            )
            try {
                return block(DataStoreSourceStore(data))
            } finally {
                parent.cancelAndJoin()
            }
        }

        val id = withStore { store ->
            val added = add(store, SourceKind.GITHUB, "https://github.com/example/app") as AddResult.Added
            assertTrue(SourceCheck(mapOf(SourceKind.GITHUB to resolver), store) { now }.checkNow(added.source.id))
            added.source.id
        }
        withStore { store ->
            assertFalse(SourceCheck(mapOf(SourceKind.GITHUB to resolver), store) { now + 10 }.checkNow(id))
        }
        assertEquals(1, resolver.calls.size)
    }
}
