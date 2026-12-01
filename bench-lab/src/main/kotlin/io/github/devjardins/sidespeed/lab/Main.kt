package io.github.devjardins.sidespeed.lab

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.system.exitProcess

private const val USAGE = """Usage: bench-lab <command> [options]

Commands:
  devices                                    list the TVs in lab-devices.json
  preflight --device <n> --app <pkg>         check one TV and app, then stop
  compare --device <n> --app <pkg> --a <filter> --b <filter>
      [--order ABBA] [--warmups 2] [--per-block 8]
      [--claim <id>] [--label <l>] [--out <dir>]
  control --device <n> --app <pkg> --state <filter> [same options as compare]
  restore                                    restore every pending app filter"""

/** Everything the CLI touches, so tests can point it at temp dirs and a fake adb. */
data class CliEnv(
    val devicesFile: File = File("lab-devices.json"),
    val appsFile: File = File("apps.json"),
    val outBase: File = File(System.getProperty("user.home"), "Developer/sidespeed-notes/media-kit"),
    val claimsDir: File = File(System.getProperty("user.home"), "Developer/sidespeed-notes/claims"),
    val store: RestoreStore = RestoreStore(),
    val lockDir: File = File(System.getProperty("user.home"), ".sidespeed-lab/locks"),
    val adbFor: (address: String) -> Adb = { address -> ProcessAdb(findAdb(), address) },
    val out: (String) -> Unit = ::println,
    val err: (String) -> Unit = { System.err.println(it) },
    val gitSha: () -> String? = ::defaultGitSha,
    val clock: () -> String = { LocalDate.now().toString() },
)

/** Parsed `compare` (and `control`, with both states equal) options. */
data class CompareOptions(
    val device: String,
    val app: String,
    val stateA: String,
    val stateB: String,
    val order: String = "ABBA",
    val warmups: Int = 2,
    val perBlock: Int = 8,
    val claim: String? = null,
    val label: String? = null,
    val out: String? = null,
)

private fun required(opts: Map<String, String>, key: String, usage: String): String =
    opts[key] ?: throw IllegalArgumentException("Missing --$key. $usage")

private fun intOption(opts: Map<String, String>, key: String, default: Int, min: Int): Int {
    val raw = opts[key] ?: return default
    return raw.toIntOrNull()?.takeIf { it >= min }
        ?: throw IllegalArgumentException("Bad --$key $raw; expected a whole number of $min or more.")
}

/** Parses `compare` flags; throws IllegalArgumentException with a plain message on anything missing or bad. */
fun parseCompareOptions(opts: Map<String, String>): CompareOptions {
    val usage = "compare needs --device <name> --app <pkg> --a <filter> --b <filter>."
    val order = opts["order"] ?: "ABBA"
    require(order.isNotEmpty() && order.all { it == 'A' || it == 'B' }) {
        "Bad --order $order; expected letters A and B, like ABBA."
    }
    return CompareOptions(
        device = required(opts, "device", usage),
        app = required(opts, "app", usage),
        stateA = required(opts, "a", usage),
        stateB = required(opts, "b", usage),
        order = order,
        warmups = intOption(opts, "warmups", 2, 0),
        perBlock = intOption(opts, "per-block", 8, 1),
        claim = opts["claim"],
        label = opts["label"],
        out = opts["out"],
    )
}

/** Parses `control` flags: one state, measured twice to show what noise alone looks like. */
fun parseControlOptions(opts: Map<String, String>): CompareOptions {
    val base = parseCompareOptions(opts + mapOf("a" to "x", "b" to "y"))
    val state = opts["state"]
        ?: throw IllegalArgumentException("control needs --device <name> --app <pkg> --state <filter>.")
    return base.copy(stateA = state, stateB = state)
}

