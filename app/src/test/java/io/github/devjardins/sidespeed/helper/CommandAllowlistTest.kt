package io.github.devjardins.sidespeed.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandAllowlistTest {
    private val release = SideSpeedPackages.RELEASE
    private val debug = SideSpeedPackages.DEBUG

    @Test fun pmCompileForms() {
        assertEquals(
            listOf("/system/bin/pm", "compile", "-m", "speed", "-f", "com.nuvio.tv"),
            CommandAllowlist.toArgv("pm compile -m speed -f com.nuvio.tv", release),
        )
        // The self-compile command for our own package is allowed too.
        assertEquals(
            listOf("/system/bin/pm", "compile", "-m", "speed", "-f", "io.github.devjardins.sidespeed"),
            CommandAllowlist.toArgv("pm compile -m speed -f io.github.devjardins.sidespeed", release),
        )
        assertEquals(
            listOf("/system/bin/pm", "compile", "-m", "speed-profile", "-f", "com.nuvio.tv"),
            CommandAllowlist.toArgv("pm compile -m speed-profile -f com.nuvio.tv", release),
        )
    }

    @Test fun cmdPackageCompileForms() {
        assertEquals(
            listOf("/system/bin/cmd", "package", "compile", "-m", "speed", "-f", "com.nuvio.tv"),
            CommandAllowlist.toArgv("cmd package compile -m speed -f com.nuvio.tv", release),
        )
        assertEquals(
            listOf("/system/bin/cmd", "package", "compile", "-m", "speed-profile", "-f", "org.xbmc.kodi"),
            CommandAllowlist.toArgv("cmd package compile -m speed-profile -f org.xbmc.kodi", release),
        )
    }

    @Test fun dumpsysForms() {
        assertEquals(listOf("/system/bin/dumpsys", "package", "dexopt"), CommandAllowlist.toArgv("dumpsys package dexopt", release))
        assertEquals(
            listOf("/system/bin/dumpsys", "package", "com.nuvio.tv"),
            CommandAllowlist.toArgv("dumpsys package com.nuvio.tv", release),
        )
    }

    @Test fun pingIsAnsweredByTheHelperNotExecuted() {
        assertNull(CommandAllowlist.toArgv("ping", release))
        assertEquals(true, CommandAllowlist.isPing("ping"))
        assertEquals(false, CommandAllowlist.isPing("ping "))
        assertEquals(false, CommandAllowlist.isPing("ping x"))
    }

    @Test fun pingWithNonce() {
        val ok = "abcdefghijklmnop1234"
        assertEquals(true, CommandAllowlist.isPing("ping $ok"))
        assertEquals(ok, CommandAllowlist.pingNonce("ping $ok"))
        assertEquals("A".repeat(16), CommandAllowlist.pingNonce("ping " + "A".repeat(16)))
        assertEquals("z9".repeat(32), CommandAllowlist.pingNonce("ping " + "z9".repeat(32)))
        assertNull(CommandAllowlist.pingNonce("ping"))
        assertNull(CommandAllowlist.toArgv("ping $ok", release))
        listOf(
            "ping short",
            "ping bad;chars",
            "ping bad;charsbad;chars",
            "ping " + "a".repeat(65),
            "ping " + "a".repeat(15),
            "ping  $ok",
            "ping $ok ",
            "ping $ok x",
            "ping abcdefghijklmnop-123",
            "ping abcdefghijklmnop_123",
            "ping abcdefghijklmnöp123",
            "PING $ok",
        ).forEach {
            assertEquals(it, false, CommandAllowlist.isPing(it))
            assertNull(it, CommandAllowlist.pingNonce(it))
            assertNull(it, CommandAllowlist.toArgv(it, release))
        }
    }

    @Test fun briefRejections() {
        listOf(
            "pm compile -m speed -f com.foo;reboot",
            "pm uninstall com.foo",
            "dumpsys package com.foo bar",
            "pm compile -m everything -f com.foo",
            "",
            "sh -c id",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun whitespaceAndMetacharactersRejected() {
        listOf(
            " pm compile -m speed -f com.foo",
            "pm compile -m speed -f com.foo ",
            "pm  compile -m speed -f com.foo",
            "pm compile -m speed -f  com.foo",
            "pm\tcompile -m speed -f com.foo",
            "pm compile -m speed -f com.foo\n",
            "pm compile -m speed -f com.foo\r",
            "pm compile -m speed -f com.foo -f com.bar",
            "pm compile -m speed -f com.foo extra",
            "pm compile -f com.foo -m speed",
            "pm compile -m speed com.foo",
            "pm compile -m speed -f com.foo&&id",
            "pm compile -m speed -f \$(id)",
            "pm compile -m speed -f `id`",
            "pm compile -m speed -f com.foo|id",
            "pm compile -m speed -f com.foo>x",
            "pm compile -m speed -f com.foo'",
            "pm compile -m speed -f nodots",
            "pm compile -m SPEED -f com.foo",
            "PM compile -m speed -f com.foo",
            "/system/bin/pm compile -m speed -f com.foo",
            "pm compile -m speed -f com.föo",
            "pm compile -m speed -f com.foo\u0000",
            "cmd package compile -m speed -f com.foo;id",
            "cmd package uninstall com.foo",
            "dumpsys package",
            "dumpsys package dexopt extra",
            "dumpsys activity",
            "dumpsys package -h",
            "dumpsys package com.foo;id",
            "dumpsys  package dexopt",
            "settings put global adb_enabled 0",
            "id",
            "ping x",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun overlongRejected() {
        val pkg = "com." + "a".repeat(600)
        assertNull(CommandAllowlist.toArgv("dumpsys package $pkg", release))
    }

    @Test fun trimCachesForm() {
        assertEquals(
            listOf("/system/bin/pm", "trim-caches", "1000000000"),
            CommandAllowlist.toArgv("pm trim-caches 1000000000", release),
        )
        assertEquals(
            listOf("/system/bin/pm", "trim-caches", "5"),
            CommandAllowlist.toArgv("pm trim-caches 5", release),
        )
        listOf(
            "pm trim-caches 1G",
            "pm trim-caches -1",
            "pm trim-caches",
            "pm trim-caches 1234567890123456",
            "pm trim-caches 100 extra",
            "pm trim-caches 1.5",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun settingsForms() {
        assertEquals(
            listOf("/system/bin/settings", "get", "global", "window_animation_scale"),
            CommandAllowlist.toArgv("settings get global window_animation_scale", release),
        )
        assertEquals(
            listOf("/system/bin/settings", "put", "global", "window_animation_scale", "0.5"),
            CommandAllowlist.toArgv("settings put global window_animation_scale 0.5", release),
        )
        assertEquals(
            listOf("/system/bin/settings", "put", "global", "transition_animation_scale", "1.5"),
            CommandAllowlist.toArgv("settings put global transition_animation_scale 1.5", release),
        )
        assertEquals(
            listOf("/system/bin/settings", "put", "global", "animator_duration_scale", "10"),
            CommandAllowlist.toArgv("settings put global animator_duration_scale 10", release),
        )
        // Restore path: any value `settings get` can plausibly return must pass `put`.
        listOf("0.333", "12", "1.5", "0.000001", "11", "10.01", "100", "0", "1").forEach { value ->
            assertEquals(
                listOf("/system/bin/settings", "put", "global", "window_animation_scale", value),
                CommandAllowlist.toArgv("settings put global window_animation_scale $value", release),
            )
        }
        listOf(
            "settings put global window_animation_scale -1",
            "settings put global window_animation_scale 1e3",
            "settings put global window_animation_scale 1.2.3",
            "settings put global window_animation_scale  1",
            "settings put global window_animation_scale 101",
            "settings put global window_animation_scale 1.0000001",
            "settings put global adb_enabled 0",
            "settings put secure android_id 1",
            "settings get global adb_enabled",
            "settings get secure android_id",
            "settings put global window_animation_scale",
            "settings put global window_animation_scale 0.5 extra",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun verifyCompileForm() {
        assertEquals(
            listOf("/system/bin/pm", "compile", "-m", "verify", "-f", "com.nuvio.tv"),
            CommandAllowlist.toArgv("pm compile -m verify -f com.nuvio.tv", release),
        )
        assertEquals(
            listOf("/system/bin/cmd", "package", "compile", "-m", "verify", "-f", "com.nuvio.tv"),
            CommandAllowlist.toArgv("cmd package compile -m verify -f com.nuvio.tv", release),
        )
    }

    @Test fun resetPmFormMapsToFixedArgv() {
        assertEquals(
            listOf("/system/bin/pm", "compile", "--reset", "org.fdroid.fdroid"),
            CommandAllowlist.toArgv("pm compile --reset org.fdroid.fdroid", release),
        )
    }

    @Test fun resetCmdFormMapsToFixedArgv() {
        assertEquals(
            listOf("/system/bin/cmd", "package", "compile", "--reset", "org.fdroid.fdroid"),
            CommandAllowlist.toArgv("cmd package compile --reset org.fdroid.fdroid", release),
        )
    }

    @Test fun resetRefusesBadPackage() {
        assertNull(CommandAllowlist.toArgv("pm compile --reset ../x", release))
        assertNull(CommandAllowlist.toArgv("pm compile --reset Org..x", release))
        assertNull(CommandAllowlist.toArgv("cmd package compile --reset nodots", release))
    }

    @Test fun resetRefusesExtraOrMissingTokens() {
        listOf(
            "pm compile --reset",
            "pm compile --reset a.b c",
            "cmd package compile --reset a.b -f",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun resetRefusesWrongPosition() {
        listOf(
            "pm compile a.b --reset",
            "pm --reset compile a.b",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun resetRefusesSideSpeedItself() {
        SideSpeedPackages.ALL.forEach { self ->
            listOf(release, debug).forEach { pkg ->
                assertNull("pm form for $self", CommandAllowlist.toArgv("pm compile --reset $self", pkg))
                assertNull(
                    "cmd form for $self",
                    CommandAllowlist.toArgv("cmd package compile --reset $self", pkg),
                )
            }
        }
    }

    @Test fun launchTimeForm() {
        assertEquals(
            listOf("/system/bin/am", "start", "-W", "-S", "-n", "com.x.y/com.x.y.Main"),
            CommandAllowlist.toArgv("launch-time com.x.y com.x.y.Main", release),
        )
        listOf(
            "launch-time com.x.y ../evil",
            "launch-time com.x.y",
            "launch-time com.x.y com.x.y.Main extra",
            "launch-time nodots com.x.y.Main",
            "launch-time com.x.y .Main",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun launchTimeNestedClassForm() {
        assertEquals(
            listOf("/system/bin/am", "start", "-W", "-S", "-n", "com.foo/com.foo.Main\$Launcher"),
            CommandAllowlist.toArgv("launch-time com.foo com.foo.Main\$Launcher", release),
        )
        assertEquals(
            listOf("/system/bin/am", "start", "-W", "-S", "-n", "com.foo/com.foo.Outer\$Inner\$Deep"),
            CommandAllowlist.toArgv("launch-time com.foo com.foo.Outer\$Inner\$Deep", release),
        )
    }

    @Test fun dollarRejectedEverywhereExceptLaunchTimeClass() {
        listOf(
            "pm compile -m speed -f com.foo\$M",
            "pm compile -m verify -f com.foo\$Bar",
            "cmd package compile -m speed -f com.foo\$M",
            "dumpsys package com.foo\$Bar",
            "launch-time com.fo\$o com.foo.Main",
            "launch-time com.foo\$Bar com.foo.Main",
            "launch-time com.foo com.foo.Main\$",
            "launch-time com.foo \$a.B",
            "launch-time com.foo a..B",
            "launch-time com.foo a.B\$\$C",
            "launch-time com.foo a.B;rm",
            "launch-time com.foo com.foo.Main\$1",
            "launch-time com.foo a.B c",
            "launch-time com.foo com.foo.Main extra",
            "pm trim-caches 10\$0",
            "settings put global window_animation_scale 0.5\$",
            "settings put global window_animation_scale\$ 0.5",
            "settings get global window_animation_scale\$",
            "install-self 5\$",
            "bring-back \$",
            "force-stop com.foo\$Bar",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
        assertNull(CommandAllowlist.installSelfSize("install-self 5\$"))
        assertEquals(false, CommandAllowlist.isPing("ping abcdefghijklmnop\$23"))
        assertNull(CommandAllowlist.pingNonce("ping abcdefghijklmnop\$23"))
    }

    @Test fun install_self_size_parses_bounds() {
        assertEquals(1L, CommandAllowlist.installSelfSize("install-self 1"))
        assertEquals(67108864L, CommandAllowlist.installSelfSize("install-self 67108864"))
        listOf(
            "install-self 0",
            "install-self 67108865",
            "install-self 01",
            "install-self -1",
            "install-self",
            "install-self 1 2",
            "install-self 1 ",
            "install-self +1",
            "install-self 0x10",
        ).forEach { assertNull(it, CommandAllowlist.installSelfSize(it)) }
    }

    @Test fun install_update_parses_package_and_size() {
        assertEquals("com.nuvio.tv" to 5L, CommandAllowlist.installUpdate("install-update com.nuvio.tv 5"))
        assertEquals(
            "com.nuvio.tv" to 209_715_200L,
            CommandAllowlist.installUpdate("install-update com.nuvio.tv 209715200"),
        )
        assertEquals("com.foo.bar" to 1L, CommandAllowlist.installUpdate("install-update com.foo.bar 1"))
    }

    @Test fun install_update_rejections() {
        listOf(
            "install-update",
            "install-update com.nuvio.tv",
            "install-update com.nuvio.tv 5 extra",
            "install-update com.nuvio.tv 5 ",
            " install-update com.nuvio.tv 5",
            "install-update  com.nuvio.tv 5",
            "install-update com.nuvio.tv  5",
            "install-update com.nuvio.tv 0",
            "install-update com.nuvio.tv 209715201",
            "install-update com.nuvio.tv 9999999999",
            "install-update com.nuvio.tv +5",
            "install-update com.nuvio.tv -5",
            "install-update com.nuvio.tv 0x10",
            "install-update com.nuvio.tv 5.0",
            "install-update com.nuvio.tv five",
            "install-update com.nuvio.tv 5\$",
            "install-update nodots 5",
            "install-update  com.nuvio.tv 5",
            "install-update com.nuvio.tv",
            "pm install-update com.nuvio.tv 5",
            "install-self 5",
            "",
        ).forEach { assertNull(it, CommandAllowlist.installUpdate(it)) }
    }

    @Test fun install_update_refuses_self_package() {
        assertNull(CommandAllowlist.installUpdate("install-update io.github.devjardins.sidespeed 10"))
        assertNull(CommandAllowlist.installUpdate("install-update io.github.devjardins.sidespeed 209715200"))
        assertNull(CommandAllowlist.installUpdate("install-update io.github.devjardins.sidespeed.debug 10"))
    }

    @Test fun install_update_argv_is_reinstall_without_danger_flags() {
        val argv = CommandAllowlist.installUpdateArgv("com.nuvio.tv", 5)
        assertEquals(
            listOf("/system/bin/cmd", "package", "install", "-r", "--pkg", "com.nuvio.tv", "-S", "5"),
            argv,
        )
        listOf("-d", "-t", "-g", "--user").forEach { flag ->
            assertTrue("argv must never carry $flag: $argv", flag !in argv)
        }
    }

    @Test fun to_argv_never_maps_install_update() {
        assertNull(CommandAllowlist.toArgv("install-update com.nuvio.tv 5", release))
    }

    @Test fun to_argv_never_maps_install_self() {
        assertNull(CommandAllowlist.toArgv("install-self 5", release))
        assertNull(CommandAllowlist.toArgv("install-self 67108864", release))
        assertEquals(
            listOf(
                "/system/bin/cmd", "package", "install", "-r",
                "--pkg", "io.github.devjardins.sidespeed", "-S", "5",
            ),
            CommandAllowlist.installSelfArgv(5, release),
        )
        assertEquals(
            listOf(
                "/system/bin/cmd", "package", "install", "-r",
                "--pkg", "io.github.devjardins.sidespeed.debug", "-S", "10",
            ),
            CommandAllowlist.installSelfArgv(10, debug),
        )
    }

    @Test fun setHomeForm() {
        assertEquals(
            listOf("/system/bin/cmd", "package", "set-home-activity", "--user", "0", "com.example.home/com.example.home.MainActivity"),
            CommandAllowlist.toArgv("set-home com.example.home com.example.home.MainActivity", release),
        )
        // Nested class: `$` is allowed in the class token only.
        assertEquals(
            listOf("/system/bin/cmd", "package", "set-home-activity", "--user", "0", "com.example.home/com.example.home.Main\$Inner"),
            CommandAllowlist.toArgv("set-home com.example.home com.example.home.Main\$Inner", release),
        )
    }

    @Test fun setHomeRejections() {
        listOf(
            "set-home com.example.home",
            "set-home com.example.home com.example.home.MainActivity extra",
            "set-home com.example\$home com.example.home.MainActivity",
            "set-home nodots com.example.home.MainActivity",
            "set-home com.example.home .MainActivity",
            "set-home com.example.home com.example.home.Main\$",
            "set-home com.example.home com.example.home.Main\$1",
            "set-home com.example.home a..B",
            "set-home com.example.home com.example.home.Main;id",
            "set-home com.example.home/com.example.home.MainActivity",
            "cmd package set-home-activity --user 0 com.example.home/com.example.home.MainActivity",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun pmDisableUserForm() {
        assertEquals(
            listOf("/system/bin/pm", "disable-user", "--user", "0", "com.example.bloat"),
            CommandAllowlist.toArgv("pm disable-user --user 0 com.example.bloat", release),
        )
    }

    @Test fun pmEnableForm() {
        assertEquals(
            listOf("/system/bin/pm", "enable", "com.example.bloat"),
            CommandAllowlist.toArgv("pm enable com.example.bloat", release),
        )
    }

    @Test fun pmListDisabledForm() {
        assertEquals(
            listOf("/system/bin/pm", "list", "packages", "-d", "--user", "0"),
            CommandAllowlist.toArgv("pm list packages -d --user 0", release),
        )
    }

    @Test fun pmExtrasRejections() {
        listOf(
            "pm disable-user com.example.bloat",
            "pm disable-user --user 10 com.example.bloat",
            "pm disable-user --user 0",
            "pm disable-user --user 0 com.example.bloat extra",
            "pm disable-user 0 --user com.example.bloat",
            "pm disable com.example.bloat",
            "pm disable-user --user 0 com.example\$bloat",
            "pm disable-user --user 0 nodots",
            "pm enable",
            "pm enable com.example.bloat extra",
            "pm enable --user 0 com.example.bloat",
            "pm enable com.example\$bloat",
            "pm uninstall com.example.bloat",
            "pm uninstall -k --user 0 com.example.bloat",
            "pm list packages --user 0 -d",
            "pm list packages -d --user 10",
            "pm list packages -d",
            "pm list packages --user 0",
            "pm list packages -e --user 0",
            "pm list packages -d --user 0 extra",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun homeRoleForm() {
        assertEquals(
            listOf("/system/bin/cmd", "role", "get-role-holders", "android.app.role.HOME"),
            CommandAllowlist.toArgv("home-role", release),
        )
    }

    @Test fun homeRoleRejections() {
        listOf(
            "home-role extra",
            "home-role android.app.role.HOME",
            "home-role android.app.role.DIALER",
            "home-role com.example.home",
            "cmd role get-role-holders android.app.role.HOME",
            "cmd role get-role-holders android.app.role.DIALER",
            "role get-role-holders android.app.role.HOME",
            "home-role ",
            " home-role",
            "home-role  ",
            "HOME-ROLE",
            "home_role",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun bringBackForm() {
        assertEquals(
            listOf(
                "/system/bin/am", "start",
                "--activity-clear-top", "--activity-single-top",
                "-n", "io.github.devjardins.sidespeed/io.github.devjardins.sidespeed.MainActivity",
            ),
            CommandAllowlist.toArgv("bring-back", release),
        )
        assertEquals(
            listOf(
                "/system/bin/am", "start",
                "--activity-clear-top", "--activity-single-top",
                "-n", "io.github.devjardins.sidespeed.debug/io.github.devjardins.sidespeed.MainActivity",
            ),
            CommandAllowlist.toArgv("bring-back", debug),
        )
        assertNull(CommandAllowlist.toArgv("bring-back extra", release))
    }

    @Test(expected = IllegalArgumentException::class)
    fun toArgvRejectsUnknownSelfPkg() {
        CommandAllowlist.toArgv("bring-back", "com.example")
    }

    @Test(expected = IllegalArgumentException::class)
    fun installSelfArgvRejectsUnknownSelfPkg() {
        CommandAllowlist.installSelfArgv(10, "com.example")
    }

    @Test fun forceStopForm() {
        assertEquals(
            listOf("/system/bin/am", "force-stop", "--user", "0", "com.x.y"),
            CommandAllowlist.toArgv("force-stop com.x.y", release),
        )
    }

    @Test fun force_stop_refuses_self_package() {
        assertNull(CommandAllowlist.toArgv("force-stop io.github.devjardins.sidespeed", release))
        assertNull(CommandAllowlist.toArgv("force-stop io.github.devjardins.sidespeed.debug", release))
        assertNull(CommandAllowlist.toArgv("force-stop io.github.devjardins.sidespeed", debug))
        assertNull(CommandAllowlist.toArgv("force-stop io.github.devjardins.sidespeed.debug", debug))
    }

    @Test fun forceStopRejections() {
        listOf(
            "force-stop",
            "force-stop com.x.y extra",
            "force-stop --user 0 com.x.y",
            "force-stop --all",
            "force-stop -a",
            "am force-stop com.x.y",
            "/system/bin/am force-stop com.x.y",
            "/system/bin/am force-stop --user 0 com.x.y",
            "force-stop nodots",
            "force-stop com.foo\$Bar",
            "force-stop com.x.y;id",
            "force-stop com.x.y ",
            " force-stop com.x.y",
            "force-stop  com.x.y",
            "FORCE-STOP com.x.y",
            "force_stop com.x.y",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun revokeSecureSettingsForm() {
        assertEquals(
            listOf("/system/bin/pm", "revoke", release, "android.permission.WRITE_SECURE_SETTINGS"),
            CommandAllowlist.toArgv("revoke-secure-settings", release),
        )
        assertEquals(
            listOf("/system/bin/pm", "revoke", debug, "android.permission.WRITE_SECURE_SETTINGS"),
            CommandAllowlist.toArgv("revoke-secure-settings", debug),
        )
        listOf(
            "revoke-secure-settings ",
            " revoke-secure-settings",
            "revoke-secure-settings extra",
            "revoke-secure-settings $release",
            "pm revoke $release android.permission.WRITE_SECURE_SETTINGS",
            "pm grant $release android.permission.WRITE_SECURE_SETTINGS",
            "REVOKE-SECURE-SETTINGS",
        ).forEach { assertNull(it, CommandAllowlist.toArgv(it, release)) }
    }

    @Test fun rebootRecoverySpecialFormsNeverMapThroughToArgv() {
        assertTrue(CommandAllowlist.isGrantRebootRecovery("grant-reboot-recovery"))
        assertTrue(CommandAllowlist.isRevokeRebootRecovery("revoke-reboot-recovery"))
        assertTrue(CommandAllowlist.isAdbTrustedNetworks("adb-trusted-networks"))

        listOf(
            "grant-reboot-recovery",
            "revoke-reboot-recovery",
            "adb-trusted-networks",
        ).forEach {
            assertNull("toArgv must return null for $it", CommandAllowlist.toArgv(it, release))
            assertNull("toArgv must return null for $it (debug)", CommandAllowlist.toArgv(it, debug))
        }

        listOf(
            "grant-reboot-recovery ",
            " grant-reboot-recovery",
            "grant-reboot-recovery extra",
            "GRANT-REBOOT-RECOVERY",
        ).forEach { assertEquals(it, false, CommandAllowlist.isGrantRebootRecovery(it)) }

        listOf(
            "revoke-reboot-recovery ",
            " revoke-reboot-recovery",
            "revoke-reboot-recovery extra",
            "REVOKE-REBOOT-RECOVERY",
        ).forEach { assertEquals(it, false, CommandAllowlist.isRevokeRebootRecovery(it)) }

        listOf(
            "adb-trusted-networks ",
            " adb-trusted-networks",
            "adb-trusted-networks extra",
            "dumpsys adb",
            "ADB-TRUSTED-NETWORKS",
        ).forEach {
            assertEquals(it, false, CommandAllowlist.isAdbTrustedNetworks(it))
            assertNull(it, CommandAllowlist.toArgv(it, release))
        }
    }

    @Test fun grantAndRevokeRebootRecoveryArgvOrder() {
        val grants = CommandAllowlist.grantRebootRecoveryArgvs(release)
        assertEquals(
            listOf(
                listOf("/system/bin/pm", "grant", release, "android.permission.ACCESS_COARSE_LOCATION"),
                listOf("/system/bin/pm", "grant", release, "android.permission.ACCESS_FINE_LOCATION"),
                listOf("/system/bin/pm", "grant", release, "android.permission.ACCESS_BACKGROUND_LOCATION"),
                listOf("/system/bin/pm", "grant", release, "android.permission.WRITE_SECURE_SETTINGS"),
            ),
            grants,
        )
        assertEquals("android.permission.WRITE_SECURE_SETTINGS", grants.last().last())

        val revokes = CommandAllowlist.revokeRebootRecoveryArgvs(debug)
        assertEquals(
            listOf(
                listOf("/system/bin/pm", "revoke", debug, "android.permission.WRITE_SECURE_SETTINGS"),
                listOf("/system/bin/pm", "revoke", debug, "android.permission.ACCESS_BACKGROUND_LOCATION"),
                listOf("/system/bin/pm", "revoke", debug, "android.permission.ACCESS_FINE_LOCATION"),
                listOf("/system/bin/pm", "revoke", debug, "android.permission.ACCESS_COARSE_LOCATION"),
            ),
            revokes,
        )
        assertEquals("android.permission.WRITE_SECURE_SETTINGS", revokes.first().last())
        assertEquals(listOf("/system/bin/dumpsys", "adb"), CommandAllowlist.adbTrustedNetworksArgv())
    }

    @Test(expected = IllegalArgumentException::class)
    fun grantRebootRecoveryArgvsRejectsUnknownSelfPkg() {
        CommandAllowlist.grantRebootRecoveryArgvs("com.example")
    }

    @Test(expected = IllegalArgumentException::class)
    fun revokeRebootRecoveryArgvsRejectsUnknownSelfPkg() {
        CommandAllowlist.revokeRebootRecoveryArgvs("com.example")
    }

    @Test fun readLogsSpecialFormsAreExactTokens() {
        assertTrue(CommandAllowlist.isGrantReadLogs("grant-read-logs"))
        assertTrue(CommandAllowlist.isRevokeReadLogs("revoke-read-logs"))

        listOf("grant-read-logs", "revoke-read-logs").forEach {
            assertNull("toArgv must return null for $it", CommandAllowlist.toArgv(it, release))
            assertNull("toArgv must return null for $it (debug)", CommandAllowlist.toArgv(it, debug))
        }

        listOf(
            "grant-read-logs ",
            " grant-read-logs",
            "grant-read-logs x",
            "grant-read-logs extra",
            "GRANT-READ-LOGS",
        ).forEach { assertEquals(it, false, CommandAllowlist.isGrantReadLogs(it)) }

        listOf(
            "revoke-read-logs ",
            " revoke-read-logs",
            "revoke-read-logs x",
            "revoke-read-logs extra",
            "REVOKE-READ-LOGS",
        ).forEach { assertEquals(it, false, CommandAllowlist.isRevokeReadLogs(it)) }
    }

    @Test fun readLogsArgvsTargetOnlySelfPkg() {
        assertEquals(
            listOf("/system/bin/pm", "grant", release, "android.permission.READ_LOGS"),
            CommandAllowlist.grantReadLogsArgv(release),
        )
        assertEquals(
            listOf("/system/bin/pm", "grant", debug, "android.permission.READ_LOGS"),
            CommandAllowlist.grantReadLogsArgv(debug),
        )
        assertEquals(
            listOf("/system/bin/pm", "revoke", release, "android.permission.READ_LOGS"),
            CommandAllowlist.revokeReadLogsArgv(release),
        )
        assertEquals(
            listOf("/system/bin/pm", "revoke", debug, "android.permission.READ_LOGS"),
            CommandAllowlist.revokeReadLogsArgv(debug),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun grantReadLogsArgvRejectsUnknownSelfPkg() {
        CommandAllowlist.grantReadLogsArgv("com.example")
    }

    @Test(expected = IllegalArgumentException::class)
    fun revokeReadLogsArgvRejectsUnknownSelfPkg() {
        CommandAllowlist.revokeReadLogsArgv("com.example")
    }

    @Test fun launchLogAllowed() {
        assertEquals(0L, CommandAllowlist.launchLogSince("launch-log 0"))
        assertEquals(1796187942L, CommandAllowlist.launchLogSince("launch-log 1796187942"))
    }

    @Test fun launchLogRefused() {
        listOf(
            "launch-log",
            "launch-log x",
            "launch-log 12345678901",
            "launch-log 1 2",
            "launch-log  1",
            "launch-log -1",
            "launch-log 1 ",
        ).forEach { assertNull(it, CommandAllowlist.launchLogSince(it)) }
    }

    @Test fun launchLogNeverThroughToArgv() {
        assertNull(CommandAllowlist.toArgv("launch-log 1", release))
        assertNull(CommandAllowlist.toArgv("launch-log 1", debug))
    }

    @Test fun launchLogArgvIsFixed() {
        assertEquals(
            listOf(
                "/system/bin/logcat", "-d", "-b", "events", "-v", "epoch",
                "-T", "5.000", "-s",
                "am_proc_start:I", "wm_activity_launch_time:I", "am_activity_launch_time:I",
            ),
            CommandAllowlist.launchLogArgv(5),
        )
    }
}
