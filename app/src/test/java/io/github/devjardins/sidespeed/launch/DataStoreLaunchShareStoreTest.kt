package io.github.devjardins.sidespeed.launch

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreLaunchShareStoreTest {
    @Rule @JvmField
    val tempDir = TemporaryFolder()

    private fun oldNoticeKey() = booleanPreferencesKey("launch_share_notice_shown")
    private fun oldShareKey() = booleanPreferencesKey("launch_share_on")

    @Test fun earlierSharersAreAskedAgain() = runTest {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { tempDir.newFile("site-sharer.preferences_pb") }
        ds.edit {
            it[oldNoticeKey()] = true
            it[oldShareKey()] = true
        }
        val store = DataStoreLaunchShareStore(ds)
        assertFalse(store.launchNoticeShown.first())
    }

    @Test fun earlierDeclinersAreNotAskedAgain() = runTest {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { tempDir.newFile("site-decliner.preferences_pb") }
        ds.edit {
            it[oldNoticeKey()] = true
            it[oldShareKey()] = false
        }
        val store = DataStoreLaunchShareStore(ds)
        assertTrue(store.launchNoticeShown.first())
    }

    @Test fun answeringRecordsTheSiteNotice() = runTest {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { tempDir.newFile("site-answer.preferences_pb") }
        ds.edit {
            it[oldNoticeKey()] = true
            it[oldShareKey()] = true
        }
        val store = DataStoreLaunchShareStore(ds)
        store.answerShareQuestion(true)
        assertTrue(store.launchNoticeShown.first())
    }
}
