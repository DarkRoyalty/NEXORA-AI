package ai.nexora

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class IdempotencyPolicyTest {
    @Test
    fun acceptsBoundedSafeClientKeys() {
        assertTrue(IdempotencyPolicy.isValidKey("request-123"))
        assertTrue(IdempotencyPolicy.isValidKey("v1:retry_42"))
        assertFalse(IdempotencyPolicy.isValidKey(null))
        assertFalse(IdempotencyPolicy.isValidKey(""))
        assertFalse(IdempotencyPolicy.isValidKey("contains spaces"))
        assertFalse(IdempotencyPolicy.isValidKey("x".repeat(129)))
    }

    @Test
    fun fingerprintsAreStableAndPayloadSensitive() {
        val first = IdempotencyPolicy.fingerprint("""{"name":"report"}""")
        assertEquals(first, IdempotencyPolicy.fingerprint("""{"name":"report"}"""))
        assertNotEquals(first, IdempotencyPolicy.fingerprint("""{"name":"other"}"""))
        assertEquals(64, first.length)
    }

    @Test
    fun redisKeysAreScopedAndDoNotExposeClientKey() {
        val first = IdempotencyPolicy.redisKey("user-a", "create-project", "private-key-123")
        assertEquals(first, IdempotencyPolicy.redisKey("user-a", "create-project", "private-key-123"))
        assertNotEquals(first, IdempotencyPolicy.redisKey("user-b", "create-project", "private-key-123"))
        assertNotEquals(first, IdempotencyPolicy.redisKey("user-a", "create-version", "private-key-123"))
        assertFalse(first.contains("private-key-123"))
    }
}
