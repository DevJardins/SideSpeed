package io.github.devjardins.sidespeed.maintenance

import io.github.devjardins.sidespeed.compile.CompileMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

open class FakeMaintenanceStore : MaintenanceStore {
    val maintainedFlow = MutableStateFlow<Set<String>>(emptySet())
    val modeFlow = MutableStateFlow(AutoOptimizeMode.SELECTED)
    val historyFlow = MutableStateFlow<List<JobRecord>>(emptyList())
    val manualModesFlow = MutableStateFlow<Map<String, CompileMode>>(emptyMap())
    val manualModesSeededFlow = MutableStateFlow(false)

    override val maintained: Flow<Set<String>> = maintainedFlow
    override suspend fun setMaintained(pkg: String, on: Boolean) {
        maintainedFlow.value = if (on) maintainedFlow.value + pkg else maintainedFlow.value - pkg
    }
    val leftAloneFlow = MutableStateFlow<Set<String>>(emptySet())
    override val leftAlone: Flow<Set<String>> = leftAloneFlow
    override suspend fun setLeftAlone(pkg: String, on: Boolean) {
        leftAloneFlow.value = if (on) leftAloneFlow.value + pkg else leftAloneFlow.value - pkg
    }
    override val mode: Flow<AutoOptimizeMode> = modeFlow
    override suspend fun setMode(mode: AutoOptimizeMode) { modeFlow.value = mode }
    override val history: Flow<List<JobRecord>> = historyFlow
    override suspend fun addHistory(record: JobRecord) { historyFlow.value = appendHistory(historyFlow.value, record) }
    override val manualModes: Flow<Map<String, CompileMode>> = manualModesFlow
    override suspend fun setManualMode(pkg: String, mode: CompileMode) { manualModesFlow.value += pkg to mode }
    override suspend fun clearManualMode(pkg: String) { manualModesFlow.value -= pkg }
    val compileFloorFlow = MutableStateFlow(CompileFloor.DEFAULT)
    override val compileFloor: Flow<CompileFloor> = compileFloorFlow
    override suspend fun setCompileFloor(floor: CompileFloor) { compileFloorFlow.value = floor }
    val learnedPicksFlow = MutableStateFlow(true)
    override val learnedPicks: Flow<Boolean> = learnedPicksFlow
    override suspend fun setLearnedPicks(on: Boolean) { learnedPicksFlow.value = on }
    override val manualModesSeeded: Flow<Boolean> = manualModesSeededFlow
    override suspend fun seedManualModes(fromLastCompiles: Map<String, CompileMode>) {
        if (manualModesSeededFlow.value) return
        manualModesFlow.value = fromLastCompiles.filterValues { it == CompileMode.SPEED_PROFILE }
        manualModesSeededFlow.value = true
    }
}
