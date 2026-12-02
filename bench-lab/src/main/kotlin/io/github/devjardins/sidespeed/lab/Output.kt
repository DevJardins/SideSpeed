package io.github.devjardins.sidespeed.lab

import java.io.File
import org.json.JSONObject

/**
 * Everything that identifies a run, stored as `manifest.json`. The device is the report
 * nickname only: serials and IP addresses are never written to disk.
 */
data class Manifest(
    val date: String,
    val labGitSha: String?,
    val device: String,
    val model: String,
    val release: String,
    val sdk: Int,
    val appPkg: String,
    val appVersionCode: Long?,
    val apkSha256: String?,
    val protocol: String,
    val settings: Map<String, Any>,
    val filterBefore: String,
    val filterAfter: String?,
    val thermal: Int?,
    val claimId: String?,
    val claimSha256: String?,
)

/** Writes a finished run to disk: manifest, raw samples, and both reports. */
object Output {

    /** `<base>/<date>-<label>`, with a `-2`, `-3` … suffix when it already exists. Creates the dir. */
    fun runDir(base: File, date: String, label: String): File {
        base.mkdirs()
        val safe = label.replace(Regex("[^A-Za-z0-9_.-]+"), "-").ifBlank { "run" }
        var dir = File(base, "$date-$safe")
        var n = 2
        while (dir.exists()) {
            dir = File(base, "$date-$safe-$n")
            n++
        }
        dir.mkdirs()
        return dir
    }

    /** Writes `manifest.json`, `samples.jsonl`, `report.md` and `report.html` into [dir]. */
    fun write(dir: File, manifest: Manifest, run: CompareRun) {
        dir.mkdirs()
        dir.resolve("manifest.json").writeText(manifestJson(manifest).toString(2))
        dir.resolve("samples.jsonl").writeText(
            run.samples.joinToString(separator = "\n", postfix = "\n") { sampleJson(it).toString() },
        )
        dir.resolve("report.md").writeText(Report.markdown(manifest, run))
        dir.resolve("report.html").writeText(Report.html(manifest, run))
    }

    /** Writes a survey run: `manifest.json`, `samples.jsonl`, `report.md` and `report.html` into [dir]. */
    fun writeSurvey(dir: File, manifest: Manifest, run: SurveyRun) {
        dir.mkdirs()
        dir.resolve("manifest.json").writeText(manifestJson(manifest).toString(2))
        dir.resolve("samples.jsonl").writeText(
            run.samples.joinToString(separator = "\n", postfix = "\n") { sampleJson(it).toString() },
        )
        dir.resolve("report.md").writeText(Report.surveyMarkdown(manifest, run))
        dir.resolve("report.html").writeText(Report.surveyHtml(manifest, run))
    }

    /** Writes a filmed run: `manifest.json` and `report.md` next to the caller's `video/` files. */
    fun writeVideo(
        dir: File,
        manifest: Manifest,
        a: String,
        b: String,
        aSec: Double?,
        bSec: Double?,
        restored: Boolean,
    ) {
        dir.mkdirs()
        dir.resolve("manifest.json").writeText(manifestJson(manifest).toString(2))
        dir.resolve("report.md").writeText(Report.videoMarkdown(manifest, a, b, aSec, bSec, restored))
    }

    /** Writes a traced run: `manifest.json` and `report.md` next to the `.pftrace` already in [dir]. */
    fun writeTrace(dir: File, manifest: Manifest, state: String, fileName: String, restored: Boolean) {
        dir.mkdirs()
        dir.resolve("manifest.json").writeText(manifestJson(manifest).toString(2))
        dir.resolve("report.md").writeText(Report.traceMarkdown(manifest, state, fileName, restored))
    }

    private fun manifestJson(m: Manifest): JSONObject = JSONObject()
        .put("date", m.date)
        .put("labGitSha", m.labGitSha ?: JSONObject.NULL)
        .put("device", m.device)
        .put("model", m.model)
        .put("release", m.release)
        .put("sdk", m.sdk)
        .put("appPkg", m.appPkg)
        .put("appVersionCode", m.appVersionCode ?: JSONObject.NULL)
        .put("apkSha256", m.apkSha256 ?: JSONObject.NULL)
        .put("protocol", m.protocol)
        .put("settings", JSONObject(m.settings))
        .put("filterBefore", m.filterBefore)
        .put("filterAfter", m.filterAfter ?: JSONObject.NULL)
        .put("thermal", m.thermal ?: JSONObject.NULL)
        .put("claimId", m.claimId ?: JSONObject.NULL)
        .put("claimSha256", m.claimSha256 ?: JSONObject.NULL)

    private fun sampleJson(s: SampleRecord): JSONObject = JSONObject()
        .put("block", s.block)
        .put("state", s.state)
        .put("seq", s.seq)
        .put("totalMs", s.sample.totalMs)
        .put("waitMs", s.sample.waitMs ?: JSONObject.NULL)
        .put("launchState", s.sample.launchState ?: JSONObject.NULL)
}
