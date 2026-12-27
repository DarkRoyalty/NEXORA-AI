package ai.nexora

import com.zaxxer.hikari.HikariDataSource
import org.mindrot.jbcrypt.BCrypt
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

data class AuthUser(val id: String, val email: String)

data class AuthSession(val token: String, val user: AuthUser)

class AuthRepository(private val dataSource: HikariDataSource) {
    init {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS nexora_users (
                        id UUID PRIMARY KEY,
                        email VARCHAR(320) NOT NULL UNIQUE,
                        password_hash VARCHAR(100) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                    )
                    """.trimIndent()
                )
                statement.execute(
                    """
                    CREATE TABLE IF NOT EXISTS nexora_sessions (
                        token_hash CHAR(64) PRIMARY KEY,
                        user_id UUID NOT NULL REFERENCES nexora_users(id) ON DELETE CASCADE,
                        expires_at TIMESTAMPTZ NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                    )
                    """.trimIndent()
                )
                statement.execute(
                    "CREATE INDEX IF NOT EXISTS nexora_sessions_user_id_idx ON nexora_sessions(user_id)"
                )
                statement.execute(
                    "CREATE INDEX IF NOT EXISTS nexora_sessions_expiry_idx ON nexora_sessions(expires_at)"
                )
            }
        }
    }

    fun register(emailInput: String, password: String): AuthSession {
        val email = normalizeEmail(emailInput)
        require(AuthSecurityPolicy.validEmail(email)) { "invalid_email" }
        require(AuthSecurityPolicy.validPassword(password)) { "invalid_password" }

        val user = AuthUser(UUID.randomUUID().toString(), email)
        val passwordHash = BCrypt.hashpw(password, BCrypt.gensalt(12))
        try {
            dataSource.connection.use { connection ->
                connection.prepareStatement(
                    "INSERT INTO nexora_users (id, email, password_hash) VALUES (?, ?, ?)"
                ).use { statement ->
                    statement.setObject(1, UUID.fromString(user.id))
                    statement.setString(2, email)
                    statement.setString(3, passwordHash)
                    statement.executeUpdate()
                }
            }
        } catch (error: SQLException) {
            if (error.sqlState == "23505") throw EmailAlreadyRegistered()
            throw error
        }
        return createSession(user)
    }

    fun login(emailInput: String, password: String): AuthSession? {
        val email = normalizeEmail(emailInput)
        val userAndHash = dataSource.connection.use { connection ->
            connection.prepareStatement(
                "SELECT id, email, password_hash FROM nexora_users WHERE email = ?"
            ).use { statement ->
                statement.setString(1, email)
                statement.executeQuery().use { result ->
                    if (!result.next()) null else Pair(
                        AuthUser(result.getObject("id").toString(), result.getString("email")),
                        result.getString("password_hash")
                    )
                }
            }
        } ?: return null

        if (!runCatching { BCrypt.checkpw(password, userAndHash.second) }.getOrDefault(false)) {
            return null
        }
        return createSession(userAndHash.first)
    }

    fun authenticate(rawToken: String): AuthUser? {
        if (!AuthSecurityPolicy.validRawToken(rawToken)) return null
        val hash = AuthSecurityPolicy.hashToken(rawToken)
        return dataSource.connection.use { connection ->
            connection.prepareStatement(
                """
                SELECT u.id, u.email
                FROM nexora_sessions s
                JOIN nexora_users u ON u.id = s.user_id
                WHERE s.token_hash = ? AND s.expires_at > NOW()
                """.trimIndent()
            ).use { statement ->
                statement.setString(1, hash)
                statement.executeQuery().use { result ->
                    if (!result.next()) null else AuthUser(
                        result.getObject("id").toString(),
                        result.getString("email")
                    )
                }
            }
        }
    }

    fun logout(rawToken: String) {
        if (!AuthSecurityPolicy.validRawToken(rawToken)) return
        dataSource.connection.use { connection ->
            connection.prepareStatement("DELETE FROM nexora_sessions WHERE token_hash = ?").use { statement ->
                statement.setString(1, AuthSecurityPolicy.hashToken(rawToken))
                statement.executeUpdate()
            }
        }
    }

    private fun createSession(user: AuthUser): AuthSession {
        val token = AuthSecurityPolicy.newToken()
        val expiresAt = Timestamp.from(Instant.now().plus(30, ChronoUnit.DAYS))
        dataSource.connection.use { connection ->
            connection.prepareStatement(
                "INSERT INTO nexora_sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)"
            ).use { statement ->
                statement.setString(1, AuthSecurityPolicy.hashToken(token))
                statement.setObject(2, UUID.fromString(user.id))
                statement.setTimestamp(3, expiresAt)
                statement.executeUpdate()
            }
        }
        return AuthSession(token, user)
    }

    private fun normalizeEmail(value: String): String = value.trim().lowercase()
}

class EmailAlreadyRegistered : RuntimeException()

internal object AuthSecurityPolicy {
    private val random = SecureRandom()

    fun validEmail(email: String): Boolean =
        email.length in 3..320 &&
            email.count { it == '@' } == 1 &&
            email.substringBefore('@').isNotBlank() &&
            email.substringAfter('@').contains('.') &&
            email.none { it.isWhitespace() }

    fun validPassword(password: String): Boolean {
        val byteLength = password.toByteArray(Charsets.UTF_8).size
        return password.length >= 12 && byteLength in 12..72
    }

    fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun validRawToken(token: String): Boolean =
        token.length == 43 && token.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    fun hashToken(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
}
