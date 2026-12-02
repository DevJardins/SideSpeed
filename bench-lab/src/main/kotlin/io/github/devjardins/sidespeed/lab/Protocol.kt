package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict

/** Compile filters the lab may apply. Anything else is refused before any command runs. */
val ALLOWED_FILTERS = setOf("verify", "quicken", "speed-profile", "speed", "everything")

/** How a compare or control run is shaped: two states in [order], each block compiled then measured. */
data class CompareSettings(
    val stateA: String,
    val stateB: String,
    val order: String = "ABBA",
    val warmups: Int = 2,
    val perBlock: Int = 8,
    val settleMs: Long = 2_000,
)

/** One measured block: the state compiled, the filter read back, and what the compile cost. */
data class BlockRecord(
    val index: Int,
    val state: String,
    val appliedFilter: String?,
    val compileMs: Long,
    val compiledBytes: Long?,
)

/** One timed launch: which block and state it belongs to, its order in the block, and its timings. */
data class SampleRecord(val block: Int, val state: String, val seq: Int, val sample: LaunchSample)

/** A finished run: per-block records, every timed sample, the verdict, and whether restore succeeded. */
data class CompareRun(
    val blocks: List<BlockRecord>,
    val samples: List<SampleRecord>,
    val verdict: BenchVerdict?,
    val restored: Boolean,
)

/**
 * Runs the `compare` and `control` protocols over [adb]. Every compile is recorded and the
 * app's original filter is always restored in a `finally`, so an interrupted run still
 * leaves the TV the way it was found (or a pending record behind when restore itself fails).
 */
