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
  survey --device <n> --app <pkg|all> [--states verify,speed-profile,speed]
      [--order ABCCBA] [--warmups 2] [--per-block 8]
      [--claim <id>] [--out <dir>] [--label <l>]
  true-cold --device <n> --app <pkg> --a <filter> --b <filter>
      [--order ABBA] [--per-block 3] [--claim <id>] [--label <l>] [--out <dir>]
  smooth --device <n> --app <pkg>            scroll the app and read frame stats
  memory --device <n> --app <pkg>            read memory totals after a launch
  video --device <n> --app <pkg> --a <filter> --b <filter> [--out <dir>]
  trace --device <n> --app <pkg> --state <filter> [--out <dir>]
  recheck --device <n> --app <pkg> --baseline <run dir> [--per-block 8]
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

/** Parsed `survey` options: every compile state in one balanced run, or every app in turn. */
data class SurveyOptions(
    val device: String,
    val app: String,
    val states: List<String> = listOf("verify", "speed-profile", "speed"),
    val order: String = "ABCCBA",
    val warmups: Int = 2,
    val perBlock: Int = 8,
    val claim: String? = null,
    val label: String? = null,
    val out: String? = null,
)

/** Parses `survey` flags; the state letters are checked against the state count when the run starts. */
fun parseSurveyOptions(opts: Map<String, String>): SurveyOptions {
    val usage = "survey needs --device <name> --app <pkg|all>."
    val states = (opts["states"] ?: "verify,speed-profile,speed")
        .split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val order = opts["order"] ?: "ABCCBA"
    require(order.isNotEmpty() && order.all { it in 'A'..'E' }) {
        "Bad --order $order; expected letters A to E, like ABCCBA."
    }
    return SurveyOptions(
        device = required(opts, "device", usage),
        app = required(opts, "app", usage),
        states = states,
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

/** Parsed `video` options: two states to film, never during timed runs. */
data class VideoOptions(
    val device: String,
    val app: String,
    val a: String,
    val b: String,
    val out: String? = null,
    val label: String? = null,
)

/** Parsed `trace` options: one state to trace. */
data class TraceOptions(
    val device: String,
    val app: String,
    val state: String,
    val out: String? = null,
    val label: String? = null,
)

/** Parsed `recheck` options: a stored run to re-time the current state against. */
data class RecheckOptions(
    val device: String,
    val app: String,
    val baseline: String,
    val perBlock: Int = 8,
)

/** Parses `true-cold` flags: like compare, but every launch starts with a restart and there are no warm-ups. */
fun parseTrueColdOptions(opts: Map<String, String>): CompareOptions {
    val usage = "true-cold needs --device <name> --app <pkg> --a <filter> --b <filter>."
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
        warmups = 0,
        perBlock = intOption(opts, "per-block", 3, 1),
        claim = opts["claim"],
        label = opts["label"],
        out = opts["out"],
    )
}

/** Parses `video` flags. */
fun parseVideoOptions(opts: Map<String, String>): VideoOptions {
    val usage = "video needs --device <name> --app <pkg> --a <filter> --b <filter>."
    return VideoOptions(
        device = required(opts, "device", usage),
        app = required(opts, "app", usage),
        a = required(opts, "a", usage),
        b = required(opts, "b", usage),
        out = opts["out"],
        label = opts["label"],
    )
}

/** Parses `trace` flags. */
fun parseTraceOptions(opts: Map<String, String>): TraceOptions {
    val usage = "trace needs --device <name> --app <pkg> --state <filter>."
    return TraceOptions(
        device = required(opts, "device", usage),
        app = required(opts, "app", usage),
        state = required(opts, "state", usage),
        out = opts["out"],
        label = opts["label"],
    )
}

/** Parses `recheck` flags. */
fun parseRecheckOptions(opts: Map<String, String>): RecheckOptions {
    val usage = "recheck needs --device <name> --app <pkg> --baseline <run dir>."
    return RecheckOptions(
        device = required(opts, "device", usage),
        app = required(opts, "app", usage),
        baseline = required(opts, "baseline", usage),
        perBlock = intOption(opts, "per-block", 8, 1),
    )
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
            "survey" -> surveyCmd(parseSurveyOptions(opts), env)
            "true-cold" -> trueColdCmd(parseTrueColdOptions(opts), env)
            "smooth" -> smoothCmd(opts, env)
            "memory" -> memoryCmd(opts, env)
            "video" -> videoCmd(parseVideoOptions(opts), env)
            "trace" -> traceCmd(parseTraceOptions(opts), env)
            "recheck" -> recheckCmd(parseRecheckOptions(opts), env)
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
    return writeCompareRun(env, o, protocol, device, app, adb, ready, settings, run, claimBody)
}

private fun surveyCmd(o: SurveyOptions, env: CliEnv): Int {
    val claimBody = o.claim?.let { Claims.load(env.claimsDir, it) }
    if (o.app == "all") return surveyAllCmd(o, env, claimBody)
    val (device, app, adb) = resolveTarget(mapOf("device" to o.device, "app" to o.app), env)
    val ready = when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> pre
    }
    val protocols = Protocols(adb, env.store)
    val run = try {
        DeviceLock(env.lockDir, device.nickname).use {
            protocols.survey(device, app, ready.filter, surveySettings(o))
        }
    } catch (e: Exception) {
        if (e is IllegalArgumentException) throw e
        env.err("Run failed: ${e.message}")
        return 1
    }
    return writeSurveyRun(env, o, device, app, adb, ready, run, claimBody)
}

