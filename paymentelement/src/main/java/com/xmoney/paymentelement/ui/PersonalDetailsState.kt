package com.xmoney.paymentelement.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xmoney.payments.config.CardValidationDisplay
import com.xmoney.payments.config.Strings
import com.xmoney.payments.config.ValidationMode
import com.xmoney.payments.customerdetails.AddressFormats
import com.xmoney.payments.customerdetails.CustomerDetailsInput
import com.xmoney.payments.customerdetails.CustomerDetailsResolver
import com.xmoney.payments.customerdetails.CustomerDetailsValidator
import com.xmoney.payments.customerdetails.CustomerDetailsVisibility
import com.xmoney.payments.customerdetails.PersonalField

internal class PersonalDetailsFormState(
    visibility: CustomerDetailsVisibility,
    private val validationMode: ValidationMode,
) {
    var visibility by mutableStateOf(visibility)
        private set
    var input by mutableStateOf(CustomerDetailsInput())
        private set
    var completed by mutableStateOf(false)
        private set
    var showAllErrors by mutableStateOf(false)
        private set

    val touched = mutableStateMapOf<PersonalField, Boolean>()
    val focused = mutableStateMapOf<PersonalField, Boolean>()
    private val displayedErrors = mutableStateMapOf<PersonalField, String?>()
    private val forceShown = mutableStateMapOf<PersonalField, Boolean>()
    /** A field edit. Untouched defaults can still be replaced by a new order. */
    var shopperEdited = false
        private set
    /** Stays set after the first successful Continue. `revalidate` does not clear it. */
    private var hasConfirmed = false

    fun errorMessage(field: PersonalField, locale: String): String? {
        if (!shouldShow(field)) return null
        val key = displayedErrors[field] ?: return null
        return Strings.text(key, locale)
    }

    fun shouldShow(field: PersonalField): Boolean {
        if (displayedErrors[field] == null) return false
        if (forceShown[field] == true) return true
        return CardValidationDisplay.shouldShowError(
            validationMode,
            touched[field] == true,
            showAllErrors,
        )
    }

    fun onTextChange(field: PersonalField, value: String) {
        shopperEdited = true
        input = when (field) {
            PersonalField.FULL_NAME -> input.copy(fullName = value.take(MAX_FULL_NAME))
            PersonalField.EMAIL -> input.copy(email = value.take(MAX_EMAIL))
            PersonalField.PHONE -> withPhoneText(input, value)
            PersonalField.ADDRESS -> input.copy(address = value.take(MAX_FREE_TEXT))
            PersonalField.CITY -> input.copy(city = value.take(MAX_FREE_TEXT))
            PersonalField.POSTAL -> input.copy(postalCode = value.take(12))
            else -> input
        }
        refresh(Trigger.CHANGE)
    }

    /**
     * Typed or pasted text that starts with `+` is split with the same parser as the defaults: the
     * prefix picker follows the dial code and the field keeps only the national digits. Text that
     * is not a recognisable international number stays as typed.
     */
    private fun withPhoneText(current: CustomerDetailsInput, value: String): CustomerDetailsInput {
        if (!value.trimStart().startsWith("+")) return current.copy(phoneNational = value.take(MAX_PHONE))
        val parsed = CustomerDetailsResolver.parsePhone(value, current.phoneCountry)
            ?: return current.copy(phoneNational = value.take(MAX_PHONE))
        return current.copy(phoneCountry = parsed.country, phoneNational = parsed.national.take(MAX_PHONE))
    }

    fun onBlur(field: PersonalField) {
        touched[field] = true
        refresh(Trigger.BLUR, field)
    }

    fun onPhoneCountrySelected(code: String) {
        shopperEdited = true
        input = input.copy(phoneCountry = code)
        touched[PersonalField.PHONE_COUNTRY] = true
        refresh(Trigger.BLUR, PersonalField.PHONE_COUNTRY)
    }

    fun onRegionSelected(name: String) {
        shopperEdited = true
        input = input.copy(region = name)
        touched[PersonalField.REGION] = true
        forceShown[PersonalField.REGION] = false
        refresh(Trigger.BLUR, PersonalField.REGION)
    }

    fun onCountrySelected(code: String) {
        val hadRegion = input.region.isNotBlank()
        val hadPostal = input.postalCode.isNotBlank()
        val regionTouched = touched[PersonalField.REGION] == true
        val postalTouched = touched[PersonalField.POSTAL] == true
        shopperEdited = true
        val format = AddressFormats.forCountry(code)
        input = input.copy(
            country = code,
            region = "",
            postalCode = if (format.showPostal) input.postalCode else "",
        )
        touched[PersonalField.COUNTRY] = true
        displayedErrors[PersonalField.REGION] = null
        displayedErrors[PersonalField.POSTAL] = null
        forceShown[PersonalField.REGION] = false
        forceShown[PersonalField.POSTAL] = false
        if (!format.showPostal) touched[PersonalField.POSTAL] = false
        refresh(Trigger.BLUR, PersonalField.COUNTRY)
        if (hadRegion || regionTouched) {
            touched[PersonalField.REGION] = true
            forceShown[PersonalField.REGION] = true
            displayedErrors[PersonalField.REGION] =
                CustomerDetailsValidator.validate(PersonalField.REGION, input, visibility)
        }
        if ((hadPostal || postalTouched) && format.showPostal) {
            touched[PersonalField.POSTAL] = true
            forceShown[PersonalField.POSTAL] = true
            displayedErrors[PersonalField.POSTAL] =
                CustomerDetailsValidator.validate(PersonalField.POSTAL, input, visibility)
        }
    }

    fun restore(saved: CustomerDetailsInput, wasCompleted: Boolean, wasEdited: Boolean = false) {
        input = saved
        if (wasEdited) shopperEdited = true
        if (wasCompleted) hasConfirmed = true
        completed = wasCompleted && CustomerDetailsValidator.isValid(saved, visibility)
    }

    /**
     * A new order's prefills replace the form only when the shopper has not edited or continued.
     * The field list is revalidated either way.
     */
    fun adoptDefaults(defaults: CustomerDetailsInput, newVisibility: CustomerDetailsVisibility) {
        if (!shopperEdited && !hasConfirmed) {
            input = defaults
        }
        revalidate(newVisibility)
    }

    /** Keeps typed values when the field list changes. Drops Continue if the new list rejects them. */
    fun revalidate(newVisibility: CustomerDetailsVisibility) {
        visibility = newVisibility
        if (completed && !CustomerDetailsValidator.isValid(input, newVisibility)) {
            completed = false
        }
        refresh(Trigger.CHANGE)
    }

    fun completedInput(): CustomerDetailsInput? = if (completed) input else null

    fun confirm(): Boolean {
        showAllErrors = true
        val fields = CustomerDetailsValidator.activeFields(visibility, input.country)
        fields.forEach { touched[it] = true }
        refresh(Trigger.SUBMIT)
        val valid = CustomerDetailsValidator.isValid(input, visibility)
        if (valid) {
            completed = true
            hasConfirmed = true
        }
        return valid
    }

    /** After Continue, a valid draft is committed again. Back does not complete a first visit. */
    fun onLeave() {
        if (!hasConfirmed) return
        completed = CustomerDetailsValidator.isValid(input, visibility)
    }

    private fun refresh(trigger: Trigger, field: PersonalField? = null) {
        val current = CustomerDetailsValidator.errors(input, visibility)
        val fields = CustomerDetailsValidator.activeFields(visibility, input.country)
        when (trigger) {
            Trigger.SUBMIT -> fields.forEach { displayedErrors[it] = current[it] }
            Trigger.BLUR -> if (field != null) displayedErrors[field] = current[field]
            Trigger.CHANGE -> fields.forEach {
                if (CardValidationDisplay.shouldRefreshDisplayedErrorOnChange(
                        validationMode,
                        touched[it] == true,
                        showAllErrors,
                    )
                ) {
                    displayedErrors[it] = current[it]
                    if (current[it] == null) forceShown[it] = false
                }
            }
        }
    }

    private enum class Trigger { CHANGE, BLUR, SUBMIT }
}

