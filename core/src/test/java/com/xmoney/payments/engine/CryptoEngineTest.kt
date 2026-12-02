package com.xmoney.payments.engine

import androidx.fragment.app.FragmentActivity
import com.xmoney.payments.config.CryptoConfig
import com.xmoney.payments.config.PaymentConfig
import com.xmoney.payments.config.PaymentMethodsConfig
import com.xmoney.payments.model.CardInput
import com.xmoney.payments.model.OrderChecksum
import com.xmoney.payments.model.OrderPayload
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.model.PaymentIntent
import com.xmoney.payments.network.HttpClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CryptoEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var activity: FragmentActivity
    private val paths = java.util.Collections.synchronizedList(mutableListOf<String>())

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun purchaseOrderOffersCrypto() = runBlocking {
        val state = session(orderJson = """{"order":{"type":"purchase","amount":10,"currency":"EUR"}}""")
            .bind(intent(), activity)
        assertTrue(state.cryptoEnabled)
        assertTrue(state.cryptoOrderSupported)
    }

    @Test
    fun verifyCardRecurringAndAuthOnlyOrdersHideCrypto() = runBlocking {
        val orders = listOf(
            """{"cardTransactionMode":"verifyCard","order":{"type":"purchase"}}""",
            """{"order":{"type":"recurring"}}""",
            """{"cardTransactionMode":"authOnly","order":{"type":"purchase"}}""",
        )
        orders.forEach { order ->
            val session = session(orderJson = order)
            val state = session.bind(intent(order), activity)
            assertFalse(order, state.cryptoOrderSupported)

            val result = session.submitCrypto(RecordingPresenter(), null)
            assertEquals(order, EngineResult.Status.FAILED, result.status)
            assertEquals(order, PaymentError.CRYPTO_UNSUPPORTED_ORDER, result.errorMessage)
            assertFalse(order, session.isOrderConsumed)
            assertTrue(order, session.isInteractionEnabled)
        }
        assertTrue(paths.none { it.contains("payment-request") })
    }

    @Test
    fun siteWithoutCryptoRefusesWithoutConsuming() = runBlocking {
        val session = session(orderJson = "{}", siteCrypto = false)
        val state = session.bind(intent("{}"), activity)
        assertFalse(state.cryptoEnabled)
        val result = session.submitCrypto(RecordingPresenter(), null)
        assertEquals(PaymentError.CRYPTO_NOT_ENABLED, result.errorMessage)
        assertFalse(session.isOrderConsumed)
        assertTrue(paths.none { it.contains("payment-request") })
    }

    @Test
    fun cryptoSubmitTellsThePresenterButCardDoesNot() = runBlocking {
        val crypto = RecordingPresenter()
        val cryptoSession = session(orderJson = "{}")
        cryptoSession.bind(intent("{}"), activity)
        cryptoSession.submitCrypto(crypto, null)
        assertEquals(listOf(true), crypto.cryptoFlags)

        val card = RecordingPresenter()
        val cardSession = session(orderJson = "{}")
        cardSession.bind(intent("{}"), activity)
        cardSession.submitNewCard(
            CardInput(number = "4242424242424242", expiryMonth = "12", expiryYear = "30", cvv = "123"),
            card,
            null,
        )
        assertEquals(listOf(false), card.cryptoFlags)
    }

    private fun intent(json: String = "{}"): PaymentIntent =
        PaymentIntent(
            OrderPayload(Base64.getEncoder().encodeToString(json.toByteArray())),
            OrderChecksum("cs"),
        )

    private fun session(orderJson: String, siteCrypto: Boolean = true): PaymentSession {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                paths += path
                return when {
                    path.contains("session-token") -> MockResponse().setBody("""{"token":"sess-1"}""")
                    path.contains("inline-checkout/config") -> MockResponse().setBody("""{"cryptoEnabled":$siteCrypto}""")
                    path.contains("payment-request") -> MockResponse().setBody(
                        """
                        {"code":200,"data":{"threeDSFlowUrl":"https://pay.example/redirect",
                        "transaction":{"transactionId":"tx-1","status":"pending-redirect","responseStatus":"3d-pending"}}}
                        """.trimIndent(),
                    )
                    else -> MockResponse().setBody("{}")
                }
            }
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val mapped = req.url.newBuilder()
                    .scheme(server.url("/").scheme)
                    .host(server.hostName)
                    .port(server.port)
                    .build()
                chain.proceed(req.newBuilder().url(mapped).build())
            }
            .build()
        return PaymentSession(
            configuration = PaymentConfig(
                publicKey = "pk_test_android",
                paymentMethods = PaymentMethodsConfig(crypto = CryptoConfig(enabled = true)),
            ),
            intent = intent(orderJson),
            context = activity,
            http = HttpClient(client),
        )
    }

    /** Ends the challenge as rejected, so the engine stops at once. */
    private class RecordingPresenter : ThreeDSPresenter {
        val cryptoFlags = mutableListOf<Boolean>()

        override suspend fun presentThreeDS(
            url: String,
            formMethod: String,
            params: Map<String, String>,
            onShown: () -> Unit,
            isCrypto: Boolean,
        ): ThreeDSChallengeEnd {
            cryptoFlags += isCrypto
            return ThreeDSChallengeEnd.RejectedRedirect
        }

        override fun dismissThreeDS() {}
    }
}
