package com.claristatus.app.domain
import org.junit.Assert.assertEquals
import org.junit.Test
class PhoneNormaliserTest {
 @Test fun ok() { assertEquals(NormalisedPhone.Ok("919876543210"), PhoneNormaliser.normalise("+91 98765 43210")) }
 @Test fun missing() { assertEquals(NormalisedPhone.Reject(PhoneReject.MISSING_COUNTRY_CODE), PhoneNormaliser.normalise("9876543210")) }
 @Test fun trunk() { assertEquals(NormalisedPhone.Reject(PhoneReject.TRUNK_ZERO), PhoneNormaliser.normalise("09876543210")) }
}
