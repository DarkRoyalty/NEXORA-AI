package ai.nexora.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ResearchSourceDto(
    val title: String,
    val authors: List<String>,
    val year: String,
    val containerTitle: String,
    val publisher: String,
    val type: String,
    val doi: String,
    val url: String,
    val metadataVerified: Boolean,
    val verificationProvider: String,
    val collection: String = ""
)

object ResearchApi {
    suspend fun search(query: String): List<ResearchSourceDto> = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("query", query).put("limit", 8)
        val response = JSONObject(ProjectApi.requestResearch("/v1/research/search", "POST", payload.toString()))
        parseSources(response.optJSONArray("sources") ?: JSONArray())
    }

    suspend fun save(doi: String): ResearchSourceDto = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("doi", doi)
        parseSource(JSONObject(ProjectApi.requestResearch("/v1/research/sources", "POST", payload.toString())))
    }

    suspend fun saved(): List<ResearchSourceDto> = withContext(Dispatchers.IO) {
        parseSources(JSONArray(ProjectApi.requestResearch("/v1/research/sources", "GET", null)))
    }

    suspend fun setCollection(doi: String, collection: String) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("doi", doi).put("collection", collection)
        ProjectApi.requestResearch("/v1/research/sources/collection", "PUT", payload.toString())
    }

    suspend fun setCollectionBulk(dois: List<String>, collection: String): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("dois", JSONArray(dois)).put("collection", collection)
        JSONObject(ProjectApi.requestResearch("/v1/research/sources/collections", "PUT", payload.toString()))
    }

    suspend fun mergeCollections(fromCollections: List<String>, toCollection: String): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("fromCollections", JSONArray(fromCollections)).put("toCollection", toCollection)
        JSONObject(ProjectApi.requestResearch("/v1/research/collections/merge", "POST", payload.toString()))
    }

    suspend fun deleteSources(dois: List<String>): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("dois", JSONArray(dois))
        JSONObject(ProjectApi.requestResearch("/v1/research/sources/delete", "POST", payload.toString()))
    }

    private fun parseSources(array: JSONArray): List<ResearchSourceDto> =
        (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(::parseSource)
        }

    private fun parseSource(item: JSONObject): ResearchSourceDto {
        val authors = item.optJSONArray("authors") ?: JSONArray()
        return ResearchSourceDto(
            title = item.optString("title"),
            authors = (0 until authors.length()).map { authors.optString(it) },
            year = item.optString("year"),
            containerTitle = item.optString("containerTitle"),
            publisher = item.optString("publisher"),
            type = item.optString("type"),
            doi = item.optString("doi"),
            url = item.optString("url"),
            metadataVerified = item.optBoolean("metadataVerified"),
            verificationProvider = item.optString("verificationProvider", "Crossref"),
            collection = item.optString("collection")
        )
    }
}
