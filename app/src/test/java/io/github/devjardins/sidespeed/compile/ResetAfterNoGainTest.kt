package io.github.devjardins.sidespeed.compile

import io.github.devjardins.sidespeed.status.StatusBadge
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResetAfterNoGainTest {
    private val pkg = PackageName.parse("com.nuvio.tv")!!

    @Test fun speedBadgeResets() = runTest {
        var calls = 0
        val seen = mutableListOf<PackageName>()
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { StatusBadge.SPEED_OK },
            reset = { p -> calls++; seen += p; true },
        )

        assertTrue(ok)
        assertEquals(1, calls)
        assertEquals(listOf(pkg), seen)
    }

    @Test fun speedProfileBadgeResets() = runTest {
        var calls = 0
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { StatusBadge.SPEED_PROFILE },
            reset = { _ -> calls++; true },
        )

        assertTrue(ok)
        assertEquals(1, calls)
    }

    @Test fun notAppliedNeverResets() = runTest {
        var calls = 0
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { StatusBadge.NEEDS_RECOMPILE },
            reset = { _ -> calls++; true },
        )

        assertFalse(ok)
        assertEquals(0, calls)
    }

    @Test fun unknownNeverResets() = runTest {
        var calls = 0
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { StatusBadge.UNKNOWN },
            reset = { _ -> calls++; true },
        )

        assertFalse(ok)
        assertEquals(0, calls)
    }

    @Test fun unreadableStatusNeverResets() = runTest {
        var calls = 0
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { throw RuntimeException("no status") },
            reset = { _ -> calls++; true },
        )

        assertFalse(ok)
        assertEquals(0, calls)
    }

    @Test fun failedResetReturnsFalse() = runTest {
        val ok = resetAfterNoGain(
            pkg,
            badgeOf = { StatusBadge.SPEED_OK },
            reset = { _ -> false },
        )

        assertFalse(ok)
    }
}
