package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict
import java.time.LocalDate
import org.json.JSONObject

/** What a `recheck` found: the baseline state, the state on the TV now, and the fresh verdict. */
data class RecheckResult(val filterThen: String, val filterNow: String, val verdict: BenchVerdict?)

/**
 * The `recheck` protocol: re-times the app in its current state and compares those
 * launches against the baseline run's B samples. It never compiles, so a changed
 * filter shows up in the report instead of being silently fixed.
 */
fun recheck(adb: Adb, baselineDir: java.io.File, perBlock: Int = 8): RecheckResult {
    require(perBlock >= 1) { "perBlock must be at least 1, was $perBlock." }
    val manifestJson = JSONObject(baselineDir.resolve("manifest.json").readText())
    val pkg = manifestJson.getString("appPkg")
    val settings = manifestJson.getJSONObject("settings")
    val stateB = settings.getString("stateB")
    val settleMs = settings.optLong("settleMs", 2_000L)
    val baselineB = baselineDir.resolve("samples.jsonl").readLines()
        .filter { it.isNotBlank() }
        .map(::JSONObject)
        .filter { it.getString("state") == stateB }
        .map { it.getLong("totalMs") }
    require(baselineB.isNotEmpty()) { "No $stateB samples in ${baselineDir.path}/samples.jsonl." }
    val filterNow = Probes.parseDexoptFilter(adb.shell("dumpsys", "package", "dexopt").out, pkg)
        ?: throw IllegalStateException("Couldn't read $pkg's compile state.")
    val app = LabApp(pkg, null, "recheck", emptyList())
    val activity = resolveActivity(adb, app)
        ?: throw IllegalStateException("Couldn't resolve a launch activity for $pkg.")
    val component = if ('/' in activity) activity else "$pkg/$activity"
    // Same warm-up as the baseline's blocks, so the first launch after a long idle isn't timed.
    repeat(settings.optInt("warmups", 2)) {
        adb.shell("am", "force-stop", pkg)
        adb.shell("am", "start", "-W", "-S", "-n", component)
        Thread.sleep(settleMs)
    }
    val now = (1..perBlock).map {
        adb.shell("am", "force-stop", pkg)
        val result = adb.shell("am", "start", "-W", "-S", "-n", component)
        Thread.sleep(settleMs)
        Probes.parseAmStart(result.out)?.totalMs
            ?: throw IllegalStateException("Launch produced no timing for $pkg.")
    }
    val verdict =
        if (baselineB.size >= BenchStats.MIN_SAMPLES && now.size >= BenchStats.MIN_SAMPLES) {
            BenchStats.compare(baselineB, now)
        } else {
            null
        }
    val manifest = manifestFromJson(manifestJson)
    val dir = java.io.File(baselineDir, "recheck-${LocalDate.now()}").apply { mkdirs() }
    dir.resolve("report.md").writeText(Report.recheckMarkdown(manifest, stateB, filterNow, verdict))
    return RecheckResult(stateB, filterNow, verdict)
}

private fun manifestFromJson(o: JSONObject): Manifest {
    fun optString(key: String): String? = if (o.isNull(key)) null else o.optString(key)
    fun optLong(key: String): Long? = if (o.isNull(key)) null else o.optLong(key)
    val settings = o.getJSONObject("settings")
    return Manifest(
        date = o.getString("date"),
        labGitSha = optString("labGitSha"),
        device = o.getString("device"),
        model = o.getString("model"),
        release = o.getString("release"),
        sdk = o.getInt("sdk"),
        appPkg = o.getString("appPkg"),
        appVersionCode = optLong("appVersionCode"),
        apkSha256 = optString("apkSha256"),
        protocol = o.getString("protocol"),
        settings = settings.keys().asSequence().associateWith { settings.get(it) },
        filterBefore = o.getString("filterBefore"),
        filterAfter = optString("filterAfter"),
        thermal = if (o.isNull("thermal")) null else o.optInt("thermal"),
        claimId = optString("claimId"),
        claimSha256 = optString("claimSha256"),
    )
}
