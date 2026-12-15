package io.github.devjardins.sidespeed.companion.tv

import io.github.devjardins.sidespeed.launch.LaunchLog
import io.github.devjardins.sidespeed.launch.LaunchTuple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TvCommandsTest {
    private val id = "0123456789abcdef"
    private val secret = "ab".repeat(32)
    private val nonce = "cd".repeat(32)

    @Test fun writeProveAndForgetUseTheCheckedHexOnly() {
        assertEquals(
            "umask 077 && mkdir -p /data/local/tmp/.sidespeed-id && " +
                "printf '%s' $secret > /data/local/tmp/.sidespeed-id/$id.tmp && " +
                "mv -f /data/local/tmp/.sidespeed-id/$id.tmp /data/local/tmp/.sidespeed-id/$id",
            TvCommands.writeSecret(id, secret),
        )
        assertEquals(
            "if command -v sha256sum >/dev/null 2>&1; then h=sha256sum; else h=sha1sum; fi; " +
                "{ cat /data/local/tmp/.sidespeed-id/$id && printf '%s' $nonce; } | \$h",
            TvCommands.proveSecret(id, nonce),
        )
        assertEquals(
            "rm -f /data/local/tmp/.sidespeed-id/$id",
            TvCommands.forgetSecret(id),
        )
    }

    @Test fun callResetPackageIsFixedCommand() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method reset_package --arg com.example.app",
            TvCommands.callResetPackage("com.example.app"),
        )
    }

    @Test fun callResetPackageRejectsInvalidPackage() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callResetPackage("") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callResetPackage("not a package!") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callResetPackage("com.example.app; rm -rf /") }
    }

    @Test fun identityCommandsRefuseAnythingThatIsNotLowercaseHexOfTheRightLength() {
        val bad = listOf(
            id.drop(1),
            id.uppercase(),
            "$id ",
            "$id;id",
            "\$(id)",
            "$id\n",
        )
        for (value in bad) {
            assertFailsWith<IllegalArgumentException> { TvCommands.writeSecret(value, secret) }
            assertFailsWith<IllegalArgumentException> { TvCommands.proveSecret(value, nonce) }
            assertFailsWith<IllegalArgumentException> { TvCommands.forgetSecret(value) }
        }
        for (value in listOf(secret.drop(2), secret.uppercase(), "$secret ", "$secret;id", "\$(id)", "$secret\n")) {
            assertFailsWith<IllegalArgumentException> { TvCommands.writeSecret(id, value) }
        }
        for (value in listOf(nonce.drop(2), nonce.uppercase(), "$nonce ", "$nonce;id", "\$(id)", "$nonce\n")) {
            assertFailsWith<IllegalArgumentException> { TvCommands.proveSecret(id, value) }
        }
    }

    @Test fun launchLogIsFixedCommand() {
        assertEquals(
            "logcat -d -b events -v epoch -T 0.000 " +
                "-s am_proc_start:I wm_activity_launch_time:I am_activity_launch_time:I",
            TvCommands.launchLog(0),
        )
        assertEquals(
            "logcat -d -b events -v epoch -T 1796187942.000 " +
                "-s am_proc_start:I wm_activity_launch_time:I am_activity_launch_time:I",
            TvCommands.launchLog(1796187942),
        )
    }

    @Test fun launchLogRejectsBadSince() {
        assertFailsWith<IllegalArgumentException> { TvCommands.launchLog(-1) }
        assertFailsWith<IllegalArgumentException> { TvCommands.launchLog(10_000_000_000) }
    }

    @Test fun callAddLaunchesFormatsAndCaps() {
        val one = LaunchTuple(1_796_187_943_402L, "a.b", 736, true)
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method add_launches --arg '1796187943402 a.b 736 1'",
            TvCommands.callAddLaunches(listOf(one)),
        )
        val many = (0 until 60).map { LaunchTuple(1_796_187_943_402L + it, "a.b", 100 + it, it % 2 == 0) }
        val lines = TvCommands.callAddLaunches(many)
            .substringAfter("--arg '").removeSuffix("'").split(";")
        assertEquals(50, lines.size)
        assertEquals(LaunchLog.parseTuple(lines.last()), many.last())
        assertEquals(LaunchLog.parseTuple(lines.first()), many[10])
    }

    @Test fun checkupFixBuildsExactCommand() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method checkup_fix --arg clean_up",
            TvCommands.callCheckupFix("clean_up"),
        )
    }

    @Test fun checkupFixRefusesOpenFixes() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callCheckupFix("open_my_apps") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCheckupFix("open_reboot_recovery") }
    }

    @Test fun checkupFixRefusesInjection() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callCheckupFix("clean_up;reboot") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCheckupFix("") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCheckupFix("CLEAN_UP") }
    }

    @Test fun okResultParsesJob() {
        assertEquals(
            ContentCallResult.Ok(queued = 0, reqSeq = 0L, job = "checkup"),
            TvCommands.parseContentCallResult("Bundle[{ok=true, job=checkup, req_seq=0}]"),
        )
    }

    @Test fun okWithoutJobStillParses() {
        assertEquals(
            ContentCallResult.Ok(queued = 1, reqSeq = 2L, job = null),
            TvCommands.parseContentCallResult("Bundle[{ok=true, queued=1, req_seq=2}]"),
        )
    }

    @Test fun checkupQueriesAreFixedCommands() {
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/checkup",
            TvCommands.QUERY_CHECKUP,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/health",
            TvCommands.QUERY_HEALTH,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/jobs",
            TvCommands.QUERY_JOBS,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method checkup_refresh",
            TvCommands.CALL_CHECKUP_REFRESH,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method checkup_fix_all",
            TvCommands.CALL_CHECKUP_FIX_ALL,
        )
    }

    @Test fun callAddLaunchesRejectsQuote() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callAddLaunches(emptyList()) }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callAddLaunches(listOf(LaunchTuple(1_796_187_943_402L, "a'b", 736, true)))
        }
    }

    @Test fun homeComponentWithNestedClassIsQuoted() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method home_make --arg 'com.example.home/com.example.home.Main\$Launcher'",
            TvCommands.callHomeMake("com.example.home/com.example.home.Main\$Launcher"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("com.example.home") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("com.example.home/") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("/com.example.home.Main") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("not a pkg/com.example.Main") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("com.example.home/com.example.\$1") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("com.example.home/com.example.Main'; reboot; echo '") }
    }

    @Test fun extrasBatchRejectsDuplicatesAndOverlongCommand() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method extras_off --arg 'a.b;c.d' --extra variant:s:keep-cast",
            TvCommands.callExtrasOff(listOf("a.b", "c.d"), "keep-cast"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method extras_on --arg 'a.b' --extra variant:s:keep-cast",
            TvCommands.callExtrasOn(listOf("a.b"), "keep-cast"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasOff(emptyList(), "keep-cast") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasOff(listOf("a.b", "a.b"), "keep-cast") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasOn(listOf("a.b", "a.b"), "keep-cast") }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callExtrasOff((0..100).map { "a.$it" }, "keep-cast")
        }
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasOff(listOf("not a package!"), "keep-cast") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasOff(listOf("a.b"), "Bad_Variant") }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callExtrasOff((0 until 100).map { "com.example.${"a".repeat(30)}.p$it" }, "keep-cast")
        }
    }

    @Test fun toolsBuildersRejectUnknownTokens() {
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/space",
            TvCommands.QUERY_SPACE,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/animations",
            TvCommands.QUERY_ANIMATIONS,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/home",
            TvCommands.QUERY_HOME,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/extras",
            TvCommands.QUERY_EXTRAS,
        )
        assertEquals(
            TvCommands.QUERY_EXTRAS,
            TvCommands.queryExtras(null),
        )
        assertEquals(
            "content query --uri 'content://io.github.devjardins.sidespeed.status/extras?variant=keep-cast'",
            TvCommands.queryExtras("keep-cast"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.queryExtras("Bad_Variant") }
        assertFailsWith<IllegalArgumentException> { TvCommands.queryExtras("") }
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/recovery",
            TvCommands.QUERY_RECOVERY,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method cleanup_now",
            TvCommands.CALL_CLEANUP_NOW,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method animations_restore",
            TvCommands.CALL_ANIMATIONS_RESTORE,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method home_back",
            TvCommands.CALL_HOME_BACK,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method extras_restore_all",
            TvCommands.CALL_EXTRAS_RESTORE_ALL,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method recovery_on",
            TvCommands.CALL_RECOVERY_ON,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method recovery_off",
            TvCommands.CALL_RECOVERY_OFF,
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method cleanup_threshold --arg off",
            TvCommands.callCleanupThreshold("off"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method cleanup_threshold --arg gb_1",
            TvCommands.callCleanupThreshold("gb_1"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callCleanupThreshold("weekly") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCleanupThreshold("") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method animations_set --arg faster",
            TvCommands.callAnimationsSet("faster"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callAnimationsSet("loading") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callAnimationsSet("custom") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callAnimationsSet("turbo;reboot") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callHomeMake("com.example.home/com.example.\$1") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method extras_suggestion --arg 'accept:keep-cast'",
            TvCommands.callExtrasSuggestion(true, "keep-cast"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method extras_suggestion --arg 'dismiss:keep-cast'",
            TvCommands.callExtrasSuggestion(false, "keep-cast"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasSuggestion(true, "Bad_Folder") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callExtrasSuggestion(true, "a/b") }
    }

    @Test fun appsBuildersRejectBadPackagesAndTokens() {
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/apps",
            TvCommands.QUERY_APPS,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/history",
            TvCommands.QUERY_HISTORY,
        )
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/about",
            TvCommands.QUERY_ABOUT,
        )
        assertEquals(
            "content query --uri 'content://io.github.devjardins.sidespeed.status/app?pkg=com.example.app'",
            TvCommands.queryApp("com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.queryApp("") }
        assertFailsWith<IllegalArgumentException> { TvCommands.queryApp("not a package!") }
        assertFailsWith<IllegalArgumentException> { TvCommands.queryApp("com.example.app'; reboot; echo '") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method keep_set --arg com.example.app --extra keep:b:true",
            TvCommands.callKeepSet("com.example.app", true),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method keep_set --arg com.example.app --extra keep:b:false",
            TvCommands.callKeepSet("com.example.app", false),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callKeepSet("", true) }
        assertFailsWith<IllegalArgumentException> { TvCommands.callKeepSet("not a package!", false) }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method auto_mode --arg selected",
            TvCommands.callAutoMode("selected"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method auto_mode --arg all",
            TvCommands.callAutoMode("all"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callAutoMode("everything") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callAutoMode("") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callAutoMode("selected;reboot") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method compile_floor --arg mb_500",
            TvCommands.callCompileFloor("mb_500"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method compile_floor --arg gb_2",
            TvCommands.callCompileFloor("gb_2"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callCompileFloor("MB_500") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCompileFloor("") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCompileFloor(" mb_500") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callCompileFloor("mb_512") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method auto_learned --arg on",
            TvCommands.callAutoLearned(true),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method auto_learned --arg off",
            TvCommands.callAutoLearned(false),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method launch_measure --arg com.example.app",
            TvCommands.callLaunchMeasure("com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callLaunchMeasure("not a package!") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method try_speed --arg com.example.app",
            TvCommands.callTrySpeed("com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callTrySpeed("") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method share_launch --arg com.example.app",
            TvCommands.callShareLaunch("com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callShareLaunch("com.example.app; reboot") }
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method launch_reading --arg on",
            TvCommands.callLaunchReading(true),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method share_launches --arg off",
            TvCommands.callShareLaunches(false),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method remove_shared",
            TvCommands.CALL_REMOVE_SHARED,
        )
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callKeepSet("com.example.${"a".repeat(4096)}", true)
        }
    }

    @Test fun timedCompileModeIsTypedExtra() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method launch_compile_timed --arg com.example.app --extra mode:s:speed",
            TvCommands.callLaunchCompileTimed("com.example.app", "speed"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method launch_compile_timed --arg com.example.app --extra mode:s:speed_profile",
            TvCommands.callLaunchCompileTimed("com.example.app", "speed_profile"),
        )
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callLaunchCompileTimed("com.example.app", "speed-profile")
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callLaunchCompileTimed("com.example.app", "turbo")
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callLaunchCompileTimed("not a package!", "speed")
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callLaunchCompileTimed("com.example.app", "speed; reboot")
        }
    }

    @Test fun callAppModeBuildsAndValidatesCommand() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method app_mode --arg com.example.app --extra mode:s:auto",
            TvCommands.callAppMode("com.example.app", "auto"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method app_mode --arg com.example.app --extra mode:s:speed",
            TvCommands.callAppMode("com.example.app", "speed"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method app_mode --arg com.example.app --extra mode:s:speed_profile",
            TvCommands.callAppMode("com.example.app", "speed_profile"),
        )
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callAppMode("com.example.app", "speed-profile")
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callAppMode("com.example.app", "verify")
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callAppMode("not a package!", "speed")
        }
    }

    @Test fun sourcesQueryIsFixedCommand() {
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/sources",
            TvCommands.QUERY_SOURCES,
        )
    }

    @Test fun storageCommandsAreFixedForms() {
        assertEquals(
            "content query --uri content://io.github.devjardins.sidespeed.status/storage",
            TvCommands.QUERY_STORAGE,
        )
        assertEquals(
            "content query --uri 'content://io.github.devjardins.sidespeed.status/ops?pkg=com.example.app'",
            TvCommands.queryOps("com.example.app"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method state_refresh --arg com.example.app",
            TvCommands.callStateRefresh("com.example.app"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method ops_clear --arg com.example.app",
            TvCommands.callOpsClear("com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.queryOps("not a package") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callStateRefresh("not a package") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callOpsClear("") }
    }

    @Test fun sourceAddQuotesTheUrlExtra() {
        val fingerprint = "ab12".repeat(16)
        val url = "https://f-droid.org/repo?fingerprint=$fingerprint&pkg=com.example.app"
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add --arg com.example.app --extra 'url:s:$url'",
            TvCommands.callSourceAdd("com.example.app", url, tvSdk = 28),
        )
    }

    @Test fun sourceAddEscapesColonsFromAndroid11() {
        // Android 11's content tool splits a binding on every colon and reads \ as an escape.
        val url = "https://example.com:8443/app.apk"
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add --arg com.example.app --extra 'url:s:https\\://example.com\\:8443/app.apk'",
            TvCommands.callSourceAdd("com.example.app", url, tvSdk = 30),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add --arg com.example.app --extra 'url:s:$url'",
            TvCommands.callSourceAdd("com.example.app", url, tvSdk = 29),
        )
    }

    @Test fun sourceAddRefusesUnnormalisedUrl() {
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAdd("com.example.app", "https://github.com/owner/repo/", 34)
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAdd("com.example.app", "http://github.com/owner/repo", 34)
        }
    }

    @Test fun sourceAddRefusesSingleQuote() {
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAdd("com.example.app", "https://example.com/my'app.apk", 34)
        }
    }

    @Test fun sourceAddRefusesBadPackage() {
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAdd("not a package!", "https://github.com/owner/repo", 34)
        }
    }

    @Test fun sourceRemoveRefusesBadId() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_remove --arg abcdef012345",
            TvCommands.callSourceRemove("abcdef012345"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceRemove("bogus") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceRemove("ABCDEF012345") }
    }

    @Test fun sourceSetNeedsAChange() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceSet("abcdef012345", null, null) }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceSet("bogus", true, null) }
    }

    @Test fun sourceSetQuotesFilter() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_set --arg abcdef012345 --extra prerelease:b:false --extra 'filter:s:*.apk'",
            TvCommands.callSourceSet("abcdef012345", false, "*.apk"),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_set --arg abcdef012345 --extra prerelease:b:true",
            TvCommands.callSourceSet("abcdef012345", true, null),
        )
    }

    @Test fun sourceSetAutoExtra() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_set --arg abcdef012345 --extra auto:b:true",
            TvCommands.callSourceSet("abcdef012345", null, null, auto = true),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_set --arg abcdef012345 --extra prerelease:b:false --extra auto:b:false",
            TvCommands.callSourceSet("abcdef012345", false, null, auto = false),
        )
    }

    @Test fun sourceSetEmptyFilterClears() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_set --arg abcdef012345 --extra 'filter:s:'",
            TvCommands.callSourceSet("abcdef012345", null, ""),
        )
    }

    @Test fun sourceSetRefusesBadGlob() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceSet("abcdef012345", null, "a b") }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceSet("abcdef012345", null, "a/b.apk") }
    }

    @Test fun sourceAddNewQuotesTheUrlExtra() {
        val url = "https://github.com/owner/repo"
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add_new --extra 'url:s:$url'",
            TvCommands.callSourceAddNew(url, tvSdk = 28),
        )
    }

    @Test fun sourceAddNewEscapesColonsFromAndroid11() {
        val url = "https://example.com:8443/app.apk"
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add_new --extra 'url:s:https\\://example.com\\:8443/app.apk'",
            TvCommands.callSourceAddNew(url, 30),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add_new --extra 'url:s:$url'",
            TvCommands.callSourceAddNew(url, 29),
        )
    }

    @Test fun sourceAddNewWithPkgQuotesTheExtra() {
        val url = "https://github.com/owner/repo"
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_add_new --extra 'url:s:$url' --extra pkg:s:com.example.app",
            TvCommands.callSourceAddNew(url, tvSdk = 28, pkg = "com.example.app"),
        )
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAddNew(url, 34, pkg = "not a pkg")
        }
    }

    @Test fun sourceAddNewRefusesUnusableUrl() {
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAddNew("https://github.com/owner/repo/", 34)
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAddNew("http://github.com/owner/repo", 34)
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAddNew("https://example.com/my'app.apk", 34)
        }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callSourceAddNew("https://example.com/app\\file.apk", 34)
        }
    }

    @Test fun sourceOfferQueryQuotesTheId() {
        assertEquals(
            "content query --uri 'content://io.github.devjardins.sidespeed.status/source_offer?id=abcdef012345'",
            TvCommands.querySourceOffer("abcdef012345"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.querySourceOffer("bogus") }
        assertFailsWith<IllegalArgumentException> { TvCommands.querySourceOffer("ABCDEF012345") }
    }

    @Test fun sourceLinkCarriesIdPackageAndVersionCode() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_link --arg abcdef012345 --extra pkg:s:com.example.app --extra version_code:l:42",
            TvCommands.callSourceLink("abcdef012345", "com.example.app", 42),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceLink("bogus", "com.example.app", 42) }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceLink("abcdef012345", "not a package!", 42) }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceLink("abcdef012345", "com.example.app", 0) }
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceLink("abcdef012345", "com.example.app", -1) }
    }

    @Test fun sourceCheckAllAndOne() {
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now --method source_check",
            TvCommands.callSourceCheck(),
        )
        assertEquals(
            "content call --uri content://io.github.devjardins.sidespeed.status/now " +
                "--method source_check --arg abcdef012345",
            TvCommands.callSourceCheck("abcdef012345"),
        )
        assertFailsWith<IllegalArgumentException> { TvCommands.callSourceCheck("bogus") }
    }
}
