package mares.practica.phone_unidades_911

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRulesTest {
    @Test fun expiryMillisReadsExpSeconds() {
        assertEquals(1_700_000_000_000L, SessionRules.expiryMillis("""{"exp":1700000000,"sub":"op1"}"""))
    }
    @Test fun expiryMillisRejectsMissingOrInvalid() {
        assertNull(SessionRules.expiryMillis("""{"sub":"op1"}"""))
        assertNull(SessionRules.expiryMillis("""{"exp":0}"""))
        assertNull(SessionRules.expiryMillis("not-json"))
    }
    @Test fun expiresSoonCoversWindowAndExpired() {
        val now = 1_000_000L
        assertTrue(SessionRules.expiresSoon(now + 10 * 60_000L, now))
        assertFalse(SessionRules.expiresSoon(now + 40 * 60_000L, now))
        assertTrue(SessionRules.expiresSoon(now - 1_000L, now))
        assertFalse(SessionRules.expiresSoon(null, now))
    }
}
