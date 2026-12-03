package com.xmoney.payments.engine

import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.engine.EngineResult
import com.xmoney.payments.model.Transaction
import com.xmoney.payments.model.TransactionCryptoStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThreeDSReconcileTest {
    @Test
    fun requireTransactionIdForThreeDS_returnsId() {
        assertEquals("tx-1", requireTransactionIdForThreeDS("tx-1"))
    }

    @Test
    fun requireTransactionIdForThreeDS_throwsWhenMissing() {
        try {
            requireTransactionIdForThreeDS(null)
            fail("expected ThreeDS error")
        } catch (e: PaymentError.ThreeDS) {
            assertEquals("Missing transaction id", e.message)
        }
    }

    @Test
    fun resultFromTransaction_mapsCompleteSuccess() {
        val tx = Transaction(id = "1", status = "complete-ok")
        val result = resultFromTransaction(tx)
        assertEquals(EngineResult.Status.COMPLETE, result.status)
        assertSame(tx, result.transaction)
        assertEquals(null, result.errorCode)
    }

    @Test
    fun resultFromTransaction_mapsCompleteFail() {
        val tx = Transaction(id = null, status = "complete-failed")
        val result = resultFromTransaction(tx)
        assertEquals(EngineResult.Status.FAILED, result.status)
        assertEquals("PAYMENT_ERROR", result.errorCode)
    }

    @Test
    fun softCancel_immediateComplete_returnsCompleteWithoutWaiting() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                Transaction(id = "t1", status = "complete")
            },
            pollDeferred = poll,
            graceMs = 5_000L,
        )
        assertEquals(EngineResult.Status.COMPLETE, result.status)
        assertTrue(poll.isCancelled)
    }

    @Test
    fun softCancel_pendingThenGraceTimeout_returnsCanceled() = runBlocking {
        val poll = async {
            delay(10_000L)
            EngineResult(EngineResult.Status.COMPLETE, Transaction(id = null, status = null), null, null)
        }
        val started = System.currentTimeMillis()
        val result = reconcileCanceledThreeDS(
            fetchTransaction = { Transaction(id = null, status = "pending") },
            pollDeferred = poll,
            graceMs = 80L,
        )
        val elapsed = System.currentTimeMillis() - started
        assertEquals(EngineResult.Status.CANCELED, result.status)
        assertTrue("grace should be short, was ${elapsed}ms", elapsed < 2_000L)
        assertTrue(poll.isCancelled)
    }

    @Test
    fun softCancel_pendingThenPollWinsWithinGrace_returnsPollResult() = runBlocking {
        val complete = EngineResult(
            status = EngineResult.Status.COMPLETE,
            transaction = Transaction(id = null, status = "complete"),
            errorCode = null,
            errorMessage = null,
        )
        val poll = async {
            delay(40L)
            complete
        }
        val result = reconcileCanceledThreeDS(
            fetchTransaction = { Transaction(id = null, status = "3d-pending") },
            pollDeferred = poll,
            graceMs = 2_000L,
        )
        assertEquals(EngineResult.Status.COMPLETE, result.status)
        assertSame(complete, result)
    }

    @Test
    fun softCancel_immediateProcessing_returnsProcessingWithoutWaiting() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        val started = System.currentTimeMillis()
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                Transaction(id = "t1", status = "in-progress", cryptoTransactionStatus = TransactionCryptoStatus.PROCESSING)
            },
            pollDeferred = poll,
            graceMs = 5_000L,
        )
        assertEquals(EngineResult.Status.PROCESSING, result.status)
        assertEquals("t1", result.transaction?.id)
        assertTrue(System.currentTimeMillis() - started < 2_000L)
        assertTrue(poll.isCancelled)
    }

    @Test
    fun softCancel_completeWinsOverProcessing() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                Transaction(id = "t1", status = "complete-ok", cryptoTransactionStatus = TransactionCryptoStatus.PROCESSING)
            },
            pollDeferred = poll,
            graceMs = 5_000L,
        )
        assertEquals(EngineResult.Status.COMPLETE, result.status)
    }

    @Test
    fun softCancel_nonProcessingCryptoStatus_stillCanceled() = runBlocking {
        val poll = async {
            delay(10_000L)
            EngineResult(EngineResult.Status.COMPLETE, Transaction(id = null, status = null), null, null)
        }
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                Transaction(id = "t1", status = "pending", cryptoTransactionStatus = TransactionCryptoStatus.REQUIRES_ACTION)
            },
            pollDeferred = poll,
            graceMs = 50L,
        )
        assertEquals(EngineResult.Status.CANCELED, result.status)
        assertEquals(null, result.transaction)
    }

    @Test
    fun softCancel_processingAfterGraceRefetch_returnsProcessing() = runBlocking {
        val poll = async {
            delay(10_000L)
            EngineResult(EngineResult.Status.COMPLETE, Transaction(id = null, status = null), null, null)
        }
        var calls = 0
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                calls += 1
                val crypto = if (calls == 1) TransactionCryptoStatus.REQUIRES_ACTION else TransactionCryptoStatus.PROCESSING
                Transaction(id = "t1", status = "pending", cryptoTransactionStatus = crypto)
            },
            pollDeferred = poll,
            graceMs = 50L,
        )
        assertEquals(EngineResult.Status.PROCESSING, result.status)
        assertEquals(TransactionCryptoStatus.PROCESSING, result.transaction?.cryptoTransactionStatus)
    }

    @Test
    fun softCancel_immediateFetchFails_fallsThroughToGrace() = runBlocking {
        val poll = async {
            delay(30L)
            EngineResult(
                EngineResult.Status.FAILED,
                Transaction(id = null, status = "complete-failed"),
                "PAYMENT_ERROR",
                "Transaction complete-failed",
            )
        }
        val result = reconcileCanceledThreeDS(
            fetchTransaction = { error("network") },
            pollDeferred = poll,
            graceMs = 2_000L,
        )
        assertEquals(EngineResult.Status.FAILED, result.status)
    }

    @Test
    fun waitForPollOrFail_pollWinsWithinGrace() = runBlocking {
        val complete = EngineResult(EngineResult.Status.COMPLETE, Transaction(id = null, status = "complete"), null, null)
        val poll = async {
            delay(30L)
            complete
        }
        val result = waitForPollOrFail(
            fetchTransaction = { Transaction(id = null, status = "3d-pending") },
            pollDeferred = poll,
            graceMs = 2_000L,
            message = THREE_DS_UNAVAILABLE_MESSAGE,
        )
        assertSame(complete, result)
    }

    @Test
    fun waitForPollOrFail_graceTimeoutThrowsThreeDS() = runBlocking {
        val poll = async {
            delay(10_000L)
            EngineResult(EngineResult.Status.COMPLETE, Transaction(id = null, status = null), null, null)
        }
        try {
            waitForPollOrFail(
                fetchTransaction = { Transaction(id = null, status = "pending") },
                pollDeferred = poll,
                graceMs = 50L,
                message = THREE_DS_UNAVAILABLE_MESSAGE,
            )
            fail("expected ThreeDS error")
        } catch (e: PaymentError.ThreeDS) {
            assertEquals(THREE_DS_UNAVAILABLE_MESSAGE, e.message)
        }
        assertTrue(poll.isCancelled)
    }

    @Test
    fun softCancel_succeededCryptoStatusIsReportedAsProcessing() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                Transaction(id = "t1", status = "pending", cryptoTransactionStatus = TransactionCryptoStatus.SUCCEEDED)
            },
            pollDeferred = poll,
            graceMs = 50L,
        )
        assertEquals(EngineResult.Status.PROCESSING, result.status)
    }

    @Test
    fun softCancel_pollErrorDuringGraceStillDoesSecondRead() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        poll.completeExceptionally(PaymentError.PollTimeout())
        var reads = 0
        val result = reconcileCanceledThreeDS(
            fetchTransaction = {
                reads++
                if (reads == 1) {
                    Transaction(id = "t1", status = "pending", cryptoTransactionStatus = TransactionCryptoStatus.REQUIRES_ACTION)
                } else {
                    Transaction(id = "t1", status = "pending", cryptoTransactionStatus = TransactionCryptoStatus.PROCESSING)
                }
            },
            pollDeferred = poll,
            graceMs = 500L,
        )
        assertEquals(2, reads)
        assertEquals(EngineResult.Status.PROCESSING, result.status)
    }

    @Test
    fun cryptoFallback_ignoresTransfersThatAreNotOnChain() {
        val statuses = listOf(
            null,
            TransactionCryptoStatus.REQUIRES_PAYMENT_METHOD,
            TransactionCryptoStatus.REQUIRES_CONFIRMATION,
            TransactionCryptoStatus.REQUIRES_ACTION,
            TransactionCryptoStatus.CANCELED,
        )
        for (status in statuses) {
            val tx = Transaction(id = "t1", status = "pending", cryptoTransactionStatus = status)
            assertEquals(null, cryptoFallbackResult(tx))
        }
    }

    @Test
    fun fetchTransactionBounded_givesUpWhenTheReadHangs() = runBlocking {
        val tx = fetchTransactionBounded(
            fetchTransaction = {
                delay(10_000L)
                Transaction(id = "t1", status = "pending")
            },
            timeoutMs = 50L,
        )
        assertEquals(null, tx)
    }

    @Test
    fun waitForPollOrFail_processingTransferIsReportedAsProcessing() = runBlocking {
        val poll = CompletableDeferred<EngineResult>()
        val result = waitForPollOrFail(
            fetchTransaction = {
                Transaction(id = "t1", status = "pending", cryptoTransactionStatus = TransactionCryptoStatus.PROCESSING)
            },
            pollDeferred = poll,
            graceMs = 50L,
            message = THREE_DS_UNAVAILABLE_MESSAGE,
        )
        assertEquals(EngineResult.Status.PROCESSING, result.status)
    }
}