/** Splits `argv` into a command and `--key value` options. */
fun parseCliArgs(args: Array<String>): Pair<String, Map<String, String>> {
    if (args.isEmpty()) throw IllegalArgumentException(USAGE)
    val command = args[0]
    if (command.startsWith("--")) throw IllegalArgumentException("Expected a command first.\n$USAGE")
    val opts = mutableMapOf<String, String>()
    var i = 1
    while (i < args.size) {
        val key = args[i]
        if (!key.startsWith("--") || i + 1 >= args.size) throw IllegalArgumentException("Bad option $key.\n$USAGE")
        opts[key.removePrefix("--")] = args[i + 1]
        i += 2
    }
    return command to opts
}

/** CLI entry point that returns an exit code instead of exiting, so tests can drive it. */
fun runCli(args: Array<String>, env: CliEnv = CliEnv()): Int {
    val (command, opts) = try {
        parseCliArgs(args)
    } catch (e: IllegalArgumentException) {
        env.err(e.message ?: "Bad arguments.")
        return 1
    }
    return try {
        when (command) {
            "devices" -> devicesCmd(env)
            "preflight" -> preflightCmd(opts, env)
            "compare" -> compareCmd(parseCompareOptions(opts), "compare", env)
            "control" -> compareCmd(parseControlOptions(opts), "control", env)
            "restore" -> restoreCmd(env)
            else -> {
                env.err("Unknown command $command.\n$USAGE")
                1
            }
        }
    } catch (e: IllegalArgumentException) {
        env.err(e.message ?: "Refused.")
        1
    }
}

fun main(args: Array<String>) {
    exitProcess(runCli(args))
}

private fun readDevices(env: CliEnv): List<LabDevice> {
    if (!env.devicesFile.isFile) {
        throw IllegalArgumentException(
            "No device list at ${env.devicesFile.path}; copy bench-lab/lab-devices.example.json there and add this TV.",
        )
    }
    return Config.devices(env.devicesFile.readText())
}

private fun readApps(env: CliEnv): List<LabApp> {
    if (!env.appsFile.isFile) throw IllegalArgumentException("No app list at ${env.appsFile.path}.")
    return Config.apps(env.appsFile.readText())
}

private fun devicesCmd(env: CliEnv): Int {
    for (d in readDevices(env)) env.out("${d.nickname} ${d.address} restart=${d.restart}")
    return 0
}

private fun resolveTarget(opts: Map<String, String>, env: CliEnv): Triple<LabDevice, LabApp, Adb> {
    val nickname = opts["device"]
        ?: throw IllegalArgumentException("Missing --device. A command needs --device <name> --app <pkg>.")
    val pkg = opts["app"]
        ?: throw IllegalArgumentException("Missing --app. A command needs --device <name> --app <pkg>.")
    val device = Config.device(readDevices(env), nickname)
    val app = readApps(env).firstOrNull { it.pkg == pkg }
        ?: throw IllegalArgumentException("Unknown app $pkg; it is not in ${env.appsFile.path}.")
    val adb = env.adbFor(device.address)
    if (':' in device.address) {
        val connected = adb.host("connect", device.address)
        if (connected.exit != 0) throw IllegalArgumentException("Couldn't connect to $nickname.")
    }
    return Triple(device, app, adb)
}

private fun preflightCmd(opts: Map<String, String>, env: CliEnv): Int {
    val (device, app, adb) = resolveTarget(opts, env)
    return when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            1
        }
        is Preflight.Ready -> {
            env.out("${device.nickname}: ${pre.info.model}, Android ${pre.info.release} (SDK ${pre.info.sdk}), ${pre.info.abi}")
            env.out("thermal: ${pre.thermal?.toString() ?: "unavailable"}")
            env.out("filter: ${pre.filter}")
            env.out("free: ${pre.freeBytes?.let { "$it bytes" } ?: "unknown"}")
            0
        }
    }
}

