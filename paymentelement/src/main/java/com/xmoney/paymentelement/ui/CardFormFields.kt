@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xmoney.paymentelement.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.xmoney.paymentelement.R
import com.xmoney.paymentelement.theme.CheckoutTheme
import com.xmoney.payments.config.Strings

internal enum class CardField { HOLDER, NUMBER, EXPIRY, CVV }

internal val CardFieldHorizontalPadding = 12.dp

@Composable
internal fun FieldLabel(
    text: String,
    theme: CheckoutTheme,
) {
    SheetText(
        text,
        theme = theme,
        fontSize = 14f,
        fontWeight = FontWeight.SemiBold,
        color = theme.primaryText,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
internal fun FieldErrorText(
    message: String?,
    theme: CheckoutTheme,
) {
    if (message.isNullOrBlank()) return
    SheetText(
        message,
        theme = theme,
        color = theme.errorText,
        fontSize = 12f,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
internal fun LabeledFieldBox(
    theme: CheckoutTheme,
    borderColor: Color,
    borderWidth: Dp,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(theme.formFieldRadius))
            .background(theme.componentBackground)
            .border(borderWidth, borderColor, RoundedCornerShape(theme.formFieldRadius)),
        content = { content() },
    )
}

@Composable
internal fun LabeledCardFields(
    theme: CheckoutTheme,
    locale: String,
    showHolderName: Boolean,
    holderFirst: Boolean,
    holderIsLast: Boolean,
    number: String,
    expiry: String,
    cvv: String,
    holder: String,
    brand: String?,
    fieldHeight: Dp,
    numberBorderColor: Color,
    numberBorderWidth: Dp,
    numberError: String?,
    expiryBorderColor: Color,
    expiryBorderWidth: Dp,
    expiryError: String?,
    cvvBorderColor: Color,
    cvvBorderWidth: Dp,
    cvvError: String?,
    holderBorderColor: Color,
    holderBorderWidth: Dp,
    holderError: String?,
    onNumberChange: (String) -> Unit,
    onExpiryChange: (String) -> Unit,
    onCvvChange: (String) -> Unit,
    onHolderChange: (String) -> Unit,
    onFocus: (CardField) -> Unit,
    onBlur: (CardField) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHolderName && holderFirst) {
            Column {
                FieldLabel(Strings.text("elements.cardholderName", locale), theme)
                LabeledFieldBox(theme, holderBorderColor, holderBorderWidth) {
                    ContainedFieldRow(
                        theme = theme,
                        value = holder,
                        placeholder = Strings.text("placeholder.cardholderName", locale),
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                        fieldHeight = fieldHeight,
                        horizontalPadding = 16.dp,
                        onFocus = { onFocus(CardField.HOLDER) },
                        onBlur = { onBlur(CardField.HOLDER) },
                        onValueChange = onHolderChange,
                    )
                }
                FieldErrorText(holderError, theme)
            }
        }

        Column {
            FieldLabel(Strings.text("elements.cardNumber", locale), theme)
            LabeledFieldBox(theme, numberBorderColor, numberBorderWidth) {
                ContainedFieldRow(
                    theme = theme,
                    value = number,
                    placeholder = Strings.text("placeholder.cardNumber.spaced", locale),
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                    fieldHeight = fieldHeight,
                    horizontalPadding = 16.dp,
                    visualTransformation = CardNumberVisualTransformation,
                    trailing = {
                        CardBrandIcon(
                            brand = brand,
                            theme = theme,
                            size = CardBrandIconSize.FieldTrailing,
                            tint = if (brand == null) theme.mutedIcon else null,
                        )
                    },
                    onFocus = { onFocus(CardField.NUMBER) },
                    onBlur = { onBlur(CardField.NUMBER) },
                    onValueChange = onNumberChange,
                )
            }
            FieldErrorText(numberError, theme)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                FieldLabel(Strings.text("elements.expDate", locale), theme)
                LabeledFieldBox(theme, expiryBorderColor, expiryBorderWidth) {
                    ContainedFieldRow(
                        theme = theme,
                        value = expiry,
                        placeholder = Strings.text("placeholder.expDate", locale),
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                        fieldHeight = fieldHeight,
                        horizontalPadding = 16.dp,
                        visualTransformation = ExpiryVisualTransformation,
                        onFocus = { onFocus(CardField.EXPIRY) },
                        onBlur = { onBlur(CardField.EXPIRY) },
                        onValueChange = onExpiryChange,
                    )
                }
                FieldErrorText(expiryError, theme)
            }
            Column(modifier = Modifier.weight(1f)) {
                FieldLabel(Strings.text("elements.cvv", locale), theme)
                LabeledFieldBox(theme, cvvBorderColor, cvvBorderWidth) {
                    ContainedFieldRow(
                        theme = theme,
                        value = cvv,
                        placeholder = Strings.text("placeholder.cvv.spaced", locale),
                        keyboardType = KeyboardType.Number,
                        imeAction = if (holderIsLast) ImeAction.Next else ImeAction.Done,
                        fieldHeight = fieldHeight,
                        horizontalPadding = 16.dp,
                        trailing = {
                            Image(
                                painter = painterResource(R.drawable.xmoney_ic_cvv),
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                colorFilter = ColorFilter.tint(theme.mutedIcon),
                            )
                        },
                        onFocus = { onFocus(CardField.CVV) },
                        onBlur = { onBlur(CardField.CVV) },
                        onValueChange = onCvvChange,
                    )
                }
                FieldErrorText(cvvError, theme)
            }
        }

        if (showHolderName && !holderFirst) {
            Column {
                FieldLabel(Strings.text("elements.cardholderName", locale), theme)
                LabeledFieldBox(theme, holderBorderColor, holderBorderWidth) {
                    ContainedFieldRow(
                        theme = theme,
                        value = holder,
                        placeholder = Strings.text("placeholder.cardholderName", locale),
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Done,
                        fieldHeight = fieldHeight,
                        horizontalPadding = 16.dp,
                        onFocus = { onFocus(CardField.HOLDER) },
                        onBlur = { onBlur(CardField.HOLDER) },
                        onValueChange = onHolderChange,
                    )
                }
                FieldErrorText(holderError, theme)
            }
        }
    }
}

