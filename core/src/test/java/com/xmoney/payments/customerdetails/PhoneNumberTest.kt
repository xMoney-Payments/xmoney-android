package com.xmoney.payments.customerdetails

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberTest {
    @Test
    fun acceptsSixToFifteenDigitsAfterFormatting() {
        assertTrue(PhoneNumber.isValid("0722 111 222"))
        assertTrue(PhoneNumber.isValid("(415) 555-0134"))
        assertTrue(PhoneNumber.isValid("123456"))
        assertTrue(PhoneNumber.isValid("123456789012345"))
        assertFalse(PhoneNumber.isValid("12345"))
        assertFalse(PhoneNumber.isValid("1234567890123456"))
        assertFalse(PhoneNumber.isValid("12345a"))
        assertFalse(PhoneNumber.isValid(""))
    }

    @Test
    fun payloadDropsOneLeadingZeroWhenLengthRemainsValid() {
        assertEquals("722111222", PhoneNumber.formatForPayload(PhoneNumber.normalizeDigits("0722 111 222")))
        assertEquals("01234", PhoneNumber.formatForPayload(PhoneNumber.normalizeDigits("01234")))
    }

    @Test
    fun trunkZeroStaysForItalianNumberingCountries() {
        for (country in listOf("IT", "SM", "VA", "it")) {
            assertEquals("0612345678", PhoneNumber.formatForPayload("0612345678", country))
        }
        assertEquals("612345678", PhoneNumber.formatForPayload("0612345678", "RO"))
        assertEquals("612345678", PhoneNumber.formatForPayload("0612345678", null))
    }

    @Test
    fun dialCodesAreConsistentWithTheParser() {
        assertEquals("1", Countries.byCode("UM")!!.dialCode)
        assertEquals("39", Countries.byCode("VA")!!.dialCode)
        assertEquals("212", Countries.byCode("EH")!!.dialCode)
        val vatican = CustomerDetailsResolver.parsePhone("+390669812345", preferredCountryCode = "VA")!!
        assertEquals("VA", vatican.country)
        assertEquals("0669812345", vatican.national)
        val morocco = CustomerDetailsResolver.parsePhone("+212612345678", preferredCountryCode = "EH")!!
        assertEquals("EH", morocco.country)
        assertEquals("612345678", morocco.national)
        val us = CustomerDetailsResolver.parsePhone("+12015550123")!!
        assertEquals("US", us.country)
        assertEquals("2015550123", us.national)
        Countries.all().forEach { assertTrue(it.code, it.dialCode.length <= 6) }
    }
}
