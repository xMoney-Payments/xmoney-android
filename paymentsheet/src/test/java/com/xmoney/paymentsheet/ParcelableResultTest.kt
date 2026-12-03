package com.xmoney.paymentsheet

import com.xmoney.payments.engine.EngineResult
import com.xmoney.payments.engine.OrderConsumption
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.model.PaymentResult
import com.xmoney.paymentsheet.internal.ParcelableResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelableResultTest {
    private fun roundTrip(error: PaymentError): PaymentError {
        val result = OrderConsumption.merchantResult(ParcelableResult.from(EngineResult.failed(error)).toResult())
        return (result as PaymentResult.Failed).error
    }

    @Test
    fun localRefusalsKeepTheirTypeThroughTheActivityResult() {
        val unavailable = roundTrip(PaymentError.MethodUnavailable(PaymentError.CRYPTO_NOT_ENABLED))
        assertTrue(unavailable is PaymentError.MethodUnavailable)
        assertEquals(PaymentError.CRYPTO_NOT_ENABLED, unavailable.message)

        val invalid = roundTrip(PaymentError.InvalidCustomerDetails())
        assertTrue(invalid is PaymentError.InvalidCustomerDetails)
        assertEquals("CUSTOMER_DETAILS_INVALID", invalid.code)
    }

    @Test
    fun otherFailuresStayGeneric() {
        val failure = roundTrip(PaymentError.Payment("Transaction complete-failed"))
        assertEquals("PAYMENT_ERROR", failure.code)
        assertTrue(failure !is PaymentError.MethodUnavailable)
    }
}
