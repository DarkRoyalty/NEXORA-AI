package ai.nexora

import java.security.MessageDigest

internal object RateLimitPolicy {
    fun allows(requestCount: Long, limit: Long): Boolean =
        requestCount in 1..limit

    fun clientFingerprint(remoteHost: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(remoteHost.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
}
