package com.xmoney.payments.customerdetails

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CountriesTest {
    @Test
    fun sortedListIsCachedPerLocale() {
        val first = Countries.sorted(Locale.ENGLISH)
        assertSame(first, Countries.sorted(Locale.ENGLISH))
        assertEquals(Countries.all().size, first.size)
        assertEquals(Countries.all().map { it.code }.toSet(), first.map { it.code }.toSet())
    }

    @Test
    fun differentLocalesSortIndependently() {
        val english = Countries.sorted(Locale.ENGLISH)
        val greek = Countries.sorted(Locale("el"))
        assertTrue(english !== greek)
        assertEquals(english.size, greek.size)
    }

    @Test
    fun codesAreUniqueAndLookupIsCaseInsensitive() {
        val codes = Countries.all().map { it.code }
        assertEquals(codes.size, codes.toSet().size)
        assertNotNull(Countries.byCode(" ro "))
        assertEquals("RO", Countries.byCode("ro")!!.code)
        assertNull(Countries.byCode(""))
        assertNull(Countries.byCode(null))
        assertNull(Countries.byCode("ZZ"))
    }
}
