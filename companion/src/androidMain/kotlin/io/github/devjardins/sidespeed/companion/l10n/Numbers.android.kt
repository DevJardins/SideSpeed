package io.github.devjardins.sidespeed.companion.l10n

import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale

/** The locale for [tag] with digits 0–9: translators asked for these in every language. */
private fun localeFor(tag: String): Locale {
    val locale = Locale.forLanguageTag(tag)
    return if (DecimalFormatSymbols.getInstance(locale).zeroDigit == '0') {
        locale
    } else {
        Locale.Builder().setLocale(locale).setUnicodeLocaleKeyword("nu", "latn").build()
    }
}

actual fun formatInteger(n: Long, localeTag: String): String {
    val format = NumberFormat.getIntegerInstance(localeFor(localeTag))
    format.isGroupingUsed = false
    return format.format(n)
}

actual fun formatDecimal(x: Double, digits: Int, localeTag: String): String {
    val format = NumberFormat.getNumberInstance(localeFor(localeTag))
    format.isGroupingUsed = false
    format.minimumFractionDigits = digits
    format.maximumFractionDigits = digits
    return format.format(x)
}

actual fun currentLocaleTag(): String = Locale.getDefault().toLanguageTag()
