package ai.nexora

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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import redis.clients.jedis.JedisPool
import java.net.URI
import java.time.Instant
import java.util.UUID

@Serializable
data class CreateProjectRequest(
    val name: String,
    val description: String,
    val formats: List<String>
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
    val artifacts: JsonElement? = null
)

private val json = Json { ignoreUnknownKeys = true }
private val allowedFormats = setOf("DOCX", "PPTX", "XLSX", "PDF", "ZIP")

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

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val redisUri = URI.create(System.getenv("REDIS_URL") ?: "redis://localhost:6379")
    val redisPool = JedisPool(redisUri)

    embeddedServer(Netty, port = port) {
        install(ContentNegotiation) { json(json) }
        routing {
            get("/health") {
                call.respondText(
                    """{"status":"ok","service":"nexora-api"}""",
                    ContentType.Application.Json
                )
            }

            post("/v1/projects") {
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

                val job = ProjectJob(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    description = description,
                    formats = formats,
                    status = "queued",
                    message = "Project request accepted and queued.",
                    createdAt = Instant.now().toString()
                )
                val payload = json.encodeToString(job)
                try {
                    redisPool.resource.use { redis ->
                        redis.hset(
                            "nexora:job:${job.id}",
                            mapOf(
                                "id" to job.id,
                                "name" to job.name,
                                "description" to job.description,
                                "formats" to json.encodeToString(job.formats),
                                "status" to job.status,
                                "message" to job.message,
                                "createdAt" to job.createdAt
                            )
                        )
                        redis.lpush("nexora:jobs", payload)
                    }
                    call.respond(HttpStatusCode.Accepted, job)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "queue_unavailable"))
                }
            }

            get("/v1/projects/{id}") {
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
                if (fields.isNullOrEmpty()) {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "project_not_found"))
                    return@get
                }
                val formats = runCatching { json.decodeFromString<List<String>>(fields["formats"] ?: "[]") }.getOrDefault(emptyList())
                call.respond(
                    ProjectJob(
                        id = fields["id"] ?: id,
                        name = fields["name"] ?: "",
                        description = fields["description"] ?: "",
                        formats = formats,
                        status = fields["status"] ?: "unknown",
                        message = fields["message"] ?: "",
                        createdAt = fields["createdAt"] ?: "",
                        artifacts = runCatching { json.parseToJsonElement(fields["artifacts"] ?: "[]") }.getOrNull()
                    )
                )
            }
        }
    }.start(wait = true)
}
