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
        assertEquals(2, RemoteWire.API_LEVEL)
        assertEquals(
            setOf(
                RemoteWire.TOPIC_CHECKUP, RemoteWire.TOPIC_HEALTH, RemoteWire.TOPIC_JOBS,
                RemoteWire.TOPIC_SPACE, RemoteWire.TOPIC_ANIMATIONS, RemoteWire.TOPIC_HOME,
                RemoteWire.TOPIC_EXTRAS, RemoteWire.TOPIC_RECOVERY,
            ),
            RemoteWire.TOPICS,
        )
        assertEquals(8, RemoteWire.TOPICS.size)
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
        assertEquals(
            setOf(
                RemoteWire.METHOD_CHECKUP_REFRESH, RemoteWire.METHOD_CHECKUP_FIX, RemoteWire.METHOD_CHECKUP_FIX_ALL,
                RemoteWire.METHOD_CLEANUP_NOW, RemoteWire.METHOD_CLEANUP_THRESHOLD,
                RemoteWire.METHOD_ANIMATIONS_SET, RemoteWire.METHOD_ANIMATIONS_RESTORE,
                RemoteWire.METHOD_HOME_MAKE, RemoteWire.METHOD_HOME_BACK,
                RemoteWire.METHOD_EXTRAS_OFF, RemoteWire.METHOD_EXTRAS_ON,
                RemoteWire.METHOD_EXTRAS_RESTORE_ALL, RemoteWire.METHOD_EXTRAS_SUGGESTION,
                RemoteWire.METHOD_RECOVERY_ON, RemoteWire.METHOD_RECOVERY_OFF,
            ),
            RemoteWire.METHODS,
        )
        assertEquals(15, RemoteWire.METHODS.size)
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
}
