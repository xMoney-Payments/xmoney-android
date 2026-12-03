package com.xmoney.payments.customerdetails

import androidx.annotation.RestrictTo
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
data class Country(
    val code: String,
    val name: String,
    val dialCode: String,
)

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
object Countries {
    private val byCodeIndex: Map<String, Country> by lazy { CountriesData.all.associateBy { it.code } }

    // Sorting ~250 countries with a collator, and resolving their display names, is the expensive part of
    // opening a picker; both depend only on the locale, so they are computed once per locale.
    private val sortedCache = ConcurrentHashMap<String, List<Country>>()

    fun all(): List<Country> = CountriesData.all

    fun byCode(code: String?): Country? {
        val normalized = code?.trim()?.uppercase().orEmpty()
        if (normalized.isEmpty()) return null
        return byCodeIndex[normalized]
    }

    fun localizedName(country: Country, locale: Locale): String {
        if (locale.language.equals("en", ignoreCase = true)) return country.name
        val display = Locale("", country.code).getDisplayCountry(locale)
        if (display.isBlank() || display.equals(country.code, ignoreCase = true)) return country.name
        return display
    }

    fun sorted(locale: Locale): List<Country> =
        sortedCache.getOrPut(locale.toLanguageTag()) {
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            val names = CountriesData.all.associate { it.code to localizedName(it, locale) }
            CountriesData.all.sortedWith { left, right -> collator.compare(names.getValue(left.code), names.getValue(right.code)) }
        }

    fun flagEmoji(code: String): String {
        if (code.length != 2) return ""
        return buildString {
            for (char in code.uppercase()) {
                append(Character.toChars(127397 + char.code))
            }
        }
    }

    fun phoneCompact(country: Country): String =
        "${flagEmoji(country.code)} +${country.dialCode}"

    fun phoneExpanded(country: Country, locale: Locale): String =
        "${localizedName(country, locale)} ${flagEmoji(country.code)}  +${country.dialCode}"

    fun addressCompact(country: Country, locale: Locale): String =
        "${flagEmoji(country.code)} ${localizedName(country, locale)}"
}
