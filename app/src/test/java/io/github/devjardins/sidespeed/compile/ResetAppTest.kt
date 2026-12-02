package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.adb.FakeAdbBackend
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResetAppTest {
    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private val resetPrimary = "pm compile --reset com.nuvio.tv"
    private val resetFallback = "cmd package compile --reset com.nuvio.tv"

    @Test fun resetAppSuccessMarksLeftAloneAndUnkeeps() = runTest {
        val fake = FakeAdbBackend()
        fake.on(resetPrimary) { listOf("Success") to 0 }
        val store = FakeMaintenanceStore()
        store.setMaintained(pkg.value, true)

        assertTrue(resetApp(CompileRunner(fake), store, pkg) {})

        assertEquals(setOf(pkg.value), store.leftAloneFlow.value)
        assertEquals(emptySet<String>(), store.maintainedFlow.value)
    }

    @Test fun resetAppFailureChangesNothing() = runTest {
        val fake = FakeAdbBackend()
        fake.on(resetPrimary) { listOf("Error: unknown command") to 1 }
        fake.on(resetFallback) { emptyList<String>() to 1 }
        val store = FakeMaintenanceStore()
        store.setMaintained(pkg.value, true)

        assertFalse(resetApp(CompileRunner(fake), store, pkg) {})

        assertEquals(setOf(pkg.value), store.maintainedFlow.value)
        assertEquals(emptySet<String>(), store.leftAloneFlow.value)
    }

    @Test fun resetClearsManualMode() = runTest {
        val fake = FakeAdbBackend()
        fake.on(resetPrimary) { listOf("Success") to 0 }
        val store = FakeMaintenanceStore()
        store.setManualMode(pkg.value, CompileMode.SPEED_PROFILE)

        assertTrue(resetApp(CompileRunner(fake), store, pkg) {})

        assertTrue(store.manualModesFlow.value.isEmpty())
    }

    @Test fun resetSuccessForgetLastCompileOnce() = runTest {
        val fake = FakeAdbBackend()
        fake.on(resetPrimary) { listOf("Success") to 0 }
        val store = FakeMaintenanceStore()
        val forgotten = mutableListOf<String>()

        assertTrue(resetApp(CompileRunner(fake), store, pkg) { forgotten += it })

        assertEquals(listOf(pkg.value), forgotten)
    }

    @Test fun resetFailureForgetsNothing() = runTest {
        val fake = FakeAdbBackend()
        fake.on(resetPrimary) { listOf("Error: unknown command") to 1 }
        fake.on(resetFallback) { emptyList<String>() to 1 }
        val store = FakeMaintenanceStore()
        val forgotten = mutableListOf<String>()

        assertFalse(resetApp(CompileRunner(fake), store, pkg) { forgotten += it })

        assertTrue(forgotten.isEmpty())
    }
}
