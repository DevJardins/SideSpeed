package io.github.devjardins.sidespeed.l10n

import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * [locale] with Western digits 0–9. Translators asked for these in every language
 * (Arabic included), so a locale whose default digits differ gets `-u-nu-latn`;
 * one that already uses 0–9 is returned unchanged.
 */
fun latinDigits(locale: Locale): Locale =
    if (DecimalFormatSymbols.getInstance(locale).zeroDigit == '0') {
        locale
    } else {
        Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("nu", "latn").build()
    }

/** Whole numbers with no grouping, in digits 0–9: "1234567", never "1,234,567". */
fun formatInteger(n: Long, locale: Locale): String = String.format(latinDigits(locale), "%d", n)

/** Numbers with exactly [digits] fraction digits and no grouping: "1.9", "2.0", "1,9". */
fun formatDecimal(x: Double, digits: Int, locale: Locale): String =
    String.format(latinDigits(locale), "%.${digits}f", x)
