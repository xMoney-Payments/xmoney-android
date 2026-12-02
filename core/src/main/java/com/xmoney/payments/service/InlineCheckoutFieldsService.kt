package com.xmoney.payments.service

import com.xmoney.payments.config.PaymentEnvironment
import com.xmoney.payments.config.SdkConstants
import com.xmoney.payments.network.ApiUrl
import com.xmoney.payments.network.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@androidx.annotation.RestrictTo(androidx.annotation.RestrictTo.Scope.LIBRARY_GROUP)
class InlineCheckoutFieldsService(
    private val http: HttpClient,
    private val env: PaymentEnvironment,
    private val retryDelayMs: Long = 400L,
) {
    /**
     * [InlineFieldsResult.unavailable] is true when the request cannot be made or fails twice,
     * with a short backoff between the attempts. A successful response may still list no fields.
     */
    suspend fun getFields(sessionToken: String): InlineFieldsResult {
        if (sessionToken.isBlank()) return InlineFieldsResult(emptyList(), unavailable = true)
        repeat(ATTEMPTS) { attempt ->
            try {
                val url = ApiUrl.make(env.apiNextBaseURL, SdkConstants.INLINE_CHECKOUT_FIELDS_PATH)
                val result = http.getJson(url, sessionToken)
                val fields = (result["data"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                return InlineFieldsResult(fields, unavailable = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (attempt < ATTEMPTS - 1) delay(retryDelayMs)
            }
        }
        return InlineFieldsResult(emptyList(), unavailable = true)
    }

    private companion object {
        const val ATTEMPTS = 2
    }
}

data class InlineFieldsResult(
    val fields: List<String>,
    val unavailable: Boolean,
)
