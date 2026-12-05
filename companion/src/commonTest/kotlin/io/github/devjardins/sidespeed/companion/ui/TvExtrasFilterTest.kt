package io.github.devjardins.sidespeed.companion.ui

import io.github.devjardins.sidespeed.companion.remote.RemoteExtrasRow
import io.github.devjardins.sidespeed.remote.RemoteWire
import io.github.devjardins.sidespeed.theme.SsSignalTone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TvExtrasFilterTest {
    private fun row(
        pkg: String,
        kind: String,
        optional: Boolean = false,
        homeFlag: Boolean = false,
        homeBlocked: Boolean = false,
    ) = RemoteExtrasRow(
        pkg = pkg,
        label = pkg,
        kind = kind,
        selectable = true,
        optional = optional,
        homeFlag = homeFlag,
        homeBlocked = homeBlocked,
        failed = "",
    )

    private val rows = listOf(
        row("com.example.on", RemoteWire.EXTRAS_ROW_ON),
        row("com.example.off", RemoteWire.EXTRAS_ROW_OFF),
        row("com.example.safe", RemoteWire.EXTRAS_ROW_ON),
        row("com.example.optional", RemoteWire.EXTRAS_ROW_OFF, optional = true),
        row("com.example.home", RemoteWire.EXTRAS_ROW_ON, homeFlag = true),
        row("com.example.blocked", RemoteWire.EXTRAS_ROW_OFF, homeBlocked = true),
        row("com.example.protected", RemoteWire.EXTRAS_ROW_PROTECTED),
        row("com.example.missing", RemoteWire.EXTRAS_ROW_NOT_INSTALLED),
    )

    @Test fun allKeepsEveryRow() {
        assertEquals(rows, filterRemoteExtrasRows(rows, TvExtrasFilter.ALL))
    }

    @Test fun turnedOffKeepsOnlyOffRows() {
        val visible = filterRemoteExtrasRows(rows, TvExtrasFilter.TURNED_OFF)
        assertEquals(
            listOf("com.example.off", "com.example.optional", "com.example.blocked"),
            visible.map { it.pkg },
        )
    }

    @Test fun protectedRowIsRedWithShield() {
        val row = row("com.example.protected", RemoteWire.EXTRAS_ROW_PROTECTED)
        assertEquals(SsSignalTone.RED, remoteExtrasRowTone(row))
        assertEquals(SsIconKind.SHIELD_ALERT, remoteExtrasRowIcon(row))
    }

    @Test fun homeOptionalAndBlockedRowsAreAmberWithWarning() {
        for (pkg in listOf("com.example.optional", "com.example.home", "com.example.blocked")) {
            val row = rows.first { it.pkg == pkg }
            assertEquals(SsSignalTone.AMBER, remoteExtrasRowTone(row), pkg)
            assertEquals(SsIconKind.WARNING, remoteExtrasRowIcon(row), pkg)
        }
    }

    @Test fun safeOnAndOffRowsAreGreenWithCheck() {
        for (pkg in listOf("com.example.on", "com.example.off", "com.example.safe")) {
            val row = rows.first { it.pkg == pkg }
            assertEquals(SsSignalTone.GREEN, remoteExtrasRowTone(row), pkg)
            assertEquals(SsIconKind.CHECK_CIRCLE, remoteExtrasRowIcon(row), pkg)
        }
    }

    @Test fun notInstalledRowIsNeutralWithoutIcon() {
        val row = row("com.example.missing", RemoteWire.EXTRAS_ROW_NOT_INSTALLED)
        assertEquals(SsSignalTone.NEUTRAL, remoteExtrasRowTone(row))
        assertNull(remoteExtrasRowIcon(row))
    }

    @Test fun protectedAndNotInstalledRowsHaveNoCaption() {
        val protectedRow = row("com.example.protected", RemoteWire.EXTRAS_ROW_PROTECTED)
        val missingRow = row("com.example.missing", RemoteWire.EXTRAS_ROW_NOT_INSTALLED)
        assertNull(remoteExtrasRowCaption(protectedRow))
        assertNull(remoteExtrasRowCaption(missingRow))
    }
}
