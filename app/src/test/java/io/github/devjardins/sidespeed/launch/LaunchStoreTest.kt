package io.github.devjardins.sidespeed.launch

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.devjardins.sidespeed.testing.assumeNotWindows
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchStoreTest {
    @Rule @JvmField
    val tempDir = TemporaryFolder()

    private fun storeFile(name: String) = tempDir.newFile(name)

    @Test fun keepsNewestThirtyPerGroup() = runTest {
        assumeNotWindows()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { storeFile("launch-cap.preferences_pb") }
        val store = DataStoreLaunchStore(ds)
        store.add((1..35).map { i -> LaunchSample("a.b", 7L, "speed-profile", 1_000L + i, i) }, 1_035L)
        store.add((1..5).map { i -> LaunchSample("c.d", 7L, "speed", 2_000L + i, i) }, 2_005L)
        val all = store.samples.first()
        val ab = all.filter { it.pkg == "a.b" }.sortedBy { it.epochMs }
        assertEquals(30, ab.size)
        assertEquals((6..35).toList(), ab.map { it.ms })
        assertEquals(5, all.count { it.pkg == "c.d" })
        assertEquals(2_005L, store.lastReadMs.first())
    }

    @Test fun storeKeysByVersionCode() = runTest {
        assumeNotWindows()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { storeFile("launch-vc.preferences_pb") }
        val store = DataStoreLaunchStore(ds)
        store.add(
            listOf(
                LaunchSample("a.b", 1L, "speed", 1_000L, 100),
                LaunchSample("a.b", 2L, "speed", 1_001L, 200),
            ),
            1_001L,
        )
        assertEquals(2, store.samples.first().size)
        store.add(
            (1..31).map { i -> LaunchSample("a.b", 1L, "speed", 2_000L + i, i) } +
                LaunchSample("a.b", 2L, "speed", 3_000L, 50),
            3_000L,
        )
        val all = store.samples.first()
        assertEquals(30, all.count { it.versionCode == 1L })
        assertEquals(2, all.count { it.versionCode == 2L })
    }

    @Test fun lastReadOnlyMovesForward() = runTest {
        assumeNotWindows()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { storeFile("launch-last.preferences_pb") }
        val store = DataStoreLaunchStore(ds)
        assertEquals(0L, store.lastReadMs.first())
        store.add(emptyList(), 100L)
        assertEquals(100L, store.lastReadMs.first())
        store.add(emptyList(), 50L)
        assertEquals(100L, store.lastReadMs.first())
        store.add(emptyList(), 200L)
        assertEquals(200L, store.lastReadMs.first())
    }
}
