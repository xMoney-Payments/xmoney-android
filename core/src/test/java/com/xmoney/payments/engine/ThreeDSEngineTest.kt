package com.xmoney.payments.engine

import androidx.fragment.app.FragmentActivity
import com.xmoney.payments.config.PaymentConfig
import com.xmoney.payments.model.CardInput
import com.xmoney.payments.model.OrderChecksum
import com.xmoney.payments.model.OrderPayload
import com.xmoney.payments.model.PaymentIntent
import com.xmoney.payments.model.Transaction
import com.xmoney.payments.network.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreeDSEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var activity: FragmentActivity
    private val transactionCalls = AtomicInteger(0)

    /** Answers the n-th (1-based) transaction read. */
    private var transactionResponse: (Int) -> MockResponse = { MockResponse().setResponseCode(404) }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.contains("session-token") -> MockResponse().setBody("""{"token":"sess-1"}""")
                    path.contains("inline-checkout/transactions") ->
                        transactionResponse(transactionCalls.incrementAndGet())
                    path.contains("payment-request") -> MockResponse().setBody(
                        """
                        {"code":200,"data":{"threeDSFlowUrl":"https://acs.example/challenge",
                        "transaction":{"transactionId":"tx-1","status":"pending-redirect","responseStatus":"3d-pending"}}}
                        """.trimIndent(),
                    )
                    else -> MockResponse().setBody("{}")
                }
            }
        }
        activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun userCancelWhilePollFailsIsReconciledInsteadOfFailing() = runBlocking {
        transactionResponse = { MockResponse().setResponseCode(404).setBodyDelay(100, TimeUnit.MILLISECONDS) }
        val session = makeSession()
        session.bind(intent(), activity)

        val result = session.submitNewCard(
            CardInput(number = "4242424242424242", expiryMonth = "12", expiryYear = "30", cvv = "123"),
            CancelingPresenter(),
            null,
        )

        assertEquals(EngineResult.Status.CANCELED, result.status)
        assertTrue("second read after the failed poll", transactionCalls.get() >= 3)
    }

    @Test
    fun recoveryReportsAnOnChainCryptoTransferAsProcessing() = runBlocking {
        transactionResponse = { call ->
            if (call <= 2) {
                MockResponse().setResponseCode(404)
            } else {
                MockResponse().setBody(
                    """{"transactionId":"tx-1","transactionStatus":"in-progress","cryptoTransactionStatus":"processing"}""",
                )
            }
        }
        val session = makeSession()

        val result = session.recover(PendingPayment("tx-1", "sess-1"))

        assertEquals(EngineResult.Status.PROCESSING, result.status)
        assertTrue(session.isOrderConsumed)
    }

    @Test
    fun boundedReadRethrowsCancellation() = runBlocking {
        try {
            fetchTransactionBounded(fetchTransaction = { throw CancellationException("screen destroyed") })
            fail("expected CancellationException")
        } catch (e: CancellationException) {
            assertEquals("screen destroyed", e.message)
        }
        Unit
    }

    @Test
    fun boundedReadReturnsNullOnError() = runBlocking {
        val tx: Transaction? = fetchTransactionBounded(fetchTransaction = { error("network") })
        assertEquals(null, tx)
    }

    private fun intent(): PaymentIntent =
        PaymentIntent(
            OrderPayload(Base64.getEncoder().encodeToString("{}".toByteArray())),
            OrderChecksum("cs"),
        )

    private fun makeSession(): PaymentSession {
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
            configuration = PaymentConfig(publicKey = "pk_test_android"),
            intent = intent(),
            context = activity,
            http = HttpClient(client),
        )
    }

    /** Shows the challenge and the shopper closes it at once. */
    private class CancelingPresenter : ThreeDSPresenter {
        override suspend fun presentThreeDS(
            url: String,
            formMethod: String,
            params: Map<String, String>,
            onShown: () -> Unit,
            isCrypto: Boolean,
        ): ThreeDSChallengeEnd {
            onShown()
            return ThreeDSChallengeEnd.UserCanceled
        }

        override fun dismissThreeDS() {}
    }
}
