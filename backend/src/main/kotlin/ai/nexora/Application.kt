package ai.nexora

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import redis.clients.jedis.JedisPool
import java.net.URI
import java.time.Instant
import java.util.UUID

@Serializable
data class AuthRequest(val email: String, val password: String)

@Serializable
data class AuthResponse(val accessToken: String, val userId: String, val email: String, val expiresIn: Long = 2592000)

@Serializable
data class CreateProjectRequest(
    val name: String,
    val description: String,
    val formats: List<String>
)

@Serializable
data class CreateVersionRequest(
    val description: String,
    val formats: List<String>,
    val editedContent: JsonElement? = null
)

@Serializable
data class ProjectVersion(
    val id: String,
    val versionNumber: Int,
    val status: String,
    val message: String,
    val createdAt: String,
    val isCurrent: Boolean,
    val usageAvailable: Boolean = false,
    val providerUsage: JsonElement? = null
)

@Serializable
data class GenerationEvent(
    val status: String,
    val message: String,
    val createdAt: String,
    val errorCode: String? = null,
    val attempt: Int? = null,
    val usageAvailable: Boolean = false,
    val providerUsage: JsonElement? = null
)

@Serializable
data class ProjectJob(
    val id: String,
    val name: String,
    val description: String,
    val formats: List<String>,
    val status: String,
    val message: String,
    val createdAt: String,
    val artifacts: JsonElement? = null,
    val preview: JsonElement? = null,
    val history: List<GenerationEvent> = emptyList(),
    val rootProjectId: String = id,
    val versionNumber: Int = 1,
    val sourceVersionId: String? = null,
    val content: JsonElement? = null,
    val errorCode: String? = null,
    val attempt: Int = 0,
    val maxAttempts: Int = 3,
    val usageAvailable: Boolean = false,
    val providerUsage: JsonElement? = null
)

@Serializable
private data class QueuedProject(
    val id: String,
    val ownerId: String,
    val name: String,
    val description: String,
    val formats: List<String>,
    val status: String,
    val message: String,
    val createdAt: String,
    val rootProjectId: String,
    val versionNumber: Int,
    val sourceVersionId: String? = null,
    val editedContent: JsonElement? = null
)

private val json = Json { ignoreUnknownKeys = true }
private val allowedFormats = setOf("DOCX", "PPTX", "XLSX", "PDF", "ZIP")

private fun safeArtifactMetadata(raw: String?): JsonElement? = runCatching {
    val items = json.parseToJsonElement(raw ?: "[]").jsonArray
    JsonArray(items.mapNotNull { item ->
        val name = item.jsonObject["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
        buildJsonObject { put("name", JsonPrimitive(name)) }
    })
}.getOrNull()

private class ArtifactIntegrityException : RuntimeException()

private fun requestShortLivedArtifactUrl(key: String, expectedSizeBytes: Long, expectedSha256: String): String {
    val baseUrl = System.getenv("WORKERS_INTERNAL_URL") ?: "http://localhost:8090"
    val internalToken = System.getenv("INTERNAL_API_TOKEN")?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("artifact_signing_unavailable")
    val connection = (URL(baseUrl.removeSuffix("/") + "/internal/artifacts/sign").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 5000
        readTimeout = 30000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Accept", "application/json")
        setRequestProperty("X-Internal-Token", internalToken)
    }
    try {
        val body = buildJsonObject {
            put("key", JsonPrimitive(key))
            put("expected_size_bytes", JsonPrimitive(expectedSizeBytes))
            put("expected_sha256", JsonPrimitive(expectedSha256))
        }.toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == HttpURLConnection.HTTP_CONFLICT) throw ArtifactIntegrityException()
        if (code !in 200..299) throw IllegalStateException("artifact_signing_unavailable")
        return json.parseToJsonElement(response).jsonObject["downloadUrl"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("artifact_signing_unavailable")
    } finally {
        connection.disconnect()
    }
}


private fun openVerifiedArtifactStream(
    key: String,
    expectedSizeBytes: Long,
    expectedSha256: String
): HttpURLConnection {
    val baseUrl = System.getenv("WORKERS_INTERNAL_URL") ?: "http://localhost:8090"
    val internalToken = System.getenv("INTERNAL_API_TOKEN")?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("artifact_stream_unavailable")
    val connection = (URL(baseUrl.removeSuffix("/") + "/internal/artifacts/stream").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 5000
        readTimeout = 120000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Accept", "application/octet-stream")
        setRequestProperty("X-Internal-Token", internalToken)
    }
    try {
        val body = buildJsonObject {
            put("key", JsonPrimitive(key))
            put("expected_size_bytes", JsonPrimitive(expectedSizeBytes))
            put("expected_sha256", JsonPrimitive(expectedSha256))
        }.toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code == HttpURLConnection.HTTP_CONFLICT) throw ArtifactIntegrityException()
        if (code !in 200..299) throw IllegalStateException("artifact_stream_unavailable")
        return connection
    } catch (error: Exception) {
        connection.disconnect()
        throw error
    }
}


@Serializable
data class ResearchSearchRequest(val query: String, val limit: Int = 8)

@Serializable
data class ResearchSaveRequest(val doi: String)
@Serializable
data class ResearchCollectionRequest(val doi: String, val collection: String)
@Serializable
data class ResearchBulkCollectionRequest(val dois: List<String>, val collection: String)
@Serializable
data class ResearchMergeCollectionsRequest(val fromCollections: List<String>, val toCollection: String)
@Serializable
data class ResearchDeleteRequest(val dois: List<String>)

@Serializable
data class ArtifactDownloadResponse(val downloadUrl: String, val expiresIn: Int)

@Serializable
data class ResearchBulkCollectionResponse(val updated: Int, val missing: Int, val collection: String)

