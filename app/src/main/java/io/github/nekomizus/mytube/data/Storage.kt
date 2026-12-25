package io.github.nekomizus.mytube.data

import org.json.JSONArray
import org.json.JSONObject

internal data class StorageOptions(val locations: Map<Long, String>, val current: Long?, val total: Int)

internal data class StorageTarget(val scope: String, val id: String? = null, val ids: List<String> = emptyList()) {
    init {
        if (scope == "selection") require(id == null && ids.size in 1..10000)
        else require(scope in listOf("video", "playlist", "channel") && !id.isNullOrBlank() && ids.isEmpty())
    }

    private fun selection() = JSONObject().put("video_ids", JSONArray(ids.distinct()))

    suspend fun options(access: SettingsAccess) = access.checked(Section.STORAGE) {
        val data = if (id == null) http.request(instance.api("admin", "storage", "selection", "options"),
            "POST", selection()).data
        else http.request(instance.api("admin", "storage", scope, id)).data
        StorageOptions(data.getJSONArray("locations").mapItems {
            it.getLong("id") to it.getString("label")
        }.toMap(), data.count("current"), data.getInt("total"))
    }

    suspend fun assign(access: SettingsAccess, location: Long): Download = access.checked(Section.STORAGE) {
        require(location >= 0)
        val body = if (id == null) selection() else JSONObject()
        val url = if (id == null) instance.api("admin", "storage", "selection")
            else instance.api("admin", "storage", scope, id)
        val reply = http.request(url, "POST", body.put("id", location))
        Download(reply.data.getLong("id"), reply.retrySeconds)
    }
}

internal fun ruleBody(purpose: String, topic: String, location: Long): JSONObject {
    require(location >= 0)
    val data = JSONObject().put("purpose", purpose).put("id", location)
    if (purpose == "topic") {
        require(topic.trim().length in 1..100)
        data.put("topic", topic.trim())
    }
    return data
}
