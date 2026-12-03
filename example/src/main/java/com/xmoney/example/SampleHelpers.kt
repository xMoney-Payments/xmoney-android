package com.xmoney.example

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.xmoney.example.theme.ExampleColors
import com.xmoney.example.theme.ExampleThemeController
import com.xmoney.payments.config.Appearance
import com.xmoney.payments.config.AppearanceOverrides
import com.xmoney.payments.config.Corners
import com.xmoney.payments.config.Shape
import com.xmoney.payments.config.ColorSchemePreference
import com.xmoney.payments.config.CardConfig
import com.xmoney.payments.config.GooglePayConfig
import com.xmoney.payments.config.OptionsConfig
import com.xmoney.payments.config.PaymentConfig
import com.xmoney.payments.config.PaymentMethodsConfig
import com.xmoney.payments.config.SavedCardsConfig
import com.xmoney.payments.config.SrgbColor
import com.xmoney.payments.config.ThemeColor
import com.xmoney.payments.config.WalletAppearance
import com.xmoney.payments.config.WalletButtonColor
import com.xmoney.payments.model.PaymentError
import com.xmoney.payments.model.PaymentResult
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Default demo order: €19.99 (or [BuildConfig.CURRENCY]). */
internal const val SAMPLE_AMOUNT_MINOR = 1_999L

@Composable
internal fun exampleForcedStyle(): ColorSchemePreference {
    val dark = ExampleThemeController.isDark(isSystemInDarkTheme())
    return if (dark) ColorSchemePreference.DARK else ColorSchemePreference.LIGHT
}

@Composable
internal fun exampleWalletAppearance(): WalletAppearance {
    val dark = ExampleThemeController.isDark(isSystemInDarkTheme())
    return WalletAppearance(
        color = if (dark) WalletButtonColor.WHITE else WalletButtonColor.BLACK,
    )
}

/** Example-app appearance. The pay button uses the example purple; surfaces follow the app chrome. */
internal fun exampleAppearance(
    primary: Color = ExampleColors.Purple,
    primaryDark: Color = primary,
    buttonBackground: Color = primary,
    buttonText: Color = Color.White,
): Appearance {
    fun argb(color: Color) = SrgbColor.fromArgb(color.toArgb()).argb
    return Appearance(
        brandColor = ThemeColor(argb(buttonBackground), argb(primaryDark)),
        backgroundColor = ThemeColor(argb(ExampleColors.LightBg), argb(ExampleColors.DarkBg)),
        overrides = AppearanceOverrides(
            onBrandColor = ThemeColor(argb(buttonText), argb(buttonText)),
        ),
        shape = Shape(corners = Corners.Rounded),
    )
}

@Composable
internal fun defaultPaymentConfig(
    googlePayEnabled: Boolean = true,
    savedCardsEnabled: Boolean = true,
    appearance: Appearance = exampleAppearance(),
): PaymentConfig {
    val style = exampleForcedStyle()
    val wallet = exampleWalletAppearance()
    return remember(style, wallet.color, appearance, googlePayEnabled, savedCardsEnabled) {
        PaymentConfig(
            publicKey = BuildConfig.PUBLIC_KEY,
            paymentMethods = PaymentMethodsConfig(
                googlePay = GooglePayConfig(
                    enabled = googlePayEnabled,
                    appearance = wallet,
                ),
            ),
            card = CardConfig(
                savedCards = SavedCardsConfig(enabled = savedCardsEnabled),
            ),
            options = OptionsConfig(
                appearance = appearance.copy(colorScheme = style),
            ),
        )
    }
}

internal fun formatMoney(amountMinor: Long, currency: String): String {
    val amount = BigDecimal.valueOf(amountMinor).movePointLeft(2)
    val format = NumberFormat.getCurrencyInstance(Locale.getDefault())
    runCatching { format.currency = Currency.getInstance(currency.uppercase()) }
    val hasCents = amountMinor % 100L != 0L
    format.minimumFractionDigits = if (hasCents) 2 else 0
    format.maximumFractionDigits = 2
    return format.format(amount)
}

/** The SDK refused before sending anything (invalid details, method unavailable), so the order is intact. */
internal fun isLocalRefusal(result: PaymentResult?): Boolean =
    result is PaymentResult.Failed &&
        (result.error is PaymentError.InvalidCustomerDetails || result.error is PaymentError.MethodUnavailable)

/**
 * Complete/Processing always consume, and so does Failed unless it is a local refusal. Canceled consumes
 * only after pay started (e.g. 3DS). With an embedded controller, read `isOrderConsumed` instead.
 */
internal fun orderConsumed(result: PaymentResult, didProcess: Boolean): Boolean =
    when (result) {
        is PaymentResult.Complete, is PaymentResult.Processing -> true
        is PaymentResult.Failed -> !isLocalRefusal(result)
        PaymentResult.Canceled -> didProcess
    }

internal fun Color.toAppearanceHex(): String {
    val argb = toArgb()
    val a = (argb ushr 24) and 0xFF
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return if (a == 0xFF) {
        String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    } else {
        String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    }
}