class Protocols(
    private val adb: Adb,
    private val restore: RestoreStore,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {

    /** `compare`: A/B states in [CompareSettings.order] blocks with warm-ups, then the verdict. */
    fun compare(device: LabDevice, app: LabApp, original: String, s: CompareSettings, seed: Long = 1L): CompareRun {
        for (filter in listOf(original, s.stateA, s.stateB)) requireAllowed(filter)
        require(s.order.isNotEmpty() && s.order.all { it == 'A' || it == 'B' }) {
            "order must use only A and B, was ${s.order}"
        }
        // A crashed earlier run leaves the true original pending; saving again would replace it.
        check(restore.pending().none { it.first == device.nickname && it.second == app.pkg }) {
            "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first."
        }
        val component = componentOf(app)
        restore.save(device.nickname, app.pkg, original)
        val blocks = mutableListOf<BlockRecord>()
        val samples = mutableListOf<SampleRecord>()
        var restored = false
        try {
            s.order.forEachIndexed { index, letter ->
                val state = if (letter == 'A') s.stateA else s.stateB
                val compileStart = nowMs()
                val applied = compile(app.pkg, state)
                val compileMs = nowMs() - compileStart
                val bytes = compiledBytes(app.pkg)
                repeat(s.warmups) { launch(app, component, s.settleMs) }
                val timed = (1..s.perBlock).map { seq ->
                    val sample = launch(app, component, s.settleMs)
                        ?: throw IllegalStateException("Launch produced no timing for ${app.pkg}.")
                    SampleRecord(index, state, seq, sample)
                }
                blocks += BlockRecord(index, state, applied, compileMs, bytes)
                samples += timed
            }
        } finally {
            restored = restoreOriginal(device, app.pkg, original)
        }
        val verdict = verdictOf(samples, s, seed)
        return CompareRun(blocks, samples, verdict, restored)
    }

    /** `control`: the same run with both sides in one state, showing what noise alone looks like. */
    fun control(device: LabDevice, app: LabApp, original: String, state: String, s: CompareSettings): CompareRun =
        compare(device, app, original, s.copy(stateA = state, stateB = state))

    /**
     * `survey`: every state in [SurveySettings.states] in [SurveySettings.order] blocks,
     * each block compiled then measured, so one run shows which state is really fastest
     * on this app and TV and what each costs. Restores the original filter in a `finally`.
     */
    fun survey(device: LabDevice, app: LabApp, original: String, s: SurveySettings, seed: Long = 1L): SurveyRun {
        for (filter in listOf(original) + s.states) requireAllowed(filter)
        require(s.states.size in 2..5 && s.states.distinct().size == s.states.size) {
            "survey needs 2 to 5 distinct states, was ${s.states}"
        }
        val top = 'A' + s.states.size - 1
        require(s.order.isNotEmpty() && s.order.all { it in 'A'..top }) {
            "order must use only A to $top, was ${s.order}"
        }
        require(s.states.indices.all { s.order.contains('A' + it) }) {
            "order must use every state at least once, was ${s.order}"
        }
        require(s.states.all { state -> s.perBlock * s.order.count { it == 'A' + s.states.indexOf(state) } >= BenchStats.MIN_SAMPLES }) {
            "survey needs at least ${BenchStats.MIN_SAMPLES} timed launches per state; " +
                "raise --per-block or repeat states in --order ${s.order}"
        }
        // A crashed earlier run leaves the true original pending; saving again would replace it.
        check(restore.pending().none { it.first == device.nickname && it.second == app.pkg }) {
            "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first."
        }
        val component = componentOf(app)
        restore.save(device.nickname, app.pkg, original)
        val blocks = mutableListOf<BlockRecord>()
        val samples = mutableListOf<SampleRecord>()
        var restored = false
        try {
            s.order.forEachIndexed { index, letter ->
                val state = s.states[letter - 'A']
                val compileStart = nowMs()
                val applied = compile(app.pkg, state)
                val compileMs = nowMs() - compileStart
                val bytes = compiledBytes(app.pkg)
                repeat(s.warmups) { launch(app, component, s.settleMs) }
                val timed = (1..s.perBlock).map { seq ->
                    val sample = launch(app, component, s.settleMs)
                        ?: throw IllegalStateException("Launch produced no timing for ${app.pkg}.")
                    SampleRecord(index, state, seq, sample)
                }
                blocks += BlockRecord(index, state, applied, compileMs, bytes)
                samples += timed
            }
        } finally {
            restored = restoreOriginal(device, app.pkg, original)
        }
        return buildSurveyRun(blocks, samples, s.states, seed, restored)
    }

    /** Compiles [pkg] with [filter], then reads the filter back. Returns the read-back filter. */
    fun compile(pkg: String, filter: String): String? {
        adb.shell("cmd", "package", "compile", "-m", filter, "-f", pkg)
        return Probes.parseDexoptFilter(adb.shell("dumpsys", "package", "dexopt").out, pkg)
    }

    /**
     * Sums the sizes of `base.odex`, `base.vdex` and `base.art` under
     * `<dirname of pm path>/oat/<isa>/`, read with `stat -t` (the second field is the size).
     * `stat -t` reads only metadata, so it works on speed-profile output the shell can't open.
     * Missing files are skipped; null when nothing could be read.
     */
    fun compiledBytes(pkg: String): Long? {
        val pathLine = adb.shell("pm", "path", pkg).out.lineSequence()
            .map { it.trim() }.firstOrNull { it.startsWith("package:") } ?: return null
        val dir = pathLine.removePrefix("package:").substringBeforeLast('/')
        val isa = when (adb.shell("getprop", "ro.product.cpu.abi").out.trim()) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a" -> "arm"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> return null
        }
        var sum = 0L
        var any = false
        for (name in listOf("base.odex", "base.vdex", "base.art")) {
            // `stat -t` reads only metadata: speed-profile output is not readable by the
            // shell, but its size is. Second field is the size in bytes.
            val result = adb.shell("stat", "-t", "$dir/oat/$isa/$name")
            val size = result.out.trim().split(Regex("\\s+")).getOrNull(1)?.toLongOrNull()
            if (result.exit == 0 && size != null) {
                sum += size
                any = true
            }
        }
        return if (any) sum else null
    }

    /**
     * Compiles [pkg] back to [original], reads the filter back, and clears the pending
     * record only on a match. Returns whether the TV is back to the original filter.
     */
    fun restoreOriginal(device: LabDevice, pkg: String, original: String): Boolean {
        if (compile(pkg, original) == original) {
            restore.clear(device.nickname, pkg)
            return true
        }
        return false
    }

    private fun requireAllowed(filter: String) {
        if (filter !in ALLOWED_FILTERS) {
            throw IllegalArgumentException(
                "Unknown compile filter $filter; expected one of ${ALLOWED_FILTERS.sorted().joinToString(", ")}.",
            )
        }
    }

    private fun componentOf(app: LabApp): String {
        val activity = resolveActivity(adb, app)
            ?: throw IllegalStateException("Couldn't resolve a launch activity for ${app.pkg}.")
        return if ('/' in activity) activity else "${app.pkg}/$activity"
    }

    private fun launch(app: LabApp, component: String, settleMs: Long): LaunchSample? {
        adb.shell("am", "force-stop", app.pkg)
        val result = adb.shell("am", "start", "-W", "-S", "-n", component)
        sleep(settleMs)
        return Probes.parseAmStart(result.out)
    }

    private fun verdictOf(samples: List<SampleRecord>, s: CompareSettings, seed: Long): BenchVerdict? {
        val a = samples.filter { s.order[it.block] == 'A' }.map { it.sample.totalMs }
        val b = samples.filter { s.order[it.block] == 'B' }.map { it.sample.totalMs }
        if (a.size < BenchStats.MIN_SAMPLES || b.size < BenchStats.MIN_SAMPLES) return null
        return BenchStats.compare(a, b, seed = seed)
    }
}
