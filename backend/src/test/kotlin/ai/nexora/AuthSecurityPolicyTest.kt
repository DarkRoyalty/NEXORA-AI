package ai.nexora

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AuthSecurityPolicyTest {
    @Test
    fun passwordPolicyRequiresStrongBcryptCompatiblePassword() {
        assertFalse(AuthSecurityPolicy.validPassword("short"))
        assertFalse(AuthSecurityPolicy.validPassword("a".repeat(73)))
        assertTrue(AuthSecurityPolicy.validPassword("a-strong-password-2026"))
    }

    @Test
    fun emailPolicyRejectsMalformedAddresses() {
        assertTrue(AuthSecurityPolicy.validEmail("person@example.com"))
        assertFalse(AuthSecurityPolicy.validEmail("not-an-email"))
        assertFalse(AuthSecurityPolicy.validEmail("person @example.com"))
    }

    @Test
    fun sessionTokensAreRandomAndOnlyStoredAsHashes() {
        val first = AuthSecurityPolicy.newToken()
        val second = AuthSecurityPolicy.newToken()

        assertTrue(AuthSecurityPolicy.validRawToken(first))
        assertEquals(43, first.length)
        assertNotEquals(first, second)
        assertEquals(64, AuthSecurityPolicy.hashToken(first).length)
        assertNotEquals(first, AuthSecurityPolicy.hashToken(first))
    }
}
