package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.bench.BenchStats
import io.github.devjardins.sidespeed.bench.Verdict
import io.github.devjardins.sidespeed.compile.CompileMode
import io.github.devjardins.sidespeed.maintenance.MaintenanceStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Why [Pick.mode] was picked: manual choice, this TV's launches, this TV model's pool, confirmed global pool, or fallback. */
enum class PickReason { MANUAL, OWN, MODEL, GLOBAL, DEFAULT }

/** The compile setting to use, with why, and (for [PickReason.MODEL] / [PickReason.GLOBAL]) how many TVs agreed. */
data class Pick(val mode: CompileMode, val reason: PickReason, val tvs: Int = 0)

/**
 * Picks the compile setting: the person's own choice first, then this TV's real launch times,
 * then the pooled times for this TV model, then combined server recommendations (same model first,
 * then confirmed global picks), then `speed`. [own] holds this package's samples of
 * any version; [model] holds this package's groups for this model. Own data only counts when it
 * shows the app opens faster one way; model data only when one side is more than 5% faster.
 */
fun pickTarget(
    manual: CompileMode?,
    own: List<LaunchSample>,
    versionCode: Long,
    model: List<ModelGroup>,
    recommendation: RemoteRecommendation? = null,
): Pick {
    if (manual != null) return Pick(manual, PickReason.MANUAL)
    val current = own.filter { it.versionCode == versionCode }
    val speed = current.filter { it.filter == CompileMode.SPEED.arg }.map { it.ms.toLong() }
    val pre = current.filter { it.filter != CompileMode.SPEED.arg }
        .groupBy { it.filter }
        .maxWithOrNull(compareBy({ it.value.size }, { entry -> entry.value.maxOf { it.epochMs } }))
    val preFilter = pre?.key
    val preMs = pre?.value?.map { it.ms.toLong() } ?: emptyList()
    if (speed.size >= OWN_MIN_SAMPLES && preMs.size >= OWN_MIN_SAMPLES && preFilter != null) {
        val verdict = BenchStats.compare(before = preMs, after = speed).verdict
        if (verdict == Verdict.FASTER) return Pick(CompileMode.SPEED, PickReason.OWN)
        if (verdict == Verdict.SLOWER && preFilter == CompileMode.SPEED_PROFILE.arg) {
            return Pick(CompileMode.SPEED_PROFILE, PickReason.OWN)
        }
    }
    val speedGroup = model.filter { it.filter == CompileMode.SPEED.arg && it.tvs >= MODEL_MIN_TVS }.maxByOrNull { it.tvs }
    val profileGroup = model
        .filter { it.filter == CompileMode.SPEED_PROFILE.arg && it.tvs >= MODEL_MIN_TVS }
        .maxByOrNull { it.tvs }
    if (speedGroup != null && profileGroup != null) {
        val tvs = minOf(speedGroup.tvs, profileGroup.tvs)
        if (speedGroup.medianMs > profileGroup.medianMs * MODEL_MIN_GAIN) {
            return Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = tvs)
        }
        if (profileGroup.medianMs > speedGroup.medianMs * MODEL_MIN_GAIN) {
            return Pick(CompileMode.SPEED, PickReason.MODEL, tvs = tvs)
        }
    }
    if (recommendation != null && recommendation.devices >= MODEL_MIN_TVS) {
        if (recommendation.forModel) {
            return Pick(recommendation.mode, PickReason.MODEL, tvs = recommendation.devices)
        }
        if (recommendation.confirmed) {
            return Pick(recommendation.mode, PickReason.GLOBAL, tvs = recommendation.devices)
        }
    }
    return Pick(CompileMode.SPEED, PickReason.DEFAULT)
}

/** Each side of the own-data comparison needs this many samples on the installed version. */
private const val OWN_MIN_SAMPLES = 5

/** Each side of the model comparison needs this many TVs. The server already drops groups that may not be used (older app versions need five TVs). */
private const val MODEL_MIN_TVS = 1

/** The faster median must beat the slower one by more than this factor. */
private const val MODEL_MIN_GAIN = 1.05

/**
 * Reads the stores and picks. [current] honours the manual choice; [auto] ignores it.
 * [recordChoice] pins an explicit manual choice so future automatic changes never revert it;
 * [setManualOverride] sets or clears (`null` = Auto) that override.
 * Both first run the one-time seed from [lastCompiles], so no pick is made before the person's
 * earlier speed-profile choices are kept.
 */
class CompileTargets(
    private val launches: LaunchStore,
    private val summary: LaunchSummaryStore,
    private val maintenance: MaintenanceStore,
    private val lastCompiles: suspend () -> Map<String, CompileMode> = { emptyMap() },
    private val recommendations: RecommendationsStore = EmptyRecommendationsStore,
) {
    private val seedLock = Mutex()

    /** Emits whenever local launch samples, model summaries, or server recommendations update. */
    val learnedDataChanges: Flow<Unit> = combine(
        launches.samples,
        summary.groups,
        recommendations.items,
    ) { _, _, _ -> Unit }

    private suspend fun ensureSeeded() {
        if (maintenance.manualModesSeeded.first()) return
        seedLock.withLock {
            if (!maintenance.manualModesSeeded.first()) maintenance.seedManualModes(lastCompiles())
        }
    }

    suspend fun manualOverride(pkg: String): CompileMode? {
        ensureSeeded()
        return maintenance.manualModes.first()[pkg]
    }

    suspend fun setManualOverride(pkg: String, mode: CompileMode?) {
        ensureSeeded()
        if (mode == null) maintenance.clearManualMode(pkg)
        else maintenance.setManualMode(pkg, mode)
    }

    suspend fun current(pkg: String, versionCode: Long): Pick {
        ensureSeeded()
        val manual = maintenance.manualModes.first()[pkg]
        if (!maintenance.learnedPicks.first()) return pickTarget(manual, emptyList(), versionCode, emptyList())
        return pickTarget(manual, ownSamples(pkg), versionCode, modelGroups(pkg), recommendationFor(pkg))
    }

    suspend fun auto(pkg: String, versionCode: Long): Pick {
        if (!maintenance.learnedPicks.first()) return pickTarget(null, emptyList(), versionCode, emptyList())
        return pickTarget(null, ownSamples(pkg), versionCode, modelGroups(pkg), recommendationFor(pkg))
    }

    /** True when [pkg] has learned data (this TV's samples, its model's pool, or confirmed recommendations). Ignores the switch. */
    suspend fun hasLearned(pkg: String, versionCode: Long): Boolean =
        pickTarget(null, ownSamples(pkg), versionCode, modelGroups(pkg), recommendationFor(pkg)).reason in
            setOf(PickReason.OWN, PickReason.MODEL, PickReason.GLOBAL)

    /** Called when the person starts a compile with an explicit mode: always pins [mode] as a manual override. */
    suspend fun recordChoice(pkg: String, versionCode: Long, mode: CompileMode) {
        setManualOverride(pkg, mode)
    }

    private suspend fun ownSamples(pkg: String): List<LaunchSample> =
        launches.samples.first().filter { it.pkg == pkg }

    private suspend fun modelGroups(pkg: String): List<ModelGroup> =
        summary.groups.first().filter { it.pkg == pkg }

    private suspend fun recommendationFor(pkg: String): RemoteRecommendation? =
        recommendations.items.first().firstOrNull { it.pkg == pkg }
}
