package io.github.devjardins.sidespeed.launch

import io.github.devjardins.sidespeed.compile.CompileMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PickTargetTest {
    private val pkg = "com.example.game"

    private fun sample(filter: String, ms: Int, version: Long = 1L, epoch: Long = 1_000L) =
        LaunchSample(pkg, version, filter, epoch, ms)

    private fun samples(filter: String, ms: List<Int>, version: Long = 1L) =
        ms.mapIndexed { i, m -> sample(filter, m, version, epoch = 1_000L + i) }

    @Test fun manualWins() {
        val own = samples("speed", listOf(490, 495, 500, 505, 510, 515)) +
            samples("speed-profile", listOf(890, 895, 900, 905, 910, 915))
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.MANUAL),
            pickTarget(CompileMode.SPEED_PROFILE, own, 1L, emptyList()),
        )
    }

    @Test fun ownSlowerKeepsProfile() {
        val own = samples("speed-profile", listOf(490, 495, 500, 505, 510, 515)) +
            samples("speed", listOf(890, 895, 900, 905, 910, 915))
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.OWN),
            pickTarget(null, own, 1L, emptyList()),
        )
    }

    @Test fun ownFasterPicksSpeed() {
        val own = samples("speed", listOf(490, 495, 500, 505, 510, 515)) +
            samples("speed-profile", listOf(890, 895, 900, 905, 910, 915))
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.OWN),
            pickTarget(null, own, 1L, emptyList()),
        )
    }

    @Test fun ownNeedsFiveEachSide() {
        val own = samples("speed", listOf(890, 895, 900, 905)) +
            samples("speed-profile", listOf(490, 492, 494, 496, 498, 500, 502, 504, 506, 508))
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, own, 1L, emptyList()),
        )
    }

    @Test fun ownIgnoresOldVersion() {
        val own = samples("speed-profile", listOf(490, 495, 500, 505, 510, 515), version = 1L) +
            samples("speed", listOf(890, 895, 900, 905, 910, 915), version = 1L)
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, own, 2L, emptyList()),
        )
    }

    @Test fun ownCantTellFallsThrough() {
        val mid = listOf(495, 500, 505, 510, 515, 520)
        val own = samples("speed", mid) + samples("speed-profile", mid)
        val model = listOf(
            ModelGroup(pkg, "speed", 8, 1060),
            ModelGroup(pkg, "speed-profile", 7, 1000),
        )
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 7),
            pickTarget(null, own, 1L, model),
        )
    }

    @Test fun ownSlowerThanVerifyFallsThrough() {
        val own = samples("verify", listOf(490, 495, 500, 505, 510, 515)) +
            samples("speed", listOf(890, 895, 900, 905, 910, 915))
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, own, 1L, emptyList()),
        )
    }

    @Test fun modelPickFromOneTv() {
        val model = listOf(
            ModelGroup(pkg, "speed", 1, 120),
            ModelGroup(pkg, "speed-profile", 1, 100),
        )
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 1),
            pickTarget(null, emptyList(), 1L, model),
        )
    }

    @Test fun modelNeedsOneTvEachSide() {
        val oneSided = listOf(
            ModelGroup(pkg, "speed", 1, 1000),
        )
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, emptyList(), 1L, oneSided),
        )
        val bothSides = listOf(
            ModelGroup(pkg, "speed", 1, 1000),
            ModelGroup(pkg, "speed-profile", 1, 2000),
        )
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.MODEL, tvs = 1),
            pickTarget(null, emptyList(), 1L, bothSides),
        )
    }

    @Test fun modelNeedsMoreThanFivePercent() {
        val close = listOf(
            ModelGroup(pkg, "speed", 8, 1040),
            ModelGroup(pkg, "speed-profile", 9, 1000),
        )
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, emptyList(), 1L, close),
        )
        val clear = listOf(
            ModelGroup(pkg, "speed", 8, 1060),
            ModelGroup(pkg, "speed-profile", 9, 1000),
        )
        assertEquals(
            Pick(CompileMode.SPEED_PROFILE, PickReason.MODEL, tvs = 8),
            pickTarget(null, emptyList(), 1L, clear),
        )
    }

    @Test fun modelCanPickSpeed() {
        val model = listOf(
            ModelGroup(pkg, "speed-profile", 6, 1100),
            ModelGroup(pkg, "speed", 9, 1000),
        )
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.MODEL, tvs = 6),
            pickTarget(null, emptyList(), 1L, model),
        )
    }

    @Test fun defaultIsSpeed() {
        assertEquals(
            Pick(CompileMode.SPEED, PickReason.DEFAULT),
            pickTarget(null, emptyList(), 1L, emptyList()),
        )
    }
}
