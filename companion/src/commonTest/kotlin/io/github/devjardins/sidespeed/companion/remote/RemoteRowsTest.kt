package io.github.devjardins.sidespeed.companion.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteRowsTest {
    private val head =
        "Row: 0 v=1, kind=head, state=findings, checked_ms=1731000000000, incomplete=0, " +
            "id=, severity=, fix=, safe_for_all=, free_bytes=, total_bytes=, count=, labels=, more="
    private val item =
        "Row: 1 v=1, kind=item, state=, checked_ms=, incomplete=, id=storage_low, severity=needs_action, " +
            "fix=clean_up, safe_for_all=1, free_bytes=1200000000, total_bytes=8000000000, count=, labels=, more="

    @Test fun parsesMultipleRows() {
        val rows = parseRemoteRows("$head\n$item")!!
        assertEquals(2, rows.size)
        assertEquals("head", rows[0]["kind"])
        assertEquals("findings", rows[0]["state"])
        assertEquals("item", rows[1]["kind"])
        assertEquals("storage_low", rows[1]["id"])
        assertEquals("1200000000", rows[1]["free_bytes"])
    }

    @Test fun rejectsWrongVersion() {
        assertNull(parseRemoteRows(head.replace("v=1", "v=2")))
        assertNull(parseRemoteRows("$head\n${item.replace("v=1", "v=2")}"))
    }

    @Test fun emptyOutputIsNull() {
        assertNull(parseRemoteRows(""))
        assertNull(parseRemoteRows("   \n"))
        assertNull(parseRemoteRows("No result found."))
    }

    @Test fun providerMissingIsNull() {
        assertNull(
            parseRemoteRows(
                "Error while accessing provider:io.github.devjardins.sidespeed.status\n" +
                    "java.lang.IllegalStateException: Could not find provider: io.github.devjardins.sidespeed.status\n",
            ),
        )
    }

    @Test fun malformedRowIsNull() {
        assertNull(parseRemoteRows("Row: 0 v=1, kind=head, oops-without-equals"))
        assertNull(parseRemoteRows("Row: 0"))
        assertNull(parseRemoteRows("some other output"))
    }

    @Test fun encodedValuesSurvive() {
        val rows = parseRemoteRows(
            "Row: 0 v=1, kind=item, id=updates, labels=My%20App%3BInc, more=2",
        )!!
        assertTrue(rows.isNotEmpty())
        assertEquals("My%20App%3BInc", rows.single()["labels"])
    }
}
