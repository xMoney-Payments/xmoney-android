package com.xmoney.payments.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64
import kotlin.random.Random

class OrderPayloadDecoderTest {
    private fun order(currency: String) = """{"order":{"currency":"$currency","orderId":"o-1"}}"""

    private fun encode(json: String) = Base64.getEncoder().encodeToString(json.toByteArray())

    @Test
    fun decodesPaddedAndUnpaddedPayloads() {
        // Lengths chosen so the encoding ends with one and with two `=`.
        for (currency in listOf("EUR", "RONX", "USDXY")) {
            val padded = encode(order(currency))
            assertEquals(currency, OrderPayloadDecoder.info(padded).currency)
            assertEquals(currency, OrderPayloadDecoder.info(padded.trimEnd('=')).currency)
        }
    }

    @Test
    fun rejectsInvalidCharactersAndBadPadding() {
        val valid = encode(order("EUR"))
        assertNull(OrderPayloadDecoder.decode(valid.replaceRange(4, 5, "!")))
        assertNull(OrderPayloadDecoder.decode(valid.replaceRange(4, 5, "-")))
        assertNull(OrderPayloadDecoder.decode(valid.trimEnd('=') + "==="))
    }

    @Test
    fun matchesJavaBase64OnRandomPayloads() {
        val random = Random(42)
        repeat(200) {
            val id = (1..random.nextInt(1, 40)).map { ('a'..'z').random(random) }.joinToString("")
            val json = """{"order":{"orderId":"$id","currency":"EUR"}}"""
            val encoded = encode(json)
            assertEquals(id, OrderPayloadDecoder.info(encoded).externalOrderId)
            assertEquals(id, OrderPayloadDecoder.info(encoded.trimEnd('=')).externalOrderId)
        }
    }
}