@Serializable
data class ResearchMergeCollectionsResponse(val moved: Int, val destination: String)

@Serializable
data class ResearchDeleteResponse(val deleted: Long, val requested: Int)

private fun requestResearchSources(query: String, limit: Int = 8): JsonArray {
    val baseUrl = System.getenv("WORKERS_INTERNAL_URL") ?: "http://localhost:8090"
    val internalToken = System.getenv("INTERNAL_API_TOKEN")?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("research_service_unavailable")
    val connection = (URL(baseUrl.removeSuffix("/") + "/internal/research/search").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 5000
        readTimeout = 15000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Accept", "application/json")
        setRequestProperty("X-Internal-Token", internalToken)
    }
    try {
        val body = buildJsonObject { put("query", JsonPrimitive(query)); put("limit", JsonPrimitive(limit)) }.toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("research_provider_unavailable")
        return json.parseToJsonElement(response).jsonObject["sources"]?.jsonArray ?: JsonArray(emptyList())
    } finally { connection.disconnect() }
}

private fun consumeRateLimit(
    redisPool: JedisPool,
    key: String,
    limit: Long,
    windowSeconds: Long = 60
): Boolean = redisPool.resource.use { redis ->
    val script = """
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then
            redis.call('EXPIRE', KEYS[1], ARGV[1])
        end
        return count
    """.trimIndent()
    val count = redis.eval(script, listOf(key), listOf(windowSeconds.toString())) as Long
    RateLimitPolicy.allows(count, limit)
}

private fun rateLimitKey(scope: String, remoteHost: String): String =
    "nexora:rate:$scope:${RateLimitPolicy.clientFingerprint(remoteHost)}"

private fun ApplicationCall.bearerToken(): String? {
    val header = request.headers[HttpHeaders.Authorization] ?: return null
    if (!header.startsWith("Bearer ", ignoreCase = true)) return null
    return header.substringAfter(' ').trim().takeIf(AuthSecurityPolicy::validRawToken)
}

