package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import java.io.File

/** Small runs for output and report tests: two samples per block across ABBA blocks. */
fun timedRun(aTimes: List<Long>, bTimes: List<Long>): CompareRun {
    val states = listOf("verify", "speed", "speed", "verify")
    val blocks = states.mapIndexed { index, state ->
        BlockRecord(
            index = index,
            state = state,
            appliedFilter = state,
            compileMs = 12_000L,
            compiledBytes = if (state == "verify") 50_000_000L else 62_000_000L,
        )
    }
    val samples = blocks.flatMap { block ->
        val times = if (block.state == "verify") aTimes else bTimes
        val pair = if (block.index == 0 || block.index == 1) times.subList(0, 2) else times.subList(2, 4)
        pair.mapIndexed { i, total ->
            SampleRecord(block.index, block.state, i + 1, LaunchSample(total, total + 20, "COLD"))
        }
    }
    val a = samples.filter { it.state == "verify" }.map { it.sample.totalMs }
    val b = samples.filter { it.state == "speed" }.map { it.sample.totalMs }
    return CompareRun(blocks, samples, BenchStats.compare(a, b), true)
}

fun sampleManifest(claimId: String? = null): Manifest = Manifest(
    date = "2026-12-01",
    labGitSha = "abc123",
    device = "emulator",
    model = "sdk_google_atv64_arm64",
    release = "14",
    sdk = 34,
    appPkg = "org.fdroid.fdroid",
    appVersionCode = 1_020_300L,
    apkSha256 = "deadbee".repeat(9).take(64),
    protocol = "compare",
    settings = mapOf(
        "stateA" to "verify",
        "stateB" to "speed",
        "order" to "ABBA",
        "warmups" to 2,
        "perBlock" to 2,
        "settleMs" to 2_000L,
        "seed" to 1L,
    ),
    filterBefore = "verify",
    filterAfter = "verify",
    thermal = 0,
    claimId = claimId,
    claimSha256 = claimId?.let { "sha-for-$it" },
)

fun tempDir(prefix: String): File = java.nio.file.Files.createTempDirectory(prefix).toFile()
