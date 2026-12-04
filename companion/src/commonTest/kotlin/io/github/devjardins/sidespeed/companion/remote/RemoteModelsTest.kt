package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.testing.english
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteModelsTest {
    private fun head(vararg pairs: Pair<String, String>): Map<String, String> {
        val map = mutableMapOf("v" to "1", "kind" to "head")
        for ((key, value) in pairs) map[key] = value
        return map
    }

    private fun item(vararg pairs: Pair<String, String>): Map<String, String> {
        val map = mutableMapOf("v" to "1", "kind" to "item")
        for ((key, value) in pairs) map[key] = value
        return map
    }

    @Test fun checkupLoading() {
        assertEquals(
            RemoteCheckup.Loading,
            parseCheckup(listOf(head("state" to "loading", "checked_ms" to "", "incomplete" to "0"))),
        )
    }

    @Test fun checkupAllGood() {
        assertEquals(
            RemoteCheckup.AllGood,
            parseCheckup(listOf(head("state" to "all_good", "checked_ms" to "1731000000000", "incomplete" to "0"))),
        )
    }

    @Test fun checkupFindingsDecodeLabels() {
        val rows = listOf(
            head("state" to "findings", "checked_ms" to "1731000000000", "incomplete" to "1"),
            item(
                "id" to "optimize_lost", "severity" to "recommended", "fix" to "optimize_now",
                "safe_for_all" to "1", "count" to "5",
                "labels" to "A%2C B;C%0AD", "more" to "2",
            ),
            item(
                "id" to "storage_low", "severity" to "needs_action", "fix" to "clean_up",
                "safe_for_all" to "1", "free_bytes" to "1200000000", "total_bytes" to "8000000000",
            ),
            item(
                "id" to "updates", "severity" to "info", "fix" to "open_my_apps",
                "safe_for_all" to "0", "count" to "3",
            ),
            item(
                "id" to "restore_pending", "severity" to "needs_action", "fix" to "restore_app",
                "safe_for_all" to "0", "labels" to "Solo",
            ),
        )
        val parsed = parseCheckup(rows)
        assertIs<RemoteCheckup.Findings>(parsed)
        assertEquals(4, parsed.items.size)
        assertTrue(parsed.incomplete)
        assertEquals(1731000000000L, parsed.checkedMs)
        val lost = parsed.items[0]
        assertEquals(listOf("A, B", "C\nD"), lost.labels)
        assertEquals(2, lost.more)
        assertEquals(5, lost.count)
        val storage = parsed.items[1]
        assertEquals(1200000000L, storage.freeBytes)
        assertEquals(8000000000L, storage.totalBytes)
        val restore = parsed.items[3]
        assertEquals(listOf("Solo"), restore.labels)
    }

    @Test fun unknownFindingIsDropped() {
        val rows = listOf(
            head("state" to "findings", "checked_ms" to "1", "incomplete" to "0"),
            item("id" to "faster_tv", "severity" to "info", "fix" to "clean_up", "safe_for_all" to "1"),
            item("id" to "storage_low", "severity" to "urgent", "fix" to "clean_up", "safe_for_all" to "1"),
            item("id" to "storage_low", "severity" to "needs_action", "fix" to "beam_up", "safe_for_all" to "1"),
            item(
                "id" to "storage_low", "severity" to "needs_action", "fix" to "clean_up",
                "safe_for_all" to "1", "free_bytes" to "10", "total_bytes" to "20",
            ),
        )
        val parsed = parseCheckup(rows)
        assertIs<RemoteCheckup.Findings>(parsed)
        assertEquals(1, parsed.items.size)
        assertEquals("storage_low", parsed.items.single().id)
    }

    @Test fun checkupRejectsBadHead() {
        assertNull(parseCheckup(emptyList()))
        assertNull(parseCheckup(listOf(head("state" to "confused", "checked_ms" to "1", "incomplete" to "0"))))
        assertNull(parseCheckup(listOf(item("id" to "storage_low"))))
    }

    @Test fun healthDecodesModel() {
        val parsed = parseHealth(
            listOf(
                head(
                    "free_bytes" to "1200000000", "total_bytes" to "8000000000",
                    "avail_mem" to "900000000", "total_mem" to "4000000000",
                    "name" to "Living%20Room", "manufacturer" to "Amazon", "model" to "Fire%20TV%20Cube",
                    "android" to "14", "sdk" to "34", "helper" to "up",
                    "recovery_on" to "1", "recovery_last" to "started_again",
                    "recovery_refresh_failed" to "0",
                ),
            ),
        )!!
        assertEquals(1200000000L, parsed.freeBytes)
        assertEquals(8000000000L, parsed.totalBytes)
        assertEquals(900000000L, parsed.availMem)
        assertEquals(4000000000L, parsed.totalMem)
        assertEquals("Living Room", parsed.name)
        assertEquals("Amazon", parsed.manufacturer)
        assertEquals("Fire TV Cube", parsed.model)
        assertEquals("14", parsed.android)
        assertEquals(34, parsed.sdk)
        assertEquals("up", parsed.helper)
        assertTrue(parsed.recoveryOn)
        assertEquals("started_again", parsed.recoveryLast)
    }

    @Test fun unknownRecoveryReadsFailed() {
        val parsed = parseHealth(
            listOf(
                head(
                    "free_bytes" to "1", "total_bytes" to "2", "avail_mem" to "3", "total_mem" to "4",
                    "name" to "", "manufacturer" to "", "model" to "", "android" to "",
                    "sdk" to "34", "helper" to "down",
                    "recovery_on" to "0", "recovery_last" to "teleport",
                    "recovery_refresh_failed" to "1",
                ),
            ),
        )!!
        assertEquals("failed", parsed.recoveryLast)
        assertEquals("down", parsed.helper)
    }

    @Test fun healthRejectsBadNumbers() {
        assertNull(parseHealth(emptyList()))
        assertNull(
            parseHealth(
                listOf(
                    head(
                        "free_bytes" to "lots", "total_bytes" to "2", "avail_mem" to "3", "total_mem" to "4",
                        "sdk" to "34", "helper" to "up",
                    ),
                ),
            ),
        )
    }

    @Test fun jobsParse() {
        val parsed = parseJobs(
            listOf(
                item(
                    "topic" to "checkup", "action" to "clean_up", "state" to "running",
                    "code" to "", "started_ms" to "100",
                ),
                item(
                    "topic" to "checkup", "action" to "fix_all", "state" to "done",
                    "code" to "ok", "started_ms" to "50", "finished_ms" to "90",
                ),
            ),
        )!!
        assertEquals(2, parsed.size)
        assertEquals(RemoteJob("checkup", "clean_up", true, "", null, null), parsed[0])
        assertEquals(RemoteJob("checkup", "fix_all", false, "ok", null, null), parsed[1])
        assertEquals(emptyList(), parseJobs(emptyList()))
    }

    @Test fun jobsRejectMalformedRows() {
        assertNull(parseJobs(listOf(item("topic" to "checkup", "action" to "clean_up", "state" to "napping"))))
        assertNull(parseJobs(listOf(item("action" to "clean_up", "state" to "running"))))
    }

    @Test fun phaseOneJobsParseWithoutFailedCount() {
        val parsed = parseJobs(
            listOf(
                item("topic" to "checkup", "action" to "clean_up", "state" to "done", "code" to "ok"),
                item(
                    "topic" to "extras", "action" to "off", "state" to "done",
                    "code" to "ok", "failed_count" to "2",
                ),
                item(
                    "topic" to "extras", "action" to "off", "state" to "done",
                    "code" to "ok", "failed_count" to "",
                ),
            ),
        )!!
        assertEquals(3, parsed.size)
        assertNull(parsed[0].failedCount)
        assertEquals(2, parsed[1].failedCount)
        assertNull(parsed[2].failedCount)
        assertNull(
            parseJobs(
                listOf(
                    item(
                        "topic" to "extras", "action" to "off", "state" to "done",
                        "code" to "ok", "failed_count" to "many",
                    ),
                ),
            ),
        )
    }

    @Test fun bytesFormatInGbAndMb() {
        assertEquals("1.2 GB", remoteBytes(1_200_000_000L).english())
        assertEquals("800 MB", remoteBytes(800_000_000L).english())
    }
}
