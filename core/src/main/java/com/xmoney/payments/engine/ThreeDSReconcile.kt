package com.xmoney.payments.engine

import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.model.Transaction
import com.xmoney.payments.model.TransactionCryptoStatus
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.cancellation.CancellationException

internal const val THREE_DS_CANCEL_RECONCILE_GRACE_MS: Long = 4_000L

/** After a close once the shopper went to the bank app, or after a renderer crash. Long enough for an approval that just landed. */
internal const val THREE_DS_BANK_HANDOFF_CANCEL_GRACE_MS: Long = 30_000L

/** Longest the last transaction read may take before the payment is reported as it stands. */
internal const val FINAL_READ_TIMEOUT_MS: Long = 5_000L

internal const val THREE_DS_INSECURE_REDIRECT_MESSAGE: String = "Insecure authentication redirect"

/** Same text as iOS `.unavailable`. */
internal const val THREE_DS_UNAVAILABLE_MESSAGE: String = "Unable to present the authentication challenge"

@androidx.annotation.RestrictTo(androidx.annotation.RestrictTo.Scope.LIBRARY_GROUP)
enum class ThreeDSChallengeEnd {
    ClosedByPoll,
    UserCanceled,
    /** Closed after a bank-app hand-off, or after the app went to the background during the challenge. */
    BankAppCanceled,
    RejectedRedirect,
    /** The WebView renderer crashed. The bank may still approve, so the poll gets a grace period. */
    RendererGone,
    /** The activity was finishing or destroyed, so the challenge could not stay on screen. Checked once before failing. */
    HostUnavailable,
}

internal sealed class ThreeDSChallengeFollowUp {
    data object WaitForPoll : ThreeDSChallengeFollowUp()
    data class ReconcileCancel(val graceMs: Long) : ThreeDSChallengeFollowUp()
    data class ThrowUnlessComplete(val message: String) : ThreeDSChallengeFollowUp()
    data class WaitThenFail(val graceMs: Long, val message: String) : ThreeDSChallengeFollowUp()
}

internal fun threeDSChallengeFollowUp(end: ThreeDSChallengeEnd): ThreeDSChallengeFollowUp =
    when (end) {
        ThreeDSChallengeEnd.ClosedByPoll -> ThreeDSChallengeFollowUp.WaitForPoll
        ThreeDSChallengeEnd.UserCanceled ->
            ThreeDSChallengeFollowUp.ReconcileCancel(THREE_DS_CANCEL_RECONCILE_GRACE_MS)
        ThreeDSChallengeEnd.BankAppCanceled ->
            ThreeDSChallengeFollowUp.ReconcileCancel(THREE_DS_BANK_HANDOFF_CANCEL_GRACE_MS)
        ThreeDSChallengeEnd.RejectedRedirect ->
            ThreeDSChallengeFollowUp.ThrowUnlessComplete(THREE_DS_INSECURE_REDIRECT_MESSAGE)
        ThreeDSChallengeEnd.HostUnavailable ->
            ThreeDSChallengeFollowUp.ThrowUnlessComplete(THREE_DS_UNAVAILABLE_MESSAGE)
        ThreeDSChallengeEnd.RendererGone ->
            ThreeDSChallengeFollowUp.WaitThenFail(THREE_DS_BANK_HANDOFF_CANCEL_GRACE_MS, THREE_DS_UNAVAILABLE_MESSAGE)
    }

internal fun requireTransactionIdForThreeDS(transactionId: String?): String =
    transactionId ?: throw PaymentError.ThreeDS("Missing transaction id")

internal fun resultFromTransaction(tx: Transaction): EngineResult {
    val status = tx.status ?: ""
    val succeeded = tx.isSuccessfulComplete
    return EngineResult(
        status = if (succeeded) EngineResult.Status.COMPLETE else EngineResult.Status.FAILED,
        transaction = tx,
        errorCode = if (succeeded) null else "PAYMENT_ERROR",
        errorMessage = if (succeeded) null else "Transaction $status",
    )
}

internal fun isTransactionComplete(tx: Transaction): Boolean = tx.isComplete

internal suspend fun reconcileCanceledThreeDS(
    fetchTransaction: suspend () -> Transaction,
    pollDeferred: Deferred<EngineResult>,
    graceMs: Long = THREE_DS_CANCEL_RECONCILE_GRACE_MS,
): EngineResult {
    val immediate = fetchTransactionBounded(fetchTransaction)
    val immediateResult = immediate?.let { terminalCancelResult(it) }
    if (immediate != null && immediateResult != null) {
        pollDeferred.cancel()
        return immediateResult
    }
    val polled = try {
        withTimeout(graceMs) { pollDeferred.await() }
    } catch (_: TimeoutCancellationException) {
        pollDeferred.cancel()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // A failed poll must not hide a payment that went through. Read the transaction once more.
        null
    }
    if (polled != null) {
        return polled
    }

    // Grace ran out. Read once more so a crypto transfer that went on-chain meanwhile is not reported as canceled.
    val latest = fetchTransactionBounded(fetchTransaction) ?: immediate
    val latestResult = latest?.let { terminalCancelResult(it) }
    if (latest != null && latestResult != null) {
        return latestResult
    }
    return EngineResult(EngineResult.Status.CANCELED, null, null, null)
}

/** A finished payment wins over a crypto transfer that is still confirming. */
private fun terminalCancelResult(tx: Transaction): EngineResult? = cryptoFallbackResult(tx)

/**
 * What to report for a crypto transaction when the poll could not settle it: the finished payment, or
 * [EngineResult.Status.PROCESSING] when the transfer is on-chain (`processing`) or already `succeeded` but the
 * transaction status has not caught up. `null` means nothing was paid.
 */
internal fun cryptoFallbackResult(tx: Transaction): EngineResult? = when {
    isTransactionComplete(tx) -> resultFromTransaction(tx)
    tx.cryptoTransactionStatus == TransactionCryptoStatus.PROCESSING ||
        tx.cryptoTransactionStatus == TransactionCryptoStatus.SUCCEEDED ->
        EngineResult(EngineResult.Status.PROCESSING, tx, null, null)
    else -> null
}

/** One transaction read that gives up after [timeoutMs] and returns null on any error. */
internal suspend fun fetchTransactionBounded(
    fetchTransaction: suspend () -> Transaction,
    timeoutMs: Long = FINAL_READ_TIMEOUT_MS,
): Transaction? = try {
    withTimeout(timeoutMs) { fetchTransaction() }
} catch (e: CancellationException) {
    if (e is TimeoutCancellationException) null else throw e
} catch (_: Throwable) {
    null
}

/** Like [reconcileCanceledThreeDS], but the shopper did not cancel, so running out of time is a 3DS error. */
internal suspend fun waitForPollOrFail(
    fetchTransaction: suspend () -> Transaction,
    pollDeferred: Deferred<EngineResult>,
    graceMs: Long,
    message: String,
): EngineResult {
    val immediate = fetchTransactionBounded(fetchTransaction)
    val immediateResult = immediate?.let { cryptoFallbackResult(it) }
    if (immediateResult != null) {
        pollDeferred.cancel()
        return immediateResult
    }
    val polled = try {
        withTimeout(graceMs) { pollDeferred.await() }
    } catch (_: TimeoutCancellationException) {
        pollDeferred.cancel()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
    if (polled != null) return polled
    fetchTransactionBounded(fetchTransaction)?.let { cryptoFallbackResult(it) }?.let { return it }
    throw PaymentError.ThreeDS(message)
}
