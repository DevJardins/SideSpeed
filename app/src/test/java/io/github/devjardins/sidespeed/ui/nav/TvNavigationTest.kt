package io.github.devjardins.sidespeed.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class TvNavigationTest {
    @Test fun sectionHasNoBackTarget() {
        TvSection.entries.forEach { section ->
            assertEquals(null, TvRoute.Section(section).backTarget(section))
        }
    }

    @Test fun compileReturnsToLastSection() {
        assertEquals(TvRoute.Section(TvSection.APPS), TvRoute.Compile("com.example.app").backTarget(TvSection.APPS))
        assertEquals(TvRoute.Section(TvSection.OVERVIEW), TvRoute.Compile("com.example.app").backTarget(TvSection.OVERVIEW))
    }

    @Test fun extrasReturnsToTools() {
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.Extras.backTarget(TvSection.TOOLS))
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.Extras.backTarget(TvSection.OVERVIEW))
    }

    @Test fun sourcesReturnsToTools() {
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.Sources.backTarget(TvSection.TOOLS))
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.Sources.backTarget(TvSection.OVERVIEW))
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.Storage.backTarget(TvSection.OVERVIEW))
    }

    @Test fun sourcesRestoresByName() {
        assertEquals(ToolCategory.SOURCES, ToolCategory.fromSaved("SOURCES"))
    }

    @Test fun toolCategoryFallsBackToCheckup() {
        assertEquals(ToolCategory.CHECKUP, ToolCategory.fromSaved(null))
        assertEquals(ToolCategory.CHECKUP, ToolCategory.fromSaved("HISTORY"))
    }

    @Test fun languageReturnsToSettings() {
        assertEquals(TvRoute.Section(TvSection.SETTINGS), TvRoute.Language.backTarget(TvSection.SETTINGS))
        assertEquals(TvRoute.Section(TvSection.SETTINGS), TvRoute.Language.backTarget(TvSection.OVERVIEW))
    }

    @Test fun rebootConfirmReturnsToTools() {
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.RebootConfirm.backTarget(TvSection.TOOLS))
    }

    @Test fun rebootPairingReturnsToTools() {
        assertEquals(TvRoute.Section(TvSection.TOOLS), TvRoute.RebootPairing.backTarget(TvSection.TOOLS))
    }

    @Test fun appsFromCheckupReturnsToToolsCheckup() {
        assertEquals(
            AppsBackDestination(TvSection.TOOLS, ToolCategory.CHECKUP),
            appsBackDestination(AppsOrigin.TOOLS_CHECKUP),
        )
    }

    @Test fun appsFromOverviewReturnsToOverview() {
        assertEquals(
            AppsBackDestination(TvSection.OVERVIEW, null),
            appsBackDestination(AppsOrigin.OVERVIEW),
        )
    }

    @Test fun appsOriginRestoresByName() {
        assertEquals(AppsOrigin.OVERVIEW, AppsOrigin.fromSaved("OVERVIEW"))
        assertEquals(AppsOrigin.TOOLS_CHECKUP, AppsOrigin.fromSaved("TOOLS_CHECKUP"))
    }

    @Test fun appsOriginFallsBackToOverview() {
        assertEquals(AppsOrigin.OVERVIEW, AppsOrigin.fromSaved(null))
        assertEquals(AppsOrigin.OVERVIEW, AppsOrigin.fromSaved("TOOLS"))
    }

    @Test fun setupAndLaunchShareHaveNoBackTarget() {
        assertEquals(null, TvRoute.Setup.backTarget(TvSection.OVERVIEW))
        assertEquals(null, TvRoute.LaunchShare.backTarget(TvSection.OVERVIEW))
    }

    @Test fun sectionRestoresByName() {
        assertEquals(TvSection.OVERVIEW, TvSection.fromSaved("OVERVIEW"))
        assertEquals(TvSection.APPS, TvSection.fromSaved("APPS"))
        assertEquals(TvSection.TOOLS, TvSection.fromSaved("TOOLS"))
        assertEquals(TvSection.SETTINGS, TvSection.fromSaved("SETTINGS"))
    }

    @Test fun sectionFallsBackToOverview() {
        assertEquals(TvSection.OVERVIEW, TvSection.fromSaved(null))
        assertEquals(TvSection.OVERVIEW, TvSection.fromSaved("HISTORY"))
    }

    @Test fun railVisitToAppsRestartsOriginAndForgetsOpenedRow() {
        assertEquals(
            RailVisitResets(appsOrigin = AppsOrigin.OVERVIEW, clearLastAppsPkg = true),
            railVisitResets(TvSection.APPS),
        )
    }

    @Test fun railVisitToToolsClearsSubScreenFocusTarget() {
        assertEquals(RailVisitResets(clearToolsFocusTarget = true), railVisitResets(TvSection.TOOLS))
    }

    @Test fun railVisitToSettingsClearsLanguageRowFocus() {
        assertEquals(RailVisitResets(clearFocusLanguageRow = true), railVisitResets(TvSection.SETTINGS))
    }

    @Test fun railVisitToOverviewKeepsRestoreFlags() {
        assertEquals(RailVisitResets(), railVisitResets(TvSection.OVERVIEW))
    }
}
