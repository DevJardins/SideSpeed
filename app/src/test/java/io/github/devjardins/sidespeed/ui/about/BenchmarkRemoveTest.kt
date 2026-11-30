package io.github.devjardins.sidespeed.ui.about

import io.github.devjardins.sidespeed.tools.BenchmarkClient
import io.github.devjardins.sidespeed.tools.BenchmarkShareRepository
import io.github.devjardins.sidespeed.tools.FakeUpdateStore
import io.github.devjardins.sidespeed.tools.UpdateCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BenchmarkRemoveTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private val deletes = mutableListOf<String>()
    private var status = 204

    private fun client() = BenchmarkClient(
        baseUrl = "https://example.invalid",
        http = { method, url, _ -> deletes += "$method $url"; status },
    )

    private fun vm(store: FakeUpdateStore, client: BenchmarkClient) = AboutViewModel(
        check = UpdateCheck({ "" }, store, { 1_000L }, "0.4.0"),
        startUpdate = {},
        ioDispatcher = dispatcher,
        benchmarkShares = BenchmarkShareRepository(store, client),
    )

    @Test fun remove_hiddenWithoutId() = runTest {
        val v = vm(FakeUpdateStore(), client())
        advanceUntilIdle()
        assertNull(v.state.value.removalId)
        assertFalse(v.state.value.confirmingRemoval)
    }

    @Test fun remove_success_clearsId() = runTest {
        val store = FakeUpdateStore()
        store.setBenchmarkRemovalId("a".repeat(32))
        val v = vm(store, client())
        advanceUntilIdle()
        assertEquals("a".repeat(32), v.state.value.removalId)
        v.onRemoveShared()
        assertTrue(v.state.value.confirmingRemoval)
        v.onConfirmRemove()
        advanceUntilIdle()
        assertEquals(listOf("DELETE https://example.invalid/" + "a".repeat(32)), deletes)
        assertNull(store.benchmarkRemovalId.first())
        assertTrue(v.state.value.removalDone)
        assertFalse(v.state.value.confirmingRemoval)
    }

    @Test fun remove_failure_keepsId() = runTest {
        status = 500
        val store = FakeUpdateStore()
        store.setBenchmarkRemovalId("b".repeat(32))
        val v = vm(store, client())
        advanceUntilIdle()
        v.onRemoveShared()
        v.onConfirmRemove()
        advanceUntilIdle()
        assertEquals("b".repeat(32), store.benchmarkRemovalId.first())
        assertTrue(v.state.value.removalFailed)
        assertFalse(v.state.value.removalDone)
    }

    @Test fun remove_cancel_sendsNothing() = runTest {
        val store = FakeUpdateStore()
        store.setBenchmarkRemovalId("c".repeat(32))
        val v = vm(store, client())
        advanceUntilIdle()
        v.onRemoveShared()
        v.onCancelRemove()
        advanceUntilIdle()
        assertFalse(v.state.value.confirmingRemoval)
        assertTrue(deletes.isEmpty())
        assertEquals("c".repeat(32), store.benchmarkRemovalId.first())
    }
}
