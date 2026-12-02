package com.xmoney.paymentelement.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.xmoney.payments.config.CryptoConfig
import com.xmoney.payments.config.CustomerDetailsConfig
import com.xmoney.payments.config.PaymentMethodsConfig
import com.xmoney.payments.config.ResolvedPaymentConfig
import com.xmoney.payments.customerdetails.CustomerDetailsInput
import com.xmoney.payments.customerdetails.CustomerDetailsVisibility
import com.xmoney.payments.engine.SheetState
import com.xmoney.payments.model.CardInput
import com.xmoney.payments.model.OrderPayloadInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaymentFormCustomerDetailsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cardInputSurvivesThePersonalDetailsPageAndIsSubmitted() {
        var paid: CardInput? = null
        var details: com.xmoney.payments.customerdetails.CustomerDetailsInput? = null
        compose.setContent {
            PaymentForm(
                config = config(),
                state = sheetState(),
                isProcessing = false,
                onPayCard = { card, payload ->
                    paid = card
                    details = payload
                },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }

        compose.onNodeWithContentDescription("Card Number").performTextInput("4242424242424242")
        compose.onNodeWithContentDescription("Expiration Date").performTextInput("1230")
        compose.onNodeWithContentDescription("CVC").performTextInput("123")
        compose.onNodeWithContentDescription("Cardholder Name").performTextInput("Jane Doe")
        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("Email").performTextInput("a@b.co")
        compose.onNodeWithText("Continue").performClick()

        compose.onNodeWithContentDescription("Card Number").assertTextContains("4242", substring = true)
        compose.onNodeWithText("Jane Doe").assertIsDisplayed()
        compose.onNodeWithText("Pay").performClick()

        assertEquals("4242424242424242", paid?.number)
        assertEquals("12", paid?.expiryMonth)
        assertEquals("30", paid?.expiryYear)
        assertEquals("123", paid?.cvv)
        assertEquals("Jane Doe", paid?.holderName)
        assertEquals("a@b.co", details?.email)
    }

    @Test
    fun personalDetailsPageOpensWithDefaultsAndNoErrors() {
        compose.setContent {
            PaymentForm(
                config = config(),
                state = sheetState().copy(
                    customerDetailsDefaults = CustomerDetailsInput(email = "not-an-email"),
                ),
                isProcessing = false,
                onPayCard = { _, _ -> },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }

        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("not-an-email").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Please enter a valid email address.").fetchSemanticsNodes().size)
    }

    @Test
    fun backFromPersonalDetailsReturnsToTheCardForm() {
        var paid: CardInput? = null
        compose.setContent {
            PaymentForm(
                config = config(),
                state = sheetState(),
                isProcessing = false,
                onPayCard = { card, _ -> paid = card },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }

        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("Contact info").assertIsDisplayed()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()

        compose.onNodeWithText("Enter your personal details").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Contact info").fetchSemanticsNodes().size)
        compose.onNodeWithText("Pay").assertIsDisplayed()
        assertNull(paid)
    }

    @Test
    fun untouchedDetailsFollowTheNextOrdersDefaults() {
        val sheet = mutableStateOf(
            sheetState().copy(customerDetailsDefaults = CustomerDetailsInput(email = "first@x.co")),
        )
        compose.setContent {
            PaymentForm(
                config = config(),
                state = sheet.value,
                isProcessing = false,
                onPayCard = { _, _ -> },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }

        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("first@x.co").assertIsDisplayed()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()

        sheet.value = sheetState().copy(
            sessionToken = "token-2",
            customerDetailsDefaults = CustomerDetailsInput(email = "second@x.co"),
        )
        compose.waitForIdle()
        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("second@x.co").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("first@x.co").fetchSemanticsNodes().size)
    }

    @Test
    fun completedDetailsSurviveRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            PaymentForm(
                config = config(),
                state = sheetState(),
                isProcessing = false,
                onPayCard = { _, _ -> },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }

        compose.onNodeWithText("Enter your personal details").performClick()
        compose.onNodeWithText("Email").performTextInput("a@b.co")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Details completed").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText("Details completed").assertIsDisplayed()
        compose.onNodeWithText("Details completed").performClick()
        compose.onNodeWithText("a@b.co").assertIsDisplayed()
    }

    @Test
    fun cryptoIsOfferedOnlyWhenTheOrderTypeSupportsIt() {
        val crypto = config().copy(paymentMethods = PaymentMethodsConfig(crypto = CryptoConfig(enabled = true)))
        val offered = mutableStateOf(true)
        compose.setContent {
            PaymentForm(
                config = crypto,
                state = sheetState().copy(cryptoEnabled = true, cryptoOrderSupported = offered.value),
                isProcessing = false,
                onPayCard = { _, _ -> },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }
        assertEquals(1, compose.onAllNodesWithText("Pay with crypto").fetchSemanticsNodes().size)

        offered.value = false
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Pay with crypto").fetchSemanticsNodes().size)
    }

    @Test
    fun unavailableFieldsDisablePayAndExplainWhy() {
        var paid = false
        compose.setContent {
            PaymentForm(
                config = config(),
                state = sheetState().copy(
                    customerDetailsVisibility = CustomerDetailsVisibility.Inactive,
                    customerDetailsUnavailable = true,
                ),
                isProcessing = false,
                onPayCard = { _, _ -> paid = true },
                onSelectSaved = { _, _ -> },
                onGooglePay = {},
            )
        }
        compose.onNodeWithText(
            "Card and crypto payments are unavailable right now because required details could not be loaded. " +
                "Please close this screen and try again.",
        ).assertIsDisplayed()
        compose.onNodeWithText("Pay").assertIsNotEnabled()
        compose.onNodeWithText("Pay").performClick()
        assertEquals(false, paid)
    }

    private fun config() = ResolvedPaymentConfig(
        publicKey = "pk_test",
        orderPayload = "{}",
        orderChecksum = "checksum",
        customerDetails = CustomerDetailsConfig(card = true),
    )

    private fun sheetState() = SheetState(
        sessionToken = "token",
        orderInfo = OrderPayloadInfo(
            cardTransactionMode = null,
            isVerifyCard = false,
            amount = null,
            currency = null,
            externalOrderId = null,
            isRecurring = false,
        ),
        savedCards = emptyList(),
        googlePayAvailable = false,
        customerDetailsVisibility = CustomerDetailsVisibility.resolve(listOf("email")),
    )
}
