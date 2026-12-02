package com.xmoney.payments.engine

import com.xmoney.payments.config.PaymentEnvironment
import com.xmoney.payments.config.SdkLog
import com.xmoney.payments.config.ResolvedPaymentConfig
import com.xmoney.payments.customerdetails.CustomerDetails
import com.xmoney.payments.customerdetails.CustomerDetailsInput
import com.xmoney.payments.customerdetails.CustomerDetailsResolver
import com.xmoney.payments.customerdetails.CustomerDetailsValidator
import com.xmoney.payments.customerdetails.CustomerDetailsVisibility
import com.xmoney.payments.model.CardHolderVerificationResult
import com.xmoney.payments.model.CardInput
import com.xmoney.payments.model.OrderPayloadDecoder
import com.xmoney.payments.model.OrderPayloadInfo
import com.xmoney.payments.model.PaymentSubmissionResult
import com.xmoney.payments.model.SavedCard
import com.xmoney.payments.model.SiteConfig
import com.xmoney.payments.model.WalletParams
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.network.HttpClient
import com.xmoney.payments.service.AccountService
import com.xmoney.payments.service.CardsService
import com.xmoney.payments.service.ConfigService
import com.xmoney.payments.service.DigitalWalletsService
import com.xmoney.payments.service.InlineCheckoutFieldsService
import com.xmoney.payments.service.InlineFieldsResult
import com.xmoney.payments.service.PaymentService
import com.xmoney.payments.service.TransactionService
import com.xmoney.payments.util.DeviceMetadata