private fun surveyAllCmd(o: SurveyOptions, env: CliEnv, claimBody: String?): Int {
    val device = Config.device(readDevices(env), o.device)
    val apps = readApps(env)
    val adb = env.adbFor(device.address)
    if (':' in device.address) {
        val connected = adb.host("connect", device.address)
        if (connected.exit != 0) throw IllegalArgumentException("Couldn't connect to ${device.nickname}.")
    }
    var failedRestore = false
    DeviceLock(env.lockDir, device.nickname).use {
        for (app in apps) {
            val ready = when (val pre = preflight(adb, app)) {
                is Preflight.Refused -> {
                    env.err("Skipping ${app.pkg}: ${pre.reason}")
                    continue
                }
                is Preflight.Ready -> pre
            }
            val run = try {
                Protocols(adb, env.store).survey(device, app, ready.filter, surveySettings(o))
            } catch (e: Exception) {
                if (e is IllegalArgumentException) throw e
                env.err("Run failed for ${app.pkg}: ${e.message}")
                continue
            }
            if (writeSurveyRun(env, o, device, app, adb, ready, run, claimBody) != 0) failedRestore = true
        }
    }
    return if (failedRestore) 1 else 0
}

private fun surveySettings(o: SurveyOptions): SurveySettings =
    SurveySettings(states = o.states, order = o.order, warmups = o.warmups, perBlock = o.perBlock)

private fun writeSurveyRun(
    env: CliEnv,
    o: SurveyOptions,
    device: LabDevice,
    app: LabApp,
    adb: Adb,
    ready: Preflight.Ready,
    run: SurveyRun,
    claimBody: String?,
): Int {
    val label = o.label ?: "${app.pkg.substringAfterLast('.')}-survey"
    val dir = Output.runDir(if (o.out == null) env.outBase else File(o.out), env.clock(), label)
    val settings = surveySettings(o)
    val manifest = manifestFor(
        env, "survey", device, app, adb, ready,
        mapOf(
            "states" to settings.states, "order" to settings.order,
            "warmups" to settings.warmups, "perBlock" to settings.perBlock, "settleMs" to settings.settleMs,
        ),
        o.claim, claimBody, run.restored,
    )
    Output.writeSurvey(dir, manifest, run)
    for (pair in run.pairs) {
        env.out("${pair.candidate} vs ${pair.baseline}: ${Report.verdictText(pair.verdict)}")
    }
    env.out(if (run.fastest == null) "Fastest: no clear winner" else "Fastest: ${run.fastest}")
    env.out("Wrote ${dir.path}")
    if (!run.restored) {
        env.err("Restore failed; run `bench-lab restore`.")
        return 1
    }
    return 0
}

