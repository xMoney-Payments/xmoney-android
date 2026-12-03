package com.xmoney.payments.model

sealed class PaymentError(
    val code: String,
    override val message: String,
) : Exception(message) {
    class Network(message: String = GENERIC_NETWORK) : PaymentError("NETWORK_ERROR", message)
    class Session(message: String = "Missing session token") : PaymentError("SESSION_ERROR", message)
    open class Payment @JvmOverloads constructor(message: String, code: String = "PAYMENT_ERROR") : PaymentError(code, message)

    /** `updateOrder` asked for a different order while a charge was in flight. */
    class PaymentInProgress : Payment(PAYMENT_IN_PROGRESS)
    /** Refused before any request, so the order stays usable. */
    class InvalidCustomerDetails : Payment(INVALID_CUSTOMER_DETAILS, CUSTOMER_DETAILS_INVALID_CODE)

    /** A payment method that does not apply to this site or order. Refused before any request. */
    class MethodUnavailable(message: String) : Payment(message)
    class ThreeDS(message: String = "Missing 3DS URL") : PaymentError("THREE_DS_ERROR", message)
    class PollTimeout(message: String = "Polling timed out") : PaymentError("POLL_TIMEOUT", message)
    class InvalidKey(message: String = "Invalid public key") : PaymentError("INVALID_PUBLIC_KEY", message)
    class GooglePay(message: String) : PaymentError("GOOGLE_PAY", message)
    class Load(message: String) : PaymentError("LOAD_ERROR", message)
    class Canceled : PaymentError("CANCELED", "Payment canceled")
    class CardHolderVerification(
        message: String = NAME_CHECK_NOT_ENABLED,
    ) : PaymentError("CARD_HOLDER_VERIFICATION", message)
    class Unknown(code: String, message: String) : PaymentError(code, message)

    fun merchantMessage(): String = when (this) {
        is Network -> GENERIC_NETWORK
        is Unknown -> GENERIC_REQUEST
        is Payment -> if (isSdkAuthored(message)) message else GENERIC_PAYMENT
        is Load -> if (isSdkAuthored(message)) message else GENERIC_LOAD
        is GooglePay -> if (isSdkAuthored(message)) message else GENERIC_GOOGLE_PAY
        else -> message
    }

    companion object {
        /** Same code as iOS `PaymentError.invalidCustomerDetails`. */
        const val CUSTOMER_DETAILS_INVALID_CODE = "CUSTOMER_DETAILS_INVALID"
        const val NAME_CHECK_NOT_ENABLED =
            "Card holder name verification is not enabled for this site. Remove card holder verification or contact support."
        const val CRYPTO_NOT_ENABLED = "Crypto payments are not enabled for this site."
        const val CRYPTO_UNSUPPORTED_ORDER = "Crypto payments are not available for this order type."
        const val VERIFICATION_REJECTED =
            "Card owner verification rejected by cardOwnerVerificationCallback"

        const val GENERIC_NETWORK = "Network request failed"
        const val GENERIC_REQUEST = "Request failed"
        const val GENERIC_PAYMENT = "Payment failed"
        const val GENERIC_LOAD = "Failed to load"
        const val GENERIC_GOOGLE_PAY = "Google Pay failed"
        const val MISSING_GOOGLE_PAY_AMOUNT_OR_CURRENCY =
            "Missing amount or currency for Google Pay."
        const val EMPTY_GOOGLE_PAY_TOKEN = "Empty Google Pay token"
        const val PAYMENT_IN_PROGRESS = "Payment in progress"
        const val INVALID_CUSTOMER_DETAILS = "Customer details are incomplete"

        private val sdkAuthoredMessages = setOf(
            PAYMENT_IN_PROGRESS,
            INVALID_CUSTOMER_DETAILS,
            NAME_CHECK_NOT_ENABLED,
            CRYPTO_NOT_ENABLED,
            CRYPTO_UNSUPPORTED_ORDER,
            VERIFICATION_REJECTED,
            "Missing session token",
            "Missing 3DS URL",
            "Polling timed out",
            "Invalid public key",
            "Payment canceled",
            "Missing currency for card holder verification",
            "Missing transaction id",
            "Missing transaction",
            "Missing session state",
            "Google Pay is not available",
            "Google Pay resolution launcher not registered",
            EMPTY_GOOGLE_PAY_TOKEN,
            GENERIC_NETWORK,
            GENERIC_REQUEST,
            GENERIC_PAYMENT,
            GENERIC_LOAD,
            GENERIC_GOOGLE_PAY,
            MISSING_GOOGLE_PAY_AMOUNT_OR_CURRENCY,
        )

        private fun isSdkAuthored(message: String): Boolean =
            message in sdkAuthoredMessages ||
                message.startsWith("Transaction ") ||
                message.startsWith("Invalid multipart field")

        fun from(code: String, message: String): PaymentError = when (code) {
            "NETWORK_ERROR" -> Network(message)
            "SESSION_ERROR" -> Session(message)
            "PAYMENT_ERROR" -> Payment(message)
            CUSTOMER_DETAILS_INVALID_CODE -> InvalidCustomerDetails()
            "THREE_DS_ERROR" -> ThreeDS(message)
            "POLL_TIMEOUT" -> PollTimeout(message)
            "INVALID_PUBLIC_KEY" -> InvalidKey(message)
            "GOOGLE_PAY" -> GooglePay(message)
            "LOAD_ERROR" -> Load(message)
            "CARD_HOLDER_VERIFICATION" -> CardHolderVerification(message)
            "CANCELED" -> Canceled()
            else -> Unknown(code, message)
        }
    }
}
