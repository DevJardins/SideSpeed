package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val testSaverScope = object : SaverScope {
    override fun canBeSaved(value: Any): Boolean = true
}

class NavigationTvTest {
    @Test fun tvPageUpIsHome() = assertEquals(Page.HOME, Page.TV.up())

    @Test fun tvExtrasUpIsTv() = assertEquals(Page.TV, Page.TV_EXTRAS.up())

    @Test fun saverRoundTripsTvExtras() {
        val nav = CompanionNav(Page.TV_EXTRAS, tvId = "tv-1")
        val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
        assertEquals(listOf("TV_EXTRAS", false, false, "tv-1"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV_EXTRAS, restored.page)
        assertEquals("tv-1", restored.tvId)
    }

    @Test fun openTvExtrasKeepsTvId() {
        val nav = CompanionNav(Page.TV, tvId = "tv-9")
        nav.openTvExtras()
        assertEquals(Page.TV_EXTRAS, nav.page)
        assertEquals("tv-9", nav.tvId)
        nav.goUp()
        assertEquals(Page.TV, nav.page)
        assertEquals("tv-9", nav.tvId)
    }

    @Test fun saverRestoresOldThreeItemList() {
        val restored = CompanionNav.Saver.restore(listOf("HOME", false, false))!!
        assertEquals(Page.HOME, restored.page)
        assertNull(restored.tvId)
    }

    @Test fun saverRoundTripsTvId() {
        val nav = CompanionNav(Page.TV, tvId = "tv-1")
        val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
        assertEquals(listOf("TV", false, false, "tv-1"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV, restored.page)
        assertEquals("tv-1", restored.tvId)
    }

    @Test fun openTvSelectsPageAndId() {
        val nav = CompanionNav()
        nav.openTv("tv-9")
        assertEquals(Page.TV, nav.page)
        assertEquals("tv-9", nav.tvId)
    }
}