@Composable
internal fun ErrorBadgeMessage(
    message: String,
    theme: CheckoutTheme,
    topPadding: Dp = 8.dp,
    horizontalPadding: Dp = 2.dp,
    badgeColor: Color = theme.errorBadge,
    bangWeight: FontWeight = FontWeight.Medium,
    messageSize: Float = 12f,
) {
    Row(
        modifier = Modifier.padding(start = horizontalPadding, end = horizontalPadding, top = topPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(CircleShape)
                .background(badgeColor),
            contentAlignment = Alignment.Center,
        ) {
            SheetText(
                "!",
                theme = theme,
                color = Color.White,
                fontSize = 10f,
                fontWeight = bangWeight,
                lineHeight = null,
            )
        }
        SheetText(
            message,
            theme = theme,
            color = theme.errorText,
            fontSize = messageSize,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun SaveCardCheckbox(
    theme: CheckoutTheme,
    checked: Boolean,
    label: String,
    horizontalPadding: Dp = 0.dp,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(theme.checkboxRadius))
                .then(
                    if (checked) {
                        Modifier.background(theme.primary)
                    } else {
                        Modifier.border(1.5.dp, theme.radioIdle, RoundedCornerShape(theme.checkboxRadius))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Image(
                    painter = painterResource(R.drawable.xmoney_ic_check),
                    contentDescription = null,
                    modifier = Modifier
                        .width(12.dp)
                        .height(9.dp),
                    colorFilter = ColorFilter.tint(theme.primaryButtonText),
                )
            }
        }
        SheetText(
            label,
            theme = theme,
            fontSize = 14f,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SavedCardNotice(
    theme: CheckoutTheme,
    title: String,
    body: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .padding(horizontal = 2.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.xmoney_ic_info),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            colorFilter = ColorFilter.tint(theme.primaryText),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetText(
                title,
                theme = theme,
                fontSize = 14f,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.14).sp,
                lineHeight = 16f,
            )
            SheetText(
                body,
                theme = theme,
                color = theme.secondaryText,
                fontSize = 14f,
                lineHeight = 19.6f,
            )
        }
    }
}

@Composable
internal fun ContainedFieldRow(
    theme: CheckoutTheme,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType,
    fieldHeight: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    autofillType: AutofillType? = null,
    horizontalPadding: Dp = CardFieldHorizontalPadding,
    valueColor: Color = theme.primaryText,
    placeholderColor: Color = theme.metaText,
    valueWeight: FontWeight = FontWeight.Normal,
    placeholderWeight: FontWeight = FontWeight.Normal,
    trailing: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    imeAction: ImeAction = ImeAction.Default,
    onFocus: () -> Unit = {},
    onBlur: () -> Unit = {},
    onValueChange: (String) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current
    val autofill = LocalAutofill.current
    val autofillTree = LocalAutofillTree.current
    val onFill = rememberUpdatedState(onValueChange)
    val autofillNode = remember(autofillType) {
        autofillType?.let { type ->
            AutofillNode(autofillTypes = listOf(type), onFill = { onFill.value(it) })
        }
    }
    if (autofillNode != null) {
        // Registered once per node and removed again, so recompositions and disposed fields leave no stale nodes.
        DisposableEffect(autofillNode) {
            autofillTree += autofillNode
            onDispose { autofillTree.children.remove(autofillNode.id) }
        }
    }
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(isFocused) {
        if (isFocused) {
            hadFocus = true
            autofillNode?.let { autofill?.requestAutofillForNode(it) }
            onFocus()
        } else if (hadFocus) {
            autofillNode?.let { autofill?.cancelAutofillForNode(it) }
            onBlur()
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(fieldHeight)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = valueColor,
                fontSize = theme.scaledSp(18f),
                fontWeight = valueWeight,
                fontFamily = theme.fontFamily,
                letterSpacing = (-0.01).em,
            ),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                capitalization = capitalization,
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(
                onNext = { focusManager.moveFocus(FocusDirection.Next) },
                onDone = { focusManager.clearFocus() },
            ),
            interactionSource = interactionSource,
            cursorBrush = SolidColor(theme.primary),
            modifier = Modifier
                .weight(1f)
                .then(
                    if (autofillNode != null) {
                        Modifier.onGloballyPositioned { autofillNode.boundingBox = it.boundsInWindow() }
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    } else {
                        Modifier
                    },
                ),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        SheetText(
                            placeholder,
                            theme = theme,
                            color = placeholderColor,
                            fontSize = 18f,
                            fontWeight = placeholderWeight,
                            letterSpacing = (-0.01).em,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    inner()
                }
            },
        )
        trailing?.let {
            Spacer(Modifier.width(10.dp))
            it()
        }
    }
}
