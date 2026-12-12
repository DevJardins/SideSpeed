package io.github.devjardins.sidespeed.companion.remote

import io.github.devjardins.sidespeed.companion.testing.english
import io.github.devjardins.sidespeed.companion.ui.appModeReasonLine
import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test fun spaceRoundTrip() {
        val parsed = parseSpace(
            listOf(
                head(
                    "threshold" to "gb_1", "last_at_ms" to "1731000000000",
                    "last_freed" to "500000000", "last_skipped" to "helper_down",
                ),
            ),
        )
        assertEquals(
            RemoteSpace(
                threshold = "gb_1",
                lastAtMs = 1731000000000L,
                lastFreedBytes = 500000000L,
                lastSkipped = "helper_down",
            ),
            parsed,
        )
    }

    @Test fun spaceEmptySkipReadsNull() {
        val parsed = parseSpace(
            listOf(head("threshold" to "off", "last_at_ms" to "", "last_freed" to "", "last_skipped" to "")),
        )
        assertEquals(RemoteSpace("off", null, null, null), parsed)
    }

    @Test fun spaceUnknownSkipReadsFailed() {
        val parsed = parseSpace(
            listOf(head("threshold" to "mb_500", "last_at_ms" to "1", "last_freed" to "", "last_skipped" to "teleport")),
        )
        assertEquals(RemoteSpace("mb_500", 1L, null, "failed"), parsed)
    }

    @Test fun spaceRejectsBadHead() {
        assertNull(parseSpace(emptyList()))
        assertNull(parseSpace(listOf(head("threshold" to "lots", "last_at_ms" to "", "last_freed" to ""))))
        assertNull(parseSpace(listOf(head("threshold" to "gb_1", "last_at_ms" to "soon", "last_freed" to ""))))
        assertNull(parseSpace(listOf(head("threshold" to "gb_1", "last_at_ms" to "", "last_freed" to "-5"))))
    }

    @Test fun animationsRoundTrip() {
        assertEquals(
            RemoteAnimations(level = "faster", hasOriginals = true, fireOs = false),
            parseAnimations(listOf(head("level" to "faster", "has_originals" to "1", "fire_os" to "0"))),
        )
        assertEquals(
            RemoteAnimations(level = "loading", hasOriginals = false, fireOs = true),
            parseAnimations(listOf(head("level" to "loading", "has_originals" to "", "fire_os" to "1"))),
        )
    }

    @Test fun animationsRejectsBadLevel() {
        assertNull(parseAnimations(emptyList()))
        assertNull(parseAnimations(listOf(head("level" to "turbo", "has_originals" to "0", "fire_os" to "0"))))
        assertNull(parseAnimations(listOf(head("has_originals" to "0"))))
    }

    private fun homeHead(state: String, current: String = "", original: String = "") =
        head("state" to state, "current" to current, "original" to original, "drifted" to "0")

    private fun launcherItem(component: String, label: String) =
        item("component" to component, "label" to label)

    @Test fun homeRoundTrip() {
        val parsed = parseHome(
            listOf(
                homeHead(
                    state = "ready",
                    current = "com.example.home/com.example.home.MainActivity",
                    original = "com.stock.home/com.stock.home.HomeActivity",
                ),
                launcherItem("com.example.home/com.example.home.MainActivity", "My%20Home"),
                launcherItem("bogus", "Bad"),
            ),
        )
        assertEquals(
            RemoteHome(
                state = "ready",
                current = "com.example.home/com.example.home.MainActivity",
                original = "com.stock.home/com.stock.home.HomeActivity",
                drifted = false,
                launchers = listOf(
                    RemoteLauncher("com.example.home/com.example.home.MainActivity", "My Home"),
                ),
            ),
            parsed,
        )
    }

    @Test fun homeEmptyCurrentAndOriginalReadNull() {
        val parsed = parseHome(listOf(homeHead(state = "no_other")))
        assertEquals(RemoteHome("no_other", null, null, false, emptyList()), parsed)
    }

    @Test fun homeRejectsBadHead() {
        assertNull(parseHome(emptyList()))
        assertNull(parseHome(listOf(homeHead(state = "cozy"))))
        assertNull(parseHome(listOf(homeHead(state = "ready", current = "not a component"))))
        assertNull(parseHome(listOf(homeHead(state = "ready", original = "not a component"))))
    }

    private fun extrasHead(
        match: String = "matched",
        variant: String = "abc123",
        variants: String = "abc123;def456",
        recorded: String = "2",
    ) = head(
        "match" to match,
        "folder" to "google-tv",
        "variant" to variant,
        "variants" to variants,
        "header" to "Apps%20for%20Test%20TV",
        "commit" to "abc1234",
        "suggested" to "",
        "helper_block" to "",
        "protection_failed" to "0",
        "recorded" to recorded,
        "current_home_label" to "Test%20Home",
    )

    private fun extrasItem(pkg: String, kind: String, label: String = "App") = item(
        "pkg" to pkg,
        "label" to label,
        "row_kind" to kind,
        "selectable" to "1",
        "optional" to "0",
        "home_flag" to "0",
        "home_blocked" to "0",
        "failed" to "",
    )

    @Test fun extrasRoundTrip() {
        val parsed = parseExtras(
            listOf(
                extrasHead(),
                extrasItem("com.example.one", "on", "First%20App"),
                extrasItem("not a package", "off"),
                extrasItem("com.example.two", "bogus"),
            ),
        )
        assertEquals("matched", parsed!!.match)
        assertEquals("abc123", parsed.variant)
        assertEquals(listOf("abc123", "def456"), parsed.variants)
        assertEquals("Apps for Test TV", parsed.header)
        assertEquals("abc1234", parsed.commit)
        assertEquals(2, parsed.recorded)
        assertEquals("Test Home", parsed.currentHomeLabel)
        assertEquals(
            listOf(RemoteExtrasRow("com.example.one", "First App", "on", true, false, false, false, "")),
            parsed.rows,
        )
    }

    @Test fun extrasRejectsBadHead() {
        assertNull(parseExtras(emptyList()))
        assertNull(parseExtras(listOf(extrasHead(match = "confused"))))
        assertNull(parseExtras(listOf(extrasHead(variant = "has space"))))
        assertNull(parseExtras(listOf(extrasHead(variants = "good-one;bad one"))))
        assertNull(parseExtras(listOf(extrasHead(recorded = "many"))))
    }

    @Test fun recoveryRoundTrip() {
        assertEquals(
            RemoteRecovery(
                canEnable = true,
                enabled = false,
                pendingRevoke = true,
                fireOs = false,
                notice = "needs_location_setting",
            ),
            parseExtrasRecoveryForTest(),
        )
    }

    private fun parseExtrasRecoveryForTest(): RemoteRecovery? = parseRecovery(
        listOf(
            head(
                "can_enable" to "1",
                "enabled" to "0",
                "pending_revoke" to "1",
                "fire_os" to "0",
                "notice" to "needs_location_setting",
            ),
        ),
    )

    @Test fun recoveryUnknownNoticeDegradesToEmpty() {
        val parsed = parseRecovery(
            listOf(
                head(
                    "can_enable" to "0",
                    "enabled" to "1",
                    "pending_revoke" to "0",
                    "fire_os" to "1",
                    "notice" to "teleport",
                ),
            ),
        )
        assertEquals(RemoteRecovery(false, true, false, true, ""), parsed)
        assertNull(parseRecovery(emptyList()))
    }

    private fun appsHead(mode: String) = head(
        "mode" to mode,
        "pkg" to "",
        "label" to "",
        "sideloaded" to "",
        "box" to "",
        "phase" to "",
        "last_ms" to "",
        "last_mode" to "",
        "badge" to "",
    )

    private fun appItem(pkg: String, label: String = "App") = item(
        "mode" to "",
        "pkg" to pkg,
        "label" to label,
        "sideloaded" to "1",
        "box" to "1",
        "phase" to "waiting",
        "last_ms" to "7000",
        "last_mode" to "speed",
        "badge" to "speed_ok",
    )

    @Test fun appsRowsParseKeepAndBadge() {
        val parsed = parseApps(
            listOf(
                appsHead("sideloaded"),
                appItem("com.example.one", "One%3B 1"),
                // A row with an invalid package or phase is dropped, like a bad finding.
                item("pkg" to "not a package!", "phase" to "waiting"),
                item("pkg" to "com.example.bad", "phase" to "turbo"),
            ),
        )
        assertEquals(
            RemoteApps(
                mode = "sideloaded",
                rows = listOf(
                    RemoteAppRow(
                        pkg = "com.example.one",
                        label = "One; 1",
                        sideloaded = true,
                        kept = true,
                        phase = "waiting",
                        lastMs = 7000L,
                        lastMode = "speed",
                        badge = "speed_ok",
                    ),
                ),
            ),
            parsed,
        )
        assertNull(parseApps(listOf(appsHead("everything"))))
        assertNull(parseApps(emptyList()))
    }

    @Test fun appsHeadParsesLearnedColumns() {
        val parsed = parseApps(
            listOf(
                head(
                    "mode" to "selected",
                    "learned" to "off",
                    "learned_available" to "yes",
                ),
                appItem("com.example.one"),
            ),
        )
        assertEquals(false, parsed?.learned)
        assertEquals(true, parsed?.learnedAvailable)
        val on = parseApps(
            listOf(
                head(
                    "mode" to "selected",
                    "learned" to "on",
                    "learned_available" to "no",
                ),
                appItem("com.example.one"),
            ),
        )
        assertEquals(true, on?.learned)
        assertEquals(false, on?.learnedAvailable)
    }

    @Test fun appsHeadWithoutLearnedColumnsHidesRow() {
        val parsed = parseApps(
            listOf(
                appsHead("selected"),
                appItem("com.example.one"),
            ),
        )
        assertNull(parsed?.learned)
        assertNull(parsed?.learnedAvailable)
        assertEquals("selected", parsed?.mode)
    }

    @Test fun appsHeadParsesFloorColumn() {
        val parsed = parseApps(
            listOf(
                head(
                    "mode" to "selected",
                    "compile_floor" to "gb_1",
                ),
                appItem("com.example.one"),
            ),
        )
        assertEquals("gb_1", parsed?.floor)
    }

    @Test fun appsHeadWithUnknownFloorTokenHidesFloorRow() {
        val parsed = parseApps(
            listOf(
                head(
                    "mode" to "selected",
                    "compile_floor" to "mb_512",
                ),
                appItem("com.example.one"),
            ),
        )
        assertNull(parsed?.floor)
        assertEquals("selected", parsed?.mode)
    }

    @Test fun appsHeadWithoutFloorColumnHidesFloorRow() {
        val parsed = parseApps(
            listOf(
                appsHead("selected"),
                appItem("com.example.one"),
            ),
        )
        assertNull(parsed?.floor)
        assertEquals("selected", parsed?.mode)
    }

    @Test fun historyOtherCodeShowsGenericLine() {
        val parsed = parseHistory(
            listOf(
                item(
                    "pkg" to "com.example.one",
                    "label" to "One",
                    "ms" to "8000",
                    "ok" to "1",
                    "code" to "other",
                ),
                item(
                    "pkg" to "com.example.two",
                    "label" to "Two",
                    "ms" to "9000",
                    "ok" to "0",
                    "code" to "not_applied",
                ),
            ),
        )
        // Unknown codes stay raw; the page maps anything outside the known codes to one generic line.
        assertEquals(
            listOf(
                RemoteHistoryItem("com.example.one", "One", 8000L, true, "other"),
                RemoteHistoryItem("com.example.two", "Two", 9000L, false, "not_applied"),
            ),
            parsed,
        )
        assertNull(parseHistory(listOf(item("pkg" to "com.example.one", "ms" to "soon"))))
    }

    @Test fun appDetailRoundTrip() {
        val parsed = parseAppDetail(
            listOf(
                head(
                    "badge" to "speed_profile",
                    "kept" to "1",
                    "left_alone" to "0",
                    "before_ms" to "1200",
                    "after_ms" to "900",
                    "runs" to "7",
                    "verdict" to "faster",
                    "gain_low" to "20",
                    "gain_high" to "30",
                    "before_filter" to "verify",
                    "after_filter" to "speed",
                    "stale" to "0",
                    "launchable" to "1",
                    "home_section" to "1",
                    "share" to "ready",
                ),
            ),
        )
        assertEquals(
            RemoteAppDetail(
                badge = "speed_profile",
                kept = true,
                leftAlone = false,
                beforeMs = 1200L,
                afterMs = 900L,
                runs = 7,
                verdict = "faster",
                gainLow = 20,
                gainHigh = 30,
                beforeFilter = "verify",
                afterFilter = "speed",
                stale = false,
                launchable = true,
                homeSection = true,
                share = "ready",
            ),
            parsed,
        )
        assertNull(parseAppDetail(listOf(head("share" to "eventually"))))
        assertNull(parseAppDetail(listOf(head("verdict" to "eventually"))))
        assertNull(parseAppDetail(listOf(head("before_filter" to "eventually"))))
    }

    @Test fun appDetailParsesOptionalModeColumnsAndFailsClosed() {
        val base = arrayOf(
            "badge" to "speed_ok",
            "kept" to "1",
            "left_alone" to "0",
            "before_ms" to "",
            "after_ms" to "",
            "runs" to "",
            "verdict" to "",
            "gain_low" to "",
            "gain_high" to "",
            "before_filter" to "",
            "after_filter" to "",
            "stale" to "0",
            "launchable" to "1",
            "home_section" to "0",
            "share" to "none",
        )
        // Older TVs omit mode columns: parser stays backward-compatible.
        val legacy = parseAppDetail(listOf(head(*base)))!!
        assertNull(legacy.modeOverride)
        assertNull(legacy.autoMode)
        assertNull(legacy.autoReason)
        assertNull(legacy.autoTvs)

        val full = parseAppDetail(
            listOf(
                head(
                    *base,
                    "mode_override" to RemoteWire.APP_MODE_AUTO,
                    "auto_mode" to RemoteWire.APP_MODE_SPEED_PROFILE,
                    "auto_reason" to RemoteWire.AUTO_REASON_MODEL,
                    "auto_tvs" to "3",
                ),
            ),
        )!!
        assertEquals(RemoteWire.APP_MODE_AUTO, full.modeOverride)
        assertEquals(RemoteWire.APP_MODE_SPEED_PROFILE, full.autoMode)
        assertEquals(RemoteWire.AUTO_REASON_MODEL, full.autoReason)
        assertEquals(3, full.autoTvs)

        assertNull(parseAppDetail(listOf(head(*base, "mode_override" to "speed-profile"))))
        assertNull(parseAppDetail(listOf(head(*base, "auto_mode" to "auto"))))
        assertNull(parseAppDetail(listOf(head(*base, "auto_reason" to "guess"))))
        assertNull(parseAppDetail(listOf(head(*base, "auto_tvs" to "-1"))))
    }

    @Test fun appModeReasonLineCoversAllStates() {
        fun detail(
            modeOverride: String?,
            autoMode: String? = RemoteWire.APP_MODE_SPEED_PROFILE,
            autoReason: String? = RemoteWire.AUTO_REASON_OWN,
            autoTvs: Int? = 0,
        ) = RemoteAppDetail(
            badge = "speed_ok",
            kept = false,
            leftAlone = false,
            beforeMs = null,
            afterMs = null,
            runs = null,
            verdict = null,
            gainLow = null,
            gainHigh = null,
            beforeFilter = null,
            afterFilter = null,
            stale = false,
            launchable = true,
            homeSection = false,
            share = "none",
            modeOverride = modeOverride,
            autoMode = autoMode,
            autoReason = autoReason,
            autoTvs = autoTvs,
        )

        assertNull(appModeReasonLine(detail(modeOverride = null)))
        assertEquals(
            "Always uses speed. Smart Mode won't change it.",
            appModeReasonLine(detail(modeOverride = RemoteWire.APP_MODE_SPEED))!!.english(),
        )
        assertEquals(
            "Always uses speed-profile. Smart Mode won't change it.",
            appModeReasonLine(detail(modeOverride = RemoteWire.APP_MODE_SPEED_PROFILE))!!.english(),
        )
        assertEquals(
            "Smart Mode is off. Using speed.",
            appModeReasonLine(
                detail(
                    modeOverride = RemoteWire.APP_MODE_AUTO,
                    autoMode = RemoteWire.APP_MODE_SPEED,
                    autoReason = RemoteWire.AUTO_REASON_SMART_OFF,
                ),
            )!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on this TV.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED_PROFILE, RemoteWire.AUTO_REASON_OWN))!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 1 TV like this one.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED_PROFILE, RemoteWire.AUTO_REASON_MODEL, 1))!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 3 TVs like this one.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED_PROFILE, RemoteWire.AUTO_REASON_MODEL, 3))!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 1 TV.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED_PROFILE, RemoteWire.AUTO_REASON_GLOBAL, 1))!!.english(),
        )
        assertEquals(
            "Picked speed-profile: it opened faster this way on 4 TVs.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED_PROFILE, RemoteWire.AUTO_REASON_GLOBAL, 4))!!.english(),
        )
        assertEquals(
            "Picked speed. There's not enough launch data for this app yet.",
            appModeReasonLine(detail(RemoteWire.APP_MODE_AUTO, RemoteWire.APP_MODE_SPEED, RemoteWire.AUTO_REASON_DEFAULT, 0))!!.english(),
        )
    }

    @Test fun aboutRoundTrip() {
        assertEquals(
            RemoteAbout(readingOff = true, shareLaunches = false),
            parseAbout(listOf(head("reading_off" to "1", "share_launches" to "0"))),
        )
        assertNull(parseAbout(emptyList()))
    }

    private fun sourceItem(vararg pairs: Pair<String, String>): Map<String, String> {
        val map = mutableMapOf(
            "v" to "1",
            "kind" to "item",
            "id" to "abcdef012345",
            "source_kind" to "github",
            "url" to "https://github.com/owner/repo",
            "pkg" to "com.example.app",
            "state" to "ok",
            "latest" to "",
            "prerelease" to "0",
            "filter" to "",
            "last_check" to "",
            "error" to "",
        )
        for ((key, value) in pairs) map[key] = value
        return map
    }

    @Test fun parseSourcesDecodesUrlAndLatest() {
        val parsed = parseSources(
            listOf(
                sourceItem(
                    "url" to "https://example.com/app%2Cver.apk",
                    "source_kind" to "direct_url",
                    "latest" to "v1.0%3Bfix",
                    "prerelease" to "1",
                    "filter" to "*.apk",
                    "last_check" to "1731000000000",
                ),
            ),
        )
        assertEquals(
            listOf(
                RemoteSource(
                    id = "abcdef012345",
                    sourceKind = "direct_url",
                    url = "https://example.com/app,ver.apk",
                    pkg = "com.example.app",
                    state = "ok",
                    latest = "v1.0;fix",
                    prerelease = true,
                    filter = "*.apk",
                    lastCheckMs = 1731000000000L,
                    error = null,
                ),
            ),
            parsed,
        )
    }

    @Test fun parseSourcesDropsBadRows() {
        val rows = listOf(
            sourceItem("id" to "bogus"),
            sourceItem("id" to "ABCDEF012345"),
            sourceItem("state" to "stale"),
            sourceItem("prerelease" to "2"),
            sourceItem("prerelease" to ""),
            sourceItem("last_check" to "yesterday"),
            sourceItem("source_kind" to "gitea"),
            sourceItem("source_kind" to ""),
            head("state" to "ok"),
            sourceItem(),
        )
        val parsed = parseSources(rows)
        assertEquals(1, parsed.size)
        assertEquals("abcdef012345", parsed[0].id)
    }

    @Test fun parseSourcesReadsAuto() {
        assertTrue(parseSources(listOf(sourceItem("auto" to "1"))).single().auto)
        assertFalse(parseSources(listOf(sourceItem("auto" to "0"))).single().auto)
        // TVs below api 6 send no auto column: off, not a dropped row.
        assertFalse(parseSources(listOf(sourceItem())).single().auto)
        assertTrue(parseSources(listOf(sourceItem("auto" to "2"))).isEmpty())
    }

    @Test fun parseSourcesReadsInstallMarker() {
        assertEquals(
            SourceInstall.READY,
            parseSources(listOf(sourceItem("install" to "ready"))).single().install,
        )
        assertEquals(
            SourceInstall.PICK_FILE,
            parseSources(listOf(sourceItem("install" to "pick_file"))).single().install,
        )
        assertEquals(
            SourceInstall.NONE,
            parseSources(listOf(sourceItem("install" to ""))).single().install,
        )
        assertEquals(
            SourceInstall.NONE,
            parseSources(listOf(sourceItem("install" to "tomorrow"))).single().install,
        )
        assertEquals(
            SourceInstall.NONE,
            parseSources(listOf(sourceItem().minus("install"))).single().install,
        )
    }

    private fun offerItem(vararg pairs: Pair<String, String>): Map<String, String> {
        val map = mutableMapOf(
            "v" to "1",
            "kind" to "item",
            "id" to "abcdef012345",
            "version_name" to "1.5",
            "version_code" to "42",
            "download_url" to "https://example.com/app.apk",
            "sha256" to "ab12".repeat(16),
            "size" to "123456",
            "signers" to "cd34".repeat(16),
            "pkg" to "com.example.app",
        )
        for ((key, value) in pairs) map[key] = value
        return map
    }

    @Test fun parseSourceOfferReadsEveryColumn() {
        assertEquals(
            SourceOffer(
                id = "abcdef012345",
                versionName = "1.5",
                versionCode = 42L,
                downloadUrl = "https://example.com/app.apk",
                sha256 = "ab12".repeat(16),
                size = 123456L,
                signers = setOf("cd34".repeat(16)),
                pkg = "com.example.app",
            ),
            parseSourceOffer(listOf(offerItem())),
        )
    }

    @Test fun parseSourceOfferAllowsEmptyOptionalColumns() {
        assertEquals(
            SourceOffer(
                id = "abcdef012345",
                versionName = "1.5",
                versionCode = null,
                downloadUrl = "https://example.com/app.apk",
                sha256 = null,
                size = null,
                signers = emptySet(),
                pkg = null,
            ),
            parseSourceOffer(
                listOf(
                    offerItem(
                        "version_code" to "",
                        "sha256" to "",
                        "size" to "",
                        "signers" to "",
                        "pkg" to "",
                    ),
                ),
            ),
        )
    }

    @Test fun parseSourceOfferAcceptsBlankVersionName() {
        val offer = parseSourceOffer(listOf(offerItem("version_name" to "")))
        assertEquals("abcdef012345", offer?.id)
        assertNull(offer?.versionName)
        assertEquals(42L, offer?.versionCode)
        assertEquals("https://example.com/app.apk", offer?.downloadUrl)
    }

    @Test fun parseSourceOfferRefusesBadFields() {
        val bad = listOf(
            offerItem("id" to "bogus"),
            offerItem("version_code" to "1.5"),
            offerItem("download_url" to "http://example.com/app.apk"),
            offerItem("download_url" to "https://user:pass@example.com/app.apk"),
            offerItem("download_url" to "https://example.com/é.apk"),
            offerItem("download_url" to "https://example.com/my app.apk"),
            offerItem("download_url" to "ftp://example.com/app.apk"),
            offerItem("sha256" to "xyz"),
            offerItem("size" to "0"),
            offerItem("size" to "-5"),
            offerItem("size" to "lots"),
            offerItem("signers" to "xyz"),
            offerItem("signers" to "cd34".repeat(16) + ";xyz"),
            offerItem("pkg" to "not a package!"),
        )
        for (row in bad) assertNull(parseSourceOffer(listOf(row)), "accepted $row")
        assertNull(parseSourceOffer(emptyList()))
        assertNull(parseSourceOffer(listOf(head("id" to "abcdef012345"))))
    }

    @Test fun parseSourceOfferDecodesUrl() {
        assertEquals(
            "https://example.com/a,b.apk",
            parseSourceOffer(listOf(offerItem("download_url" to "https://example.com/a%2Cb.apk")))?.downloadUrl,
        )
    }

    @Test fun parseSourcesEmptyIsEmptyList() {
        assertEquals(emptyList(), parseSources(emptyList()))
        assertEquals(
            listOf(
                RemoteSource(
                    id = "abcdef012345",
                    sourceKind = "github",
                    url = "https://github.com/owner/repo",
                    pkg = null,
                    state = "error",
                    latest = null,
                    prerelease = false,
                    filter = null,
                    lastCheckMs = null,
                    error = "network",
                ),
            ),
            parseSources(
                listOf(
                    sourceItem(
                        "pkg" to "",
                        "state" to "error",
                        "latest" to "",
                        "filter" to "",
                        "last_check" to "",
                        "error" to "network",
                    ),
                ),
            ),
        )
    }

    @Test fun appDetailReadsCompileStateAndTreatsMissingOrUnknownAsUnknown() {
        val base = arrayOf(
            "badge" to "speed_ok",
            "kept" to "0",
            "left_alone" to "0",
            "before_ms" to "",
            "after_ms" to "",
            "runs" to "",
            "verdict" to "",
            "gain_low" to "",
            "gain_high" to "",
            "before_filter" to "",
            "after_filter" to "",
            "stale" to "0",
            "launchable" to "1",
            "home_section" to "0",
            "share" to "none",
        )
        val full = parseAppDetail(listOf(head(*base, "compile_state" to "full", "state_read_ms" to "42")))!!
        assertEquals(RemoteWire.COMPILE_STATE_FULL, full.compileState)
        assertEquals(42L, full.stateReadMs)
        assertNull(parseAppDetail(listOf(head(*base, "compile_state" to "", "state_read_ms" to "")))!!.compileState)
        assertEquals(
            RemoteWire.COMPILE_STATE_UNKNOWN,
            parseAppDetail(listOf(head(*base, "compile_state" to "mystery")))!!.compileState,
        )
        assertEquals(RemoteWire.COMPILE_STATE_UNKNOWN, parseAppDetail(listOf(head(*base)))!!.compileState)
        assertNull(parseAppDetail(listOf(head(*base, "state_read_ms" to "nope")))!!.stateReadMs)
    }

    @Test fun opsParsingKeepsUnknownTokensAsUnknown() {
        val row = parseOps(
            listOf(
                item(
                    "at_ms" to "9",
                    "op" to "compile",
                    "mode" to "speed",
                    "result" to "ok",
                    "elapsed_ms" to "1500",
                    "before" to "verified_only",
                    "after" to "nope",
                    "free_before" to "",
                    "free_after" to "80",
                ),
            ),
        ).single()
        assertEquals(RemoteWire.OP_COMPILE, row.op)
        assertEquals(RemoteWire.COMPILE_STATE_VERIFIED, row.before)
        assertNull(row.after)
        assertNull(row.freeBefore)
        assertEquals(80L, row.freeAfter)
        assertNull(row.freeDelta)
        val missing = parseOps(listOf(item("at_ms" to "1"))).single()
        assertNull(missing.op)
        assertNull(missing.result)
        assertNull(missing.elapsedMs)
        assertEquals(emptyList(), parseOps(listOf(item("at_ms" to "nope"))))
    }

    @Test fun storageParsingReadsRowsAndUnknownTokens() {
        val parsed = parseStorage(
            listOf(
                head(
                    "free_bytes" to "100",
                    "total_bytes" to "1000",
                    "state" to "ok",
                    "tier" to "full",
                    "usage_page" to "1",
                ),
                item(
                    "pkg" to "com.example.one",
                    "name" to "One",
                    "sideloaded" to "1",
                    "kept" to "0",
                    "app_bytes" to "10",
                    "data_bytes" to "",
                    "cache_bytes" to "nope",
                ),
            ),
        )!!
        assertEquals(RemoteWire.STORAGE_STATE_OK, parsed.state)
        assertEquals(RemoteWire.TIER_FULL, parsed.tier)
        assertTrue(parsed.usagePage)
        assertEquals(100L, parsed.freeBytes)
        assertEquals("com.example.one", parsed.rows.single().pkg)
        assertEquals(10L, parsed.rows.single().appBytes)
        assertNull(parsed.rows.single().dataBytes)
        assertNull(parsed.rows.single().cacheBytes)
        val unknown = parseStorage(listOf(head("state" to "mystery", "tier" to "nope")))!!
        assertEquals(RemoteWire.COMPILE_STATE_UNKNOWN, unknown.state)
        assertNull(unknown.tier)
        assertNull(parseStorage(listOf(item("pkg" to "com.example.one"))))
    }
}
