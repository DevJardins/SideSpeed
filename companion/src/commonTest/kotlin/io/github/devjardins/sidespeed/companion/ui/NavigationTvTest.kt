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

    @Test fun tvSourcesUpIsTv() = assertEquals(Page.TV, Page.TV_SOURCES.up())

    @Test fun saverRoundTripsTvExtras() {
        val nav = CompanionNav(Page.TV_EXTRAS, tvId = "tv-1")
        val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
        assertEquals(listOf("TV_EXTRAS", false, false, "tv-1", null, "OVERVIEW"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV_EXTRAS, restored.page)
        assertEquals("tv-1", restored.tvId)
        assertEquals(null, restored.appPkg)
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
    }

    @Test fun saverRoundTripsEveryTvTab() {
        for (tab in TvTab.entries) {
            val nav = CompanionNav(Page.TV, tvId = "tv-1", tvTab = tab)
            val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
            assertEquals(listOf("TV", false, false, "tv-1", null, tab.name), saved)
            val restored = CompanionNav.Saver.restore(saved)!!
            assertEquals(Page.TV, restored.page)
            assertEquals("tv-1", restored.tvId)
            assertEquals(tab, restored.tvTab)
        }
    }

    @Test fun saverRestoresOldFiveItemListWithoutTvTab() {
        val restored = CompanionNav.Saver.restore(listOf("TV", false, false, "tv-1", null))!!
        assertEquals(Page.TV, restored.page)
        assertEquals("tv-1", restored.tvId)
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
    }

    @Test fun saverRestoresUnknownTvTabAsOverview() {
        val restored = CompanionNav.Saver.restore(
            listOf("TV", false, false, "tv-1", null, "BOGUS"),
        )!!
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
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

    @Test fun saverRoundTripsTvSources() {
        val nav = CompanionNav(Page.TV_SOURCES, tvId = "tv-1")
        val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
        assertEquals(listOf("TV_SOURCES", false, false, "tv-1", null, "OVERVIEW"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV_SOURCES, restored.page)
        assertEquals("tv-1", restored.tvId)
        assertEquals(null, restored.appPkg)
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
    }

    @Test fun openTvSourcesKeepsTvId() {
        val nav = CompanionNav(Page.TV, tvId = "tv-9")
        nav.openTvSources()
        assertEquals(Page.TV_SOURCES, nav.page)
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
        assertEquals(listOf("TV", false, false, "tv-1", null, "OVERVIEW"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV, restored.page)
        assertEquals("tv-1", restored.tvId)
        assertEquals(null, restored.appPkg)
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
    }

    @Test fun saverRoundTripsTvApp() {
        val nav = CompanionNav(Page.TV_APP, tvId = "tv-1", appPkg = "com.example.one")
        val saved = with(CompanionNav.Saver) { testSaverScope.save(nav) }!!
        assertEquals(listOf("TV_APP", false, false, "tv-1", "com.example.one", "OVERVIEW"), saved)
        val restored = CompanionNav.Saver.restore(saved)!!
        assertEquals(Page.TV_APP, restored.page)
        assertEquals("tv-1", restored.tvId)
        assertEquals("com.example.one", restored.appPkg)
        assertEquals(TvTab.OVERVIEW, restored.tvTab)
    }

    @Test fun openTvSelectsPageAndId() {
        val nav = CompanionNav()
        nav.openTv("tv-9")
        assertEquals(Page.TV, nav.page)
        assertEquals("tv-9", nav.tvId)
    }

    @Test fun tvTabPersistsAcrossChildPagesAndResetsForOtherTv() {
        val nav = CompanionNav()
        nav.openTv("tv-1")
        assertEquals(TvTab.OVERVIEW, nav.tvTab)
        nav.tvTab = TvTab.TOOLS
        nav.openTvExtras()
        assertEquals(Page.TV_EXTRAS, nav.page)
        nav.goUp()
        assertEquals(Page.TV, nav.page)
        assertEquals(TvTab.TOOLS, nav.tvTab)

        nav.tvTab = TvTab.APPS
        nav.openTvApp("com.example.one")
        assertEquals(Page.TV_APP, nav.page)
        nav.goUp()
        assertEquals(Page.TV, nav.page)
        assertEquals(TvTab.APPS, nav.tvTab)

        nav.openTv("tv-1")
        assertEquals(TvTab.APPS, nav.tvTab)
        nav.openTv("tv-2")
        assertEquals(TvTab.OVERVIEW, nav.tvTab)
    }
}
