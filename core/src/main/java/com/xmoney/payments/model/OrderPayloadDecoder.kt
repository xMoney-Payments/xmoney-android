package com.xmoney.payments.model

import com.xmoney.payments.network.HttpClient

import org.json.JSONObject

object OrderPayloadDecoder {
    fun decode(orderPayload: String): OrderInput? {
        val map = decodeMap(orderPayload) ?: return null
        return OrderInput.fromApiMap(map)
    }

    fun info(orderPayload: String): OrderPayloadInfo =
        decode(orderPayload)?.toInfo() ?: OrderPayloadInfo(
            cardTransactionMode = null,
            isVerifyCard = false,
            amount = null,
            currency = null,
            externalOrderId = null,
            isRecurring = false,
            isSaveCardRequired = false,
        )

    private fun decodeMap(orderPayload: String): Map<String, Any?>? {
        return runCatching {
            val bytes = decodeBase64(orderPayload)
            HttpClient.jsonToMap(JSONObject(String(bytes, Charsets.UTF_8)))
        }.getOrNull()
    }

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /**
     * Standard Base64, padding optional. Written out because `java.util.Base64` needs API 26 and
     * `android.util.Base64` is not available in plain JVM unit tests; minSdk is 23.
     */
    private fun decodeBase64(value: String): ByteArray {
        val input = value.trimEnd('=')
        val padding = value.length - input.length
        require(padding <= 2 && (padding == 0 || value.length % 4 == 0)) { "Invalid Base64 padding" }
        require(input.length % 4 != 1) { "Invalid Base64 length" }
        val out = java.io.ByteArrayOutputStream(input.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (ch in input) {
            val v = ALPHABET.indexOf(ch)
            require(v >= 0) { "Invalid Base64 character" }
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
