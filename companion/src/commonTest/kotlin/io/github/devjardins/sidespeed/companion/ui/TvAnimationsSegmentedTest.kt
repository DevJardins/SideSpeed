package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.remote.RemoteWire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvAnimationsSegmentedTest {
    @Test fun unreadableIsDisabledAndUnselected() {
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_UNREADABLE, busy = false))
        assertEquals(-1, animationsSelectedIndex(RemoteWire.ANIM_UNREADABLE))
    }

    @Test fun loadingIsDisabledAndUnselected() {
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_LOADING, busy = false))
        assertEquals(-1, animationsSelectedIndex(RemoteWire.ANIM_LOADING))
    }

    @Test fun customAndUnknownAreDisabledAndUnselected() {
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_CUSTOM, busy = false))
        assertEquals(-1, animationsSelectedIndex(RemoteWire.ANIM_CUSTOM))
        assertFalse(animationsSegmentEnabled("turbo", busy = false))
        assertEquals(-1, animationsSelectedIndex("turbo"))
    }

    @Test fun knownLevelsAreEnabledWithCorrectIndex() {
        assertTrue(animationsSegmentEnabled(RemoteWire.ANIM_NORMAL, busy = false))
        assertEquals(0, animationsSelectedIndex(RemoteWire.ANIM_NORMAL))
        assertTrue(animationsSegmentEnabled(RemoteWire.ANIM_FASTER, busy = false))
        assertEquals(1, animationsSelectedIndex(RemoteWire.ANIM_FASTER))
        assertTrue(animationsSegmentEnabled(RemoteWire.ANIM_OFF, busy = false))
        assertEquals(2, animationsSelectedIndex(RemoteWire.ANIM_OFF))
    }

    @Test fun busyDisablesKnownLevels() {
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_NORMAL, busy = true))
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_FASTER, busy = true))
        assertFalse(animationsSegmentEnabled(RemoteWire.ANIM_OFF, busy = true))
    }
}
