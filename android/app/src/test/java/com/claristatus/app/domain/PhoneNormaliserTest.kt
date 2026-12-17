package com.claristatus.app.domain
class PhoneNormaliserTest {
    @org.junit.Test fun vectors() {
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("+91 98765 43210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("00919876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("919876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.MISSING_COUNTRY_CODE), PhoneNormaliser.normalise("9876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO), PhoneNormaliser.normalise("+91 09876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.INVALID_LENGTH), PhoneNormaliser.normalise("12345"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO), PhoneNormaliser.normalise("09876543210"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.INVALID_CHARACTERS), PhoneNormaliser.normalise("+91abc"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("1234567"), PhoneNormaliser.normalise("+1234567"))
        org.junit.Assert.assertEquals(NormalisedPhone.Reject(PhoneReject.INVALID_LENGTH), PhoneNormaliser.normalise("+9198765432101234"))
        org.junit.Assert.assertEquals(NormalisedPhone.Ok("201012345678"), PhoneNormaliser.normalise("+20 1012345678"))
    }
}

class ManualRecipientGuardTest {
    @org.junit.Test fun editToBDoesNotMatchA() {
        val a = (PhoneNormaliser.normalise("+91 98765 43210") as NormalisedPhone.Ok).e164Digits
        val b = (PhoneNormaliser.normalise("0091 87654 32109") as? NormalisedPhone.Ok)?.e164Digits
        org.junit.Assert.assertNotEquals(a, b)
        org.junit.Assert.assertEquals(a, (PhoneNormaliser.normalise("00919876543210") as NormalisedPhone.Ok).e164Digits)
    }
}
