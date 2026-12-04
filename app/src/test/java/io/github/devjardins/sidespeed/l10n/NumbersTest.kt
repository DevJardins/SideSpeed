package io.github.devjardins.sidespeed.l10n

import io.github.devjardins.sidespeed.ui.compile.formatElapsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class NumbersTest {
    @Test fun english_unchanged() {
        assertEquals("1.9", formatDecimal(1.9, 1, Locale.US))
        assertEquals("12", formatInteger(12, Locale.US))
    }

    @Test fun integers_never_grouped() {
        assertEquals("1234567", formatInteger(1234567, Locale.US))
        assertEquals("1234567", formatInteger(1234567, Locale.GERMANY))
    }

    @Test fun german_decimal_comma() {
        assertEquals("1,9", formatDecimal(1.9, 1, Locale.GERMANY))
    }

    @Test fun arabic_uses_latin_digits() {
        for (tag in listOf("ar", "ar-EG", "ar-u-nu-arab", "fa")) {
            val locale = Locale.forLanguageTag(tag)
            assertEquals(tag, "35", formatInteger(35, locale))
            assertTrue(tag, formatDecimal(1.5, 1, locale).all { it in "0123456789.,\u066B" })
            assertEquals(tag, "05:07", formatElapsed(307, locale))
        }
    }

    @Test fun latin_digits_keeps_language_and_region() {
        val locale = latinDigits(Locale.forLanguageTag("ar-EG"))
        assertEquals("ar", locale.language)
        assertEquals("EG", locale.country)
        assertEquals('0', DecimalFormatSymbols.getInstance(locale).zeroDigit)
    }

    @Test fun latin_digits_leaves_latin_locales_alone() {
        assertSame(Locale.US, latinDigits(Locale.US))
        assertSame(Locale.GERMANY, latinDigits(Locale.GERMANY))
    }

    @Test fun arabic_dates_use_latin_digits() {
        val locale = latinDigits(Locale.forLanguageTag("ar"))
        val time = SimpleDateFormat("HH:mm", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(0))
        assertEquals("00:00", time)
    }

    @Test fun dropped_language_formats_in_ascii_english() {
        val locale = AppLanguage.effectiveLocale("ar", emptyList())
        assertEquals("35", formatInteger(35, locale))
        assertEquals("1.9", formatDecimal(1.9, 1, locale))
    }
}
