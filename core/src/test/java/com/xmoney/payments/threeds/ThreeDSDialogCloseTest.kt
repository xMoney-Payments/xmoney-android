package com.xmoney.payments.threeds

import android.app.AlertDialog
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.xmoney.payments.engine.ThreeDSChallengeEnd
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreeDSDialogCloseTest {
    private class Harness(
        val activity: FragmentActivity,
        val host: ThreeDSHostController,
        val presented: Deferred<ThreeDSChallengeEnd>,
    ) {
        val fragment: ThreeDSDialog
            get() = activity.supportFragmentManager.findFragmentByTag(ThreeDSDialog.TAG) as ThreeDSDialog

        fun closeButton(): View {
            val found = ArrayList<View>()
            fragment.view!!.findViewsWithText(found, "Cancel", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            return found.single()
        }
    }

    private fun CoroutineScopeHarness(isCrypto: Boolean, block: suspend (Harness) -> Unit) = runBlocking {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().start().resume().get()
        val host = ThreeDSHostController(activity) { "en" }
        val presented = async(Dispatchers.Unconfined, CoroutineStart.DEFAULT) {
            host.presentThreeDS(
                url = "https://pay.example/redirect",
                formMethod = "GET",
                params = emptyMap(),
                onShown = {},
                isCrypto = isCrypto,
            )
        }
        ShadowLooper.idleMainLooper()
        activity.supportFragmentManager.executePendingTransactions()
        block(Harness(activity, host, presented))
    }

    private fun latestAlert(): AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }

    @Test
    fun cardChallengeClosesWithoutConfirmation() = CoroutineScopeHarness(isCrypto = false) { h ->
        h.closeButton().performClick()
        ShadowLooper.idleMainLooper()
        assertNull(latestAlert())
        assertEquals(ThreeDSChallengeEnd.UserCanceled, withTimeout(2_000) { h.presented.await() })
    }

    @Test
    fun cryptoCloseButtonEndsAsAShopperCancelWithoutConfirmation() = CoroutineScopeHarness(isCrypto = true) { h ->
        h.closeButton().performClick()
        ShadowLooper.idleMainLooper()
        assertNull(latestAlert())
        assertEquals(ThreeDSChallengeEnd.UserCanceled, withTimeout(2_000) { h.presented.await() })
    }

    @Test
    fun cryptoBackPressEndsAsAShopperCancelWithoutConfirmation() = CoroutineScopeHarness(isCrypto = true) { h ->
        h.activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.idleMainLooper()
        assertNull(latestAlert())
        assertEquals(ThreeDSChallengeEnd.UserCanceled, withTimeout(2_000) { h.presented.await() })
    }
}
