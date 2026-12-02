package com.xmoney.payments.customerdetails

/**
 * Validation accepts 6–15 digits after spaces, dashes, parentheses, and dots,
 * including a leading 0. The payload drops one leading 0 only when 6–15
 * digits remain. A leading `+` is not formatting, so a pasted international
 * number stays invalid. Matches `phone-validation.utils.js`. Countries in
 * `KEEPS_TRUNK_ZERO` keep the leading 0, which is part of their number.
 */
internal object PhoneNumber {
    private const val MIN_DIGITS = 6
    private const val MAX_DIGITS = 15
    private val formatting = Regex("[\\s\\-().]")
    private val nonDigits = Regex("\\D")
    private val digitsOnly = Regex("^\\d+$")

    /** Italian numbering keeps the 0, also for San Marino and Vatican City. */
    private val KEEPS_TRUNK_ZERO = setOf("IT", "SM", "VA")

    fun normalizeDigits(nationalInput: String?): String =
        nationalInput.orEmpty().replace(formatting, "").replace(nonDigits, "")

    fun formatForPayload(digits: String?, countryCode: String? = null): String {
        if (digits.isNullOrEmpty()) return ""
        if (countryCode?.trim()?.uppercase() in KEEPS_TRUNK_ZERO) return digits
        if (digits.startsWith("0")) {
            val stripped = digits.drop(1)
            if (stripped.length in MIN_DIGITS..MAX_DIGITS) return stripped
        }
        return digits
    }

    fun isValid(nationalInput: String?): Boolean {
        val trimmed = nationalInput.orEmpty().trim()
        if (trimmed.isEmpty()) return false
        val withoutFormatting = trimmed.replace(formatting, "")
        if (!withoutFormatting.matches(digitsOnly)) return false
        return withoutFormatting.length in MIN_DIGITS..MAX_DIGITS
    }
}
