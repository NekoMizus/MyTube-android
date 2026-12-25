package io.github.nekomizus.mytube.data

import org.json.JSONObject

internal data class Aliases(
    val videos: Map<String, String> = emptyMap(),
    val channels: Map<String, String> = emptyMap(),
) {
    fun video(id: String) = videos[id] ?: id
    fun channel(id: String) = channels[id] ?: channels[id.lowercase()].takeIf { id.startsWith("@") } ?: id
    fun subscriptions(ids: List<String>): Set<String> {
        val pages = ids.map(::channel).toSet()
        return pages + channels.filterValues { it in pages }.keys
    }

    fun resolve(row: JSONObject): JSONObject {
        val key = if (row.optString("kind") == "subscription") "channel" else "video_id"
        val id = row.text(key) ?: return row
        val target = if (key == "channel") channel(id) else video(id)
        // Pending sync payloads can share these objects and must remain byte-for-byte stable.
        return if (id == target) row else JSONObject(row.toString()).put(key, target)
    }
}

internal fun JSONObject.aliases(): Aliases {
    val redirects = optJSONObject("redirects")
    val videos = buildMap {
        redirects?.keys()?.forEach { put(it, redirects.getString(it)) }
        val retained = optJSONObject("video")?.text("id")
        if (retained != null) optJSONArray("alternates")?.objects()?.forEach { alternate ->
            alternate.text("id")?.let { put(it, retained) }
        }
    }
    val channels = mutableMapOf<String, String>()
    val handles = mutableMapOf<String, String?>()
    for (profile in optJSONArray("channels")?.objects().orEmpty()) {
        val page = profile.text("channel_id") ?: continue
        for (source in profile.optJSONArray("sources")?.objects() ?: listOf(profile)) {
            source.text("channel_id")?.let { channels[it] = page }
            source.text("uploader_id")?.lowercase()?.let {
                handles[it] = if (it in handles && handles[it] != page) null else page
            }
        }
    }
    for ((key, page) in handles) if (page != null && key !in channels) channels[key] = page
    return Aliases(videos, channels)
}

internal data class UploadInfo(
    val video: Video, val likes: Long?, val comments: Long?, val tags: List<String>,
)

internal fun Instance.uploadInfo(item: JSONObject) = UploadInfo(
    card(item).copy(description = item.text("description")), item.count("like_count"), item.count("comment_count"),
    if (!item.isNull("tags")) item.strings("tags") else emptyList(),
)