private fun trueColdCmd(o: CompareOptions, env: CliEnv): Int {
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
        order = o.order, warmups = 0, perBlock = o.perBlock,
    )
    val run = try {
        DeviceLock(env.lockDir, device.nickname).use {
            TrueCold(adb, env.store).run(device, app, ready.filter, settings)
        }
    } catch (e: Exception) {
        if (e is IllegalArgumentException) throw e
        env.err("Run failed: ${e.message}")
        return 1
    }
    return writeCompareRun(env, o, "true-cold", device, app, adb, ready, settings, run, claimBody, "-true-cold")
}

private fun smoothCmd(opts: Map<String, String>, env: CliEnv): Int {
    val (_, app, adb) = resolveTarget(opts, env)
    when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> {}
    }
    val stats = smooth(adb, app)
    if (stats == null) {
        env.out("No frame data for ${app.pkg}.")
    } else {
        env.out(
            "Frames: ${stats.totalFrames} total, ${stats.jankyPct}% janky " +
                "(p50 ${stats.p50Ms} ms, p90 ${stats.p90Ms} ms, p99 ${stats.p99Ms} ms).",
        )
    }
    return 0
}

private fun memoryCmd(opts: Map<String, String>, env: CliEnv): Int {
    val (_, app, adb) = resolveTarget(opts, env)
    when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> {}
    }
    val stats = memory(adb, app)
    if (stats == null) {
        env.out("No memory data for ${app.pkg}.")
    } else {
        val rss = if (stats.rssKb == null) "" else ", RSS ${stats.rssKb} KB"
        env.out("Memory: PSS ${stats.pssKb} KB$rss.")
    }
    return 0
}

private fun videoCmd(o: VideoOptions, env: CliEnv): Int {
    val (device, app, adb) = resolveTarget(mapOf("device" to o.device, "app" to o.app), env)
    val ready = when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> pre
    }
    requireAllowedFilter(o.a)
    requireAllowedFilter(o.b)
    check(env.store.pending().none { it.first == device.nickname && it.second == app.pkg }) {
        "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first."
    }
    val label = o.label ?: "${app.pkg.substringAfterLast('.')}-${o.a}-vs-${o.b}-video"
    val dir = Output.runDir(if (o.out == null) env.outBase else File(o.out), env.clock(), label)
    val videoDir = File(dir, "video").apply { mkdirs() }
    val video = Video(adb)
    val protocols = Protocols(adb, env.store)
    var restored = false
    val seconds = try {
        DeviceLock(env.lockDir, device.nickname).use {
            env.store.save(device.nickname, app.pkg, ready.filter)
            try {
                protocols.compile(app.pkg, o.a)
                val aFile = video.record(app, o.a, videoDir)
                protocols.compile(app.pkg, o.b)
                val bFile = video.record(app, o.b, videoDir)
                video.sideBySide(aFile, o.a, bFile, o.b, videoDir.resolve("side-by-side.mp4"))
                video.visuallyCompleteSec(aFile) to video.visuallyCompleteSec(bFile)
            } finally {
                restored = protocols.restoreOriginal(device, app.pkg, ready.filter)
            }
        }
    } catch (e: Exception) {
        if (e is IllegalArgumentException) throw e
        env.err("Run failed: ${e.message}")
        return 1
    }
    val manifest = manifestFor(
        env, "video", device, app, adb, ready,
        mapOf("stateA" to o.a, "stateB" to o.b), null, null, restored,
    )
    Output.writeVideo(dir, manifest, o.a, o.b, seconds.first, seconds.second, restored)
    env.out("Wrote ${dir.path}")
    if (!restored) {
        env.err("Restore failed; run `bench-lab restore`.")
        return 1
    }
    return 0
}

private fun traceCmd(o: TraceOptions, env: CliEnv): Int {
    val (device, app, adb) = resolveTarget(mapOf("device" to o.device, "app" to o.app), env)
    val ready = when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> pre
    }
    requireAllowedFilter(o.state)
    check(env.store.pending().none { it.first == device.nickname && it.second == app.pkg }) {
        "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first."
    }
    val label = o.label ?: "${app.pkg.substringAfterLast('.')}-${o.state}-trace"
    val dir = Output.runDir(if (o.out == null) env.outBase else File(o.out), env.clock(), label)
    val protocols = Protocols(adb, env.store)
    var restored = false
    val file = try {
        DeviceLock(env.lockDir, device.nickname).use {
            env.store.save(device.nickname, app.pkg, ready.filter)
            try {
                protocols.compile(app.pkg, o.state)
                trace(adb, app, dir)
            } finally {
                restored = protocols.restoreOriginal(device, app.pkg, ready.filter)
            }
        }
    } catch (e: Exception) {
        if (e is IllegalArgumentException) throw e
        env.err("Run failed: ${e.message}")
        return 1
    }
    val manifest = manifestFor(
        env, "trace", device, app, adb, ready,
        mapOf("state" to o.state), null, null, restored,
    )
    Output.writeTrace(dir, manifest, o.state, file.name, restored)
    env.out("Wrote ${file.path}")
    if (!restored) {
        env.err("Restore failed; run `bench-lab restore`.")
        return 1
    }
    return 0
}

