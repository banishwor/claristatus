package com.claristatus.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberValidatorTest {

    @Test
    fun `empty and digit-free input is empty, not malformed`() {
        assertEquals(PhoneNumberValidation.EMPTY, PhoneNumberValidator.validate(""))
        assertEquals(PhoneNumberValidation.EMPTY, PhoneNumberValidator.validate("   "))
        assertEquals(PhoneNumberValidation.EMPTY, PhoneNumberValidator.validate("+--()"))
        assertFalse(PhoneNumberValidation.EMPTY.canSend)
        assertFalse(PhoneNumberValidation.EMPTY.isMalformed)
    }

    @Test
    fun `non-digits are stripped before checking`() {
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("+91 98765 43210"))
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("+91-98765-43210"))
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("(91) 9876543210"))
    }

    @Test
    fun `leading zero is invalid`() {
        assertEquals(PhoneNumberValidation.LEADING_ZERO, PhoneNumberValidator.validate("09876543210"))
        assertEquals(PhoneNumberValidation.LEADING_ZERO, PhoneNumberValidator.validate("0 98765 43210"))
        assertTrue(PhoneNumberValidation.LEADING_ZERO.isMalformed)
        assertFalse(PhoneNumberValidation.LEADING_ZERO.canSend)
    }

    @Test
    fun `fewer than 10 digits is too short`() {
        assertEquals(PhoneNumberValidation.TOO_SHORT, PhoneNumberValidator.validate("12345"))
        assertEquals(PhoneNumberValidation.TOO_SHORT, PhoneNumberValidator.validate("123456"))
        assertTrue(PhoneNumberValidation.TOO_SHORT.isMalformed)
        assertFalse(PhoneNumberValidation.TOO_SHORT.canSend)
    }

    @Test
    fun `more than 15 digits is too long`() {
        assertEquals(PhoneNumberValidation.TOO_LONG, PhoneNumberValidator.validate("9198765432101234"))
        assertTrue(PhoneNumberValidation.TOO_LONG.isMalformed)
        assertFalse(PhoneNumberValidation.TOO_LONG.canSend)
    }

    @Test
    fun `exactly 10 digits warns about missing country code but can send`() {
        assertEquals(
            PhoneNumberValidation.MISSING_COUNTRY_CODE,
            PhoneNumberValidator.validate("9876543210")
        )
        assertFalse(PhoneNumberValidation.MISSING_COUNTRY_CODE.canSend)
        assertFalse(PhoneNumberValidation.MISSING_COUNTRY_CODE.isMalformed)
    }

    @Test
    fun `11 to 15 digits is valid`() {
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("91987654321"))
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("919876543210"))
        assertEquals(PhoneNumberValidation.VALID, PhoneNumberValidator.validate("919876543210123"))
        assertTrue(PhoneNumberValidation.VALID.canSend)
        assertFalse(PhoneNumberValidation.VALID.isMalformed)
    }
}
// vectors: +91.. Ok, 0091 Ok, bare intl Ok, bare10 Reject, trunk Reject, +91 0.. Reject
class PhoneNormaliserTest {
    @org.junit.Test fun vectors() {
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("+91 98765 43210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("00919876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("919876543210"))
        org.junit.Assert.assertTrue(PhoneNormaliser.normalise("9876543210") is NormalisedPhone.Reject)
        org.junit.Assert.assertTrue(PhoneNormaliser.normalise("+91 09876543210") is NormalisedPhone.Reject)
        org.junit.Assert.assertTrue(PhoneNormaliser.normalise("12345") is NormalisedPhone.Reject)
    }
}