private fun compareCmd(o: CompareOptions, protocol: String, env: CliEnv): Int {
    val claimBody = o.claim?.let { Claims.load(env.claimsDir, it) }
    val (device, app, adb) = resolveTarget(mapOf("device" to o.device, "app" to o.app), env)
    val ready = when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> pre
    }
    val settings = CompareSettings(
        stateA = o.stateA, stateB = o.stateB,
        order = o.order, warmups = o.warmups, perBlock = o.perBlock,
    )
    val protocols = Protocols(adb, env.store)
    val run = try {
        DeviceLock(env.lockDir, device.nickname).use {
            protocols.compare(device, app, ready.filter, settings)
        }
    } catch (e: Exception) {
        if (e is IllegalArgumentException) throw e
        env.err("Run failed: ${e.message}")
        return 1
    }
    val label = o.label ?: "${app.pkg.substringAfterLast('.')}-${o.stateA}-vs-${o.stateB}"
    val dir = Output.runDir(if (o.out == null) env.outBase else File(o.out), env.clock(), label)
    val manifest = Manifest(
        date = env.clock(),
        labGitSha = env.gitSha(),
        device = device.nickname,
        model = ready.info.model,
        release = ready.info.release,
        sdk = ready.info.sdk,
        appPkg = app.pkg,
        appVersionCode = appVersionCode(adb, app.pkg),
        apkSha256 = apkSha256(adb, app.pkg),
        protocol = protocol,
        settings = mapOf(
            "stateA" to o.stateA, "stateB" to o.stateB, "order" to o.order,
            "warmups" to o.warmups, "perBlock" to o.perBlock, "settleMs" to settings.settleMs,
        ),
        filterBefore = ready.filter,
        filterAfter = if (run.restored) ready.filter else null,
        thermal = ready.thermal,
        claimId = o.claim,
        claimSha256 = claimBody?.let { Claims.sha256(it) },
    )
    Output.write(dir, manifest, run)
    env.out(Report.verdictLine(manifest, run))
    env.out("Wrote ${dir.path}")
    if (!run.restored) {
        env.err("Restore failed; run `bench-lab restore`.")
        return 1
    }
    return 0
}

private fun restoreCmd(env: CliEnv): Int {
    val pending = env.store.pending()
    if (pending.isEmpty()) {
        env.out("Nothing to restore.")
        return 0
    }
    val devices = readDevices(env)
    var ok = true
    for ((nickname, pkg, filter) in pending) {
        val device = devices.firstOrNull { it.nickname == nickname }
        if (device == null) {
            env.err("Unknown device $nickname; add it to bench-lab/lab-devices.json")
            ok = false
            continue
        }
        val adb = env.adbFor(device.address)
        if (':' in device.address) adb.host("connect", device.address)
        val restored = try {
            Protocols(adb, env.store).restoreOriginal(device, pkg, filter)
        } catch (e: Exception) {
            env.err("Restore of $pkg on $nickname failed: ${e.message}")
            false
        }
        env.out("Restored $pkg on $nickname to $filter: ${if (restored) "yes" else "NO, kept for the next restore"}")
        if (!restored) ok = false
    }
    return if (ok) 0 else 1
}

private fun appVersionCode(adb: Adb, pkg: String): Long? = try {
    Regex("versionCode=(\\d+)").find(adb.shell("dumpsys", "package", pkg).out)
        ?.groupValues?.get(1)?.toLongOrNull()
} catch (_: Exception) {
    null
}

/** Pulls the APK to a temp file, hashes it, and deletes it; null when anything fails. */
private fun apkSha256(adb: Adb, pkg: String): String? = try {
    val remote = adb.shell("pm", "path", pkg).out.lineSequence().map { it.trim() }
        .firstOrNull { it.startsWith("package:") }?.removePrefix("package:") ?: return null
    val tmp = Files.createTempFile("bench-lab-apk", ".apk").toFile()
    try {
        if (adb.host("pull", remote, tmp.absolutePath).exit != 0) return null
        val digest = MessageDigest.getInstance("SHA-256")
        tmp.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } finally {
        tmp.delete()
    }
} catch (_: Exception) {
    null
}

private fun defaultGitSha(): String? = try {
    val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD").start()
    val finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
    if (!finished || process.exitValue() != 0) null
    else process.inputStream.bufferedReader().readText().trim().ifBlank { null }
} catch (_: Exception) {
    null
}
