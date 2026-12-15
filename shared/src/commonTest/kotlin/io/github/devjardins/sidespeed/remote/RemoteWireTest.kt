package io.github.devjardins.sidespeed.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteWireTest {
    @Test fun encodeEscapesSeparatorsAndControls() {
        assertEquals("a%2C b%3Dc%3Bd%25e%0Af", RemoteWire.encodeText("a, b=c;d%e\nf"))
    }

    @Test fun decodeIsInverseOfEncode() {
        val raw = "Kodi; 100% fun, =x\t\u007F"
        assertEquals(raw, RemoteWire.decodeText(RemoteWire.encodeText(raw)))
    }

    @Test fun decodeKeepsLoneOrBadPercent() {
        assertEquals("50%", RemoteWire.decodeText("50%"))
        assertEquals("%zz", RemoteWire.decodeText("%zz"))
        assertEquals("%5", RemoteWire.decodeText("%5"))
        assertEquals("%50", RemoteWire.decodeText("%2550"))
    }

    @Test fun listRoundTripsLabelsWithSemicolons() {
        val labels = listOf("A;B", "C, D", "")
        assertEquals(labels, RemoteWire.decodeList(RemoteWire.encodeList(labels)))
        assertEquals(emptyList(), RemoteWire.decodeList(""))
        assertEquals("", RemoteWire.encodeList(emptyList()))
    }

    @Test fun rowFillsColumnsInOrder() {
        val cols = RemoteWire.jobsColumns
        val row = RemoteWire.row(cols, mapOf(RemoteWire.COL_V to "1", RemoteWire.COL_TOPIC to "checkup"))
        assertEquals(cols.size, row.size)
        assertEquals("1", row[0])
        assertEquals("checkup", row[cols.indexOf(RemoteWire.COL_TOPIC)])
        assertTrue(row.filterIndexed { i, _ -> i != 0 && i != cols.indexOf(RemoteWire.COL_TOPIC) }.all { it.isEmpty() })
    }

    @Test fun rowRefusesUnknownColumn() {
        assertFailsWith<IllegalArgumentException> { RemoteWire.row(RemoteWire.healthColumns, mapOf("nope" to "1")) }
    }

    @Test fun everyTopicStartsWithVersionAndKind() {
        for (cols in listOf(RemoteWire.checkupColumns, RemoteWire.healthColumns, RemoteWire.jobsColumns)) {
            assertEquals(listOf(RemoteWire.COL_V, RemoteWire.COL_KIND), cols.take(2))
            assertEquals(cols.size, cols.toSet().size)
        }
    }

    @Test fun openFixesAreNotRunnable() {
        assertTrue(RemoteWire.FIX_OPEN_MY_APPS !in RemoteWire.RUNNABLE_FIXES)
        assertTrue(RemoteWire.FIX_OPEN_REBOOT_RECOVERY !in RemoteWire.RUNNABLE_FIXES)
    }

    @Test fun phaseTwoTopicsUseFixedColumns() {
        assertEquals(1, RemoteWire.API_LEVEL_CHECKUP)
        assertEquals(2, RemoteWire.API_LEVEL_TOOLS)
        assertTrue(
            RemoteWire.TOPICS.containsAll(
                setOf(
                    RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_HEALTH, RemoteWire.TOPIC_JOBS,
                    RemoteWire.TOPIC_SPACE, RemoteWire.TOPIC_ANIMATIONS, RemoteWire.TOPIC_HOME,
                    RemoteWire.TOPIC_EXTRAS, RemoteWire.TOPIC_RECOVERY,
                ),
            ),
        )
        for (cols in listOf(
            RemoteWire.checkupColumns, RemoteWire.healthColumns, RemoteWire.jobsColumns,
            RemoteWire.spaceColumns, RemoteWire.animationsColumns, RemoteWire.homeColumns,
            RemoteWire.extrasColumns, RemoteWire.recoveryColumns,
        )) {
            assertEquals(listOf(RemoteWire.COL_V, RemoteWire.COL_KIND), cols.take(2))
            assertEquals(cols.size, cols.toSet().size)
        }
        assertTrue("note" !in RemoteWire.extrasColumns)
        assertEquals(RemoteWire.COL_FAILED_COUNT, RemoteWire.jobsColumns.last())
        assertTrue(
            RemoteWire.METHODS.containsAll(
                setOf(
                    RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                    RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_CLEANUP_THRESHOLD,
                    RemoteWire.METHOD_ANIMATIONS_SET, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                    RemoteWire.METHOD_HOME_MAKE, RemoteWire.METHOD_HOME_BACK,
                    RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON,
                    RemoteWire.METHOD_EXTRAS_RESTORE_ALL, RemoteWire.METHOD_EXTRAS_SUGGESTION,
                    RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
                ),
            ),
        )
        assertTrue(RemoteWire.isValidExtrasVariant("keep-cast"))
        assertTrue(RemoteWire.isValidExtrasFolder("a1-b2"))
        assertFalse(RemoteWire.isValidExtrasVariant(""))
        assertFalse(RemoteWire.isValidExtrasVariant("Keep_Cast"))
        assertFalse(RemoteWire.isValidExtrasVariant("a".repeat(65)))
        assertFalse(RemoteWire.isValidExtrasFolder("a/b"))
        assertTrue(RemoteWire.isValidHomeComponent("com.example.home/com.example.home.Main\$Launcher"))
        assertFalse(RemoteWire.isValidHomeComponent("com.example.home"))
        assertFalse(RemoteWire.isValidHomeComponent("com.example.home/"))
        assertFalse(RemoteWire.isValidHomeComponent("/com.example.home.Main"))
        assertFalse(RemoteWire.isValidHomeComponent("not a pkg/com.example.Main"))
        assertEquals(true to "keep-cast", RemoteWire.parseExtrasSuggestion("accept:keep-cast"))
        assertEquals(false to "keep-cast", RemoteWire.parseExtrasSuggestion("dismiss:keep-cast"))
        assertNull(RemoteWire.parseExtrasSuggestion("accept:"))
        assertNull(RemoteWire.parseExtrasSuggestion("maybe:keep-cast"))
        assertNull(RemoteWire.parseExtrasSuggestion("accept:Bad_Folder"))
    }

    @Test fun phaseThreeTopicsUseFixedColumns() {
        assertEquals(3, RemoteWire.API_LEVEL_APPS)
        assertEquals(4, RemoteWire.API_LEVEL_SOURCES)
        assertEquals(6, RemoteWire.API_LEVEL)
        assertEquals(
            setOf(
                RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_HEALTH, RemoteWire.TOPIC_JOBS,
                RemoteWire.TOPIC_SPACE, RemoteWire.TOPIC_ANIMATIONS, RemoteWire.TOPIC_HOME,
                RemoteWire.TOPIC_EXTRAS, RemoteWire.TOPIC_RECOVERY,
                RemoteWire.TOPIC_APPS, RemoteWire.TOPIC_HISTORY, RemoteWire.TOPIC_APP, RemoteWire.TOPIC_ABOUT,
                RemoteWire.TOPIC_SOURCES, RemoteWire.TOPIC_SOURCE_OFFER,
            ),
            RemoteWire.TOPICS,
        )
        assertEquals(14, RemoteWire.TOPICS.size)
        for (cols in listOf(
            RemoteWire.checkupColumns, RemoteWire.healthColumns, RemoteWire.jobsColumns,
            RemoteWire.spaceColumns, RemoteWire.animationsColumns, RemoteWire.homeColumns,
            RemoteWire.extrasColumns, RemoteWire.recoveryColumns,
            RemoteWire.appsColumns, RemoteWire.historyColumns, RemoteWire.appColumns, RemoteWire.aboutColumns,
            RemoteWire.sourcesColumns,
        )) {
            assertEquals(listOf(RemoteWire.COL_V, RemoteWire.COL_KIND), cols.take(2))
            assertEquals(cols.size, cols.toSet().size)
        }
        // Free text never crosses: history carries only a code, never the message or detail.
        assertTrue("message" !in RemoteWire.historyColumns)
        assertTrue("detail" !in RemoteWire.historyColumns)
        assertEquals(
            setOf(
                RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_CLEANUP_THRESHOLD,
                RemoteWire.METHOD_ANIMATIONS_SET, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                RemoteWire.METHOD_HOME_MAKE, RemoteWire.METHOD_HOME_BACK,
                RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON,
                RemoteWire.METHOD_EXTRAS_RESTORE_ALL, RemoteWire.METHOD_EXTRAS_SUGGESTION,
                RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
                RemoteWire.METHOD_KEEP_SET, RemoteWire.METHOD_AUTO_MODE, RemoteWire.METHOD_AUTO_LEARNED,
                RemoteWire.METHOD_APP_MODE, RemoteWire.METHOD_COMPILE_FLOOR,
                RemoteWire.METHOD_LAUNCH_MEASURE, RemoteWire.METHOD_LAUNCH_COMPILE_TIMED,
                RemoteWire.METHOD_TRY_SPEED, RemoteWire.METHOD_SHARE_LAUNCH,
                RemoteWire.METHOD_LAUNCH_READING, RemoteWire.METHOD_SHARE_LAUNCHES,
                RemoteWire.METHOD_REMOVE_SHARED,
                RemoteWire.METHOD_SOURCE_ADD, RemoteWire.METHOD_SOURCE_REMOVE,
                RemoteWire.METHOD_SOURCE_SET, RemoteWire.METHOD_SOURCE_CHECK,
                RemoteWire.METHOD_SOURCE_ADD_NEW, RemoteWire.METHOD_SOURCE_LINK,
            ),
            RemoteWire.METHODS,
        )
        assertEquals(33, RemoteWire.METHODS.size)
        assertEquals("pkg", RemoteWire.QUERY_PARAM_PKG)
        assertTrue(RemoteWire.APPS_MODES.containsAll(listOf("selected", "sideloaded", "all")))
        assertTrue(RemoteWire.AUTO_LEARNED_ARGS.containsAll(listOf("on", "off")))
        assertEquals(setOf("mb_500", "gb_1", "gb_2"), RemoteWire.FLOOR_TOKENS)
        assertEquals("compile_floor", RemoteWire.METHOD_COMPILE_FLOOR)
        assertEquals("compile_floor", RemoteWire.COL_COMPILE_FLOOR)
        assertEquals(setOf("auto", "speed", "speed_profile"), RemoteWire.APP_MODE_CHOICES)
        assertEquals(setOf("own", "model", "global", "default", "smart_off"), RemoteWire.AUTO_REASONS)
        assertEquals(
            listOf(RemoteWire.COL_LEARNED, RemoteWire.COL_LEARNED_AVAILABLE, RemoteWire.COL_COMPILE_FLOOR),
            RemoteWire.appsColumns.takeLast(3),
        )
        assertEquals(
            listOf(
                RemoteWire.COL_MODE_OVERRIDE,
                RemoteWire.COL_AUTO_MODE,
                RemoteWire.COL_AUTO_REASON,
                RemoteWire.COL_AUTO_TVS,
            ),
            RemoteWire.appColumns.takeLast(4),
        )
        assertTrue(RemoteWire.SHARE_STATES.containsAll(listOf("none", "ready", "sent", "off")))
    }

    @Test fun installLevelTopicsUseFixedColumns() {
        assertEquals(5, RemoteWire.API_LEVEL_INSTALLS)
        assertEquals(6, RemoteWire.API_LEVEL_AUTO)
        assertEquals(6, RemoteWire.API_LEVEL)
        assertEquals(14, RemoteWire.TOPICS.size)
        assertTrue(RemoteWire.TOPIC_SOURCE_OFFER in RemoteWire.TOPICS)
        assertEquals("id", RemoteWire.QUERY_PARAM_ID)
        assertEquals("pkg", RemoteWire.EXTRA_PKG)
        assertEquals("version_code", RemoteWire.EXTRA_VERSION_CODE)
        assertEquals(
            setOf(
                RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_CLEANUP_THRESHOLD,
                RemoteWire.METHOD_ANIMATIONS_SET, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                RemoteWire.METHOD_HOME_MAKE, RemoteWire.METHOD_HOME_BACK,
                RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON,
                RemoteWire.METHOD_EXTRAS_RESTORE_ALL, RemoteWire.METHOD_EXTRAS_SUGGESTION,
                RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
                RemoteWire.METHOD_KEEP_SET, RemoteWire.METHOD_AUTO_MODE, RemoteWire.METHOD_AUTO_LEARNED,
                RemoteWire.METHOD_APP_MODE, RemoteWire.METHOD_COMPILE_FLOOR,
                RemoteWire.METHOD_LAUNCH_MEASURE, RemoteWire.METHOD_LAUNCH_COMPILE_TIMED,
                RemoteWire.METHOD_TRY_SPEED, RemoteWire.METHOD_SHARE_LAUNCH,
                RemoteWire.METHOD_LAUNCH_READING, RemoteWire.METHOD_SHARE_LAUNCHES,
                RemoteWire.METHOD_REMOVE_SHARED,
                RemoteWire.METHOD_SOURCE_ADD, RemoteWire.METHOD_SOURCE_REMOVE,
                RemoteWire.METHOD_SOURCE_SET, RemoteWire.METHOD_SOURCE_CHECK,
                RemoteWire.METHOD_SOURCE_ADD_NEW, RemoteWire.METHOD_SOURCE_LINK,
            ),
            RemoteWire.METHODS,
        )
        assertEquals(33, RemoteWire.METHODS.size)
        assertEquals(RemoteWire.COL_AUTO, RemoteWire.sourcesColumns.last())
        assertEquals("auto", RemoteWire.EXTRA_AUTO)
        assertEquals("auto", RemoteWire.COL_AUTO)
        assertEquals("ready", RemoteWire.INSTALL_READY)
        assertEquals("pick_file", RemoteWire.INSTALL_PICK_FILE)
        assertEquals(
            listOf(
                RemoteWire.COL_V, RemoteWire.COL_KIND, RemoteWire.COL_ID,
                RemoteWire.COL_VERSION_NAME, RemoteWire.COL_VERSION_CODE, RemoteWire.COL_DOWNLOAD_URL,
                RemoteWire.COL_SHA256, RemoteWire.COL_SIZE, RemoteWire.COL_SIGNERS, RemoteWire.COL_PKG,
                RemoteWire.COL_STATE,
            ),
            RemoteWire.offerColumns,
        )
    }

    @Test fun historyCodesNeverCarryFreeText() {
        assertEquals("success", RemoteWire.historyCode("SUCCESS"))
        assertEquals("not_applied", RemoteWire.historyCode("NOT_APPLIED"))
        assertEquals("other", RemoteWire.historyCode(null))
        assertEquals("other", RemoteWire.historyCode(""))
        assertEquals("other", RemoteWire.historyCode("Failed: out of space"))
        assertEquals("other", RemoteWire.historyCode("SUCCESS\ndropped"))
        assertEquals("other", RemoteWire.historyCode("successful"))
        for (code in RemoteWire.HISTORY_CODES) {
            assertEquals(code, RemoteWire.historyCode(code.uppercase()))
        }
    }
}
