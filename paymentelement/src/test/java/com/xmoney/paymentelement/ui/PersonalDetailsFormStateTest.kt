package com.xmoney.paymentelement.ui

import com.xmoney.payments.config.ValidationMode
import com.xmoney.payments.customerdetails.CustomerDetailsInput
import com.xmoney.payments.customerdetails.CustomerDetailsVisibility
import com.xmoney.payments.customerdetails.PersonalField
import androidx.compose.runtime.saveable.SaverScope
import com.xmoney.payments.model.CardInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalDetailsFormStateTest {
    @Test
    fun typedTextIsCappedLikeIos() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("firstName", "email", "phone", "address", "city"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.FULL_NAME, "a".repeat(300))
        state.onTextChange(PersonalField.EMAIL, "a".repeat(300))
        state.onTextChange(PersonalField.PHONE, "1".repeat(300))
        state.onTextChange(PersonalField.ADDRESS, "a".repeat(300))
        state.onTextChange(PersonalField.CITY, "a".repeat(300))
        assertEquals(100, state.input.fullName.length)
        assertEquals(254, state.input.email.length)
        assertEquals(32, state.input.phoneNational.length)
        assertEquals(255, state.input.address.length)
        assertEquals(255, state.input.city.length)
    }

    @Test
    fun dismissMarksTheFieldTouchedAndShowsTheRequiredError() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        assertNull(state.errorMessage(PersonalField.EMAIL, "en"))
        state.onBlur(PersonalField.EMAIL)
        assertEquals("Email is required.", state.errorMessage(PersonalField.EMAIL, "en"))
    }

    @Test
    fun confirmWithAnEmptyFieldStaysIncompleteAndShowsTheError() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_SUBMIT)
        assertFalse(state.confirm())
        assertFalse(state.completed)
        assertEquals("Email is required.", state.errorMessage(PersonalField.EMAIL, "en"))
    }

    @Test
    fun backClearsAPreviouslyCompletedEditWhenTheValuesAreInvalid() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.EMAIL, "a@b.co")
        assertTrue(state.confirm())
        assertTrue(state.completed)
        state.onTextChange(PersonalField.EMAIL, "not-an-email")
        assertTrue(state.completed)
        state.onLeave()
        assertFalse(state.completed)
    }

    @Test
    fun backKeepsAPreviouslyCompletedEditWhenTheValuesAreValidAgain() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.EMAIL, "a@b.co")
        assertTrue(state.confirm())
        state.onTextChange(PersonalField.EMAIL, "not-an-email")
        state.onTextChange(PersonalField.EMAIL, "ada@example.com")
        state.onLeave()
        assertTrue(state.completed)
        assertEquals("ada@example.com", state.completedInput()?.email)
    }

    @Test
    fun restoreKeepsACompletedDraft() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.restore(
            com.xmoney.payments.customerdetails.CustomerDetailsInput(email = "ada@example.com"),
            wasCompleted = true,
        )
        assertTrue(state.completed)
        assertEquals("ada@example.com", state.completedInput()?.email)
    }

    @Test
    fun hostConfirmPaysAValidOpenPageAndStaysWhenInvalid() {
        assertFalse(hostConfirmPays(detailsPageOpen = true, detailsValid = false))
        assertTrue(hostConfirmPays(detailsPageOpen = true, detailsValid = true))
        assertTrue(hostConfirmPays(detailsPageOpen = false, detailsValid = false))
    }

    @Test
    fun adoptDefaultsReplacesUntouchedInput() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.adoptDefaults(CustomerDetailsInput(email = "first@x.co"), visibility)
        assertEquals("first@x.co", state.input.email)
        state.adoptDefaults(CustomerDetailsInput(email = "second@x.co"), visibility)
        assertEquals("second@x.co", state.input.email)
        assertFalse(state.completed)
    }

    @Test
    fun adoptDefaultsKeepsAnEditedDraft() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.adoptDefaults(CustomerDetailsInput(email = "first@x.co"), visibility)
        state.onTextChange(PersonalField.EMAIL, "edited@x.co")
        state.adoptDefaults(CustomerDetailsInput(email = "second@x.co"), visibility)
        assertEquals("edited@x.co", state.input.email)
    }

    @Test
    fun adoptDefaultsKeepsAConfirmedDraft() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.EMAIL, "a@b.co")
        assertTrue(state.confirm())
        state.adoptDefaults(CustomerDetailsInput(email = "second@x.co"), visibility)
        assertEquals("a@b.co", state.input.email)
        assertTrue(state.completed)
    }

    @Test
    fun onLeaveAfterRevalidatePromotesAValidDraftOnlyAfterContinue() {
        val emailOnly = CustomerDetailsVisibility.resolve(listOf("email"))
        val withPhone = CustomerDetailsVisibility.resolve(listOf("email", "phone"))

        val neverContinued = PersonalDetailsFormState(emailOnly, ValidationMode.ON_TOUCHED)
        neverContinued.onTextChange(PersonalField.EMAIL, "a@b.co")
        neverContinued.onPhoneCountrySelected("US")
        neverContinued.onTextChange(PersonalField.PHONE, "4155551234")
        neverContinued.revalidate(withPhone)
        neverContinued.onLeave()
        assertFalse(neverContinued.completed)

        val state = PersonalDetailsFormState(emailOnly, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.EMAIL, "a@b.co")
        assertTrue(state.confirm())
        state.revalidate(withPhone)
        assertFalse(state.completed)
        state.onLeave()
        assertFalse(state.completed)
        state.onPhoneCountrySelected("US")
        state.onTextChange(PersonalField.PHONE, "4155551234")
        state.onLeave()
        assertTrue(state.completed)
        assertEquals("a@b.co", state.input.email)
        assertEquals("4155551234", state.input.phoneNational)
    }

    @Test
    fun internationalPhoneTextSetsThePrefixAndKeepsOnlyNationalDigits() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("phone"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onPhoneCountrySelected("US")
        state.onTextChange(PersonalField.PHONE, "+40 722 111 222")
        assertEquals("RO", state.input.phoneCountry)
        assertEquals("722111222", state.input.phoneNational)
    }

    @Test
    fun pastedPlusNumberWithTheSelectedCountryDialCodeKeepsThatCountry() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("phone"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onPhoneCountrySelected("UM")
        state.onTextChange(PersonalField.PHONE, "+1 201 555 0123")
        assertEquals("UM", state.input.phoneCountry)
        assertEquals("2015550123", state.input.phoneNational)
    }

    @Test
    fun nationalPhoneTextAndUnparsablePlusTextStayAsTyped() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("phone"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onPhoneCountrySelected("RO")
        state.onTextChange(PersonalField.PHONE, "0722 111 222")
        assertEquals("RO", state.input.phoneCountry)
        assertEquals("0722 111 222", state.input.phoneNational)
        state.onTextChange(PersonalField.PHONE, "+")
        assertEquals("RO", state.input.phoneCountry)
        assertEquals("+", state.input.phoneNational)
    }

    @Test
    fun saverRoundTripKeepsTheDraftAndTheCompletedFlag() {
        val visibility = CustomerDetailsVisibility.resolve(listOf("email", "fullName"))
        val state = PersonalDetailsFormState(visibility, ValidationMode.ON_TOUCHED)
        state.onTextChange(PersonalField.FULL_NAME, "Ada Lovelace")
        state.onTextChange(PersonalField.EMAIL, "ada@example.com")
        assertTrue(state.confirm())

        val saver = personalDetailsFormStateSaver(visibility, ValidationMode.ON_TOUCHED)
        val saved = with(saver) { SaverScope { true }.save(state) }!!
        assertEquals(11, saved.size)
        assertTrue("no card data is saved", saved.none { it is CardInput })

        val restored = saver.restore(saved)!!
        assertEquals("Ada Lovelace", restored.input.fullName)
        assertEquals("ada@example.com", restored.input.email)
        assertTrue(restored.completed)
        assertTrue(restored.shopperEdited)
        // A restored, edited draft is not replaced by the order's defaults.
        restored.adoptDefaults(CustomerDetailsInput(email = "other@x.co"), visibility)
        assertEquals("ada@example.com", restored.input.email)
    }

    @Test
    fun saverRestoreDropsCompletionWhenTheFieldListNowRejectsTheDraft() {
        val saver = personalDetailsFormStateSaver(
            CustomerDetailsVisibility.resolve(listOf("email", "phone")),
            ValidationMode.ON_TOUCHED,
        )
        val saved = listOf("", "ada@example.com", "", "", "", "", "", "", "", true, true)
        val restored = saver.restore(saved)!!
        assertFalse(restored.completed)
        assertEquals("ada@example.com", restored.input.email)
    }
}
