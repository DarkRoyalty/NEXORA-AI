package ai.nexora

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RateLimitPolicyTest {
    @Test
    fun allowsRequestsUpToConfiguredLimit() {
        assertTrue(RateLimitPolicy.allows(1, 10))
        assertTrue(RateLimitPolicy.allows(10, 10))
        assertFalse(RateLimitPolicy.allows(11, 10))
        assertFalse(RateLimitPolicy.allows(0, 10))
    }

    @Test
    fun fingerprintsAreStableAndDoNotExposeClientAddress() {
        val first = RateLimitPolicy.clientFingerprint("203.0.113.10")
        val second = RateLimitPolicy.clientFingerprint("203.0.113.10")

        assertEquals(first, second)
        assertEquals(64, first.length)
        assertFalse(first.contains("203.0.113.10"))
        assertTrue(first.all { it in "0123456789abcdef" })
    }
}