private fun createAuthDataSource(): HikariDataSource {
    val config = HikariConfig().apply {
        jdbcUrl = System.getenv("DATABASE_URL")
            ?: "jdbc:postgresql://localhost:5432/nexora"
        username = System.getenv("DB_USER") ?: "nexora"
        password = System.getenv("DB_PASSWORD") ?: "change-me-local"
        maximumPoolSize = 10
        minimumIdle = 1
        connectionTimeout = 10000
        poolName = "nexora-auth-pool"
    }
    return HikariDataSource(config)
}

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val redisUri = URI.create(System.getenv("REDIS_URL") ?: "redis://localhost:6379")
    val redisPool = JedisPool(redisUri)
    val authDataSource = createAuthDataSource()
    val authRepository = AuthRepository(authDataSource)

    embeddedServer(Netty, port = port) {
        install(ContentNegotiation) { json(json) }
        routing {
            get("/health") {
                call.respondText(
                    """{"status":"ok","service":"nexora-api"}""",
                    ContentType.Application.Json
                )
            }

            route("/v1/auth") {
                post("/register") {
                    val key = rateLimitKey("auth-register", call.request.local.remoteAddress)
                    val allowed = runCatching { consumeRateLimit(redisPool, key, limit = 5) }.getOrElse {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                        return@post
                    }
                    if (!allowed) {
                        call.response.headers.append(HttpHeaders.RetryAfter, "60")
                        call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                        return@post
                    }
                    val request = runCatching { call.receive<AuthRequest>() }.getOrNull()
                    if (request == null || !AuthSecurityPolicy.validEmail(request.email.trim().lowercase()) ||
                        !AuthSecurityPolicy.validPassword(request.password)) {
                        call.respond(
                            HttpStatusCode.BadRequest,
                            mapOf("error" to "invalid_registration", "message" to "Provide a valid email and a password of 12-72 UTF-8 bytes.")
                        )
                        return@post
                    }
                    try {
                        val session = withContext(Dispatchers.IO) { authRepository.register(request.email, request.password) }
                        call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                        call.respond(
                            HttpStatusCode.Created,
                            AuthResponse(session.token, session.user.id, session.user.email)
                        )
                    } catch (_: EmailAlreadyRegistered) {
                        call.respond(HttpStatusCode.Conflict, mapOf("error" to "email_already_registered"))
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "account_service_unavailable"))
                    }
                }

                post("/login") {
                    val key = rateLimitKey("auth-login", call.request.local.remoteAddress)
                    val allowed = runCatching { consumeRateLimit(redisPool, key, limit = 10) }.getOrElse {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                        return@post
                    }
                    if (!allowed) {
                        call.response.headers.append(HttpHeaders.RetryAfter, "60")
                        call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                        return@post
                    }
                    val request = runCatching { call.receive<AuthRequest>() }.getOrNull()
                    if (request == null || request.email.length > 320 || request.password.toByteArray().size > 72) {
                        call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_credentials"))
                        return@post
                    }
                    try {
                        val session = withContext(Dispatchers.IO) { authRepository.login(request.email, request.password) }
                        if (session == null) {
                            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "invalid_credentials"))
                        } else {
                            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                            call.respond(
                                AuthResponse(session.token, session.user.id, session.user.email)
                            )
                        }
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "account_service_unavailable"))
                    }
                }

                post("/logout") {
                    val token = call.bearerToken()
                    if (token == null) {
                        call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                        return@post
                    }
                    try {
                        withContext(Dispatchers.IO) { authRepository.logout(token) }
                        call.respond(HttpStatusCode.NoContent)
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "account_service_unavailable"))
                    }
                }
            }

            post("/v1/projects") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }

                val clientKey = rateLimitKey("create", call.request.local.remoteAddress)
                val allowed = try {
                    consumeRateLimit(redisPool, clientKey, limit = 10)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@post
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@post
                }

                val request = runCatching { call.receive<CreateProjectRequest>() }.getOrNull()
                if (request == null) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_json"))
                    return@post
                }
                val name = request.name.trim()
                val description = request.description.trim()
                val formats = request.formats.map { it.uppercase() }.distinct()
                val validationError = when {
                    name.isBlank() || name.length > 120 -> "name must contain 1-120 characters"
                    description.length < 10 || description.length > 12000 -> "description must contain 10-12000 characters"
                    formats.isEmpty() || formats.size > allowedFormats.size || formats.any { it !in allowedFormats } ->
                        "formats must contain one or more of DOCX, PPTX, XLSX, PDF or ZIP"
                    else -> null
                }
                if (validationError != null) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to validationError))
                    return@post
                }

                val suppliedKey = call.request.headers["Idempotency-Key"]
                if (suppliedKey != null && !IdempotencyPolicy.isValidKey(suppliedKey)) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_idempotency_key"))
                    return@post
                }
                val idempotencyKey = suppliedKey ?: UUID.randomUUID().toString()
                val jobId = UUID.randomUUID().toString()
                val createdAt = Instant.now().toString()
                val job = ProjectJob(
                    id = jobId, name = name, description = description, formats = formats,
                    status = "queued", message = "Project request accepted and queued.", createdAt = createdAt
                )
                val queued = QueuedProject(
                    id = job.id, ownerId = user.id, name = job.name, description = job.description,
                    formats = job.formats, status = job.status, message = job.message,
                    createdAt = job.createdAt, rootProjectId = job.id, versionNumber = 1
                )
                val fingerprintPayload = buildJsonObject {
                    put("name", JsonPrimitive(name))
                    put("description", JsonPrimitive(description))
                    put("formats", JsonArray(formats.map { JsonPrimitive(it) }))
                }.toString()
                val fingerprint = IdempotencyPolicy.fingerprint(fingerprintPayload)
                val idempotencyRedisKey = IdempotencyPolicy.redisKey(user.id, "create-project", idempotencyKey)
                val createScript = """
                    local existingFingerprint = redis.call('HGET', KEYS[1], 'fingerprint')
                    if existingFingerprint then
                        if existingFingerprint ~= ARGV[1] then return 'CONFLICT' end
                        return redis.call('HGET', KEYS[1], 'jobId')
                    end
                    redis.call('HSET', KEYS[2],
                        'id', ARGV[2], 'ownerId', ARGV[3], 'name', ARGV[4],
                        'description', ARGV[5], 'formats', ARGV[6], 'status', ARGV[7],
                        'message', ARGV[8], 'createdAt', ARGV[9], 'rootProjectId', ARGV[10],
                        'versionNumber', '1')
                    redis.call('HSET', KEYS[3], 'ownerId', ARGV[3], 'currentVersionId', ARGV[2],
                        'currentVersionNumber', '1', 'createdAt', ARGV[9], 'name', ARGV[4])
                    redis.call('SET', KEYS[4], '1')
                    redis.call('ZADD', KEYS[5], ARGV[11], ARGV[2])
                    redis.call('ZADD', KEYS[6], ARGV[11], ARGV[2])
                    redis.call('LPUSH', KEYS[7], ARGV[12])
                    redis.call('LPUSH', KEYS[8], ARGV[13])
                    redis.call('HSET', KEYS[1], 'fingerprint', ARGV[1], 'jobId', ARGV[2])
                    redis.call('EXPIRE', KEYS[1], ARGV[14])
                    return ARGV[2]
                """.trimIndent()
                try {
                    val result = redisPool.resource.use { redis ->
                        redis.eval(
                            createScript,
                            listOf(
                                idempotencyRedisKey, "nexora:job:$jobId", "nexora:project:$jobId",
                                "nexora:project:$jobId:version-counter", "nexora:project:$jobId:versions",
                                "nexora:user:${user.id}:projects", "nexora:job:$jobId:history", "nexora:jobs"
                            ),
                            listOf(
                                fingerprint, job.id, user.id, job.name, job.description,
                                json.encodeToString(job.formats), job.status, job.message, job.createdAt, job.id,
                                Instant.parse(job.createdAt).toEpochMilli().toString(),
                                json.encodeToString(GenerationEvent(job.status, job.message, job.createdAt)),
                                json.encodeToString(queued), IdempotencyPolicy.TTL_SECONDS.toString()
                            )
                        ) as String
                    }
                    if (result == "CONFLICT") {
                        call.respond(HttpStatusCode.Conflict, mapOf("error" to "idempotency_key_reused"))
                        return@post
                    }
                    val stored = redisPool.resource.use { redis -> redis.hgetAll("nexora:job:$result") }
                    if (stored.isNullOrEmpty() || stored["ownerId"] != user.id) {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "job_persistence_unavailable"))
                        return@post
                    }
                    val response = ProjectJob(
                        id = stored["id"] ?: result,
                        name = stored["name"] ?: name,
                        description = stored["description"] ?: description,
                        formats = runCatching { json.decodeFromString<List<String>>(stored["formats"] ?: "[]") }.getOrDefault(formats),
                        status = stored["status"] ?: "queued",
                        message = stored["message"] ?: "Project request accepted and queued.",
                        createdAt = stored["createdAt"] ?: createdAt,
                        rootProjectId = stored["rootProjectId"] ?: result,
                        versionNumber = stored["versionNumber"]?.toIntOrNull() ?: 1
                    )
                    call.response.headers.append("Idempotency-Replayed", if (result == job.id) "false" else "true")
                    call.respond(HttpStatusCode.Accepted, response)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "queue_unavailable"))
                }
            }

            get("/v1/projects") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }

                val clientKey = rateLimitKey("list-projects", call.request.local.remoteAddress)
                val allowed = try {
                    consumeRateLimit(redisPool, clientKey, limit = 120)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@get
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@get
                }

                val projects = try {
                    redisPool.resource.use { redis ->
                        redis.zrevrange("nexora:user:${user.id}:projects", 0, 49).mapNotNull { projectId ->
                            val root = redis.hgetAll("nexora:project:$projectId")
                            if (root.isNullOrEmpty() || root["ownerId"] != user.id) return@mapNotNull null
                            val currentId = root["currentVersionId"] ?: projectId
                            val fields = redis.hgetAll("nexora:job:$currentId")
                            if (fields.isNullOrEmpty() || fields["ownerId"] != user.id) null else ProjectJob(
                                id = fields["id"] ?: currentId,
                                name = fields["name"] ?: "",
                                description = fields["description"] ?: "",
                                formats = runCatching { json.decodeFromString<List<String>>(fields["formats"] ?: "[]") }.getOrDefault(emptyList()),
                                status = fields["status"] ?: "unknown",
                                message = fields["message"] ?: "",
                                createdAt = fields["createdAt"] ?: "",
                                artifacts = safeArtifactMetadata(fields["artifacts"]),
                                rootProjectId = fields["rootProjectId"] ?: projectId,
                                versionNumber = fields["versionNumber"]?.toIntOrNull() ?: 1,
                                sourceVersionId = fields["sourceVersionId"],
                                usageAvailable = fields["usageAvailable"] == "true",
                                providerUsage = fields["providerUsage"]?.takeIf { it.isNotBlank() }?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                            )
                        }
                    }
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "project_list_unavailable"))
                    return@get
                }
                call.respond(projects)
            }

            post("/v1/projects/{id}/versions") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val rootId = call.parameters["id"]
                val parsedId = rootId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (rootId.isNullOrBlank() || parsedId == null || parsedId.toString() != rootId.lowercase()) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_project_id"))
                    return@post
                }
                val allowed = try {
                    consumeRateLimit(redisPool, rateLimitKey("create-version", call.request.local.remoteAddress), limit = 5)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@post
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@post
                }
                val request = runCatching { call.receive<CreateVersionRequest>() }.getOrNull()
                if (request == null) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_json"))
                    return@post
                }
                val description = request.description.trim()
                val formats = request.formats.map { it.uppercase() }.distinct()
                if (description.length !in 10..12000 || formats.isEmpty() || formats.size > allowedFormats.size || formats.any { it !in allowedFormats } ||
                    (request.editedContent != null && (request.editedContent !is JsonObject || request.editedContent.toString().length > 250000 ||
                        request.editedContent.jsonObject["title"] == null || request.editedContent.jsonObject["summary"] == null))) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_version_request"))
                    return@post
                }
                val suppliedKey = call.request.headers["Idempotency-Key"]
                if (suppliedKey != null && !IdempotencyPolicy.isValidKey(suppliedKey)) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_idempotency_key"))
                    return@post
                }
                val idempotencyKey = suppliedKey ?: UUID.randomUUID().toString()
                val fingerprintPayload = buildJsonObject {
                    put("rootProjectId", JsonPrimitive(rootId))
                    put("description", JsonPrimitive(description))
                    put("formats", JsonArray(formats.map { JsonPrimitive(it) }))
                    put("editedContent", request.editedContent ?: JsonPrimitive(""))
                }.toString()
                val fingerprint = IdempotencyPolicy.fingerprint(fingerprintPayload)
                val idempotencyRedisKey = IdempotencyPolicy.redisKey(user.id, "create-version:$rootId", idempotencyKey)
                val id = UUID.randomUUID().toString()
                val createdAt = Instant.now().toString()
                val message = "New project version accepted and queued."
                val queuedTemplate = QueuedProject(
                    id = id, ownerId = user.id, name = "NEXORA project", description = description,
                    formats = formats, status = "queued", message = message, createdAt = createdAt,
                    rootProjectId = rootId, versionNumber = 0, sourceVersionId = null,
                    editedContent = request.editedContent
                )
                val historyJson = json.encodeToString(GenerationEvent("queued", message, createdAt))
                val versionScript = """
                    local existingFingerprint = redis.call('HGET', KEYS[1], 'fingerprint')
                    if existingFingerprint then
                        if existingFingerprint ~= ARGV[1] then return 'CONFLICT' end
                        return redis.call('HGET', KEYS[1], 'jobId')
                    end
                    if redis.call('HGET', KEYS[2], 'ownerId') ~= ARGV[3] then return 'NOT_FOUND' end
                    local previousId = redis.call('HGET', KEYS[2], 'currentVersionId') or ARGV[9]
                    local previousKey = 'nexora:job:' .. previousId
                    if redis.call('HGET', previousKey, 'ownerId') ~= ARGV[3] then return 'NOT_FOUND' end
                    if not redis.call('GET', KEYS[3]) then
                        redis.call('SET', KEYS[3], redis.call('ZCARD', KEYS[4]))
                    end
                    local versionNumber = redis.call('INCR', KEYS[3])
                    local name = redis.call('HGET', KEYS[2], 'name') or redis.call('HGET', previousKey, 'name') or 'NEXORA project'
                    -- Preserve the original JSON representation of nested arrays.
                    -- Redis Lua cjson decodes empty JSON arrays as empty tables and
                    -- re-encodes them as {}, which violates the worker's content schema.
                    -- Patch only the three scalar metadata fields in the serialized
                    -- template so arrays (including empty arrays) remain unchanged.
                    local queuedJson = ARGV[11]
                    queuedJson = string.gsub(queuedJson, '"name":"NEXORA project"', function()
                        return '"name":' .. cjson.encode(name)
                    end)
                    queuedJson = string.gsub(queuedJson, '"versionNumber":0', '"versionNumber":' .. tostring(versionNumber))
                    queuedJson = string.gsub(queuedJson, '"sourceVersionId":null', '"sourceVersionId":' .. cjson.encode(previousId))
                    redis.call('HSET', 'nexora:job:' .. ARGV[2],
                        'id', ARGV[2], 'ownerId', ARGV[3], 'name', name,
                        'description', ARGV[4], 'formats', ARGV[5], 'status', 'queued',
                        'message', ARGV[6], 'createdAt', ARGV[7], 'rootProjectId', ARGV[8],
                        'versionNumber', tostring(versionNumber), 'sourceVersionId', previousId,
                        'editedContent', ARGV[10])
                    redis.call('ZADD', KEYS[4], ARGV[12], ARGV[2])
                    redis.call('LPUSH', KEYS[5], ARGV[13])
                    redis.call('LPUSH', KEYS[6], queuedJson)
                    redis.call('HSET', KEYS[1], 'fingerprint', ARGV[1], 'jobId', ARGV[2])
                    redis.call('EXPIRE', KEYS[1], ARGV[14])
                    return ARGV[2]
                """.trimIndent()
                try {
                    val result = redisPool.resource.use { redis ->
                        redis.eval(
                            versionScript,
                            listOf(
                                idempotencyRedisKey,
                                "nexora:project:$rootId",
                                "nexora:project:$rootId:version-counter",
                                "nexora:project:$rootId:versions",
                                "nexora:job:$id:history",
                                "nexora:jobs"
                            ),
                            listOf(
                                fingerprint, id, user.id, description, json.encodeToString(formats),
                                message, createdAt, rootId, rootId, request.editedContent?.toString() ?: "",
                                json.encodeToString(queuedTemplate),
                                Instant.parse(createdAt).toEpochMilli().toString(),
                                historyJson, IdempotencyPolicy.TTL_SECONDS.toString()
                            )
                        ) as String
                    }
                    when (result) {
                        "CONFLICT" -> {
                            call.respond(HttpStatusCode.Conflict, mapOf("error" to "idempotency_key_reused"))
                            return@post
                        }
                        "NOT_FOUND" -> {
                            call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                            return@post
                        }
                    }
                    val stored = redisPool.resource.use { redis -> redis.hgetAll("nexora:job:$result") }
                    if (stored.isNullOrEmpty() || stored["ownerId"] != user.id) {
                        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "version_persistence_unavailable"))
                        return@post
                    }
                    val response = ProjectJob(
                        id = stored["id"] ?: result,
                        name = stored["name"] ?: "NEXORA project",
                        description = stored["description"] ?: description,
                        formats = runCatching { json.decodeFromString<List<String>>(stored["formats"] ?: "[]") }.getOrDefault(formats),
                        status = stored["status"] ?: "queued",
                        message = stored["message"] ?: message,
                        createdAt = stored["createdAt"] ?: createdAt,
                        rootProjectId = stored["rootProjectId"] ?: rootId,
                        versionNumber = stored["versionNumber"]?.toIntOrNull() ?: 1,
                        sourceVersionId = stored["sourceVersionId"]
                    )
                    call.response.headers.append("Idempotency-Replayed", if (result == id) "false" else "true")
                    call.respond(HttpStatusCode.Accepted, response)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "version_queue_unavailable"))
                }
            }

            get("/v1/projects/{id}/versions") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }
                val rootId = call.parameters["id"]
                val parsedId = rootId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (rootId.isNullOrBlank() || parsedId == null || parsedId.toString() != rootId.lowercase()) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_project_id"))
                    return@get
                }
                try {
                    val versions = redisPool.resource.use { redis ->
                        val root = redis.hgetAll("nexora:project:$rootId")
                        if (root.isNullOrEmpty() || root["ownerId"] != user.id) return@use null
                        val currentId = root["currentVersionId"] ?: rootId
                        redis.zrevrange("nexora:project:$rootId:versions", 0, 99).mapNotNull { versionId ->
                            val fields = redis.hgetAll("nexora:job:$versionId")
                            if (fields.isNullOrEmpty() || fields["ownerId"] != user.id) null else ProjectVersion(
                                id = versionId,
                                versionNumber = fields["versionNumber"]?.toIntOrNull() ?: 1,
                                status = fields["status"] ?: "unknown",
                                message = fields["message"] ?: "",
                                createdAt = fields["createdAt"] ?: "",
                                isCurrent = versionId == currentId,
                                usageAvailable = fields["usageAvailable"] == "true",
                                providerUsage = fields["providerUsage"]?.takeIf { it.isNotBlank() }
                                    ?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                            )
                        }
                    }
                    if (versions == null) call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                    else call.respond(versions)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "version_list_unavailable"))
                }
            }

            post("/v1/projects/{id}/versions/{versionId}/activate") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val rootId = call.parameters["id"]
                val versionId = call.parameters["versionId"]
                val validRoot = rootId?.let { runCatching { UUID.fromString(it) }.getOrNull()?.toString() == it.lowercase() } == true
                val validVersion = versionId?.let { runCatching { UUID.fromString(it) }.getOrNull()?.toString() == it.lowercase() } == true
                if (!validRoot || !validVersion) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_version_reference"))
                    return@post
                }
                try {
                    val activated = redisPool.resource.use { redis ->
                        val root = redis.hgetAll("nexora:project:$rootId")
                        val version = redis.hgetAll("nexora:job:$versionId")
                        if (root.isNullOrEmpty() || root["ownerId"] != user.id || version.isNullOrEmpty() ||
                            version["ownerId"] != user.id || version["rootProjectId"] != rootId || version["status"] != "completed") {
                            false
                        } else {
                            redis.hset("nexora:project:$rootId", mapOf("currentVersionId" to versionId, "currentVersionNumber" to (version["versionNumber"] ?: "1")) )
                            true
                        }
                    }
                    if (!activated) call.respond(HttpStatusCode.NotFound, mapOf("error" to "completed_version_not_found"))
                    else call.respond(mapOf("currentVersionId" to versionId, "status" to "activated"))
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "version_activation_unavailable"))
                }
            }

            get("/v1/projects/{id}/artifacts/{index}/download") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }
                val id = call.parameters["id"]
                val parsedId = id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val index = call.parameters["index"]?.toIntOrNull()
                if (id.isNullOrBlank() || parsedId == null || parsedId.toString() != id.lowercase() || index == null || index < 0) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_artifact_reference"))
                    return@get
                }
                val allowed = try {
                    consumeRateLimit(redisPool, rateLimitKey("artifact-download", call.request.local.remoteAddress), limit = 30)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@get
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@get
                }
                val fields = try {
                    redisPool.resource.use { it.hgetAll("nexora:job:$id") }
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "project_service_unavailable"))
                    return@get
                }
                if (fields.isNullOrEmpty() || fields["ownerId"] != user.id) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                    return@get
                }
                val artifacts = runCatching { json.parseToJsonElement(fields["artifacts"] ?: "[]").jsonArray }.getOrNull()
                val artifact = artifacts?.getOrNull(index)?.let { runCatching { it.jsonObject }.getOrNull() }
                val key = artifact?.get("key")?.jsonPrimitive?.content
                val filename = artifact?.get("name")?.jsonPrimitive?.content
                if (key.isNullOrBlank() || !key.startsWith("projects/$id/") || filename.isNullOrBlank()) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "artifact_not_found"))
                    return@get
                }
                val manifestObject = runCatching {
                    json.parseToJsonElement(fields["artifactManifest"] ?: "{}").jsonObject
                }.getOrNull()
                val manifest = manifestObject?.get("artifacts")?.let { runCatching { it.jsonArray }.getOrNull() }
                val manifestArtifact = manifest?.getOrNull(index)?.let { runCatching { it.jsonObject }.getOrNull() }
                val manifestJobId = manifestObject?.get("jobId")?.jsonPrimitive?.content
                val manifestAlgorithm = manifestObject?.get("algorithm")?.jsonPrimitive?.content
                val manifestKey = manifestArtifact?.get("key")?.jsonPrimitive?.content
                val expectedSizeBytes = manifestArtifact?.get("sizeBytes")?.jsonPrimitive?.content?.toLongOrNull()
                val expectedSha256 = manifestArtifact?.get("sha256")?.jsonPrimitive?.content
                if (manifestJobId != id || manifestAlgorithm != "sha256" || manifestKey != key ||
                    expectedSizeBytes == null || expectedSizeBytes < 0 || expectedSizeBytes > 100L * 1024L * 1024L ||
                    expectedSha256 == null || !expectedSha256.matches(Regex("[0-9a-f]{64}"))) {
                    call.respond(HttpStatusCode.Conflict, mapOf("error" to "artifact_integrity_metadata_missing"))
                    return@get
                }
                val connection = try {
                    withContext(Dispatchers.IO) { openVerifiedArtifactStream(key, expectedSizeBytes, expectedSha256) }
                } catch (_: ArtifactIntegrityException) {
                    call.respond(HttpStatusCode.Conflict, mapOf("error" to "artifact_integrity_check_failed"))
                    return@get
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "artifact_stream_unavailable"))
                    return@get
                }
                val safeFilename = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "download.bin" }
                val contentType = runCatching {
                    ContentType.parse(connection.contentType?.substringBefore(";") ?: "application/octet-stream")
                }.getOrDefault(ContentType.Application.OctetStream)
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.response.headers.append(HttpHeaders.ContentDisposition, "attachment; filename=\"$safeFilename\"")
                try {
                    call.respondOutputStream(
                        contentType = contentType,
                        status = HttpStatusCode.OK,
                        contentLength = expectedSizeBytes
                    ) {
                        connection.inputStream.use { input -> input.copyTo(this) }
                    }
                } finally {
                    connection.disconnect()
                }
            }

            get("/v1/projects/{id}/artifacts/{index}/download-url") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }
                val id = call.parameters["id"]
                val parsedId = id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val index = call.parameters["index"]?.toIntOrNull()
                if (id.isNullOrBlank() || parsedId == null || parsedId.toString() != id.lowercase() || index == null || index < 0) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_artifact_reference"))
                    return@get
                }
                val allowed = try {
                    consumeRateLimit(redisPool, rateLimitKey("artifact-download", call.request.local.remoteAddress), limit = 30)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@get
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@get
                }
                val fields = try {
                    redisPool.resource.use { it.hgetAll("nexora:job:$id") }
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "project_service_unavailable"))
                    return@get
                }
                if (fields.isNullOrEmpty() || fields["ownerId"] != user.id) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                    return@get
                }
                val artifacts = runCatching { json.parseToJsonElement(fields["artifacts"] ?: "[]").jsonArray }.getOrNull()
                val artifact = artifacts?.getOrNull(index)?.let { runCatching { it.jsonObject }.getOrNull() }
                val key = artifact?.get("key")?.jsonPrimitive?.content
                if (key.isNullOrBlank() || !key.startsWith("projects/$id/")) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "artifact_not_found"))
                    return@get
                }
                val manifestObject = runCatching {
                    json.parseToJsonElement(fields["artifactManifest"] ?: "{}").jsonObject
                }.getOrNull()
                val manifest = manifestObject?.get("artifacts")?.let { runCatching { it.jsonArray }.getOrNull() }
                val manifestArtifact = manifest?.getOrNull(index)?.let { runCatching { it.jsonObject }.getOrNull() }
                val manifestJobId = manifestObject?.get("jobId")?.jsonPrimitive?.content
                val manifestAlgorithm = manifestObject?.get("algorithm")?.jsonPrimitive?.content
                val manifestKey = manifestArtifact?.get("key")?.jsonPrimitive?.content
                val expectedSizeBytes = manifestArtifact?.get("sizeBytes")?.jsonPrimitive?.content?.toLongOrNull()
                val expectedSha256 = manifestArtifact?.get("sha256")?.jsonPrimitive?.content
                if (manifestJobId != id || manifestAlgorithm != "sha256" || manifestKey != key ||
                    expectedSizeBytes == null || expectedSizeBytes < 0 ||
                    expectedSha256 == null || !expectedSha256.matches(Regex("[0-9a-f]{64}"))) {
                    call.respond(HttpStatusCode.Conflict, mapOf("error" to "artifact_integrity_metadata_missing"))
                    return@get
                }
                val downloadUrl = try {
                    withContext(Dispatchers.IO) { requestShortLivedArtifactUrl(key, expectedSizeBytes, expectedSha256) }
                } catch (_: ArtifactIntegrityException) {
                    call.respond(HttpStatusCode.Conflict, mapOf("error" to "artifact_integrity_check_failed"))
                    return@get
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "artifact_signing_unavailable"))
                    return@get
                }
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.respond(ArtifactDownloadResponse(downloadUrl, 300))
            }
            get("/v1/projects/{id}") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }

                val id = call.parameters["id"]
                val parsedId = id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (id.isNullOrBlank() || parsedId == null || parsedId.toString() != id.lowercase()) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_project_id"))
                    return@get
                }

                val clientKey = rateLimitKey("status", call.request.local.remoteAddress)
                val allowed = try {
                    consumeRateLimit(redisPool, clientKey, limit = 120)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@get
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@get
                }

                val fields = try {
                    redisPool.resource.use { it.hgetAll("nexora:job:$id") }
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "queue_unavailable"))
                    return@get
                }
                if (fields.isNullOrEmpty() || fields["ownerId"] != user.id) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                    return@get
                }
                val formats = runCatching {
                    json.decodeFromString<List<String>>(fields["formats"] ?: "[]")
                }.getOrDefault(emptyList())
                call.respond(
                    ProjectJob(
                        id = fields["id"] ?: id,
                        name = fields["name"] ?: "",
                        description = fields["description"] ?: "",
                        formats = formats,
                        status = fields["status"] ?: "unknown",
                        message = fields["message"] ?: "",
                        createdAt = fields["createdAt"] ?: "",
                        artifacts = safeArtifactMetadata(fields["artifacts"]),
                        preview = fields["preview"]?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() },
                        history = runCatching {
                            redisPool.resource.use { redis ->
                                redis.lrange("nexora:job:$id:history", 0, 49).mapNotNull { event ->
                                    runCatching { json.decodeFromString<GenerationEvent>(event) }.getOrNull()
                                }
                            }
                        }.getOrDefault(emptyList()).map { event ->
                            if (event.status == "completed" || event.status == "failed") event.copy(
                                usageAvailable = fields["usageAvailable"] == "true",
                                providerUsage = fields["providerUsage"]?.takeIf { it.isNotBlank() }
                                    ?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                            ) else event
                        },
                        rootProjectId = fields["rootProjectId"] ?: id,
                        versionNumber = fields["versionNumber"]?.toIntOrNull() ?: 1,
                        sourceVersionId = fields["sourceVersionId"],
                        content = fields["sourceContent"]?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() },
                        errorCode = fields["errorCode"]?.takeIf { it.isNotBlank() },
                        attempt = fields["attempt"]?.toIntOrNull()?.coerceIn(0, 3) ?: 0,
                        usageAvailable = fields["usageAvailable"] == "true",
                        providerUsage = fields["providerUsage"]?.takeIf { it.isNotBlank() }?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                    )
                )
            }
            post("/v1/research/search") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val request = runCatching { call.receive<ResearchSearchRequest>() }.getOrNull()
                val query = request?.query?.trim().orEmpty()
                if (query.length !in 3..300 || (request?.limit ?: 8) !in 1..8) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_research_query"))
                    return@post
                }
                val allowed = runCatching { consumeRateLimit(redisPool, "nexora:rate:research:${user.id}", limit = 20) }.getOrElse {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "rate_limit_unavailable"))
                    return@post
                }
                if (!allowed) {
                    call.response.headers.append(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "rate_limit_exceeded"))
                    return@post
                }
                try {
                    val sources = withContext(Dispatchers.IO) { requestResearchSources(query, request?.limit ?: 8) }
                    call.respond(buildJsonObject {
                        put("sources", sources)
                        put("provider", JsonPrimitive("Crossref"))
                        put("metadataOnly", JsonPrimitive(true))
                    })
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.BadGateway, mapOf("error" to "research_provider_unavailable"))
                }
            }

            post("/v1/research/sources") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val request = runCatching { call.receive<ResearchSaveRequest>() }.getOrNull()
                val doi = request?.doi?.trim()?.lowercase().orEmpty()
                if (!doi.matches(Regex("10\\.[0-9]{4,9}/[^\\s]{1,180}"))) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_doi"))
                    return@post
                }
                try {
                    val matches = withContext(Dispatchers.IO) { requestResearchSources(doi, 8) }
                    val verified = matches.firstOrNull { item ->
                        item.jsonObject["doi"]?.jsonPrimitive?.content?.equals(doi, ignoreCase = true) == true
                    }
                    if (verified == null) {
                        call.respond(HttpStatusCode.NotFound, mapOf("error" to "doi_not_found"))
                        return@post
                    }
                    withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            redis.hset("nexora:user:${user.id}:research-sources", doi, verified.toString())
                        }
                    }
                    call.respond(HttpStatusCode.Created, verified)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.BadGateway, mapOf("error" to "research_provider_unavailable"))
                }
            }

            put("/v1/research/sources/collection") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@put
                }
                val request = runCatching { call.receive<ResearchCollectionRequest>() }.getOrNull()
                val doi = request?.doi?.trim()?.lowercase().orEmpty()
                val collection = request?.collection?.trim().orEmpty()
                if (!doi.matches(Regex("10\\.[0-9]{4,9}/[^\\s]{1,180}")) || collection.length > 60) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_research_collection"))
                    return@put
                }
                try {
                    val updated = withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            val key = "nexora:user:${user.id}:research-sources"
                            if (!redis.hexists(key, doi)) return@use false
                            val collectionKey = "nexora:user:${user.id}:research-collections"
                            if (collection.isBlank()) redis.hdel(collectionKey, doi) else redis.hset(collectionKey, doi, collection)
                            true
                        }
                    }
                    if (!updated) {
                        call.respond(HttpStatusCode.NotFound, mapOf("error" to "research_source_not_found"))
                        return@put
                    }
                    call.respond(mapOf("doi" to doi, "collection" to collection))
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "research_library_unavailable"))
                }
            }

            put("/v1/research/sources/collections") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@put
                }
                val request = runCatching { call.receive<ResearchBulkCollectionRequest>() }.getOrNull()
                val dois = request?.dois.orEmpty().map { it.trim().lowercase() }.distinct()
                val collection = request?.collection?.trim().orEmpty()
                if (dois.isEmpty() || dois.size > 100 || dois.any { !it.matches(Regex("10\\.[0-9]{4,9}/[^\\s]{1,180}")) } || collection.length > 60) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_bulk_research_collection"))
                    return@put
                }
                try {
                    val counts = withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            val sourcesKey = "nexora:user:${user.id}:research-sources"
                            val collectionsKey = "nexora:user:${user.id}:research-collections"
                            var updated = 0
                            var missing = 0
                            dois.forEach { doi ->
                                if (redis.hexists(sourcesKey, doi)) {
                                    if (collection.isBlank()) redis.hdel(collectionsKey, doi)
                                    else redis.hset(collectionsKey, doi, collection)
                                    updated++
                                } else missing++
                            }
                            updated to missing
                        }
                    }
                    call.respond(ResearchBulkCollectionResponse(counts.first, counts.second, collection))
                } catch (error: Exception) {
                    System.err.println("Research bulk collection failed: ${error.javaClass.simpleName}: ${error.message}")
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "research_library_unavailable"))
                }
            }

            post("/v1/research/collections/merge") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val request = runCatching { call.receive<ResearchMergeCollectionsRequest>() }.getOrNull()
                val from = request?.fromCollections.orEmpty().map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val destination = request?.toCollection?.trim().orEmpty()
                if (from.isEmpty() || from.size > 10 || from.any { it.length > 60 } || destination.isBlank() || destination.length > 60 || from.any { it == destination }) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_collection_merge"))
                    return@post
                }
                try {
                    val moved = withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            val key = "nexora:user:${user.id}:research-collections"
                            val mapping = redis.hgetAll(key)
                            val matching = mapping.filterValues { it in from }.keys
                            matching.forEach { doi -> redis.hset(key, doi, destination) }
                            matching.size
                        }
                    }
                    call.respond(ResearchMergeCollectionsResponse(moved, destination))
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "research_library_unavailable"))
                }
            }

            post("/v1/research/sources/delete") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@post
                }
                val request = runCatching { call.receive<ResearchDeleteRequest>() }.getOrNull()
                val dois = request?.dois.orEmpty().map { it.trim().lowercase() }.distinct()
                if (dois.isEmpty() || dois.size > 100 || dois.any { !it.matches(Regex("10\\.[0-9]{4,9}/[^\\s]{1,180}")) }) {
                    call.respond(HttpStatusCode.BadRequest, mapOf("error" to "invalid_research_delete"))
                    return@post
                }
                try {
                    val deleted = withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            val sourcesKey = "nexora:user:${user.id}:research-sources"
                            val collectionsKey = "nexora:user:${user.id}:research-collections"
                            var count = 0L
                            dois.forEach { doi ->
                                count += redis.hdel(sourcesKey, doi)
                                redis.hdel(collectionsKey, doi)
                            }
                            count
                        }
                    }
                    call.respond(ResearchDeleteResponse(deleted, dois.size))
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "research_library_unavailable"))
                }
            }

            get("/v1/research/sources") {
                val token = call.bearerToken()
                val user = token?.let { runCatching { withContext(Dispatchers.IO) { authRepository.authenticate(it) } }.getOrNull() }
                if (user == null) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "authentication_required"))
                    return@get
                }
                try {
                    val saved = withContext(Dispatchers.IO) {
                        redisPool.resource.use { redis ->
                            val collectionMap = redis.hgetAll("nexora:user:${user.id}:research-collections")
                            redis.hvals("nexora:user:${user.id}:research-sources")
                                .mapNotNull { raw ->
                                    runCatching {
                                        val source = json.parseToJsonElement(raw).jsonObject
                                        val doi = source["doi"]?.jsonPrimitive?.content.orEmpty()
                                        JsonObject(source + ("collection" to JsonPrimitive(collectionMap[doi].orEmpty())))
                                    }.getOrNull()
                                }
                        }
                    }
                    call.respond(JsonArray(saved))
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "research_library_unavailable"))
                }
            }

        }
    }.start(wait = true)
}
