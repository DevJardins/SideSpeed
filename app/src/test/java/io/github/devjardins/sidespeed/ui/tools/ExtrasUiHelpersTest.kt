package io.github.devjardins.sidespeed.ui.tools

import io.github.devjardins.sidespeed.theme.SsSignalTone
import io.github.devjardins.sidespeed.tools.ExtrasEntry
import io.github.devjardins.sidespeed.tools.ExtrasRow
import io.github.devjardins.sidespeed.tools.ExtrasRowKind
import io.github.devjardins.sidespeed.ui.theme.SsIconKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ExtrasUiHelpersTest {
    private fun row(
        pkg: String,
        kind: ExtrasRowKind,
        home: Boolean = false,
        optional: Boolean = false,
        selectable: Boolean = true,
    ) = ExtrasRow(
        entry = ExtrasEntry(pkg = pkg, note = "", home = home, setup = false, optional = optional),
        label = pkg,
        kind = kind,
        selectable = selectable,
        checked = false,
        caption = null,
    )

    private val rows = listOf(
        row("com.safe.on", ExtrasRowKind.On),
        row("com.safe.off", ExtrasRowKind.Off),
        row("com.home.off", ExtrasRowKind.Off, home = true),
        row("com.optional.off", ExtrasRowKind.Off, optional = true),
        row("com.protected", ExtrasRowKind.Protected, selectable = false),
        row("com.missing", ExtrasRowKind.NotInstalled, selectable = false),
    )

    @Test fun allReturnsEveryRow() {
        assertEquals(rows, filterExtrasRows(rows, ExtrasFilter.ALL))
    }

    @Test fun turnedOffReturnsOnlyOffRows() {
        assertEquals(
            listOf("com.safe.off", "com.home.off", "com.optional.off"),
            filterExtrasRows(rows, ExtrasFilter.TURNED_OFF).map { it.entry.pkg },
        )
    }

    @Test fun protectedMapsToRedShield() {
        val protected = row("com.protected", ExtrasRowKind.Protected)
        assertEquals(SsSignalTone.RED, extrasRowTone(protected))
        assertEquals(SsIconKind.SHIELD_ALERT, extrasRowIcon(protected))
    }

    @Test fun homeOrOptionalMapsToAmberWarning() {
        val home = row("com.home.off", ExtrasRowKind.Off, home = true)
        assertEquals(SsSignalTone.AMBER, extrasRowTone(home))
        assertEquals(SsIconKind.WARNING, extrasRowIcon(home))
        val optional = row("com.optional.off", ExtrasRowKind.Off, optional = true)
        assertEquals(SsSignalTone.AMBER, extrasRowTone(optional))
        assertEquals(SsIconKind.WARNING, extrasRowIcon(optional))
    }

    @Test fun safeSelectableMapsToGreenCheck() {
        val on = row("com.safe.on", ExtrasRowKind.On)
        assertEquals(SsSignalTone.GREEN, extrasRowTone(on))
        assertEquals(SsIconKind.CHECK_CIRCLE, extrasRowIcon(on))
        val off = row("com.safe.off", ExtrasRowKind.Off)
        assertEquals(SsSignalTone.GREEN, extrasRowTone(off))
        assertEquals(SsIconKind.CHECK_CIRCLE, extrasRowIcon(off))
    }

    @Test fun notInstalledMapsToNeutralWithoutIcon() {
        val missing = row("com.missing", ExtrasRowKind.NotInstalled, selectable = false)
        assertEquals(SsSignalTone.NEUTRAL, extrasRowTone(missing))
        assertEquals(null, extrasRowIcon(missing))
    }

    @Test fun cautionNoteMapsToAmberWarning() {
        val talkback = ExtrasRow(
            entry = ExtrasEntry(
                pkg = "com.google.android.marvin.talkback",
                note = "re-enable if you need the screen reader",
                home = false,
                setup = false,
                optional = false,
            ),
            label = "Android Accessibility Suite",
            kind = ExtrasRowKind.On,
            selectable = true,
            checked = false,
            caption = null,
        )
        assertEquals(SsSignalTone.AMBER, extrasRowTone(talkback))
        assertEquals(SsIconKind.WARNING, extrasRowIcon(talkback))
    }
}
