package ai.nexora.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ArtifactDto(val name: String, val downloadUrl: String)\n\ndata class ProjectJobDto(
    val id: String,
    val name: String,
    val status: String,
    val message: String,
    val formats: List<String>,
    val artifacts: List<ArtifactDto> = emptyList()
)

object ProjectApi {
    suspend fun createProject(name: String, description: String, formats: List<String>): ProjectJobDto =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("name", name)
                .put("description", description)
                .put("formats", JSONArray(formats))
            request("/v1/projects", "POST", payload.toString())
        }

    suspend fun getProject(id: String): ProjectJobDto = withContext(Dispatchers.IO) {
        request("/v1/projects/$id", "GET", null)
    }

    private fun request(path: String, method: String, body: String?): ProjectJobDto {
        val connection = (URL(BuildConfig.API_BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw IllegalStateException("API returned HTTP $code")
            }
            if (code !in 200..299) {
                throw IllegalStateException(json.optString("error", "API error HTTP $code"))
            }
            return ProjectJobDto(
                id = json.optString("id"),
                name = json.optString("name"),
                status = json.optString("status"),
                message = json.optString("message"),
                formats = json.optJSONArray("formats")?.let { array ->
                    (0 until array.length()).map { array.optString(it) }
                } ?: emptyList(),
                artifacts = json.optJSONArray("artifacts")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let { item -> ArtifactDto(item.optString("name"), item.optString("downloadUrl")) }
                    }
                } ?: emptyList()
            )
        } finally {
            connection.disconnect()
        }
    }
}
