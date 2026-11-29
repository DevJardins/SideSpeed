package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.PackageName

/** One plain-text record for the curated benchmark pilot. Times are in milliseconds. */
internal fun benchmarkExport(result: LaunchResult, tvModel: String, androidApi: Int): String? {
    val mode = result.benchmarkMode ?: return null
    val before = result.beforeMs ?: return null
    if (before <= 0 || result.afterMs <= 0 || result.versionCode <= 0 || androidApi <= 0) return null
    val pkg = PackageName.parse(result.pkg) ?: return null
    val model = tvModel.map { if (it.isISOControl()) ' ' else it }
        .joinToString("").trim().take(120)
    if (model.isEmpty()) return null
    return listOf(
        "sidespeed-benchmark-v1", model, androidApi, pkg.value,
        result.versionCode, mode.arg, before, result.afterMs,
    ).joinToString("\t")
}
