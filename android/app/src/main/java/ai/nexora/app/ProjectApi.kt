package ai.nexora.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ArtifactDto(val name: String)

data class ProjectJobDto(
    val id: String,
    val name: String,
    val description: String,
    val status: String,
    val message: String,
    val formats: List<String>,
    val artifacts: List<ArtifactDto> = emptyList(),
    val createdAt: String = ""
)

data class AuthSessionDto(
    val accessToken: String,
    val userId: String,
    val email: String,
    val expiresIn: Long
)

object ProjectApi {
    @Volatile
    private var accessToken: String? = null

    fun setAccessToken(token: String?) {
        accessToken = token
    }

    suspend fun register(email: String, password: String): AuthSessionDto =
        authenticate("/v1/auth/register", email, password)

    suspend fun login(email: String, password: String): AuthSessionDto =
        authenticate("/v1/auth/login", email, password)

    suspend fun logout() = withContext(Dispatchers.IO) {
        requestText("/v1/auth/logout", "POST", null, authenticated = true)
        accessToken = null
    }

    suspend fun createProject(name: String, description: String, formats: List<String>): ProjectJobDto =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("name", name)
                .put("description", description)
                .put("formats", JSONArray(formats))
            parseProject(requestText("/v1/projects", "POST", payload.toString(), authenticated = true))
        }

    suspend fun getProject(id: String): ProjectJobDto = withContext(Dispatchers.IO) {
        parseProject(requestText("/v1/projects/$id", "GET", null, authenticated = true))
    }

    suspend fun listProjects(): List<ProjectJobDto> = withContext(Dispatchers.IO) {
        val response = JSONArray(requestText("/v1/projects", "GET", null, authenticated = true))
        (0 until response.length()).mapNotNull { index ->
            response.optJSONObject(index)?.let { parseProject(it.toString()) }
        }
    }

    suspend fun getArtifactDownloadUrl(projectId: String, artifactIndex: Int): String = withContext(Dispatchers.IO) {
        val response = JSONObject(
            requestText("/v1/projects/$projectId/artifacts/$artifactIndex/download-url", "GET", null, authenticated = true)
        )
        response.getString("downloadUrl")
    }

    private suspend fun authenticate(path: String, email: String, password: String): AuthSessionDto =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("email", email.trim())
                .put("password", password)
            val json = JSONObject(requestText(path, "POST", payload.toString(), authenticated = false))
            AuthSessionDto(
                accessToken = json.getString("accessToken"),
                userId = json.getString("userId"),
                email = json.getString("email"),
                expiresIn = json.optLong("expiresIn", 0)
            )
        }

    private fun parseProject(text: String): ProjectJobDto {
        val json = JSONObject(text)
        return ProjectJobDto(
            id = json.optString("id"),
            name = json.optString("name"),
            description = json.optString("description"),
            status = json.optString("status"),
            message = json.optString("message"),
            formats = json.optJSONArray("formats")?.let { array ->
                (0 until array.length()).map { array.optString(it) }
            } ?: emptyList(),
            artifacts = json.optJSONArray("artifacts")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    array.optJSONObject(index)?.let { item ->
                        ArtifactDto(item.optString("name"))
                    }
                }
            } ?: emptyList(),
            createdAt = json.optString("createdAt")
        )
    }

    private fun requestText(
        path: String,
        method: String,
        body: String?,
        authenticated: Boolean
    ): String {
        val connection = (URL(BuildConfig.API_BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            if (authenticated) {
                val token = accessToken
                    ?: throw IllegalStateException("authentication_required")
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val error = runCatching { JSONObject(text).optString("error") }.getOrNull()
                throw IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "API error HTTP $code")
            }
            return text
        } finally {
            connection.disconnect()
        }
    }
}