private fun recheckCmd(o: RecheckOptions, env: CliEnv): Int {
    val baseline = File(o.baseline)
    val manifestJson = try {
        org.json.JSONObject(baseline.resolve("manifest.json").readText())
    } catch (_: Exception) {
        throw IllegalArgumentException("No baseline run at ${baseline.path}; pass the run dir with manifest.json.")
    }
    val baseDevice = manifestJson.optString("device", "")
    val basePkg = manifestJson.optString("appPkg", "")
    if (baseDevice != o.device || basePkg != o.app) {
        throw IllegalArgumentException("Baseline is $basePkg on $baseDevice, not ${o.app} on ${o.device}.")
    }
    val (_, _, adb) = resolveTarget(mapOf("device" to o.device, "app" to o.app), env)
    val app = readApps(env).first { it.pkg == o.app }
    when (val pre = preflight(adb, app)) {
        is Preflight.Refused -> {
            env.err(pre.reason)
            return 1
        }
        is Preflight.Ready -> {}
    }
    val result = recheck(adb, baseline, o.perBlock)
    env.out("Compile state then: ${result.filterThen}. Now: ${result.filterNow}.")
    env.out(Report.verdictText(result.verdict))
    env.out("Wrote ${File(baseline, "recheck-${java.time.LocalDate.now()}").path}/report.md")
    return 0
}

private fun requireAllowedFilter(filter: String) {
    if (filter !in ALLOWED_FILTERS) {
        throw IllegalArgumentException(
            "Unknown compile filter $filter; expected one of ${ALLOWED_FILTERS.sorted().joinToString(", ")}.",
        )
    }
}

private fun manifestFor(
    env: CliEnv,
    protocol: String,
    device: LabDevice,
    app: LabApp,
    adb: Adb,
    ready: Preflight.Ready,
    settings: Map<String, Any>,
    claimId: String?,
    claimBody: String?,
    restored: Boolean,
): Manifest = Manifest(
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
    settings = settings,
    filterBefore = ready.filter,
    filterAfter = if (restored) ready.filter else null,
    thermal = ready.thermal,
    claimId = claimId,
    claimSha256 = claimBody?.let { Claims.sha256(it) },
)

private fun writeCompareRun(
    env: CliEnv,
    o: CompareOptions,
    protocol: String,
    device: LabDevice,
    app: LabApp,
    adb: Adb,
    ready: Preflight.Ready,
    settings: CompareSettings,
    run: CompareRun,
    claimBody: String?,
    labelSuffix: String = "",
): Int {
    val label = o.label ?: "${app.pkg.substringAfterLast('.')}-${o.stateA}-vs-${o.stateB}$labelSuffix"
    val dir = Output.runDir(if (o.out == null) env.outBase else File(o.out), env.clock(), label)
    val manifest = manifestFor(
        env, protocol, device, app, adb, ready,
        mapOf(
            "stateA" to settings.stateA, "stateB" to settings.stateB, "order" to settings.order,
            "warmups" to settings.warmups, "perBlock" to settings.perBlock, "settleMs" to settings.settleMs,
        ),
        o.claim, claimBody, run.restored,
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

private fun defaultGitSha(): String? {
    val git = try {
        resolveExecutable("git")
    } catch (e: IllegalStateException) {
        System.err.println(e.message)
        return null
    }
    return try {
        val process = ProcessBuilder(git.absolutePath, "rev-parse", "--short", "HEAD").start()
        val finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished || process.exitValue() != 0) null
        else process.inputStream.bufferedReader().readText().trim().ifBlank { null }
    } catch (_: Exception) {
        null
    }
}
