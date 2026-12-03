package com.xmoney.payments.network

import com.xmoney.payments.config.PaymentEnvironment
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.service.InlineCheckoutFieldsService
import com.xmoney.payments.service.PaymentService
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CryptoAcceptAndBodyTest {
    private fun client(body: String, seen: MutableList<Request> = mutableListOf()): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                seen += chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(null))
                    .build()
            }
            .build()

    private fun service(http: HttpClient) = PaymentService(
        http,
        PaymentEnvironment.from("pk_test_x")!!,
        RuntimeEnvironment.getApplication(),
    )

    @Test
    fun cryptoConfirmAsksForJsonAndCardKeepsTheBrowserAccept() = runBlocking {
        val seen = mutableListOf<Request>()
        val payment = service(HttpClient(client("""{"code":200,"data":{"transactionId":1}}""", seen)))
        payment.confirmPayment(mapOf("paymentMethod" to "crypto"))
        payment.confirmPayment(mapOf("cardNumber" to "4111"))

        assertEquals("application/json", seen[0].header("Accept"))
        assertEquals("*/*", seen[1].header("Accept"))
    }

    @Test
    fun successfulHtmlBodyIsANetworkError() = runBlocking {
        try {
            HttpClient(client("<html>login</html>")).postMultipart("https://secure.xmoney.com/pay", mapOf("a" to "b"))
            fail("expected PaymentError.Network")
        } catch (e: PaymentError.Network) {
            assertTrue(e.message.isNotEmpty())
        }
    }

    @Test
    fun blankSuccessfulBodyIsStillAnEmptyMap() = runBlocking {
        val map = HttpClient(client("")).getJson("https://api-next.xmoney.com/x", "token")
        assertTrue(map.isEmpty())
    }

    @Test
    fun fieldsAnsweredWithHtmlAreUnavailable() = runBlocking {
        val fields = InlineCheckoutFieldsService(
            HttpClient(client("<html>portal</html>")),
            PaymentEnvironment.from("pk_test_x")!!,
            retryDelayMs = 0L,
        ).getFields("token")
        assertTrue(fields.unavailable)
    }
}
