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

    @Test fun callAddLaunchesRejectsQuote() {
        assertFailsWith<IllegalArgumentException> { TvCommands.callAddLaunches(emptyList()) }
        assertFailsWith<IllegalArgumentException> {
            TvCommands.callAddLaunches(listOf(LaunchTuple(1_796_187_943_402L, "a'b", 736, true)))
        }
    }
}
