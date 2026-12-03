package com.xmoney.paymentsheet.internal

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.xmoney.googlepay.GooglePay
import com.xmoney.paymentelement.theme.CheckoutTheme
import com.xmoney.paymentelement.ui.UIHelpers
import com.xmoney.paymentelement.ui.rememberIncreasedContrast
import com.xmoney.paymentelement.ui.XCoinFlipLoader
import com.xmoney.payments.config.Strings
import com.xmoney.payments.engine.DigitalWalletAuthorizing
import com.xmoney.payments.engine.PendingPayment
import com.xmoney.payments.engine.SheetState
import com.xmoney.payments.customerdetails.CustomerDetailsInput
import com.xmoney.payments.model.CardInput
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.engine.EngineResult
import com.xmoney.payments.model.SavedCard
import com.xmoney.payments.threeds.ThreeDSHostController
import com.xmoney.payments.validation.CardFieldValidators
import com.xmoney.paymentsheet.PaymentSheetEvent
import com.xmoney.paymentsheet.ui.PaymentSheetContent
import com.xmoney.paymentelement.ui.LoadingCover
import com.xmoney.paymentelement.ui.hiddenFromUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class PaymentSheetFragment : BottomSheetDialogFragment(), CheckoutCloseTarget {
    private sealed class UiState {
        data object Loading : UiState()
        data class Loaded(val state: SheetState) : UiState()
        data class Failed(val message: String) : UiState()
        /** The payment was submitted before the screen was destroyed. Wait for its result. */
        data object Recovering : UiState()
    }

    private val viewModel: PaymentSheetViewModel
        get() = (requireActivity() as PaymentSheetViewModelOwner).paymentSheetViewModel
    private val session get() = viewModel.session

    private var uiState by mutableStateOf<UiState>(UiState.Loading)
    private var isProcessing by mutableStateOf(false)
    private var awaitingCancelCheck by mutableStateOf(false)
    private var didFinish = false
    private var authorizer: DigitalWalletAuthorizing? = null
    private var pendingWalletResult: androidx.activity.result.ActivityResult? = null
    private var sheetBehavior: BottomSheetBehavior<View>? = null
    private var behaviorCallback: BottomSheetBehavior.BottomSheetCallback? = null

    private val threeDSHostController by lazy {
        ThreeDSHostController(requireActivity()) { viewModel.config.options.locale }.also { host ->
            host.onShopperCanceled = { awaitingCancelCheck = true }
        }
    }

    private lateinit var resolutionLauncher: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GooglePay.register()
        resolutionLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult(),
        ) { result ->
            val wallet = authorizer
            if (wallet != null) {
                wallet.handleResolutionResult(result)
                if (wallet.hasPendingWalletAuthorization) {
                    startGooglePay()
                }
            } else {
                pendingWalletResult = result
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? com.google.android.material.bottomsheet.BottomSheetDialog ?: return
        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        // Material's own bottom system padding is cleared. The sheet is edge-to-edge, and
        // PaymentSheetContent pads the form by the larger of the keyboard and navigation bar
        // so the footer and Pay button never sit under either.
        dialog.findViewById<View>(com.google.android.material.R.id.container)?.clearBottomSystemPadding()
        dialog.findViewById<View>(com.google.android.material.R.id.coordinator)?.clearBottomSystemPadding()
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            sheet.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            sheet.clearBottomSystemPadding()
            sheet.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            sheet.clipToOutline = false
            (sheet.parent as? ViewGroup)?.clipChildren = false
            bindSheetBehavior(sheet)
        }
    }

    private fun bindSheetBehavior(sheet: View) {
        val behavior = BottomSheetBehavior.from(sheet)
        // Hug the content. maxHeight is the only cap, applied once the content is taller.
        behavior.isFitToContents = true
        behavior.skipCollapsed = true
        behavior.maxHeight = sheetMaxHeightPx(sheet.resources.displayMetrics.heightPixels)
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.isHideable = true
        behavior.isDraggable = !isProcessing
        if (sheetBehavior !== behavior) {
            behaviorCallback?.let { sheetBehavior?.removeBottomSheetCallback(it) }
            val callback = object : BottomSheetBehavior.BottomSheetCallback() {
                override fun onStateChanged(bottomSheet: View, newState: Int) {
                    if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                        requestClose()
                    }
                }

                override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
            }
            behaviorCallback = callback
            behavior.addBottomSheetCallback(callback)
            sheetBehavior = behavior
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            isNestedScrollingEnabled = true
            setContent { PaymentSheetRoot() }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        CheckoutSessionRegistry.bindCloseTarget(viewModel.requestId, this)
        loadState()
    }

    @androidx.compose.runtime.Composable
    private fun PaymentSheetRoot() {
        val vm = viewModel
        var coverHeight by remember { mutableStateOf(0.dp) }
        // Resolved once here and passed to every branch and down to the form.
        val isDark = UIHelpers.isDarkMode(vm.config, isSystemInDarkTheme())
        val contentSizeScale = maxOf(LocalConfiguration.current.fontScale, 1f)
        val increasedContrast = rememberIncreasedContrast()
        val theme = vm.theme(isDark, contentSizeScale, increasedContrast)
        when (val current = uiState) {
            is UiState.Failed -> {
                SheetSurface(theme) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(current.message, color = theme.error) }
                }
            }

            is UiState.Recovering -> {
                val locale = vm.config.options.locale
                SheetSurface(theme) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        XCoinFlipLoader(color = CheckoutTheme.BrandPrimary)
                        Text(
                            Strings.text("sheet.processingPayment", locale),
                            color = theme.secondaryText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            else -> {
                val loaded = current as? UiState.Loaded
                val surfaceReady = vm.surfaceReady
                val showCoin = loaded == null || !surfaceReady
                val heightLocked = loaded != null && showCoin && coverHeight > 0.dp
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (heightLocked) {
                                Modifier.height(coverHeight).clipToBounds()
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (loaded != null && (surfaceReady || heightLocked)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .then(
                                    if (heightLocked) {
                                        Modifier.wrapContentHeight(
                                            align = Alignment.Top,
                                            unbounded = true,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .hiddenFromUser(showCoin),
                        ) {
                            PaymentSheetContent(
                                config = vm.config,
                                theme = theme,
                                state = loaded.state,
                                isProcessing = isProcessing,
                                awaitingCancelCheck = awaitingCancelCheck,
                                onPayCard = { input, details -> payWithCard(input, details) },
                                onSelectSaved = { card, details -> paySavedCard(card, details) },
                                onPayCrypto = { details -> payWithCrypto(details) },
                                onDeleteSaved = { deleteSavedCard(it) },
                                onGooglePay = { startGooglePay() },
                                onCancel = { requestClose() },
                                surfaceEpoch = 1,
                                onSurfaceDrawn = { vm.markSurfaceReady() },
                            )
                        }
                    }
                    if (showCoin) {
                        LoadingCoin(theme, vm.config.options.locale) { height ->
                            if (coverHeight == 0.dp && height > 1.dp) coverHeight = height
                        }
                    }
                }
            }
        }
    }

    private fun loadState() {
        viewModel.pendingToRecover?.let { pending ->
            recoverPayment(pending)
            return
        }
        lifecycleScope.launch {
            try {
                val state = session.bind(viewModel.intent, requireActivity())
                authorizer = session.makeWalletAuthorizer(threeDSHostController, requireActivity())
                authorizer?.bindResolutionLauncher(resolutionLauncher)
                uiState = UiState.Loaded(state)
                val pending = pendingWalletResult
                pendingWalletResult = null
                if (pending != null) {
                    authorizer?.handleResolutionResult(pending)
                    if (pending.resultCode == android.app.Activity.RESULT_OK &&
                        authorizer?.hasPendingWalletAuthorization == true
                    ) {
                        startGooglePay()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PaymentError) {
                finish(EngineResult.failed(e))
            } catch (e: Exception) {
                finish(EngineResult.failed("LOAD_ERROR", e.message ?: PaymentError.GENERIC_LOAD))
            }
        }
    }

    /** Shows the result instead of the form, so the shopper cannot pay the same order twice. */
    private fun recoverPayment(pending: PendingPayment) {
        uiState = UiState.Recovering
        setProcessingState(true)
        lifecycleScope.launch {
            finish(session.recover(pending))
        }
    }

    private fun startGooglePay() {
        val wallet = authorizer ?: return
        if (!session.isInteractionEnabled) return
        setProcessingState(true)
        lifecycleScope.launch {
            val result = session.startWallet(wallet)
            if (result.status == EngineResult.Status.CANCELED && !session.isOrderConsumed) {
                setProcessingState(false)
                return@launch
            }
            finish(result)
        }
    }

    private fun payWithCard(input: CardInput, customerDetails: CustomerDetailsInput? = null) {
        val invalid = CardFieldValidators.validateCardNumber(input.number) != null ||
            CardFieldValidators.validateExpiry(input.expiryMonth, input.expiryYear) != null ||
            CardFieldValidators.validateCVV(input.cvv) != null ||
            CardFieldValidators.validateHolderName(input.holderName) != null
        if (invalid) return
        session.onCardHolderVerification =
            CheckoutSessionRegistry.get(viewModel.requestId)?.onCardHolderVerification
                ?: viewModel.config.card.cardHolderVerification?.onCardHolderVerification
        runSubmission { session.submitNewCard(input, threeDSHostController, customerDetails) }
    }

    private fun paySavedCard(card: SavedCard, customerDetails: CustomerDetailsInput? = null) =
        runSubmission { session.submitSavedCard(card.id, threeDSHostController, customerDetails) }

    private fun payWithCrypto(customerDetails: CustomerDetailsInput? = null) =
        runSubmission { session.submitCrypto(threeDSHostController, customerDetails) }

    private suspend fun deleteSavedCard(card: SavedCard) {
        val updated = session.deleteSavedCard(card.id)
        uiState = UiState.Loaded(updated)
    }

    private fun runSubmission(block: suspend () -> EngineResult) {
        setProcessingState(true)
        lifecycleScope.launch {
            try {
                val result = block()
                finish(result)
            } catch (e: CancellationException) {
                setProcessingState(false)
                throw e
            } catch (e: PaymentError) {
                finish(EngineResult.failed(e))
            } catch (e: Exception) {
                finish(EngineResult.failed("PAYMENT_ERROR", e.message ?: PaymentError.GENERIC_PAYMENT))
            }
        }
    }

    private fun setProcessingState(processing: Boolean) {
        val starting = processing && !isProcessing
        isProcessing = processing
        if (!processing || starting) awaitingCancelCheck = false
        isCancelable = !processing
        sheetBehavior?.isDraggable = !processing
        viewModel.onEvent(PaymentSheetEvent.Processing(processing))
    }

    override fun requestClose(): Boolean {
        if (isProcessing) return false
        finish(EngineResult(EngineResult.Status.CANCELED, null, null, null))
        return true
    }

    private fun finish(result: EngineResult) {
        if (didFinish) return
        didFinish = true
        viewModel.finish(result)
        dismissAllowingStateLoss()
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        super.onDismiss(dialog)
        if (!didFinish) {
            didFinish = true
            viewModel.finish(EngineResult(EngineResult.Status.CANCELED, null, null, null))
        }
    }

    companion object {
        const val TAG = "PaymentSheet"
    }
}

private fun View.clearBottomSystemPadding() {
    fitsSystemWindows = false
    setPadding(paddingLeft, paddingTop, paddingRight, 0)
}

@androidx.compose.runtime.Composable
private fun LoadingCoin(theme: CheckoutTheme, locale: String, onHeight: (Dp) -> Unit) {
    val density = LocalDensity.current
    SheetSurface(theme) {
        LoadingCover(
            locale = locale,
            modifier = Modifier.onSizeChanged { size ->
                onHeight(with(density) { size.height.toDp() })
            },
        )
    }
}

private val SheetCorner = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

@androidx.compose.runtime.Composable
private fun SheetSurface(theme: CheckoutTheme, content: @androidx.compose.runtime.Composable () -> Unit) {
    val density = LocalDensity.current
    var widthPx by remember { mutableIntStateOf(0) }
    val shadow = remember(widthPx, density.density) {
        sheetLiftShadow(widthPx, density.density)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .graphicsLayer { clip = false }
            .drawBehind {
                val bitmap = shadow ?: return@drawBehind
                val lift = 24.dp.toPx()
                val blur = 35.dp.toPx()
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawBitmap(bitmap, 0f, -lift - blur, null)
                }
            }
            .clip(SheetCorner)
            .background(theme.background),
    ) {
        content()
    }
}

/**
 * CSS `0 -24 35` at `#16141A` 22%, drawn above the sheet into the scrim.
 * Only the strip above the sheet is visible, so the bitmap is a fixed height keyed on width.
 * Sheet height changes (animation, keyboard) do not allocate a new bitmap.
 */
internal fun sheetMaxHeightPx(screenHeightPx: Int): Int =
    (screenHeightPx * 0.95f).toInt().coerceAtLeast(1)

/** The last bitmap is reused for the same width and density, so reopening the sheet does not redraw the blur. */
private var cachedLiftShadow: Triple<Int, Float, android.graphics.Bitmap>? = null

@Synchronized
internal fun sheetLiftShadow(width: Int, density: Float): android.graphics.Bitmap? {
    if (width <= 0) return null
    cachedLiftShadow?.let { (w, d, bitmap) -> if (w == width && d == density && !bitmap.isRecycled) return bitmap }
    val blur = 35f * density
    val lift = 24f * density
    val radius = 32f * density
    val bitmapHeight = (lift + blur * 2f + radius).toInt() + 4
    val bitmap = android.graphics.Bitmap.createBitmap(width, bitmapHeight, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(56, 0x16, 0x14, 0x1A)
        maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(
        android.graphics.RectF(0f, blur, width.toFloat(), blur + bitmapHeight + radius),
        radius,
        radius,
        paint,
    )
    cachedLiftShadow = Triple(width, density, bitmap)
    return bitmap
}
