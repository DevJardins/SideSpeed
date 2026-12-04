package io.github.devjardins.sidespeed.companion.tv

import io.github.devjardins.sidespeed.launch.LaunchLog
import io.github.devjardins.sidespeed.launch.LaunchTuple
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
        val prove = TvCommands.proveSecret(id, nonce)
        val read = "{ cat /data/local/tmp/.sidespeed-id/$id && printf '%s' $nonce; }"
        assertFalse(prove.contains("sha1"))
        assertTrue(prove.startsWith("umask 077; "))
        assertTrue(prove.contains("if command -v sha256sum >/dev/null 2>&1; then $read | sha256sum; "))
        assertTrue(prove.contains("elif toybox sha256sum </dev/null >/dev/null 2>&1; then $read | toybox sha256sum; "))
        assertTrue(
            prove.contains(
                "CLASSPATH=/data/local/tmp/.sidespeed-id/${Sha256Hasher.JAR_NAME} " +
                    "app_process /system/bin ${Sha256Hasher.CLASS_NAME}",
            ),
        )
        assertTrue(prove.contains(Sha256Hasher.JAR_BASE64))
        assertEquals(prove, TvCommands.proveSecret(id, nonce))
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

    @Test fun embeddedHasherJarIsTheDexOfSsSha256() {
        val raw = Base64.getDecoder().decode(Sha256Hasher.JAR_BASE64)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        assertEquals("e7d3d699dcf4a59826af6071453ed7fb3784acd502abc98a82b367a69f247871", digest)
        ZipInputStream(raw.inputStream()).use { zip ->
            val entry = zip.nextEntry
            assertEquals("classes.dex", entry?.name)
            val dex = zip.readBytes()
            assertEquals("dex\n", dex.decodeToString(0, 4))
            val text = dex.toString(Charsets.ISO_8859_1)
            assertTrue(text.contains("Lio/github/devjardins/sidespeed/tvsha/SsSha256;"))
            assertTrue(text.contains("SHA-256"))
            assertEquals(null, zip.nextEntry)
        }
    }

    @Test fun proveSecretRefusesAnUnsafeDirectory() {
        assertFailsWith<IllegalArgumentException> { TvCommands.proveSecretAt("/tmp/../etc", id, nonce) }
        assertFailsWith<IllegalArgumentException> { TvCommands.proveSecretAt("/tmp/has space", id, nonce) }
        assertFailsWith<IllegalArgumentException> { TvCommands.proveSecretAt("relative/dir", id, nonce) }
    }

    @Test fun proveScriptUsesSha256sumWhenTheDeviceHasIt() {
        val sh = File("/bin/sh")
        if (!sh.canExecute() || !File("/usr/bin/sha256sum").canExecute()) return
        val dir = Files.createTempDirectory("ssproof").toFile()
        try {
            val secretFile = File(dir, id)
            secretFile.writeText(secret)
            val out = runProof(dir, path = null)
            assertEquals("${TvProof.expected(secret, nonce)}  -", out.trim())
            assertFalse(File(dir, Sha256Hasher.JAR_NAME).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun proveScriptUsesToyboxSha256WhenTheSymlinkIsMissing() {
        val sh = File("/bin/sh")
        val real = File("/usr/bin/sha256sum")
        if (!sh.canExecute() || !real.canExecute()) return
        val dir = Files.createTempDirectory("ssproof").toFile()
        val bin = Files.createTempDirectory("ssbin").toFile()
        try {
            File(dir, id).writeText(secret)
            linkTools(bin, "cat")
            File(bin, "toybox").writeText("#!/bin/sh\nif [ \"\$1\" = sha256sum ]; then shift; exec ${real.absolutePath} \"\$@\"; fi\nexit 1\n")
            File(bin, "toybox").setExecutable(true)
            val out = runProof(dir, path = bin.absolutePath)
            assertEquals("${TvProof.expected(secret, nonce)}  -", out.trim())
        } finally {
            dir.deleteRecursively()
            bin.deleteRecursively()
        }
    }

    @Test fun proveScriptOnAndroid7WritesTheHasherAndPipesTheSecretToIt() {
        val sh = File("/bin/sh")
        if (!sh.canExecute() || !File("/usr/bin/base64").canExecute()) return
        val dir = Files.createTempDirectory("ssproof").toFile()
        val bin = Files.createTempDirectory("ssbin").toFile()
        val record = Files.createTempDirectory("ssrec").toFile()
        try {
            File(dir, id).writeText(secret)
            linkTools(bin, "cat", "mkdir", "chmod", "base64")
            File(bin, "toybox").writeText("#!/bin/sh\nexit 1\n")
            File(bin, "toybox").setExecutable(true)
            File(bin, "app_process").writeText(
                "#!/bin/sh\nprintf '%s' \"\$CLASSPATH\" > ${record.absolutePath}/classpath\n" +
                    "printf '%s' \"\$*\" > ${record.absolutePath}/args\n" +
                    "cat > ${record.absolutePath}/stdin\nprintf 'ran\\n'\n",
            )
            File(bin, "app_process").setExecutable(true)
            val out = runProof(dir, path = bin.absolutePath)
            assertEquals("ran", out.trim())
            val jar = File(dir, Sha256Hasher.JAR_NAME)
            assertTrue(jar.isFile)
            val mode = Files.getPosixFilePermissions(jar.toPath())
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(mode))
            assertEquals(jar.absolutePath, File(record, "classpath").readText())
            assertEquals("/system/bin ${Sha256Hasher.CLASS_NAME}", File(record, "args").readText())
            assertEquals(secret + nonce, File(record, "stdin").readText())
            ZipInputStream(jar.inputStream()).use { zip ->
                assertEquals("classes.dex", zip.nextEntry?.name)
            }
        } finally {
            dir.deleteRecursively()
            bin.deleteRecursively()
            record.deleteRecursively()
        }
    }

    private fun linkTools(bin: File, vararg names: String) {
        for (name in names) {
            val source = File("/usr/bin/$name").takeIf { it.canExecute() } ?: File("/bin/$name")
            Files.createSymbolicLink(File(bin, name).toPath(), source.toPath())
        }
    }

    private fun runProof(dir: File, path: String?): String {
        val command = TvCommands.proveSecretAt(dir.absolutePath, id, nonce)
        val process = ProcessBuilder("/bin/sh", "-c", command)
        if (path != null) process.environment()["PATH"] = path
        process.redirectError(ProcessBuilder.Redirect.DISCARD)
        val started = process.start()
        val out = started.inputStream.bufferedReader().readText()
        val finished = started.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
        assertTrue(finished, "proof script did not finish")
        return out
    }
}
