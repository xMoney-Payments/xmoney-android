package com.xmoney.payments.engine

import androidx.fragment.app.FragmentActivity
import com.xmoney.payments.config.CustomerDetailsConfig
import com.xmoney.payments.config.CustomerDetailsFields
import com.xmoney.payments.config.CryptoConfig
import com.xmoney.payments.config.PaymentConfig
import com.xmoney.payments.config.PaymentMethodsConfig
import com.xmoney.payments.customerdetails.CustomerDetailsInput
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomerDetailsEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var activity: FragmentActivity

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
    fun missingDetailsAreRejected() = runBlocking {
        val session = session(card = true, fields = CustomerDetailsFields(email = true))
        session.bind(intent, activity)
        val missing = session.submitNewCard(card, NoThreeDS, null)
        assertEquals(PaymentError.INVALID_CUSTOMER_DETAILS, missing.errorMessage)
        assertLocalRefusalKeepsOrderUsable(session)
    }

    @Test
    fun blankEmailIsRejected() = runBlocking {
        val session = session(card = true, fields = CustomerDetailsFields(email = true))
        session.bind(intent, activity)
        val blank = session.submitNewCard(card, NoThreeDS, CustomerDetailsInput(email = "  "))
        assertEquals(PaymentError.INVALID_CUSTOMER_DETAILS, blank.errorMessage)
        assertLocalRefusalKeepsOrderUsable(session)
    }

    @Test
    fun regionRequiredCountryWithoutRegionIsRejected() = runBlocking {
        val session = session(card = true, fields = CustomerDetailsFields(address = true))
        session.bind(intent, activity)
        val result = session.submitNewCard(
            card,
            NoThreeDS,
            CustomerDetailsInput(
                fullName = "Ada Lovelace",
                country = "US",
                address = "1 Market",
                city = "San Francisco",
                postalCode = "94105",
            ),
        )
        assertEquals(PaymentError.INVALID_CUSTOMER_DETAILS, result.errorMessage)
        assertEquals(EngineResult.Status.FAILED, result.status)
        assertLocalRefusalKeepsOrderUsable(session)
    }

    @Test
    fun localValidationFailureIsNotConsumedForSavedCardAndCrypto() = runBlocking {
        val session = session(card = true, fields = CustomerDetailsFields(email = true), crypto = true)
        session.bind(intent, activity)
        val saved = session.submitSavedCard("card-1", NoThreeDS, null)
        assertEquals(PaymentError.INVALID_CUSTOMER_DETAILS, saved.errorMessage)
        assertLocalRefusalKeepsOrderUsable(session)
        val crypto = session.submitCrypto(NoThreeDS, null)
        assertEquals(PaymentError.INVALID_CUSTOMER_DETAILS, crypto.errorMessage)
        assertLocalRefusalKeepsOrderUsable(session)
    }

    @Test
    fun fieldsFailureCollectsNothingAndStillPays() = runBlocking {
        val failed = session(card = true, fields = null, fieldsStatus = 500, crypto = true)
        val state = failed.bind(intent, activity)
        assertTrue(state.cryptoEnabled)
        assertFalse(state.customerDetailsVisibility.isActive)
        assertEquals(2, paths.count { it.contains("inline-checkout/fields") })

        val result = failed.submitNewCard(card, NoThreeDS, CustomerDetailsInput(email = "a@b.co"))
        assertEquals(EngineResult.Status.COMPLETE, result.status)
        val body = paymentBodies.single()
        assertFalse(body.contains("customerDetails"))
        assertTrue(body.contains("cardNumber"))

        val open = session(card = false, fields = null, fieldsStatus = 500)
        val openState = open.bind(intent, activity)
        assertFalse(openState.customerDetailsVisibility.isActive)
    }

    @Test
    fun fieldsRecoverOnTheRetry() = runBlocking {
        val session = session(card = true, fields = null, fieldsFailuresBeforeSuccess = 1)
        val state = session.bind(intent, activity)
        assertTrue(state.customerDetailsVisibility.isActive)
        assertEquals(2, paths.count { it.contains("inline-checkout/fields") })
    }

    @Test
    fun disabledCollectionIgnoresTheFieldsOverride() = runBlocking {
        val session = session(card = false, fields = CustomerDetailsFields(email = true), fieldsStatus = 500)
        val state = session.bind(intent, activity)
        assertFalse(state.customerDetailsVisibility.isActive)
    }

    private val paths = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val paymentBodies = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun assertLocalRefusalKeepsOrderUsable(session: PaymentSession) {
        assertFalse(session.isOrderConsumed)
        assertFalse(session.isProcessing)
        assertTrue(session.isInteractionEnabled)
        assertTrue(paths.none { it.contains("payment-request") })
    }

    private fun session(
        card: Boolean,
        fields: CustomerDetailsFields?,
        fieldsStatus: Int = 200,
        fieldsFailuresBeforeSuccess: Int = 0,
        crypto: Boolean = false,
    ): PaymentSession {
        server.dispatcher = dispatcher(fieldsStatus, fieldsFailuresBeforeSuccess, crypto)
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
                customerDetails = CustomerDetailsConfig(card = card, fields = fields),
                paymentMethods = PaymentMethodsConfig(crypto = CryptoConfig(enabled = crypto)),
            ),
            intent = intent,
            context = activity,
            http = HttpClient(client),
        )
    }

    private fun dispatcher(fieldsStatus: Int, failuresBeforeSuccess: Int, crypto: Boolean) = object : Dispatcher() {
        private var fieldCalls = 0

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            paths += path
            return when {
                path.contains("session-token") -> MockResponse().setBody("""{"token":"sess-1"}""")
                path.contains("inline-checkout/config") -> MockResponse().setBody("""{"cryptoEnabled":$crypto}""")
                path.contains("inline-checkout/fields") ->
                    if (fieldsStatus == 200 && fieldCalls++ >= failuresBeforeSuccess) {
                        MockResponse().setBody("""{"data":["email"]}""")
                    } else {
                        MockResponse().setResponseCode(if (fieldsStatus == 200) 500 else fieldsStatus).setBody("""{"message":"no"}""")
                    }
                path.contains("payment-request") -> {
                    paymentBodies += request.body.readUtf8()
                    MockResponse().setBody("""{"code":200,"data":{"transactionId":"tx-1"}}""")
                }
                path.contains("transactions/") ->
                    MockResponse().setBody("""{"transactionId":"tx-1","transactionStatus":"complete-ok"}""")
                else -> MockResponse().setBody("{}")
            }
        }
    }

    private val intent = PaymentIntent(OrderPayload("e30="), OrderChecksum("cs"))
    private val card = CardInput(number = "4242424242424242", expiryMonth = "12", expiryYear = "30", cvv = "123")

    private object NoThreeDS : ThreeDSPresenter {
        override suspend fun presentThreeDS(
            url: String,
            formMethod: String,
            params: Map<String, String>,
            onShown: () -> Unit,
            isCrypto: Boolean,
        ): ThreeDSChallengeEnd = ThreeDSChallengeEnd.UserCanceled

        override fun dismissThreeDS() {}
    }
}