/**
 * Keeps the personal details page across rotation and process death. It holds only the contact
 * and address fields the shopper typed, never card data. Validation messages are rebuilt on restore.
 */
internal fun personalDetailsFormStateSaver(
    visibility: CustomerDetailsVisibility,
    validationMode: ValidationMode,
): Saver<PersonalDetailsFormState, List<Any>> = Saver(
    save = { state ->
        val input = state.input
        listOf(
            input.fullName,
            input.email,
            input.phoneCountry,
            input.phoneNational,
            input.country,
            input.region,
            input.address,
            input.city,
            input.postalCode,
            state.completed,
            state.shopperEdited,
        )
    },
    restore = { saved ->
        if (saved.size != 11) return@Saver null
        PersonalDetailsFormState(visibility, validationMode).apply {
            restore(
                saved = CustomerDetailsInput(
                    fullName = saved[0] as String,
                    email = saved[1] as String,
                    phoneCountry = saved[2] as String,
                    phoneNational = saved[3] as String,
                    country = saved[4] as String,
                    region = saved[5] as String,
                    address = saved[6] as String,
                    city = saved[7] as String,
                    postalCode = saved[8] as String,
                ),
                wasCompleted = saved[9] as Boolean,
                wasEdited = saved[10] as Boolean,
            )
        }
    },
)

// Same limits as iOS `PersonalDetailsInputLimits`.
private const val MAX_FULL_NAME = 100
private const val MAX_EMAIL = 254
private const val MAX_PHONE = 32
private const val MAX_FREE_TEXT = 255
