package io.github.nekomizus.mytube.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

private val youtubeList = Regex("[A-Za-z0-9_-]{1,128}")
private val nicoList = Regex("[0-9]{1,18}")

internal fun validPlaylistKey(key: String) = when (key.take(2)) {
    "yt" -> youtubeList.matches(key.drop(2))
    "nv" -> nicoList.matches(key.drop(2))
    else -> false
}

// Only send a provider key to the instance. Never follow a pasted URL.
internal fun Instance.playlistKey(input: String): String? {
    val raw = input.trim()
    if (raw.isBlank() || raw.any { it.isWhitespace() || it == '\\' }) return null
    fun youtube(id: String?) = id?.takeIf(youtubeList::matches)?.let { "yt$it" }
    fun nico(id: String?) = id?.takeIf(nicoList::matches)?.let { "nv$it" }
    fun bare(id: String) = when {
        id.startsWith("local-") -> null
        id.startsWith("nv") -> nico(id.drop(2).removePrefix(":"))
        id.startsWith("yt") -> youtube(id.drop(2).removePrefix(":"))
        id.all { it.isDigit() } -> nico(id)
        else -> youtube(id)
    }
    val url = raw.toHttpUrlOrNull() ?: return bare(raw)
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    val path = url.encodedPath.trimEnd('/')
    return when (url.host) {
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be" ->
            youtube(url.queryParameter("list"))
        "nicovideo.jp", "www.nicovideo.jp", "sp.nicovideo.jp", "nico.ms" ->
            nico(Regex("/(?:user/[0-9]+/)?mylist/([0-9]+)").matchEntire(path)?.groupValues?.get(1))
        else -> {
            if (url.scheme != root.scheme || url.port != root.port || url.host != root.host ||
                !path.startsWith(root.encodedPath)) return null
            val route = path.removePrefix(root.encodedPath)
            when {
                route == "playlist" -> youtube(url.queryParameter("yt")) ?: nico(url.queryParameter("nv"))
                    ?: url.queryParameter("p")?.let(::bare)
                route.startsWith("playlist/youtube/") -> youtube(route.substringAfter("playlist/youtube/"))
                route.startsWith("playlist/nico/") -> nico(route.substringAfter("playlist/nico/"))
                else -> null
            }
        }
    }
}

internal data class PlaylistDetails(
    val title: String, val creator: String, val description: String, val creatorId: String, val views: String,
) {
    val valid get() = title.trim().length in 1..150 && creator.trim().length <= 100 && description.trim().length <= 5000 &&
        (views.isBlank() || (views.trim().matches(Regex("[0-9]{1,19}")) && views.trim().toLongOrNull() != null))
}

internal suspend fun Api.editPlaylist(id: String, details: PlaylistDetails) {
    require(details.valid)
    val body = JSONObject().put("title", details.title.trim()).put("creator", details.creator.trim())
        .put("description", details.description.trim()).put("creator_id", details.creatorId.trim())
        .put("view_count", details.views.trim())
    http.request(instance.api("playlists", id), "PATCH", body)
}

internal suspend fun Api.deletePlaylist(id: String) {
    http.request(instance.api("playlists", id), "DELETE")
}

internal suspend fun Api.copyVideos(id: String, ids: List<String>) {
    http.request(instance.api("playlists", id, "items"), "POST", JSONObject().put("video_ids", JSONArray(ids)))
}

internal val Video.entry get() = entryId ?: throw ApiError(0)

internal data class PlaylistEntries(val list: Playlist, val items: List<Video>) {
    init {
        if (items.size != list.total || items.map { it.entry }.toSet().size != items.size) throw ApiError(409)
    }
}

internal fun Playlist.sameOrder(other: Playlist) = id == other.id && revision == other.revision &&
    total == other.total && mine == other.mine && shared == other.shared

// Complete ordered reads are needed for bulk operations and app tokens without session access.
internal suspend fun Api.playlistEntries(id: String, order: String = "mine"): PlaylistEntries {
    var header: Playlist? = null
    val items = allVideos { offset ->
        playlist(id, offset, order, 100).also { page ->
            val current = page.playlist ?: throw ApiError(0)
            if (current.id != id || header?.sameOrder(current) == false) throw ApiError(409)
            header = current
        }
    }
    return PlaylistEntries(requireNotNull(header), items)
}

