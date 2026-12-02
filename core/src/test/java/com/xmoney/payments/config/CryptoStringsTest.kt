package com.xmoney.payments.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoStringsTest {
    private val locales = listOf("en", "el", "ro", "bg", "hu", "pl")
    private val keys = listOf(
        "threeds.openWallet.title",
        "threeds.openWallet.message",
        "threeds.walletHandoff.title",
        "threeds.walletHandoff.message",
        "sheet.fieldsUnavailable",
    )

    @Test
    fun everyLocaleHasTheCryptoAndFieldsStrings() {
        for (locale in locales) {
            for (key in keys) {
                val text = Strings.text(key, locale)
                assertTrue("$locale $key", text.isNotBlank())
                assertNotEquals("$locale $key falls back to the key", key, text)
            }
        }
    }

    @Test
    fun englishWalletCopy() {
        assertEquals("Open your wallet app?", Strings.text("threeds.openWallet.title", "en"))
    }

    @Test
    fun nonEnglishLocalesAreTranslated() {
        for (locale in locales.drop(1)) {
            for (key in keys) {
                assertNotEquals("$locale $key", Strings.text(key, "en"), Strings.text(key, locale))
            }
        }
    }
}
