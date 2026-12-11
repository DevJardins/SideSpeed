package io.github.devjardins.sidespeed

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import io.github.devjardins.sidespeed.apps.AppEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAppTargetTest {
    private val installed: (String) -> Boolean = { it == "com.example.app" }

    @Test fun nullExtraIsIgnored() {
        assertNull(openAppTarget(null, installed))
    }

    @Test fun blankExtraIsIgnored() {
        assertNull(openAppTarget("", installed))
    }

    @Test fun invalidPackageNameIsIgnored() {
        assertNull(openAppTarget("not a package!", installed))
    }

    @Test fun notInstalledIsIgnored() {
        assertNull(openAppTarget("com.example.missing", installed))
    }

    @Test fun installedOpens() {
        assertEquals("com.example.app", openAppTarget("com.example.app", installed))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun notificationStillOpensAfterCompositionUpdatesDuringLookup() = runTest {
        val frameClock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + frameClock)
        val composition = Composition(object : AbstractApplier<Unit>(Unit) {
            override fun insertTopDown(index: Int, instance: Unit) = Unit
            override fun insertBottomUp(index: Int, instance: Unit) = Unit
            override fun remove(index: Int, count: Int) = Unit
            override fun move(from: Int, to: Int, count: Int) = Unit
            override fun onClear() = Unit
        }, recomposer)
        val running = launch(frameClock) { recomposer.runRecomposeAndApplyChanges() }
        val lookup = CompletableDeferred<AppEntry?>()
        val pending = mutableStateOf<String?>("com.example.app")
        var opened: AppEntry? = null
        try {
            composition.setContent {
                OpenAppOnNotification(pending, { lookup.await() }, { opened = it })
            }
            runCurrent()
            Snapshot.sendApplyNotifications()
            runCurrent()
            frameClock.sendFrame(1L)
            runCurrent()
            val entry = AppEntry("com.example.app", "Example", null, 0L, false, "1.0", 10L)
            lookup.complete(entry)
            runCurrent()
            assertEquals(entry, opened)
            assertNull(pending.value)
        } finally {
            composition.dispose()
            recomposer.cancel()
            running.cancel()
        }
    }
}
