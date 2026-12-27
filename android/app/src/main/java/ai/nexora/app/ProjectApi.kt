package ai.nexora.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ArtifactDto(val name: String)
data class ProjectVersionDto(
    val id: String,
    val versionNumber: Int,
    val status: String,
    val message: String,
    val createdAt: String,
    val isCurrent: Boolean
)

data class GenerationEventDto(val status: String, val message: String, val createdAt: String)
data class PreviewSectionDto(val heading: String, val body: List<String>)
data class PreviewSlideDto(val title: String, val bullets: List<String>)
data class ProjectPreviewDto(
    val title: String,
    val summary: String,
    val sections: List<PreviewSectionDto>,
    val slides: List<PreviewSlideDto>
)

data class ProjectJobDto(
    val id: String,
    val name: String,
    val description: String,
    val status: String,
    val message: String,
    val formats: List<String>,
    val artifacts: List<ArtifactDto> = emptyList(),
    val createdAt: String = "",
    val preview: ProjectPreviewDto? = null,
    val history: List<GenerationEventDto> = emptyList(),
    val rootProjectId: String = id,
    val versionNumber: Int = 1,
    val sourceVersionId: String? = null,
    val contentJson: String? = null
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

    suspend fun createVersion(rootProjectId: String, description: String, formats: List<String>): ProjectJobDto =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("description", description).put("formats", JSONArray(formats))
            parseProject(requestText("/v1/projects/$rootProjectId/versions", "POST", payload.toString(), authenticated = true))
        }

    suspend fun createEditedVersion(rootProjectId: String, description: String, formats: List<String>, contentJson: String): ProjectJobDto =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("description", description)
                .put("formats", JSONArray(formats))
                .put("editedContent", JSONObject(contentJson))
            parseProject(requestText("/v1/projects/$rootProjectId/versions", "POST", payload.toString(), authenticated = true))
        }

    suspend fun listVersions(rootProjectId: String): List<ProjectVersionDto> = withContext(Dispatchers.IO) {
        val response = JSONArray(requestText("/v1/projects/$rootProjectId/versions", "GET", null, authenticated = true))
        (0 until response.length()).mapNotNull { index ->
            response.optJSONObject(index)?.let { item ->
                ProjectVersionDto(
                    id = item.optString("id"),
                    versionNumber = item.optInt("versionNumber", 1),
                    status = item.optString("status"),
                    message = item.optString("message"),
                    createdAt = item.optString("createdAt"),
                    isCurrent = item.optBoolean("isCurrent")
                )
            }
        }
    }

    suspend fun activateVersion(rootProjectId: String, versionId: String) = withContext(Dispatchers.IO) {
        requestText("/v1/projects/$rootProjectId/versions/$versionId/activate", "POST", null, authenticated = true)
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
        val previewJson = json.optJSONObject("preview")
        val preview = previewJson?.let { value ->
            ProjectPreviewDto(
                title = value.optString("title"),
                summary = value.optString("summary"),
                sections = value.optJSONArray("sections")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let { section ->
                            PreviewSectionDto(
                                heading = section.optString("heading"),
                                body = section.optJSONArray("body")?.let { body ->
                                    (0 until body.length()).map { body.optString(it) }
                                } ?: emptyList()
                            )
                        }
                    }
                } ?: emptyList(),
                slides = value.optJSONArray("slides")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let { slide ->
                            PreviewSlideDto(
                                title = slide.optString("title"),
                                bullets = slide.optJSONArray("bullets")?.let { bullets ->
                                    (0 until bullets.length()).map { bullets.optString(it) }
                                } ?: emptyList()
                            )
                        }
                    }
                } ?: emptyList()
            )
        }
        val history = json.optJSONArray("history")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { event ->
                    GenerationEventDto(event.optString("status"), event.optString("message"), event.optString("createdAt"))
                }
            }
        } ?: emptyList()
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
            createdAt = json.optString("createdAt"),
            preview = preview,
            history = history,
            rootProjectId = json.optString("rootProjectId", json.optString("id")),
            versionNumber = json.optInt("versionNumber", 1),
            sourceVersionId = json.optString("sourceVersionId").takeIf { it.isNotBlank() },
            contentJson = json.optJSONObject("content")?.toString()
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
