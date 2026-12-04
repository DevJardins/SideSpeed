package io.github.devjardins.sidespeed.companion.l10n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NumbersTest {
    @Test fun english_unchanged() {
        assertEquals("1.9", formatDecimal(1.9, 1, "en-US"))
        assertEquals("12", formatInteger(12, "en-US"))
    }

    @Test fun integers_never_grouped() {
        assertEquals("1234567", formatInteger(1234567, "en-US"))
        assertEquals("1234567", formatInteger(1234567, "de-DE"))
    }

    @Test fun german_decimal_comma() {
        assertEquals("1,9", formatDecimal(1.9, 1, "de-DE"))
    }

    @Test fun arabic_uses_latin_digits() {
        for (tag in listOf("ar", "ar-EG", "ar-u-nu-arab", "fa")) {
            assertEquals("35", formatInteger(35, tag), tag)
            assertTrue(formatDecimal(1.5, 1, tag).all { it in "0123456789.,\u066B" }, tag)
        }
    }
}
