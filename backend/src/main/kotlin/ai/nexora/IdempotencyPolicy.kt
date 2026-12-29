package ai.nexora

import java.security.MessageDigest

object IdempotencyPolicy {
    const val TTL_SECONDS = 86_400L
    private val keyPattern = Regex("[A-Za-z0-9._:-]{1,128}")

    fun isValidKey(value: String?): Boolean =
        value != null && keyPattern.matches(value)

    fun fingerprint(payload: String): String = sha256(payload)

    fun redisKey(userId: String, operation: String, clientKey: String): String =
        "nexora:idempotency:${sha256("$userId:$operation:$clientKey")}"

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