internal class PlaylistOrder(val source: PlaylistEntries, sharedIds: List<Long>, playbackIds: List<Long>) {
    val list get() = source.list
    private val entries = source.items.associateBy { it.entry }
    private fun ordered(ids: List<Long>): List<Video> {
        if (ids.size != entries.size || ids.toSet() != entries.keys) throw ApiError(0)
        return ids.map(entries::getValue)
    }
    val shared = ordered(sharedIds)
    val playback = ordered(playbackIds)

    fun preview(mode: String, everyone: Boolean): List<Video> = when (mode) {
        "inherit" -> shared
        "source" -> source.items
        "latest" -> source.items.sortedByDescending { it.timestamp }
        "oldest" -> source.items.sortedWith(compareBy(nullsLast()) { it.timestamp })
        "popular" -> source.items.sortedByDescending { it.views }
        "custom" -> if (everyone) shared else playback
        else -> throw ApiError(0)
    }
}

internal suspend fun Api.playlistOrder(id: String, viewer: Viewer): PlaylistOrder = withContext(Dispatchers.Default) {
    if (!viewer.canEditPlaylists) throw ApiError(403)
    if (viewer.fullSession) {
        val data = http.request(instance.api("playlists", id, "snapshot")).data
        val items = data.getJSONArray("items").mapItems { instance.card(it).copy(entryId = it.getLong("entry_id")) }
        fun ids(key: String) = data.getJSONArray(key).let { array -> List(array.length()) { array.getLong(it) } }
        val list = playlist(data).copy(total = items.size)
        if (list.id != id) throw ApiError(0)
        PlaylistOrder(PlaylistEntries(list, items), ids("shared_order"), ids("playback_order"))
    } else {
        val source = playlistEntries(id, "source")
        suspend fun ids(order: String): List<Long> {
            val ordered = playlistEntries(id, order)
            if (!source.list.sameOrder(ordered.list)) throw ApiError(409)
            return ordered.items.map { it.entry }
        }
        val shared = ids("shared")
        PlaylistOrder(source, shared, if (source.list.mine == "inherit") shared else ids("mine"))
    }
}

internal suspend fun Api.saveOrder(order: PlaylistOrder, everyone: Boolean, mode: String, preview: List<Video>) {
    val list = order.list
    if (everyone && (!list.canSetDefault || mode == "inherit")) throw ApiError(403)
    if (list.revision < 0) throw ApiError(0)
    val body = JSONObject().put("scope", if (everyone) "shared" else "mine")
        .put("revision", list.revision).put("mode", mode)
    if (mode == "custom") {
        val ids = preview.map { it.entry }
        require(ids.size == list.total && ids.toSet() == order.source.items.map { it.entry }.toSet())
        body.put("entries", JSONArray(ids))
    }
    http.request(instance.api("playlists", list.id, "order"), "PUT", body)
}

internal data class StorageOptions(val locations: Map<Long, String>, val current: Long?, val total: Int)

internal suspend fun Api.storageOptions(viewer: Viewer, ids: List<String>): StorageOptions {
    if (!viewer.canSetStorage) throw ApiError(403)
    val body = JSONObject().put("video_ids", JSONArray(ids.distinct()))
    val data = http.request(instance.api("admin", "storage", "selection", "options"), "POST", body).data
    return StorageOptions(data.getJSONArray("locations").mapItems {
        it.getLong("id") to it.getString("label")
    }.toMap(), data.count("current"), data.getInt("total"))
}

internal suspend fun Api.assignStorage(viewer: Viewer, ids: List<String>, location: Long): Download {
    if (!viewer.canSetStorage) throw ApiError(403)
    val body = JSONObject().put("video_ids", JSONArray(ids.distinct())).put("id", location)
    val reply = http.request(instance.api("admin", "storage", "selection"), "POST", body)
    return Download(reply.data.getLong("id"), reply.retrySeconds)
}
