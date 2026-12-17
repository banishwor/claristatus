package com.claristatus.app.domain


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
        if (d.startsWith("91") && d.length == 13 && d[2] == '0') return NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO)
        if (d.length < 7 || d.length > 15) return NormalisedPhone.Reject(PhoneReject.INVALID_LENGTH)
        return NormalisedPhone.Ok(d)
    }
}
