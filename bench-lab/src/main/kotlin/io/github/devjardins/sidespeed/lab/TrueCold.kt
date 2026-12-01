package io.github.devjardins.sidespeed.lab

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.BenchVerdict

private const val BOOT_POLL_MS = 5_000L
private const val BOOT_TIMEOUT_MS = 5 * 60_000L
private const val SETTLE_AFTER_BOOT_MS = 90_000L

/**
 * The `true-cold` protocol: like [Protocols.compare], but every timed launch starts
 * with a full TV restart, so the app opens with nothing cached. Only devices with
 * `restart: true` in `lab-devices.json` may run it. The caller holds [DeviceLock].
 */
class TrueCold(
    private val adb: Adb,
    private val restore: RestoreStore,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {

    /** Per state in [CompareSettings.order]: compile, then per launch `reboot`, wait, one timed launch. */
    fun run(device: LabDevice, app: LabApp, original: String, s: CompareSettings): CompareRun {
        if (!device.restart) {
            throw IllegalArgumentException("Restarts are off for ${device.nickname} in lab-devices.json.")
        }
        for (filter in listOf(original, s.stateA, s.stateB)) requireAllowed(filter)
        require(s.order.isNotEmpty() && s.order.all { it == 'A' || it == 'B' }) {
            "order must use only A and B, was ${s.order}"
        }
        check(restore.pending().none { it.first == device.nickname && it.second == app.pkg }) {
            "${app.pkg} on ${device.nickname} wasn't restored after an earlier run; run `bench-lab restore` first."
        }
        val protocols = Protocols(adb, restore, sleep, nowMs)
        val component = componentOf(app)
        restore.save(device.nickname, app.pkg, original)
        val blocks = mutableListOf<BlockRecord>()
        val samples = mutableListOf<SampleRecord>()
        var restored = false
        try {
            s.order.forEachIndexed { index, letter ->
                val state = if (letter == 'A') s.stateA else s.stateB
                val compileStart = nowMs()
                val applied = protocols.compile(app.pkg, state)
                val compileMs = nowMs() - compileStart
                val bytes = protocols.compiledBytes(app.pkg)
                val timed = (1..s.perBlock).map { seq ->
                    val sample = coldLaunch(device, app, component, s.settleMs)
                        ?: throw IllegalStateException("Launch produced no timing for ${app.pkg}.")
                    SampleRecord(index, state, seq, sample)
                }
                blocks += BlockRecord(index, state, applied, compileMs, bytes)
                samples += timed
            }
        } finally {
            restored = protocols.restoreOriginal(device, app.pkg, original)
        }
        return CompareRun(blocks, samples, verdictOf(samples, s), restored)
    }

    private fun coldLaunch(device: LabDevice, app: LabApp, component: String, settleMs: Long): LaunchSample? {
        adb.host("reboot")
        waitForBoot(device)
        sleep(SETTLE_AFTER_BOOT_MS)
        adb.shell("am", "force-stop", app.pkg)
        val result = adb.shell("am", "start", "-W", "-S", "-n", component)
        sleep(settleMs)
        return Probes.parseAmStart(result.out)
    }

    private fun waitForBoot(device: LabDevice) {
        val start = nowMs()
        while (true) {
            // A wireless TV drops off adb when it restarts: reconnect on every poll, and
            // treat a failed or timed-out poll as "not up yet" until the timeout.
            val booted = try {
                if (':' in device.address) adb.host("connect", device.address, timeoutMs = BOOT_POLL_MS * 2)
                Probes.parseBootCompleted(adb.shell("getprop", "sys.boot_completed", timeoutMs = BOOT_POLL_MS * 2).out)
            } catch (_: IllegalStateException) {
                false
            }
            if (booted) return
            if (nowMs() - start >= BOOT_TIMEOUT_MS) {
                throw IllegalStateException("Timed out waiting for ${device.nickname} to finish restarting.")
            }
            sleep(BOOT_POLL_MS)
        }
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

    private fun verdictOf(samples: List<SampleRecord>, s: CompareSettings): BenchVerdict? {
        val a = samples.filter { s.order[it.block] == 'A' }.map { it.sample.totalMs }
        val b = samples.filter { s.order[it.block] == 'B' }.map { it.sample.totalMs }
        if (a.size < BenchStats.MIN_SAMPLES || b.size < BenchStats.MIN_SAMPLES) return null
        return BenchStats.compare(a, b)
    }
}