import android.content.Context
import androidx.annotation.RestrictTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
interface ThreeDSPresenter {
    suspend fun presentThreeDS(
        url: String,
        formMethod: String = "GET",
        params: Map<String, String> = emptyMap(),
        onShown: () -> Unit = {},
        /** Crypto pays on a Stripe page; wallet wording is used for external-app handoffs. */
        isCrypto: Boolean = false,
    ): ThreeDSChallengeEnd
    fun dismissThreeDS()
}

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
data class SheetState(
    val sessionToken: String,
    val orderInfo: OrderPayloadInfo,
    val savedCards: List<SavedCard>,
    val googlePayAvailable: Boolean,
    val googlePayAllowedPaymentMethods: String? = null,
    val googlePayReady: Boolean = false,
    val nameCheckValidationEnabled: Boolean = false,
    /** Site `/config` returned `cryptoEnabled`. Combined with the merchant crypto flag before showing Pay with crypto. */
    val cryptoEnabled: Boolean = false,
    /**
     * The order type can be paid with crypto: a purchase in auth-and-capture mode. Verify-card,
     * recurring and auth-only orders are rejected by the backend, so the option is hidden.
     */
    val cryptoOrderSupported: Boolean = true,
    /**
     * Customer details are requested for cards but `/inline-checkout/fields` failed twice. Card,
     * saved-card and crypto pay stay disabled. Google Pay does not need the fields.
     */
    val customerDetailsUnavailable: Boolean = false,
    val customerDetailsVisibility: CustomerDetailsVisibility = CustomerDetailsVisibility.Inactive,
    /** Card-form prefill. Empty when no defaults apply. Google Pay does not read this. */
    val customerDetailsDefaults: CustomerDetailsInput = CustomerDetailsInput(),
)

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
class PaymentEngine(
    val config: ResolvedPaymentConfig,
    context: Context,
    http: HttpClient = HttpClient.shared(),
) {
    val env: PaymentEnvironment = PaymentEnvironment.from(config.publicKey)
        ?: throw PaymentError.InvalidKey()

    private val appContext = context.applicationContext

    init {
        SdkLog.configure(appContext)
        DeviceMetadata.prepare(appContext)
    }

    private val account = AccountService(http, env)
    private val configService = ConfigService(http, env)
    private val cards = CardsService(http, env)
    private val wallets = DigitalWalletsService(http, env)
    private val payment = PaymentService(http, env, appContext)
    private val transactions = TransactionService(http, env)
    private val inlineFields = InlineCheckoutFieldsService(http, env)

    /**
     * Same value as [SheetState.customerDetailsVisibility]. Google Pay reads it here
     * because the wallet controller does not keep the sheet state.
     */
    var customerDetailsVisibility: CustomerDetailsVisibility = CustomerDetailsVisibility.Inactive
        private set

    private var sessionToken: String = ""
    private var nameCheckValidationEnabled: Boolean = false
    private var cryptoEnabled: Boolean = false
    private var customerDetailsUnavailable: Boolean = false
    private var cachedOrderInfo: OrderPayloadInfo? = null
    private val cachedWalletParams = mutableMapOf<String, WalletParams>()

    var onCardHolderVerification: ((CardHolderVerificationResult) -> Boolean)? =
        config.card.cardHolderVerification?.onCardHolderVerification

    private fun orderInfo(): OrderPayloadInfo =
        cachedOrderInfo ?: OrderPayloadDecoder.info(config.orderPayload).also { cachedOrderInfo = it }

    suspend fun load(googlePayConfigured: Boolean): SheetState = coroutineScope {
        sessionToken = account.getSessionToken(config.orderPayload, config.orderChecksum)

        val orderInfo = orderInfo()
        val showSavedCards = config.card.savedCards.enabled && !orderInfo.isVerifyCard && !orderInfo.isRecurring

        val configTask = async {
            runCatching { configService.getSiteConfig(sessionToken) }.getOrDefault(SiteConfig())
        }
        val cardsTask = async {
            if (showSavedCards) runCatching { cards.getCards(sessionToken) }.getOrDefault(emptyList())
            else emptyList()
        }
        val walletTask = async {
            if (googlePayConfigured && config.paymentMethods.googlePay.enabled) {
                runCatching { walletParams("googlePay") }.getOrNull()
            } else {
                null
            }
        }
        val fieldsTask = async { customerDetailFields(sessionToken) }

        val siteConfig = configTask.await()
        nameCheckValidationEnabled = siteConfig.nameCheckValidationEnabled
        cryptoEnabled = siteConfig.cryptoEnabled
        if (config.paymentMethods.crypto.enabled && !siteConfig.cryptoEnabled) {
            SdkLog.e(
                "xMoney payment",
                "Crypto is enabled in PaymentConfig but /config did not return cryptoEnabled. Hiding Pay with crypto.",
            )
        }
        walletTask.await()
        val fetched = fieldsTask.await()
        customerDetailsUnavailable = fetched.unavailable && config.customerDetails.card
        if (customerDetailsUnavailable) {
            SdkLog.w("customer-details", "[customer-details] /inline-checkout/fields is unavailable. Card and crypto pay are disabled.")
        }
        val visibility = CustomerDetailsVisibility.resolve(fetched.fields)
        customerDetailsVisibility = visibility
        if (config.customerDetails.fields == null && config.customerDetails.anyEnabled && !visibility.isActive) {
            SdkLog.w(
                "customer-details",
                "[customer-details] Collection is enabled but /inline-checkout/fields returned no requested fields.",
            )
        }
        val defaults = CustomerDetailsResolver.resolve(config.customerDetails.defaultValues, visibility)

        SheetState(
            sessionToken = sessionToken,
            orderInfo = orderInfo,
            savedCards = cardsTask.await(),
            googlePayAvailable = config.paymentMethods.googlePay.enabled && googlePayConfigured,
            nameCheckValidationEnabled = nameCheckValidationEnabled,
            cryptoEnabled = cryptoEnabled,
            cryptoOrderSupported = orderInfo.allowsCrypto,
            customerDetailsUnavailable = customerDetailsUnavailable,
            customerDetailsVisibility = visibility,
            customerDetailsDefaults = defaults,
        )
    }

    private suspend fun customerDetailFields(sessionToken: String): InlineFieldsResult {
        if (!config.customerDetails.anyEnabled) return InlineFieldsResult(emptyList(), unavailable = false)
        val override = config.customerDetails.fields
        if (override != null) {
            val fields = CustomerDetailsResolver.inlineCheckoutFields(override)
            if (fields.isEmpty()) {
                SdkLog.w(
                    "customer-details",
                    "[customer-details] customerDetails.fields has every field disabled.",
                )
            }
            return InlineFieldsResult(fields, unavailable = false)
        }
        return inlineFields.getFields(sessionToken)
    }

    /** Customer details are collected for this payment: requested for cards and the fields are active. */
    private val collectsCustomerDetails: Boolean
        get() = config.customerDetails.card && customerDetailsVisibility.isActive

    /**
     * Runs before any network call, so a failure never consumes the order
     * ([PaymentError.InvalidCustomerDetails] is a local refusal).
     */
    private fun requireCustomerDetails(input: CustomerDetailsInput?) {
        if (customerDetailsUnavailable) throw PaymentError.InvalidCustomerDetails()
        if (!collectsCustomerDetails) return
        val details = input ?: throw PaymentError.InvalidCustomerDetails()
        if (!CustomerDetailsValidator.isValid(details, customerDetailsVisibility)) {
            throw PaymentError.InvalidCustomerDetails()
        }
    }

    private fun wireCustomerDetails(input: CustomerDetailsInput?): Map<String, String>? {
        if (input == null || !collectsCustomerDetails) return null
        return CustomerDetails.apiPayloadFromForm(input, customerDetailsVisibility)
    }

    suspend fun refreshSavedCards(): List<SavedCard> =
        runCatching { cards.getCards(sessionToken) }.getOrDefault(emptyList())

    suspend fun submitNewCard(
        card: CardInput,
        presenter: ThreeDSPresenter,
        customerDetails: CustomerDetailsInput? = null,
    ): EngineResult {
        requireCustomerDetails(customerDetails)
        val wireDetails = wireCustomerDetails(customerDetails)
        val verification = config.card.cardHolderVerification
        if (verification != null) {
            if (!nameCheckValidationEnabled) {
                throw PaymentError.CardHolderVerification(PaymentError.NAME_CHECK_NOT_ENABLED)
            }
            val currency = orderInfo().currency
                ?: throw PaymentError.Payment("Missing currency for card holder verification")
            val result = account.validateAccount(
                card = card,
                name = verification.name,
                currency = currency,
                sessionToken = sessionToken,
            )
            val callback = onCardHolderVerification ?: verification.onCardHolderVerification
            if (!callback(result)) {
                return EngineResult(
                    status = EngineResult.Status.FAILED,
                    transaction = null,
                    errorCode = "CARD_HOLDER_VERIFICATION",
                    errorMessage = PaymentError.VERIFICATION_REJECTED,
                )
            }
        }
        val fields = payment.cardFields(card, config.orderPayload, config.orderChecksum, wireDetails)
        return submit(fields, presenter)
    }

    suspend fun submitSavedCard(
        cardId: String,
        presenter: ThreeDSPresenter,
        customerDetails: CustomerDetailsInput? = null,
    ): EngineResult {
        requireCustomerDetails(customerDetails)
        val fields = payment.savedCardFields(
            cardId,
            config.orderPayload,
            config.orderChecksum,
            wireCustomerDetails(customerDetails),
        )
        return submit(fields, presenter)
    }

    suspend fun submitWallet(
        walletType: String,
        token: String,
        presenter: ThreeDSPresenter,
        customerDetails: Map<String, String>? = null,
    ): EngineResult {
        val fields = payment.walletFields(walletType, token, config.orderPayload, config.orderChecksum, customerDetails)
        return submit(fields, presenter)
    }

    suspend fun submitCrypto(
        presenter: ThreeDSPresenter,
        customerDetails: CustomerDetailsInput? = null,
    ): EngineResult {
        // A load-time gate only. These refusals happen before any network call and do not consume the order.
        if (!config.paymentMethods.crypto.enabled || !cryptoEnabled) {
            throw PaymentError.MethodUnavailable(PaymentError.CRYPTO_NOT_ENABLED)
        }
        if (!orderInfo().allowsCrypto) {
            throw PaymentError.MethodUnavailable(PaymentError.CRYPTO_UNSUPPORTED_ORDER)
        }
        requireCustomerDetails(customerDetails)
        val fields = payment.cryptoFields(
            config.orderPayload,
            config.orderChecksum,
            wireCustomerDetails(customerDetails),
        )
        return submit(fields, presenter, isCrypto = true)
    }

    suspend fun walletParams(walletType: String): WalletParams {
        cachedWalletParams[walletType]?.let { return it }
        val params = wallets.getParams(walletType, sessionToken)
        cachedWalletParams[walletType] = params
        return params
    }

    suspend fun deleteSavedCard(cardId: String) = cards.deleteCard(cardId, sessionToken)

    /**
     * Pending while the server has a transaction and the result is unknown. A cancellation, from a
     * destroyed screen for example, leaves it set so the host can [resume].
     */
    var onPending: ((PendingPayment?) -> Unit)? = null

    private suspend fun submit(
        fields: Map<String, String>,
        presenter: ThreeDSPresenter,
        isCrypto: Boolean = false,
    ): EngineResult {
        val response = payment.confirmPayment(fields)
        val parsed = payment.parse(response)

        val submission = parsed.submission
        val pendingId = when (submission) {
            is PaymentSubmissionResult.Transaction -> submission.id
            else -> parsed.transactionId
        }
        pendingId?.let { onPending?.invoke(PendingPayment(it, sessionToken)) }
        return settlePending {
            when (submission) {
                is PaymentSubmissionResult.Needs3DS -> {
                    val transactionId = requireTransactionIdForThreeDS(parsed.transactionId)
                    handleThreeDSWithBackgroundRefresh(
                        submission,
                        transactionId,
                        presenter,
                        isCrypto,
                    )
                }
                is PaymentSubmissionResult.Redirect -> resolveByPolling(parsed.transactionId)
                is PaymentSubmissionResult.Transaction -> resolveByPolling(submission.id)
            }
        }
    }

    /** Polls a payment whose screen was destroyed. The challenge page is gone, so the wait is short. */
    suspend fun resume(pending: PendingPayment): EngineResult = settlePending {
        val tx = try {
            transactions.poll(
                pending.transactionId,
                pending.sessionToken,
                timeoutMs = RECOVERY_POLL_TIMEOUT_MS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A crypto transfer that is on-chain is reported as processing, not as a failed recovery.
            val fallback = fetchTransactionBounded(
                fetchTransaction = { transactions.getTransaction(pending.transactionId, pending.sessionToken) },
            )?.let { cryptoFallbackResult(it) }
            return@settlePending fallback ?: throw e
        }
        resultFromTransaction(tx)
    }

    private suspend fun settlePending(block: suspend () -> EngineResult): EngineResult {
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onPending?.invoke(null)
            throw e
        }
        onPending?.invoke(null)
        return result
    }

    private suspend fun resolveByPolling(transactionId: String?): EngineResult {
        if (transactionId == null) throw PaymentError.Payment("Missing transaction id")
        val tx = transactions.poll(transactionId, sessionToken)
        return resultFromTransaction(tx)
    }

    /** Running out of time must not turn an on-chain crypto payment into a failure. */
    private suspend fun pollOrCryptoFallback(transactionId: String, isCrypto: Boolean): EngineResult =
        try {
            resolveByPolling(transactionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val fallback = if (isCrypto) {
                fetchTransactionBounded(
                    fetchTransaction = { transactions.getTransaction(transactionId, sessionToken) },
                )?.let { cryptoFallbackResult(it) }
            } else {
                null
            }
            fallback ?: throw e
        }

    private suspend fun handleThreeDSWithBackgroundRefresh(
        challenge: PaymentSubmissionResult.Needs3DS,
        transactionId: String,
        presenter: ThreeDSPresenter,
        isCrypto: Boolean = false,
    ): EngineResult = coroutineScope {
        val shown = CompletableDeferred<Unit>()
        val threeDSDeferred = async {
            presenter.presentThreeDS(
                challenge.url,
                challenge.formMethod,
                challenge.params,
                onShown = { shown.complete(Unit) },
                isCrypto = isCrypto,
            )
        }
        // Not an `async`: a failed poll would cancel this scope before the reconcile could read it.
        val pollDeferred = CompletableDeferred<EngineResult>()
        val pollJob = launch {
            shown.await()
            try {
                pollDeferred.complete(pollOrCryptoFallback(transactionId, isCrypto))
            } catch (e: CancellationException) {
                pollDeferred.cancel()
                throw e
            } catch (e: Throwable) {
                pollDeferred.completeExceptionally(e)
            }
        }
        pollDeferred.invokeOnCompletion { if (pollDeferred.isCancelled) pollJob.cancel() }
        try {
            select {
                pollDeferred.onAwait { result ->
                    presenter.dismissThreeDS()
                    threeDSDeferred.cancel()
                    result
                }
                threeDSDeferred.onAwait { end ->
                    when (val followUp = threeDSChallengeFollowUp(end)) {
                        ThreeDSChallengeFollowUp.WaitForPoll -> pollDeferred.await()
                        is ThreeDSChallengeFollowUp.ReconcileCancel -> reconcileCanceledThreeDS(
                            fetchTransaction = {
                                transactions.getTransaction(transactionId, sessionToken)
                            },
                            pollDeferred = pollDeferred,
                            graceMs = followUp.graceMs,
                        )
                        is ThreeDSChallengeFollowUp.ThrowUnlessComplete -> {
                            val tx = fetchTransactionBounded(
                                fetchTransaction = { transactions.getTransaction(transactionId, sessionToken) },
                            )
                            pollDeferred.cancel()
                            val settled = tx?.let { cryptoFallbackResult(it) }
                            if (settled != null) {
                                settled
                            } else {
                                throw PaymentError.ThreeDS(followUp.message)
                            }
                        }
                        is ThreeDSChallengeFollowUp.WaitThenFail -> waitForPollOrFail(
                            fetchTransaction = {
                                transactions.getTransaction(transactionId, sessionToken)
                            },
                            pollDeferred = pollDeferred,
                            graceMs = followUp.graceMs,
                            message = followUp.message,
                        )
                    }
                }
            }
        } finally {
            pollDeferred.cancel()
            pollJob.cancel()
            threeDSDeferred.cancel()
        }
    }
}
