package io.github.devjardins.sidespeed.sources

import android.content.SharedPreferences
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [SharedPreferences] for notice-store tests. */
class FakeNoticePrefs : SharedPreferences {
    val data = mutableMapOf<String, String?>()

    override fun getAll(): Map<String, *> = data.toMap()
    override fun getString(key: String, defValue: String?): String? =
        if (data.containsKey(key)) data[key] else defValue
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = defValue
    override fun getLong(key: String, defValue: Long): Long = defValue
    override fun getFloat(key: String, defValue: Float): Float = defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
    override fun contains(key: String): Boolean = data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            if (value == null) data.remove(key) else data[key] = value
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            data.remove(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            data.clear()
            return this
        }

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor = this
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = this
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = this
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = this
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = this
        override fun commit(): Boolean = true
        override fun apply() = Unit
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

private fun update(
    pkg: String = "com.example.app",
    versionName: String = "1.1",
    kind: SourceKind = SourceKind.GITHUB,
) = SourceUpdate(
    packageName = pkg,
    sourceId = "a1b2c3d4e5f6",
    kind = kind,
    host = "github.com",
    versionName = versionName,
    page = "https://github.com/example/app/releases",
    candidate = null,
    needsFilter = false,
)

class SourceNoticesTest {
    @Test fun autoInstallSlotsPersistAndExpireIndividually() {
        val prefs = FakeNoticePrefs()
        val notices = SourceNotices(prefs)
        val now = 2 * SOURCE_CHECK_INTERVAL_MS
        repeat(3) { assertTrue(notices.reserveAutoInstall(now + it)) }

        val restarted = SourceNotices(prefs)
        assertFalse(restarted.reserveAutoInstall(now + SOURCE_CHECK_INTERVAL_MS - 1))
        assertTrue(restarted.reserveAutoInstall(now + SOURCE_CHECK_INTERVAL_MS))
        assertFalse(restarted.hasAutoInstallSlot(now + SOURCE_CHECK_INTERVAL_MS))
    }

    @Test fun recordThenNotified() {
        val notices = SourceNotices(FakeNoticePrefs())
        assertEquals(emptyMap<String, String>(), notices.notified())
        notices.record("com.example.app", "1.1")
        assertEquals(mapOf("com.example.app" to "1.1"), notices.notified())
        notices.record("com.example.app", "2.0")
        assertEquals(mapOf("com.example.app" to "2.0"), notices.notified())
    }

    @Test fun pruneDropsUnfollowedPackages() {
        val prefs = FakeNoticePrefs()
        val notices = SourceNotices(prefs)
        notices.record("com.example.app", "1.1")
        notices.record("com.example.gone", "3.0")
        notices.prune(setOf("com.example.app"))
        assertEquals(mapOf("com.example.app" to "1.1"), notices.notified())
    }

    @Test fun corruptJsonReadsEmptyAndNextRecordRewritesCleanly() {
        val prefs = FakeNoticePrefs()
        prefs.data["notified"] = "{oops"
        val notices = SourceNotices(prefs)
        assertEquals(emptyMap<String, String>(), notices.notified())
        notices.record("com.example.app", "1.1")
        assertEquals(mapOf("com.example.app" to "1.1"), notices.notified())
        // The corrupt body is gone: what is stored parses as JSON again.
        assertEquals("1.1", JSONObject(prefs.data.getValue("notified")).getString("com.example.app"))
    }

    @Test fun updatesToNotifySkipsDirectLinkAndBlankVersions() {
        val direct = update(kind = SourceKind.DIRECT_URL, versionName = "")
        val blank = update(pkg = "com.example.blank", versionName = "")
        assertTrue(updatesToNotify(mapOf("a" to direct, "b" to blank), emptyMap()).isEmpty())
        // Direct links never badge, so they never notify even with a version-like name.
        val directNamed = update(kind = SourceKind.DIRECT_URL, versionName = "9.9")
        assertTrue(updatesToNotify(mapOf("a" to directNamed), emptyMap()).isEmpty())
    }

    @Test fun updatesToNotifySkipsAlreadyNotifiedVersion() {
        val update = update(versionName = "1.1")
        assertTrue(
            updatesToNotify(
                mapOf(update.packageName to update),
                mapOf(update.packageName to "1.1"),
            ).isEmpty(),
        )
    }

    @Test fun updatesToNotifyIncludesNewVersionForAlreadyNotifiedPackage() {
        val update = update(versionName = "2.0")
        assertEquals(
            listOf(update),
            updatesToNotify(
                mapOf(update.packageName to update),
                mapOf(update.packageName to "1.1"),
            ),
        )
    }

    @Test fun updatesToNotifySortsByPackage() {
        val b = update(pkg = "com.example.b", versionName = "1.0")
        val a = update(pkg = "com.example.a", versionName = "2.0")
        assertEquals(listOf(a, b), updatesToNotify(mapOf(b.packageName to b, a.packageName to a), emptyMap()))
    }

    @Test fun updatesToNotifyNeverIncludesSideSpeed() {
        for (pkg in SideSpeedPackages.ALL) {
            val update = update(pkg = pkg, versionName = "9.9")
            assertTrue(
                updatesToNotify(mapOf(pkg to update), emptyMap()).isEmpty(),
            )
        }
    }

    @Test fun autoFailedRecordThenRead() {
        val notices = SourceNotices(FakeNoticePrefs())
        assertEquals(emptyMap<String, String>(), notices.autoFailed())
        notices.recordAutoFailed("com.example.app", "1.1")
        assertEquals(mapOf("com.example.app" to "1.1"), notices.autoFailed())
        notices.recordAutoFailed("com.example.app", "2.0")
        assertEquals(mapOf("com.example.app" to "2.0"), notices.autoFailed())
    }

    @Test fun autoFailedPruneDropsUnfollowedPackages() {
        val prefs = FakeNoticePrefs()
        val notices = SourceNotices(prefs)
        notices.record("com.example.app", "1.1")
        notices.recordAutoFailed("com.example.app", "1.1")
        notices.recordAutoFailed("com.example.gone", "3.0")
        notices.prune(setOf("com.example.app"))
        assertEquals(mapOf("com.example.app" to "1.1"), notices.autoFailed())
        assertEquals(mapOf("com.example.app" to "1.1"), notices.notified())
    }

    @Test fun autoFailedCorruptJsonReadsEmptyAndNextRecordRewritesCleanly() {
        val prefs = FakeNoticePrefs()
        prefs.data["auto_failed"] = "{oops"
        val notices = SourceNotices(prefs)
        assertEquals(emptyMap<String, String>(), notices.autoFailed())
        notices.recordAutoFailed("com.example.app", "1.1")
        assertEquals(mapOf("com.example.app" to "1.1"), notices.autoFailed())
        assertEquals("1.1", JSONObject(prefs.data.getValue("auto_failed")).getString("com.example.app"))
    }

    @Test fun autoFailedDoesNotAffectNotified() {
        val notices = SourceNotices(FakeNoticePrefs())
        notices.recordAutoFailed("com.example.app", "1.1")
        assertEquals(emptyMap<String, String>(), notices.notified())
        notices.record("com.example.app", "1.1")
        assertEquals(mapOf("com.example.app" to "1.1"), notices.autoFailed())
    }
}
