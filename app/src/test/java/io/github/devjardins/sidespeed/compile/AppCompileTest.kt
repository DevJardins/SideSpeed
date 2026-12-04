package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.adb.FakeAdbBackend
import io.github.devjardins.sidespeed.data.LastCompile
import io.github.devjardins.sidespeed.data.Prefs
import io.github.devjardins.sidespeed.data.SelfCompile
import io.github.devjardins.sidespeed.maintenance.FakeMaintenanceStore
import io.github.devjardins.sidespeed.status.CompileStatus
import io.github.devjardins.sidespeed.status.FakeCompileStatusStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared compile pipeline the Compile screen and remote runs both use. */
class AppCompileTest {
    private class FakePrefs : Prefs {
        val saved = mutableMapOf<String, LastCompile>()
        override val lanWarningAcked: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setLanWarningAcked(v: Boolean) {}
        override val pairedTls: Flow<Boolean> = MutableStateFlow(false)
        override suspend fun setPairedTls(v: Boolean) {}
        override val onBoxAdbRefusedBuild: Flow<String?> = MutableStateFlow(null)
        override suspend fun setOnBoxAdbRefusedBuild(v: String?) {}
        override fun lastCompile(pkg: String): Flow<LastCompile?> = MutableStateFlow(saved[pkg])
        override suspend fun setLastCompile(pkg: String, value: LastCompile) { saved[pkg] = value }
        override suspend fun clearLastCompile(pkg: String) { saved.remove(pkg) }
        override fun lastCompiles(): Flow<Map<String, LastCompile>> = MutableStateFlow(emptyMap())
        override val selfCompile: Flow<SelfCompile?> = MutableStateFlow(null)
        override suspend fun setSelfCompile(v: SelfCompile) {}
    }

    private val pkg = PackageName.parse("com.nuvio.tv")!!
    private val cmd = "pm compile -m speed -f com.nuvio.tv"

    private fun fake() = FakeAdbBackend().apply {
        on(cmd) { listOf("Success") to 0 }
    }

    @Test fun successRecordsLastCompileAndClearsLeftAlone() = runTest {
        val prefs = FakePrefs()
        val store = FakeMaintenanceStore().apply { setLeftAlone("com.nuvio.tv", true) }
        val status = CompileStatus(
            FakeCompileStatusStore(), version = "1.0", debuggable = false, scope = backgroundScope,
        )
        val lines = mutableListOf<String>()
        val compile = AppCompile(CompileRunner(fake()), prefs, store, status, clock = { 1234L })
        val result = compile.compile(pkg, CompileMode.SPEED, "Nuvio", lines::add)
        assertTrue(result.success)
        assertEquals(LastCompile(1234L, CompileMode.SPEED), prefs.saved["com.nuvio.tv"])
        assertTrue(store.leftAloneFlow.value.isEmpty())
        assertTrue("$ $cmd" in lines)
        assertTrue("Success" in lines)
    }

    @Test fun failureRecordsNothing() = runTest {
        val adb = FakeAdbBackend().apply {
            on(cmd) { listOf("Failure") to 1 }
        }
        val prefs = FakePrefs()
        val compile = AppCompile(CompileRunner(adb), prefs, clock = { 1L })
        val result = compile.compile(pkg, CompileMode.SPEED, "Nuvio")
        assertEquals(false, result.success)
        assertTrue(prefs.saved.isEmpty())
    }

    @Test fun recordPassesChoiceThrough() = runTest {
        val seen = mutableListOf<Pair<String, CompileMode>>()
        val compile = AppCompile(CompileRunner(fake()), FakePrefs(), recordChoice = { p, m -> seen += p to m })
        compile.record("com.nuvio.tv", CompileMode.SPEED_PROFILE)
        assertEquals(listOf("com.nuvio.tv" to CompileMode.SPEED_PROFILE), seen)
    }
}
