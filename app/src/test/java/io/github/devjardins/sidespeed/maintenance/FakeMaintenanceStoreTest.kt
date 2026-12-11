package io.github.devjardins.sidespeed.maintenance

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeMaintenanceStoreTest {
    @Test fun defaultsAreOffAndEmpty() = runTest {
        val s: MaintenanceStore = FakeMaintenanceStore()
        assertTrue(s.maintained.first().isEmpty())
        assertEquals(AutoOptimizeMode.SELECTED, s.mode.first())
        assertTrue(s.history.first().isEmpty())
    }

    @Test fun setMaintainedAddsAndRemoves() = runTest {
        val s: MaintenanceStore = FakeMaintenanceStore()
        s.setMaintained("a.b", true)
        s.setMaintained("c.d", true)
        s.setMaintained("a.b", false)
        assertEquals(setOf("c.d"), s.maintained.first())
    }

    @Test fun setLeftAloneAddsAndRemoves() = runTest {
        val s: MaintenanceStore = FakeMaintenanceStore()
        s.setLeftAlone("a.b", true)
        s.setLeftAlone("c.d", true)
        s.setLeftAlone("a.b", false)
        assertEquals(setOf("c.d"), s.leftAlone.first())
    }
}

class ArmedTest {
    @Test fun selectedModeIsArmedOnlyByTickedApps() {
        assertFalse(isArmed(AutoOptimizeMode.SELECTED, emptySet()))
        assertTrue(isArmed(AutoOptimizeMode.SELECTED, setOf("a.b")))
    }

    @Test fun allAndSideloadedModesAreArmedEvenWithNothingTicked() {
        assertTrue(isArmed(AutoOptimizeMode.ALL, emptySet()))
        assertTrue(isArmed(AutoOptimizeMode.SIDELOADED, emptySet()))
    }

    @Test fun storeOverloadReadsModeAndTicks() = runTest {
        assertFalse(isArmed(FakeMaintenanceStore()))
        assertTrue(isArmed(FakeMaintenanceStore().apply { setMaintained("a.b", true) }))
        assertTrue(isArmed(FakeMaintenanceStore().apply { setMode(AutoOptimizeMode.SIDELOADED) }))
    }
}

class CompileFloorTest {
    @org.junit.Test fun defaultIs512MiB() {
        org.junit.Assert.assertEquals(536_870_912L, CompileFloor.DEFAULT.bytes)
    }

    @org.junit.Test fun unknownSavedNameFallsBackToDefault() {
        org.junit.Assert.assertEquals(CompileFloor.MB_512, CompileFloor.fromSaved(null))
        org.junit.Assert.assertEquals(CompileFloor.MB_512, CompileFloor.fromSaved("GB_9"))
        org.junit.Assert.assertEquals(CompileFloor.GB_2, CompileFloor.fromSaved("GB_2"))
    }
}
