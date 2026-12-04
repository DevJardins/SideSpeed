package io.github.devjardins.sidespeed.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
}
