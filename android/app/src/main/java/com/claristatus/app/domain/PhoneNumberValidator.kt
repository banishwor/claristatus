package com.claristatus.app.domain

/**
 * Outcome of checking the WhatsApp number typed in the companion send
 * dialog. [MISSING_COUNTRY_CODE] is a warning, not an error: a bare
 * 10-digit number might still be what the user meant, so Send stays
 * enabled and the companion's own number verification is the backstop.
 */
enum class PhoneNumberValidation {
    EMPTY,
    LEADING_ZERO,
    TOO_SHORT,
    TOO_LONG,
    MISSING_COUNTRY_CODE,
    VALID;

    /** True when Send may proceed (valid, or warning-only). */
    val canSend: Boolean
        get() = this == VALID

    /** True for clearly malformed input: inline error, Send disabled. */
    val isMalformed: Boolean
        get() = this == LEADING_ZERO || this == TOO_SHORT || this == TOO_LONG
}

/**
 * Pure validation for the companion dialog's WhatsApp number field, so
 * a malformed number is caught on the phone instead of failing deep in
 * the companion. Bounds follow the international format the companion
 * expects: country code + number, digits only, at most 15 digits.
 */
object PhoneNumberValidator {

    fun validate(rawNumber: String): PhoneNumberValidation =
        when (val r = PhoneNormaliser.normalise(rawNumber)) {
            is NormalisedPhone.Ok -> PhoneNumberValidation.VALID
            is NormalisedPhone.Reject -> when (r.reason) {
                PhoneReject.EMPTY -> PhoneNumberValidation.EMPTY
                PhoneReject.TRUNK_ZERO -> PhoneNumberValidation.LEADING_ZERO
                PhoneReject.MISSING_COUNTRY_CODE -> PhoneNumberValidation.MISSING_COUNTRY_CODE
                PhoneReject.INVALID_LENGTH -> if (rawNumber.filter { it.isDigit() }.length > 15) PhoneNumberValidation.TOO_LONG else PhoneNumberValidation.TOO_SHORT
                PhoneReject.INVALID_CHARACTERS -> PhoneNumberValidation.EMPTY
            }
        }
}

enum class PhoneReject { EMPTY, MISSING_COUNTRY_CODE, TRUNK_ZERO, INVALID_LENGTH, INVALID_CHARACTERS }
sealed interface NormalisedPhone { data class Ok(val e164Digits: String) : NormalisedPhone; data class Reject(val reason: PhoneReject) : NormalisedPhone }
object PhoneNormaliser {
    // Vectors: +91 98765 43210 Ok; 0091... Ok; 919876543210 Ok; 9876543210 Reject MISSING; 09876543210 Reject TRUNK; +91 09876543210 Reject TRUNK; +1234567 Ok(7); 16 digits Reject LENGTH
    fun normalise(raw: String): NormalisedPhone {
        var s = raw.trim().replace(Regex("[\\s\\-().]"), "")
        if (s.isEmpty()) return NormalisedPhone.Reject(PhoneReject.EMPTY)
        if (s.startsWith("00")) s = "+" + s.drop(2)
        val hadPlus = s.startsWith("+")
        val d = if (hadPlus) s.drop(1) else s
        if (d.isEmpty() || !d.all { it.isDigit() }) return NormalisedPhone.Reject(PhoneReject.INVALID_CHARACTERS)
        if (!hadPlus && d.length < 10) return NormalisedPhone.Reject(PhoneReject.INVALID_LENGTH)
        if (!hadPlus && d.length == 10) return NormalisedPhone.Reject(PhoneReject.MISSING_COUNTRY_CODE)
        if (d.startsWith("0")) return NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO)
        // trunk zero after country code: 91 0 + 10-digit subscriber
        if (d.length >= 12 && d[d.length - 11] == '0') return NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO)
        if (d.length < 7 || d.length > 15) return NormalisedPhone.Reject(PhoneReject.INVALID_LENGTH)
        return NormalisedPhone.Ok(d)
    }
}
